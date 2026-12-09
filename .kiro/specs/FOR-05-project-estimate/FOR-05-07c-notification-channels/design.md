# Design Document

## Overview

FOR-05-07c-notification-channels adds external delivery channels to the generic notification service of
FOR-05-07, and moves notification texts into a backend **message template module**. The in-app
notification (`NotificationEntity`, bell) stays the source of truth; it now also stores the rendered,
localized `title`. After a notification is created, an asynchronous fan-out delivers it through EMAIL, TELEGRAM,
WHATSAPP and SMS according to per-user preferences. Each attempt is recorded in a delivery log without
retries.

```
 emitter ─► NotificationService.create(type, params, body, link)  (REQUIRES_NEW tx, row committed)
                    │ MessageTemplateService.render(type, recipient.locale, params) ─► notifications.title
                    │ publishEvent(NotificationCreatedEvent)   [try/catch, never throws]
                    ▼
        NotificationFanOutListener  @TransactionalEventListener(AFTER_COMMIT, fallbackExecution)
                    │ @Async("notificationChannelExecutor")
                    ▼
        NotificationFanOutService.deliver(notificationId)
           for sender in senders (EMAIL, TELEGRAM, WHATSAPP, SMS):
               ChannelPolicy + preference + isConfigured ? ── no ─► skip (no log)
               compose (ChannelMessageComposer)
               try sender.send(...)  ─► DeliveryLogWriter.write(SENT | FAILED)   [REQUIRES_NEW]
               catch Throwable ─► DeliveryLogWriter.write(FAILED), continue
```

### Reuse of existing platform primitives

- `NotificationService.create` already runs in `REQUIRES_NEW` and is called from `AFTER_COMMIT`
  emitters. It gets one additional step, wrapped in `try/catch`, that publishes the event.
- Spring Mail (`spring-boot-starter-mail`, `MailSender` family, Thymeleaf templates in
  `templates/mail`) is reused for EMAIL.
- `@EnableAsync` already exists in `OcrConfig`; a separate named executor is added so OCR and
  notification traffic do not share threads.
- Admin table reuses the generic `AdminReadOnlyController` / `ReadOnlyAdminService` stack (as
  `AuditController`) and the frontend `DataTable` with reference and enum filters.
- A separate Telegram notification bot runs inside `foremen-backend` (webhook controller, no TypeScript bot involved). The receipt bot (`телеграм-бот/telegram-bot`) is not touched.

### Key decisions

1. **Absence of a row means "default"** (EMAIL on, others off). No backfill migration; a user's first
   change creates the row.
2. **Telegram sends go from the backend**, not through the bot Cloud Function. The backend holds the same
   bot token (`TELEGRAM_BOT_TOKEN`) and calls `sendMessage`. The same backend also receives the user's
   `/start link_<token>` through its own webhook (Telegram notification bot, separate from the receipt bot),
   so delivery and linking do not depend on the Cloud Function or its Google-Sheets state.
3. **WhatsApp linking is done in the backend webhook**, because Twilio posts inbound messages to a URL we
   own. No new infrastructure beyond one public endpoint.
4. **Texts live in one backend module.** `message_templates` (RU/PL) is the only source of notification
   wording. The title is rendered **once, at creation**, in the recipient's `users.locale` and stored in
   `notifications.title`. The bell, e-mail, Telegram, SMS and the log all show that stored text, so the
   frontend needs no notification keys. The same stored template texts feed the WhatsApp sync.
5. **Log only attempts**: channels that are not available for a recipient produce no log row, which keeps
   the log meaningful (every row is a real provider call or a real failure of one).
6. **Twilio Java SDK** (`com.twilio.sdk:twilio`) is added for message sending and
   `RequestValidator` (webhook signature). Timeouts are set on the SDK's `NetworkHttpClient`.

## Data model

### Migration `403-notification-channels.xml` (appended last in `changelog.xml`; head is `402`)

```
user_notification_channels
  id            BIGSERIAL PK
  user_id       BIGINT NOT NULL  FK users(id) ON DELETE CASCADE
  channel       VARCHAR(16) NOT NULL        -- EMAIL | TELEGRAM | WHATSAPP | SMS
  enabled       BOOLEAN NOT NULL DEFAULT FALSE
  address       VARCHAR(64) NULL            -- telegram chat_id | whatsapp:+E164
  linked_at     TIMESTAMP NULL
  created_at / updated_at (BaseEntity audit columns)
  UNIQUE (user_id, channel)
  UNIQUE (channel, address) WHERE address IS NOT NULL       -- one account per chat/number

notification_link_tokens
  id            BIGSERIAL PK
  user_id       BIGINT NOT NULL FK users(id) ON DELETE CASCADE
  channel       VARCHAR(16) NOT NULL        -- TELEGRAM | WHATSAPP
  token_hash    CHAR(64) NOT NULL UNIQUE    -- SHA-256 hex
  expires_at    TIMESTAMP NOT NULL
  used_at       TIMESTAMP NULL
  created_at    TIMESTAMP NOT NULL
  INDEX (user_id, channel, created_at)

notification_delivery_log
  id               BIGSERIAL PK
  notification_id  BIGINT NULL FK notifications(id) ON DELETE SET NULL
  user_id          BIGINT NOT NULL FK users(id) ON DELETE CASCADE
  channel          VARCHAR(16) NOT NULL
  status           VARCHAR(16) NOT NULL     -- SENT | FAILED
  body             TEXT NOT NULL            -- rendered text that was sent
  error_message    VARCHAR(1000) NULL
  created_at       TIMESTAMP NOT NULL
  INDEX (created_at DESC), (user_id), (channel), (status)
```

All three use `<preConditions onFail="MARK_RAN"><not><tableExists .../></not></preConditions>` per the
existing convention.

### Migration `404-seed-notification-channel-resources.xml`

Per `entity-creation-rules`: two changesets for each resource, each guarded by `SELECT COUNT(*)`:

- Resource `NOTIFICATION_CHANNELS` (ru/pl names and descriptions); `role_resources` + `role_resource_operations`
  for ADMIN, MANAGER, ESTIMATOR, FOREMAN, WORKER, FINANCIER, CLIENT with `CREATE, READ, UPDATE, DELETE`.
- Resource `NOTIFICATION_DELIVERY_LOG`; ADMIN `READ`.
- Resource `MESSAGE_TEMPLATES`; ADMIN `READ`, `UPDATE`.

Names (resource rows are i18n fields of the `resources` table):

| code | name_ru | name_pl |
|------|---------|---------|
| `NOTIFICATION_CHANNELS` | Каналы уведомлений | Kanały powiadomień |
| `NOTIFICATION_DELIVERY_LOG` | Журнал доставки уведомлений | Dziennik dostarczania powiadomień |
| `MESSAGE_TEMPLATES` | Шаблоны сообщений | Szablony wiadomości |

### Migration `405-notifications-title-params.xml`

```
notifications
  + title   TEXT  NULL            -- rendered, localized at creation; NULL for legacy rows (not migrated)
  + params  JSONB NULL            -- raw placeholder values
```
Each column guarded by `columnExists` precondition with `MARK_RAN`.

### Migration `406-message-templates.xml`

```
message_templates
  id              BIGSERIAL PK
  key             VARCHAR(128) NOT NULL UNIQUE      -- = notification type
  text_ru         VARCHAR(900) NOT NULL
  text_pl         VARCHAR(900) NOT NULL
  allowed_params  JSONB NOT NULL DEFAULT '[]'
  whatsapp_sync   BOOLEAN NOT NULL DEFAULT TRUE
  created_at / updated_at (BaseEntity audit columns)

message_template_whatsapp
  id                  BIGSERIAL PK
  template_id         BIGINT NOT NULL FK message_templates(id) ON DELETE CASCADE
  locale              VARCHAR(2) NOT NULL           -- ru | pl
  version             INT NOT NULL
  text_hash           CHAR(64) NOT NULL             -- SHA-256 of the WhatsApp text
  twilio_content_sid  VARCHAR(64) NULL
  approval_name       VARCHAR(128) NOT NULL
  status              VARCHAR(16) NOT NULL          -- PENDING | APPROVED | REJECTED | UNKNOWN
  rejection_reason    VARCHAR(1000) NULL
  variable_names      JSONB NOT NULL                -- ordered placeholder names (+ tail variable)
  submitted_at / checked_at TIMESTAMP
  UNIQUE (template_id, locale, version)
```

### Migration `407-seed-message-templates.xml`

One idempotent changeset per row (`NOT EXISTS (SELECT 1 FROM message_templates WHERE key = '...')`,
`MARK_RAN`). The file is **generated once** by a script
(`foremen-backend/scripts/generate-message-templates-seed.py`) from the `notification` block of
`foremen-frontend/src/locales/ru.json` and `pl.json`, plus the two extra keys. The script also derives
`allowed_params` from the `{{...}}` placeholders and fails when a key exists in only one locale. The
generated XML is committed; the script is kept for traceability and is not run at build time.

### Entities / enums (package `com.foremen.dao.model`, `com.foremen.service.notification.channel`)

- `enum NotificationChannel { EMAIL, TELEGRAM, WHATSAPP, SMS }` (IN_APP is deliberately absent).
- `enum DeliveryStatus { SENT, FAILED }`; `enum WhatsAppTemplateStatus { PENDING, APPROVED, REJECTED, UNKNOWN }`.
- `UserNotificationChannelEntity extends BaseEntity` (`@ManyToOne UserEntity user`, channel, enabled, address, linkedAt).
- `NotificationLinkTokenEntity`, `NotificationDeliveryLogEntity` (`@ManyToOne UserEntity user`, `@ManyToOne NotificationEntity notification` nullable).
- `MessageTemplateEntity` (`key`, `textRu`, `textPl`, `allowedParams`, `whatsappSync`), `MessageTemplateWhatsAppEntity`.
- `NotificationEntity` gets `title` and `params` (`Map<String,Object>`, via the existing `JsonMapConverter`).
- DAOs: `UserNotificationChannelDao`, `NotificationLinkTokenDao`, `NotificationDeliveryLogDao`, `MessageTemplateDao`, `MessageTemplateWhatsAppDao`.

No entity is project-scoped, so no `getProjectIdPath()` is implemented.

## Components (backend, `com.foremen.service.notification.channel`)

| Class | Responsibility |
|-------|----------------|
| `NotificationChannelsProperties` | `@ConfigurationProperties("foremen.notifications")`: `publicBaseUrl`, `telegram{botToken, botUsername, webhookSecret, webhookUrl}`, `twilio{accountSid, authToken, smsFrom, messagingServiceSid, whatsappFrom, whatsappContentSid}`, `executor{core, max, queue}`. |
| `ChannelPolicy` | `isAllowedForRole(channel, roleCode)`: SMS only `CLIENT`, `MANAGER`; others all roles. Single source of the role rule. |
| `ChannelPreferenceService` | `list(actingUserId)`, `setEnabled(actingUserId, channel, enabled)`, `unlink(actingUserId, channel)`. Resolves defaults, validates (Req 3), masks addresses. |
| `ChannelLinkService` | `issue(actingUserId, channel)` (rate limit 10/h, invalidates previous unused), `consumeTelegram(token, chatId)`, `consumeWhatsApp(code, fromNumber)`. SHA-256 hashing, constant-time compare via `MessageDigest.isEqual`, rebinding of an already-bound address. |
| `ChannelMessageComposer` | `compose(notification, recipient) -> ComposedMessage{subject,title,body,link,text}` from the stored `title`, `body` and `deepLink` (Req 8.6 to 8.8). No bundle lookups. |
| `MessageTemplateService` (package `service.messagetemplate`) | `render(key, locale, params)`, `get(key)`, cached; placeholder parser `{{name}}`; `validate(textRu, textPl, allowedParams)`; fallback to `notification.generic`. |
| `MessageTemplateAdminService` | list (with WhatsApp status per locale), update (validation, cache eviction, triggers a sync for that template). |
| `WhatsAppTemplateSyncService` | builds the WhatsApp text, hashes it, creates Twilio Content templates, submits approval, refreshes statuses (Req 18). Also `activeVersion(templateKey, locale)` for the sender. |
| `WhatsAppTemplateSyncScheduler` | `@Scheduled(fixedDelayString = "${foremen.notifications.twilio.template-sync.interval:PT15M}")`, enabled by property; refreshes `PENDING` rows only. Single backend instance is assumed (as for other schedulers in the project). |
| `NotificationChannelSender` (interface) | see Req 9. |
| `EmailChannelSender`, `TelegramChannelSender`, `WhatsAppChannelSender`, `SmsChannelSender` | One per channel. Twilio senders share `TwilioClientFactory`. Telegram calls `TelegramBotClient.sendMessage` (`disable_web_page_preview=true`). |
| `NotificationFanOutListener` | `@TransactionalEventListener(AFTER_COMMIT, fallbackExecution=true)` + `@Async("notificationChannelExecutor")`; delegates to the service; catches everything. |
| `NotificationFanOutService` | Loop described above. Not `@Transactional` itself, so each DB step has its own transaction and a failing channel cannot mark an outer transaction rollback-only. |
| `DeliveryLogWriter` | `@Transactional(REQUIRES_NEW)` insert; catches and logs its own failures. |
| `NotificationChannelExecutorConfig` | `ThreadPoolTaskExecutor` bean `notificationChannelExecutor`: core 2, max 8, queue 500, `AbortPolicy`; the listener catches `TaskRejectedException` and logs it. |
| `NotificationDeliveryLogService` | `ReadOnlyAdminService` for the log: model mapping, `user` reference, text/enum filters. |

`NotificationService.create(...)` changes (the only edits to existing code in the backend core):

```java
// existing 4-arg method delegates with params = null
public NotificationEntity create(Long recipientId, String type, String body, String deepLink) {
    return create(recipientId, type, null, body, deepLink);
}

public NotificationEntity create(Long recipientId, String type, Map<String,Object> params,
                                 String body, String deepLink) {
    UserEntity recipient = ...;                                   // existing lookup
    String title = templates.renderSafe(type, recipient.getLocale(), params); // never throws, generic fallback
    NotificationEntity saved = ...;                               // existing save, + title, params
    try {
        events.publishEvent(new NotificationCreatedEvent(saved.getId(), recipientId));
    } catch (RuntimeException ex) {
        log.warn("notification fan-out publish failed id={}", saved.getId(), ex);
    }
    return saved;
}
```

`ApplicationEventPublisher` and `MessageTemplateService` are added to the constructor. Because `create` is
`REQUIRES_NEW`, the event is delivered when that inner transaction commits, so the row is visible to the
listener thread. Emitter changes: `AmendmentNotificationEmitter` passes `seqNo`, `project`, `date`;
the dashboard widget-deactivated emitter passes `name`.

### Availability check (single method, used by fan-out and API)

```
available(user, channel) =
    sender(channel).isConfigured()
 && ChannelPolicy.isAllowedForRole(channel, user.role.code)
 && effectiveEnabled(user, channel)                    // row ?? default
 && (channel not in {TELEGRAM, WHATSAPP} || row.address != null)
 && (channel != SMS || validE164(user.phone))
 && (channel != EMAIL || user.email not blank)
```

### Controllers

| Controller | Path | Guard |
|------------|------|-------|
| `NotificationChannelsController` | `GET /api/notification-channels`, `PUT /api/notification-channels/{channel}`, `POST /api/notification-channels/{channel}/link-token`, `DELETE /api/notification-channels/{channel}/link` | `@PermissionResource("NOTIFICATION_CHANNELS")` + `@PermissionOperation` READ / UPDATE / CREATE / DELETE per handler |
| `NotificationDeliveryLogController` | `GET /api/notification-delivery-log` | `@PermissionResource("NOTIFICATION_DELIVERY_LOG")`, extends `AdminReadOnlyController` |
| `MessageTemplateController` | `GET /api/message-templates`, `PUT /api/message-templates/{id}` | `@PermissionResource("MESSAGE_TEMPLATES")`; list via `AdminReadOnlyController`, update with `@RequiresPermission(MESSAGE_TEMPLATES, UPDATE)` |
| `MessageTemplateSyncController` | `POST /api/message-templates/sync`, `POST /api/message-templates/{id}/sync` | `@RequiresPermission(MESSAGE_TEMPLATES, UPDATE)` |
| `TelegramBotWebhookController` | `POST /api/public/telegram/webhook` (JSON Update, always 200 when authenticated) | none; `X-Telegram-Bot-Api-Secret-Token` check in the handler; `permitAll` for `/api/public/telegram/**` |
| `TwilioWhatsAppWebhookController` | `POST /api/public/twilio/whatsapp` (form-encoded, TwiML response) | none; `RequestValidator.validate(url, params, signature)`; `permitAll` |

The `url` used for signature validation is `publicBaseUrl-of-backend + /api/public/twilio/whatsapp`
(`foremen.notifications.twilio.webhook-url`), because the request behind a proxy sees a different host.

### API shapes

```
GET /api/notification-channels
200 [
  { "channel":"EMAIL","enabled":true,"linked":true,"maskedAddress":"a***@example.com","available":true,"linkable":false },
  { "channel":"TELEGRAM","enabled":false,"linked":false,"maskedAddress":null,"available":true,"linkable":true },
  { "channel":"WHATSAPP", ... },
  { "channel":"SMS", ... }          // present only for CLIENT / MANAGER
]

PUT  /api/notification-channels/TELEGRAM  {"enabled":true}   -> channel state | 409 | 422 | 403
POST /api/notification-channels/TELEGRAM/link-token          -> {"deepLink":"https://t.me/bot?start=link_xxx","expiresAt":"..."}
POST /api/notification-channels/WHATSAPP/link-token          -> {"code":"K7M2QX9R","whatsappNumber":"+48...","deepLink":"https://wa.me/...","expiresAt":"..."}
DELETE /api/notification-channels/TELEGRAM/link              -> 204

POST /api/public/telegram/webhook  (X-Telegram-Bot-Api-Secret-Token)
     Telegram Update JSON  -> 200 | 401 (wrong secret) | 403 (secret not configured)

GET /api/notification-delivery-log?page=&size=&sort=createdAt,desc&filter=...
200 page of { id, user:{id,name}, createdAt, channel, status, body, errorMessage }
```

`IN_APP` in a path yields `400 error.notificationChannel.inAppLocked`; any other unknown value yields
`400 error.notificationChannel.unknownChannel`.

### Message templates module

**Rendering.** `{{name}}` substitution only. A regex `\{\{\s*([A-Za-z][A-Za-z0-9_]*)\s*\}\}` finds
placeholders; values come from `params` (stringified; dates already formatted by the emitter in a
locale-neutral `dd.MM.yyyy`). Missing value gives an empty string and a WARN. No MessageFormat, so
apostrophes in Polish and Russian texts are safe.

**Composition for channels** (`ChannelMessageComposer`): `title` + (`\n` + `body` if present) + (`\n` +
`publicBaseUrl + deepLink` if present). Email subject = rendered `notification.email.subjectPrefix` + title.
SMS is truncated to 320 characters, keeping the link.

**Validation on update**: both texts non-blank, at most 900 characters, balanced `{{ }}`, every placeholder
in `allowed_params`.

**WhatsApp text and variables.** For a template with placeholders `p1..pn` (order of first appearance):

```
<text with {{p1}} -> {{1}}, ..., {{pn}} -> {{n}}>

{{n+1}}

Foremen
```

`{{n+1}}` is "body + link" (line breaks removed, single spaces), falling back to the public base URL when
the notification has neither. `variable_names = [p1..pn, "_tail"]`. At send time `ContentVariables` is
`{"1": v1, ..., "n+1": tail}`. Constraints of WhatsApp templates (no variable at the start or end, limits on
variable length and on adjacent variables, forbidden characters in variable values) are verified against
the current Twilio documentation in task 2.5 before the first submission; the fixed tail above exists
because of the start/end rule.

**Active version**: `activeVersion(key, locale)` returns the newest `APPROVED` row whose `text_hash`
equals the hash of the template's current WhatsApp text, otherwise empty. The sender then sends free-form
text and the log records what was actually sent.

**Sync flow** (per template with `whatsapp_sync`, per locale):

1. Build WhatsApp text, hash it. If a row with this hash exists, skip creation.
2. Otherwise `POST content.twilio.com/v1/Content` (`friendly_name`, `language`, `variables` with sample
   values equal to the placeholder names, `types.twilio/text.body`), then
   `POST /v1/Content/{sid}/ApprovalRequests/whatsapp` (`name`, `category=UTILITY`); save `PENDING`.
3. Status refresh: `GET /v1/Content/{sid}/ApprovalRequests` for every `PENDING` row; map to
   `APPROVED` / `REJECTED` (with reason) / stay `PENDING`.
4. Errors are stored on the row (`UNKNOWN` plus message in `rejection_reason`) and do not stop the loop.

The Twilio SDK Content classes or `RestClient` with Basic auth are both acceptable; the choice is made in
task 2.5 depending on the SDK version.

### Configuration (`application.yml`, environment-driven; no secrets in code)

```yaml
foremen:
  notifications:
    public-base-url: ${APP_PUBLIC_BASE_URL:http://localhost:3000}
    telegram:
      bot-token: ${TELEGRAM_BOT_TOKEN:}
      bot-username: ${TELEGRAM_BOT_USERNAME:}
      webhook-secret: ${TELEGRAM_WEBHOOK_SECRET:}     # secret_token of setWebhook (Requirement 12.2)
      webhook-url: ${TELEGRAM_WEBHOOK_URL:}           # <public-base>/api/public/telegram/webhook; empty = not registered
    twilio:
      account-sid: ${TWILIO_ACCOUNT_SID:}
      auth-token: ${TWILIO_AUTH_TOKEN:}
      sms-from: ${TWILIO_SMS_FROM:}
      messaging-service-sid: ${TWILIO_MESSAGING_SERVICE_SID:}
      whatsapp-from: ${TWILIO_WHATSAPP_FROM:}          # +E164 of the WhatsApp sender
      template-sync:
        enabled: ${TWILIO_TEMPLATE_SYNC_ENABLED:false}
        interval: ${TWILIO_TEMPLATE_SYNC_INTERVAL:PT15M}
      webhook-url: ${TWILIO_WHATSAPP_WEBHOOK_URL:}
      status-callback-url: ${TWILIO_STATUS_CALLBACK_URL:}   # Requirement 20
    sendgrid:                                                # EMAIL transport (Requirement 9.2)
      api-key: ${SENDGRID_API_KEY:}
      from: ${SENDGRID_FROM_EMAIL:}
      from-name: ${SENDGRID_FROM_NAME:}
      event-webhook-public-key: ${SENDGRID_EVENT_WEBHOOK_PUBLIC_KEY:}   # Requirement 20
    executor: { core: 2, max: 8, queue: 500 }
```

`docker-compose.yml` passes the same variables through (empty by default, which makes the providers
`isConfigured() = false`; EMAIL keeps working with the existing mail settings).

**EMAIL transport.** `EmailChannelSender` (`com.foremen.service.notification.channel`) sends through Twilio
SendGrid (Mail Send v3, `POST /v3/mail/send`) WHEN `sendgrid.api-key` and `sendgrid.from` are both set
(`from-name` is optional). OTHERWISE it uses the existing Spring Mail (SMTP) setup. The choice is made per
send from the configuration, and the API key never appears in logs or in `error_message`.

### Known constraints: WhatsApp

- Free-form business messages are allowed only within 24 hours after the user's last inbound message.
  Outside the window only approved templates work, which is what the template sync provides.
- Approval takes minutes to days and may be rejected. Until a version is `APPROVED` the sender falls back
  to free-form text and a window error is logged as `FAILED` (no retry). Admins see the status on the
  templates screen and the failures in the delivery log.
- Editing a text creates a new version; the old approved version is never used for the new text
  (hash check), so users never receive stale wording from WhatsApp.

## Delivery-status webhooks (Requirement 20)

`notification_delivery_log.status` stays "the provider accepted or rejected the send call". Providers
report the real outcome later through webhooks, which fill a separate `delivery_status`.

### Migration `408-delivery-log-provider-status.xml`

Appended last in `changelog.xml`, after `407`. One changeset per column group, each guarded by a
`columnExists` precondition with `onFail="MARK_RAN"`:

```
notification_delivery_log
  provider_message_id  varchar(100)  null
  delivery_status      varchar(20)   null
  delivery_status_at   timestamptz   null
  delivery_error       varchar(1000) null
index idx_ndl_provider_message_id on (provider_message_id)
```

### Backend (`com.foremen`)

| Class | Change |
|-------|--------|
| `dao.model.ProviderDeliveryStatus` | New enum `DELIVERED, DEFERRED, BOUNCED, DROPPED, SPAM_REPORT, UNDELIVERED, FAILED`. Separate from the existing `DeliveryStatus` (`SENT`, `FAILED`) to avoid mixing the two meanings. `isFinal()` is true for all but `DEFERRED`. |
| `NotificationDeliveryLogEntity` | Four new fields. The delivery-log API model gains `deliveryStatus`, `deliveryStatusAt`, `deliveryError`. |
| `SendResult` | Optional `providerMessageId`; factory `ok(String id)` next to the existing `ok()`. |
| `DeliveryLogWriter` | Stores `SendResult.providerMessageId` into `provider_message_id`. |
| `EmailChannelSender` | SendGrid path generates `UUID.randomUUID()`, adds `custom_args: { "foremen_ref": "<uuid>" }`, returns `ok(uuid)`. SMTP fallback returns `ok()`. |
| `SmsChannelSender`, `WhatsAppChannelSender` | Return `ok(message.getSid())`. WHEN `twilio.status-callback-url` is set, call `creator.setStatusCallback(<status-callback-url>)`; the URL is `<webhook-base-url>/api/public/twilio/status`. |
| `DeliveryStatusService.apply(providerMessageId, status, eventTime, error)` | `REQUIRES_NEW`; never throws per event (catches, logs id and status only, continues). Looks up the row by `provider_message_id`; no row means ignore. Rules: a stored final status is never replaced by `DEFERRED`; among finals an `eventTime` older than `delivery_status_at` is ignored; an identical event is a no-op, so redelivery is idempotent. Error text is stripped of credentials and truncated to 1000. |
| `SendGridEventSignatureVerifier` | `java.security.Signature` `SHA256withECDSA`. Public key is base64 DER (X.509 SubjectPublicKeyInfo) from `sendgrid.event-webhook-public-key`. Signed payload is `timestamp + rawBody` (bytes); the signature header is base64 DER. Rejects a timestamp more than 10 minutes from now. Returns false on any parse or verification error. |
| `SendGridEventWebhookController` | `POST /api/public/sendgrid/events`. Reads the raw body as `String` (not a bound object, because re-serialization would break the signature), verifies, then parses the JSON array. Maps `event` and `sg_event_id`/`timestamp` and `foremen_ref`, calls `DeliveryStatusService.apply` per element. Answers 200 for valid requests including unknown refs, 403 when the key is missing or verification fails. |
| `TwilioStatusCallbackController` | `POST /api/public/twilio/status`. Validates `X-Twilio-Signature` with Twilio `RequestValidator` against `twilio.status-callback-url` and the form params, like `TwilioWhatsAppWebhookController`. Maps `MessageStatus`, uses `MessageSid` as the reference and `ErrorCode` as the error. Answers 200 (also for ignored statuses and unknown SIDs), 403 on invalid signature or missing URL. |
| `SecurityConfig` | `permitAll` for `/api/public/sendgrid/**`. `/api/public/twilio/**` is already permitted. |

Neither controller has `@PermissionResource`, `@PermissionOperation` or `@RequiresPermission`; they are
intentionally unguarded and protected by signatures (same rule as Requirement 13.4). They never log
message bodies or addresses, only the reference, status and result.

SendGrid event mapping: `delivered`→DELIVERED, `deferred`→DEFERRED, `bounce`→BOUNCED,
`dropped`→DROPPED, `spamreport`→SPAM_REPORT. Twilio mapping: `delivered`/`read`→DELIVERED,
`undelivered`→UNDELIVERED, `failed`→FAILED. Everything else is ignored.

### Configuration

New keys (see the Configuration section for the full block):
`foremen.notifications.sendgrid.event-webhook-public-key` (env `SENDGRID_EVENT_WEBHOOK_PUBLIC_KEY`) and
`foremen.notifications.twilio.status-callback-url` (env `TWILIO_STATUS_CALLBACK_URL`). Both are passed
through in `docker-compose.yml` (empty by default, which disables the webhooks with 403 and sends
without `StatusCallback`).

### Frontend (`notification-log`)

A **Delivery** column on `deliveryStatus` (enum, searchable filter via the existing `enumSearchable`
option), empty while null; `deliveryError` is shown as a tooltip on the cell.

| Key | RU | PL |
|-----|----|----|
| `notificationLog.column.delivery` | Доставка | Dostarczenie |
| `notificationLog.deliveryStatus.DELIVERED` | Доставлено | Dostarczono |
| `notificationLog.deliveryStatus.DEFERRED` | Отложено | Odroczono |
| `notificationLog.deliveryStatus.BOUNCED` | Отклонено получателем | Odrzucono przez odbiorcę |
| `notificationLog.deliveryStatus.DROPPED` | Отброшено | Odrzucono |
| `notificationLog.deliveryStatus.SPAM_REPORT` | Отмечено как спам | Oznaczono jako spam |
| `notificationLog.deliveryStatus.UNDELIVERED` | Не доставлено | Niedostarczono |
| `notificationLog.deliveryStatus.FAILED` | Сбой доставки | Błąd dostarczenia |

### Operations

- Configure the SendGrid Event Webhook through the SendGrid API: `PATCH /v3/user/webhooks/event/settings`
  (URL `<public-base-url>/api/public/sendgrid/events`, enabled, events delivered, deferred, bounce,
  dropped, spamreport) and `PATCH /v3/user/webhooks/event/settings/signed` (`enabled: true`), which
  returns the public key. Verify these endpoints against the current SendGrid API documentation before use.
- Store the public key in Secret Manager as `foremen-dev-sendgrid-event-webhook-public-key`, and
  `TWILIO_STATUS_CALLBACK_URL` next to the other Twilio values (`.secrets/twilio.env`).
- Local testing uses the ngrok URL for both the SendGrid webhook and `TWILIO_STATUS_CALLBACK_URL`.
- Verify with a real e-mail: the log row moves from `SENT` with empty Delivery to `DELIVERED`.

## Telegram notification bot (backend)

A separate bot (local test bot `@forementestbot`; production token and username from `TELEGRAM_BOT_TOKEN` /
`TELEGRAM_BOT_USERNAME`, already used by `TelegramChannelSender`). It is not the receipt bot
`foremenfakturybot`, and nothing under `телеграм-бот/telegram-bot` changes.

| Class | Responsibility |
|-------|----------------|
| `TelegramBotWebhookController` | `POST /api/public/telegram/webhook`. No `@PermissionResource`. Compares the `X-Telegram-Bot-Api-Secret-Token` header with `webhook-secret` using `MessageDigest.isEqual`: secret not configured gives 403, mismatch gives 401, both before any parsing. After authentication it hands the body to the handler and always answers 200. |
| `TelegramUpdateHandler` | Parses the Update JSON with its own Jackson `ObjectMapper` and reads `message.chat.id`, `message.chat.type`, `message.text`. Ignores updates without `message` and chats that are not `private`. `/start link_<token>` (token `^[A-Za-z0-9_-]{20,64}$`) calls `ChannelLinkService.consumeTelegram(token, chatId)` (prefix stripped) and replies `linked` or `invalid`; `/start` without payload, `/help` and any other text reply `help`. Exceptions are caught and logged at WARN without the token; the `error` text is sent best-effort. |
| `TelegramBotClient` | Small `RestClient` wrapper over `https://api.telegram.org/bot<token>/`: `sendMessage(chatId, text, disablePreview)` and `setWebhook(url, secretToken, allowedUpdates)`. The Bot API base URL, token and timeouts (3 s connect, 10 s read) are shared with `TelegramChannelSender`, which now calls this client instead of its own HTTP code. Errors never contain the token. |
| `TelegramWebhookRegistrar` | `@EventListener(ApplicationReadyEvent)`. WHEN `webhook-url` and `webhook-secret` are set it calls `setWebhook` with `url`, `secret_token` and `allowed_updates=["message"]`; repeated calls are harmless (idempotent). A failure is logged at WARN and does not stop startup. Otherwise it does nothing. |

Reply language: for `linked` the locale comes from the linked user (`ChannelLinkService` result); for
`invalid`, `help` and `error` the text contains RU and PL in one message, as the locale is unknown.

Configuration (see the Configuration section): `foremen.notifications.telegram.webhook-secret`
(env `TELEGRAM_WEBHOOK_SECRET`) and `foremen.notifications.telegram.webhook-url` (env `TELEGRAM_WEBHOOK_URL`).
`internal-secret` and `NOTIFICATION_INTERNAL_SECRET` are removed from `NotificationChannelsProperties`,
`application.yml` and `docker-compose.yml`.

Security config: `permitAll` for `/api/public/telegram/**`. The `/api/internal/**` rule and
`InternalNotificationLinkController` are deleted. Check note: before removing the `/api/internal/**`
`permitAll`, search the backend for other controllers under `/api/internal/` and keep the rule if any exist.

Local development: `TELEGRAM_WEBHOOK_URL` is the ngrok URL plus `/api/public/telegram/webhook`; the
registrar sets it on startup.

### Bot i18n (backend `messages*.properties`)

| Key | RU | PL |
|-----|----|----|
| `notification.telegram.linked` | ✅ Telegram подключён. Теперь уведомления Foremen будут приходить сюда. | ✅ Telegram został połączony. Powiadomienia Foremen będą przychodzić tutaj. |
| `notification.telegram.invalid` | Ссылка недействительна или устарела. Создайте новую в настройках уведомлений. | Link jest nieprawidłowy lub wygasł. Utwórz nowy w ustawieniach powiadomień. |
| `notification.telegram.help` | Это бот уведомлений Foremen. Чтобы подключить Telegram, откройте настройки уведомлений в приложении и нажмите «Подключить». | To bot powiadomień Foremen. Aby połączyć Telegram, otwórz ustawienia powiadomień w aplikacji i kliknij „Połącz”. |
| `notification.telegram.error` | Не удалось выполнить действие. Попробуйте позже. | Nie udało się wykonać akcji. Spróbuj ponownie później. |

## WhatsApp reply texts (TwiML, backend `messages*.properties`)

| Key | RU | PL |
|-----|----|----|
| `notification.whatsapp.linked` | ✅ WhatsApp подключён. Уведомления Foremen будут приходить сюда. | ✅ WhatsApp został połączony. Powiadomienia Foremen będą przychodzić tutaj. |
| `notification.whatsapp.invalidCode` | Код недействителен или устарел. Создайте новый в настройках уведомлений. | Kod jest nieprawidłowy lub wygasł. Utwórz nowy w ustawieniach powiadomień. |
| `notification.whatsapp.help` | Чтобы подключить уведомления, отправьте: LINK <код> | Aby połączyć powiadomienia, wyślij: LINK <kod> |

## Frontend (`foremen-frontend`)

### Modules

- `src/features/notification-settings/`
  - `api/notification-channels-api.ts`: `getChannels`, `setEnabled`, `issueLinkToken`, `unlink` (TanStack Query hooks, as the other features).
  - `types/channels.ts`
  - `NotificationSettingsPage.tsx`, `components/ChannelCard.tsx`, `components/LinkTelegramDialog.tsx`, `components/LinkWhatsAppDialog.tsx`, `components/InAppLockedRow.tsx`.
  - Polling hook `useLinkPolling(channel, active)`: 3 s interval, stops on `linked`, on dialog close or after 15 min.
- `src/features/notification-log/`
  - `NotificationLogPage.tsx` built on `DataTable` (`entityKey="notificationDeliveryLog"`, `resource="NOTIFICATION_DELIVERY_LOG"`, read-only, `defaultSort createdAt desc`), `config/notification-log-columns.ts`, `api/notification-log-api.ts`.
- `config/navigation.ts`: item `/settings/notifications` appended after `/settings/appearance`/`ai`/`client-profile` (last item of the settings section; no `requiredPermission`, visible to all); item `/notification-log` in the admin section with `requiredPermission: { resource: 'NOTIFICATION_DELIVERY_LOG', operation: 'READ' }`.
- `app/router.tsx`: lazy routes `settings/notifications` and `notification-log`.
- `config/route-permissions.ts`: `/notification-log` requires `NOTIFICATION_DELIVERY_LOG` READ; `/settings/notifications` has no requirement.

### Message templates screen and bell

- `src/features/message-templates/`: `MessageTemplatesPage.tsx` (DataTable, resource `MESSAGE_TEMPLATES`, columns key / RU text / PL text / WhatsApp RU status / WhatsApp PL status / sync switch, search on key and text), `components/TemplateEditDialog.tsx` (two text areas, placeholder chips from `allowedParams` that insert `{{name}}`, live preview with sample values, sync switch, server validation errors), `components/WhatsAppStatusBadge.tsx`, `api/message-templates-api.ts` (`list`, `update`, `syncAll`, `syncOne`). Menu item `/message-templates` in the admin section, gated by `MESSAGE_TEMPLATES` READ; the edit and sync actions are shown only with UPDATE.
- `features/notifications/components/NotificationBell.tsx`: headline = `notification.title ?? notification.body ?? t('notifications.row.legacyTitle')`; the body line is shown only when `title` is present and `body` is not blank. `types/notification.ts` gets `title: string | null`.
- `locales/ru.json`, `pl.json`: delete the whole `notification` block; a guard test fails if any `t('notification.` usage remains in `src`.

### Delivery-log columns

| Field | Type | Filter |
|-------|------|--------|
| `user.name` (label "User") | reference | reference filter, dropdown + search over `/api/users` (`referenceFilter` with `idPath: "user.id"`) |
| `createdAt` | datetime | date range, sortable |
| `channel` | enum | enum filter with search box; options EMAIL/TELEGRAM/WHATSAPP/SMS |
| `status` | enum | enum filter with search box; options SENT/FAILED |
| `body` | string | plain text contains |
| `errorMessage` | string | none, shown truncated with tooltip |

If the existing enum filter has no option search box, the `DataTable` enum filter is extended with an
optional `searchable` flag (default off, so other tables are unchanged), set to true for these two columns.

### Frontend i18n

Navigation:

| Key | RU | PL |
|-----|----|----|
| `nav.settings.notifications` | Настройки уведомлений | Ustawienia powiadomień |
| `nav.admin.notificationLog` | Журнал доставки уведомлений | Dziennik dostarczania powiadomień |

`notificationSettings.*`:

| Key | RU | PL |
|-----|----|----|
| `title` | Настройки уведомлений | Ustawienia powiadomień |
| `subtitle` | Выберите, куда присылать уведомления. Уведомления в приложении (колокольчик) отключить нельзя. | Wybierz, gdzie wysyłać powiadomienia. Powiadomień w aplikacji (dzwonek) nie można wyłączyć. |
| `inApp.title` | В приложении (колокольчик) | W aplikacji (dzwonek) |
| `inApp.locked` | Всегда включено | Zawsze włączone |
| `channel.EMAIL` | Электронная почта | E-mail |
| `channel.TELEGRAM` | Telegram | Telegram |
| `channel.WHATSAPP` | WhatsApp | WhatsApp |
| `channel.SMS` | SMS | SMS |
| `status.connected` | Подключено | Połączono |
| `status.notConnected` | Не подключено | Niepołączono |
| `status.unavailable` | Канал временно недоступен | Kanał jest tymczasowo niedostępny |
| `toggle.enabled` | Включено | Włączone |
| `toggle.disabled` | Выключено | Wyłączone |
| `action.connect` | Подключить | Połącz |
| `action.disconnect` | Отключить | Rozłącz |
| `action.cancel` | Отмена | Anuluj |
| `action.close` | Закрыть | Zamknij |
| `email.hint` | Письма приходят на адрес вашей учётной записи: {{email}} | Wiadomości przychodzą na adres Twojego konta: {{email}} |
| `sms.hint` | SMS отправляются на номер из вашего профиля: {{phone}} | SMS-y są wysyłane na numer z Twojego profilu: {{phone}} |
| `sms.noPhone` | Укажите номер телефона в профиле, чтобы включить SMS. | Podaj numer telefonu w profilu, aby włączyć SMS. |
| `telegram.dialogTitle` | Подключение Telegram | Łączenie z Telegramem |
| `telegram.step1` | Нажмите «Открыть Telegram» и в чате с ботом нажмите Start. | Kliknij „Otwórz Telegram” i w czacie z botem naciśnij Start. |
| `telegram.open` | Открыть Telegram | Otwórz Telegram |
| `whatsapp.dialogTitle` | Подключение WhatsApp | Łączenie z WhatsApp |
| `whatsapp.step1` | Отправьте сообщение «LINK {{code}}» на номер {{number}}. | Wyślij wiadomość „LINK {{code}}” na numer {{number}}. |
| `whatsapp.open` | Открыть WhatsApp | Otwórz WhatsApp |
| `link.waiting` | Ожидаем подтверждения… | Oczekiwanie na potwierdzenie… |
| `link.expiresAt` | Ссылка действует до {{time}} | Link jest ważny do {{time}} |
| `link.success` | Канал подключён | Kanał został połączony |
| `link.expired` | Время ожидания истекло. Создайте новую ссылку. | Czas oczekiwania minął. Utwórz nowy link. |
| `error.notLinked` | Сначала подключите канал | Najpierw połącz kanał |
| `error.unavailable` | Канал сейчас недоступен | Kanał jest obecnie niedostępny |
| `error.phoneRequired` | Укажите корректный номер телефона в профиле | Podaj poprawny numer telefonu w profilu |
| `error.smsRoleForbidden` | SMS доступны только клиентам и менеджерам | SMS-y są dostępne tylko dla klientów i menedżerów |
| `error.tooManyLinkRequests` | Слишком много запросов. Попробуйте позже. | Zbyt wiele żądań. Spróbuj ponownie później. |
| `error.generic` | Не удалось сохранить настройку | Nie udało się zapisać ustawienia |

`notificationLog.*`:

| Key | RU | PL |
|-----|----|----|
| `title` | Журнал доставки уведомлений | Dziennik dostarczania powiadomień |
| `column.user` | Пользователь | Użytkownik |
| `column.createdAt` | Дата | Data |
| `column.channel` | Канал | Kanał |
| `column.status` | Статус | Status |
| `column.body` | Текст | Treść |
| `column.errorMessage` | Ошибка | Błąd |
| `channel.EMAIL` / `TELEGRAM` / `WHATSAPP` / `SMS` | Email / Telegram / WhatsApp / SMS | E-mail / Telegram / WhatsApp / SMS |
| `status.SENT` | Отправлено | Wysłano |
| `status.FAILED` | Ошибка | Błąd |
| `filter.searchPlaceholder` | Поиск… | Szukaj… |
| `empty` | Записей нет | Brak wpisów |

Additional navigation and bell keys:

| Key | RU | PL |
|-----|----|----|
| `nav.admin.messageTemplates` | Шаблоны сообщений | Szablony wiadomości |
| `notifications.row.legacyTitle` | Уведомление | Powiadomienie |

`messageTemplates.*`:

| Key | RU | PL |
|-----|----|----|
| `title` | Шаблоны сообщений | Szablony wiadomości |
| `column.key` | Ключ | Klucz |
| `column.textRu` | Текст (RU) | Treść (RU) |
| `column.textPl` | Текст (PL) | Treść (PL) |
| `column.whatsappRu` | WhatsApp (RU) | WhatsApp (RU) |
| `column.whatsappPl` | WhatsApp (PL) | WhatsApp (PL) |
| `column.whatsappSync` | Синхронизировать с WhatsApp | Synchronizuj z WhatsApp |
| `search.placeholder` | Поиск по ключу и тексту… | Szukaj po kluczu i treści… |
| `status.NONE` | Нет | Brak |
| `status.PENDING` | На проверке | W weryfikacji |
| `status.APPROVED` | Одобрен | Zatwierdzony |
| `status.REJECTED` | Отклонён | Odrzucony |
| `status.OUTDATED` | Устарел | Nieaktualny |
| `action.edit` | Редактировать | Edytuj |
| `action.save` | Сохранить | Zapisz |
| `action.cancel` | Отмена | Anuluj |
| `action.syncAll` | Синхронизировать все с WhatsApp | Synchronizuj wszystko z WhatsApp |
| `action.syncOne` | Синхронизировать | Synchronizuj |
| `dialog.title` | Шаблон: {{key}} | Szablon: {{key}} |
| `dialog.textRu` | Текст на русском | Treść po rosyjsku |
| `dialog.textPl` | Текст на польском | Treść po polsku |
| `dialog.placeholders` | Доступные параметры | Dostępne parametry |
| `dialog.preview` | Предпросмотр | Podgląd |
| `dialog.noPlaceholders` | В этом шаблоне нет параметров | Ten szablon nie ma parametrów |
| `dialog.rejectionReason` | Причина отказа: {{reason}} | Powód odrzucenia: {{reason}} |
| `dialog.changeNote` | Изменения применяются только к новым уведомлениям. | Zmiany dotyczą tylko nowych powiadomień. |
| `toast.saved` | Шаблон сохранён | Szablon został zapisany |
| `toast.syncStarted` | Синхронизация запущена | Synchronizacja rozpoczęta |
| `toast.syncUnavailable` | Twilio не настроен | Twilio nie jest skonfigurowany |
| `error.blank` | Текст не может быть пустым | Treść nie może być pusta |
| `error.tooLong` | Максимум 900 символов | Maksymalnie 900 znaków |
| `error.unknownPlaceholder` | Недопустимый параметр в тексте | Niedozwolony parametr w treści |

## Admin notification-channel management (Requirement 21)

An admin screen to review and change every user's channels. It reuses the user-side rules and adds one asymmetry: TELEGRAM and WHATSAPP can only be turned off by an admin.

### Backend (`com.foremen.service.notification.channel`, `com.foremen.controller`)

| Class | Responsibility |
|-------|----------------|
| `AdminNotificationChannelService` | `list(query, role, pageable)` and `setEnabled(actingAdminId, userId, channel, enabled)`. Reuses `ChannelPreferenceService` (defaults via `defaultEnabled`, `normalizePhone`, mask helpers) and `ChannelPolicy` (role rule) so the rules live in one place. |
| `AdminNotificationChannelController` | `@RestController` at `/api/admin/notification-channels`, `@PermissionResource("NOTIFICATION_CHANNELS_ADMIN")`. `GET` is `READ`, `PUT /{userId}/{channel}` is `UPDATE`, each with a per-handler `@PermissionOperation`/`@RequiresPermission`. |

**List.** Query params `page`, `size`, `sort` (user name, role), `query` (case-insensitive match on user name or e-mail), `role`. Only active users. The service pages the `users` table first, then loads all `user_notification_channels` rows for the page's user ids with one `IN (...)` query and merges them in memory (two queries per page, no N+1). Missing rows fall back to defaults (`EMAIL` on, others off), as in Requirement 2.

**Row DTO** (`AdminUserChannelsRow`):
```json
{
  "userId": 12, "userName": "Jan Kowalski", "role": "MANAGER",
  "channels": {
    "EMAIL":    { "enabled": true,  "available": true },
    "SMS":      { "enabled": false, "available": false, "hasValidPhone": false, "unavailableReason": "NO_PHONE" },
    "TELEGRAM": { "enabled": false, "linked": true, "available": true },
    "WHATSAPP": { "enabled": false, "linked": false, "available": true }
  }
}
```
`unavailableReason` is one of `ROLE`, `NO_PHONE`, `PROVIDER_OFF` or absent. `available` = provider configured and role allowed. No address, phone, chat id or e-mail is returned (the "linked" flag replaces the masked address, which keeps the response free of personal data). A `ChannelCellState` DTO is returned by `PUT`.

**Set enabled.** Rules, in order: unknown channel or `IN_APP` → 400; `TELEGRAM`/`WHATSAPP` with `enabled=true` → `403 error.notificationChannel.adminCannotEnable`; `SMS` with `enabled=true` → role check (403 `smsRoleForbidden`), phone check (422 `phoneRequired`), provider check (409 `unavailable`); `EMAIL` and every disable pass. Disabling TELEGRAM/WHATSAPP only sets `enabled=false` and **keeps `address`**, so the user's own screen (Requirement 1) shows the channel as linked but off. The target user is read by id; an unknown or inactive user returns 404 (existing user-not-found key).

**Audit.** The service writes one audit row per change through the same `AuditLogDao` / `AuditLogEntity` path that `AdminService.saveAudit` uses (entity `USER_NOTIFICATION_CHANNEL`, action `UPDATE`, before/after snapshot `{userId, channel, enabled}`, performer = acting admin). No `NotificationService.create` call is made, so the user is not notified.

**Changeset `410-seed-notification-channels-admin-resource.xml`.** Two changesets with `onFail="MARK_RAN"` preconditions: the `resources` row `NOTIFICATION_CHANNELS_ADMIN` (names RU "Настройки уведомлений пользователей", PL "Ustawienia powiadomień użytkowników") and ADMIN `READ` + `UPDATE` in `role_resource_operations`. Registered last in `changelog.xml`. The code goes on the `DatasetCoverage` exclusion list ("per-user delivery settings, not business data").

### Frontend (`foremen-frontend`)

Module `features/admin-notification-channels`, modelled on `features/notification-log` (same `DataTable`, search and pagination conventions as the other admin screens).

| File | Role |
|------|------|
| `AdminNotificationChannelsPage.tsx` | Page with a search box, a role filter and the table. Columns: User, Role, Email, SMS, Telegram, WhatsApp. |
| `ChannelSwitchCell.tsx` | One switch. Props: `channel`, `cell`, `onToggle`, `pending`. Computes `disabled` and the tooltip (see below). |
| `api/adminChannelsApi.ts`, `hooks.ts` | `useAdminChannels(params)` (list) and `useSetAdminChannel()` (mutation). |
| `types.ts` | Row and cell types matching the DTO. |

**Switch rules.**
- EMAIL: always enabled when the provider is available.
- SMS: disabled with a tooltip when `unavailableReason` is `ROLE`, `NO_PHONE` or `PROVIDER_OFF`.
- TELEGRAM/WHATSAPP: enabled only while `enabled = true` (to turn off). While off, disabled with the tooltip "Only the user can turn this on"; when `linked = false` the cell also shows the "not connected" hint.
- A channel whose provider is not configured (`available = false`) is rendered disabled.

**Optimistic toggle.** `useSetAdminChannel` uses `onMutate` to patch the cached list page, `onError` to restore the snapshot and show a toast with the server message, `onSettled` to invalidate the list.

**Wiring.** Route `admin/notification-channels` lazily loaded in `app/router.tsx`; entry `/admin/notification-channels` in `config/route-permissions.ts` (`NOTIFICATION_CHANNELS_ADMIN` / `READ`); item in the "system" section of `config/navigation.ts` after `/message-templates` (`labelKey: 'nav.admin.notificationChannels'`, `requiredPermission` with the same resource).

**i18n keys** (RU / PL):

| Key | RU | PL |
|-----|----|----|
| `nav.admin.notificationChannels` | Настройки уведомлений пользователей | Ustawienia powiadomień użytkowników |
| `adminNotificationChannels.title` | Настройки уведомлений пользователей | Ustawienia powiadomień użytkowników |
| `adminNotificationChannels.search` | Поиск по имени или e-mail | Szukaj po nazwie lub e-mailu |
| `adminNotificationChannels.roleFilter` | Роль | Rola |
| `adminNotificationChannels.columns.user` / `.role` | Пользователь / Роль | Użytkownik / Rola |
| `adminNotificationChannels.columns.email` / `.sms` / `.telegram` / `.whatsapp` | Email / SMS / Telegram / WhatsApp | Email / SMS / Telegram / WhatsApp |
| `adminNotificationChannels.tooltip.onlyUserCanEnable` | Включить может только сам пользователь | Włączyć może tylko sam użytkownik |
| `adminNotificationChannels.notConnected` | Не подключён | Niepodłączony |
| `adminNotificationChannels.tooltip.smsRole` | SMS недоступны для этой роли | SMS niedostępne dla tej roli |
| `adminNotificationChannels.tooltip.smsNoPhone` | У пользователя нет корректного телефона | Użytkownik nie ma poprawnego telefonu |
| `adminNotificationChannels.tooltip.providerOff` | Провайдер не настроен | Dostawca nie jest skonfigurowany |
| `adminNotificationChannels.toast.error` | Не удалось изменить настройку | Nie udało się zmienić ustawienia |
| `adminNotificationChannels.empty` | Пользователи не найдены | Nie znaleziono użytkowników |

Backend `messages*.properties`: `error.notificationChannel.adminCannotEnable` = RU "Администратор не может включить этот канал: его подключает сам пользователь" / PL "Administrator nie może włączyć tego kanału: łączy go sam użytkownik".

### Error handling and testing

Errors reuse the keys of Requirements 3 and 4 plus `adminCannotEnable`; the frontend shows the server message in a toast and rolls the switch back. Tests: service/controller tests for list shape (no raw addresses, availability flags, search, role filter, query count), PUT rules, audit row, 403 for non-ADMIN roles; `PermissionAnnotationValidator` and `DatasetCoverageTest`; frontend tests for switch states, tooltips, optimistic rollback and nav visibility. Property-based testing does not apply (CRUD with a few fixed rules).

## Error handling

| Situation | Behavior |
|-----------|----------|
| Provider throws / non-2xx / timeout | `FAILED` log row with sanitized message; other channels continue |
| Executor queue full | `TaskRejectedException` caught in the listener, WARN log; notification itself is unaffected |
| Event publish fails in `create` | WARN log; `create` returns the saved notification |
| Log insert fails | WARN log only |
| Telegram 403 (bot blocked) | `FAILED` with the Telegram description; link and flag are kept |
| Twilio signature invalid | 403, no data access |
| Template missing or rendering throws in `create` | generic template used, WARN, notification still created |
| Twilio Content/approval call fails | stored on the version row, other templates continue |
| No approved current-text WhatsApp version | free-form send; a 24-hour-window error is logged `FAILED` |
| Telegram webhook secret wrong / not configured | 401 / 403 |

## Testing strategy

- **Unit**: `ChannelPolicy`, availability check, `ChannelMessageComposer` (link/no-link, SMS truncation), token hashing/expiry/single-use/rate limit, address masking, E.164 normalization.
- **Property tests (jqwik, as elsewhere in the project)**:
  - P1 *Isolation*: for any subset of failing senders, every non-failing available sender is still attempted exactly once and `create` never throws.
  - P2 *Availability*: a sender is invoked iff `available(user, channel)`; SMS is never invoked for roles other than CLIENT/MANAGER.
  - P3 *Log completeness*: number of log rows equals the number of invoked senders, status matches the outcome.
  - P4 *Token safety*: a consumed or expired token never links anything; the plain token is never persisted.
- **Integration (Testcontainers, targeted classes only)**: `NotificationFanOutIntegrationTest` with stub senders; `NotificationChannelsControllerIT` (ownership, ABAC, role gate); `NotificationDeliveryLogControllerIT` (filters: user, channel, status, text; ADMIN only); `InternalNotificationLinkControllerIT`; `TwilioWhatsAppWebhookControllerIT` (signature valid/invalid).
- **Templates**: unit tests for placeholder parsing, rendering (missing value, unicode, apostrophes), validation (blank, too long, unknown placeholder, unbalanced braces), WhatsApp text and variable mapping, hash and active-version selection; property test P5 *Render safety* (for any params map and any stored text, `renderSafe` never throws and never leaves `{{` unresolved); integration test of the sync flow against a Twilio Content stub (create, approve, reject, outdated after edit, Twilio down); completeness test that every emitted `TYPE_*` constant has a non-blank RU and PL template in the seed; locale test (title stored in the recipient's locale, not the caller's).
- **Coverage guards**: `DatasetCoverageTest` (three new exclusions), `SensitiveFieldGuardTest` (`title`, `params` not exposed), `PermissionAnnotationValidator` startup test.
- **Bot**: `link.test.ts` — payload routing (`next()` for no payload / other payload / group chat), backend call mocked.
- **Frontend (vitest)**: page states (default EMAIL on, locked in-app row, SMS hidden for non-CLIENT/MANAGER, link dialogs, polling stop), navigation visibility, log table columns/filters.
- Run only affected classes per `test-execution-rules`.
