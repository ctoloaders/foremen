# Requirements Document

## Introduction

This spec (**FOR-05-07c-notification-channels**) is an addendum to the generic notification service
introduced in FOR-05-07 (Requirement 13: `NotificationService`, `NotificationEntity`, the in-app bell).
Today a notification is stored per recipient and shown only in the bell. This spec adds **delivery
channels** and a **per-user settings screen** to manage them.

Four external channels are added next to the always-on in-app bell:

| Channel | Default | Who can use it | Connection |
|---------|---------|----------------|------------|
| `EMAIL` | **enabled** | every user | the user's account e-mail, nothing to connect |
| `TELEGRAM` | disabled | every user | the user personally opens our existing Telegram bot via a one-time deep link |
| `WHATSAPP` | disabled | every user | the user personally messages our Twilio WhatsApp number with a one-time code |
| `SMS` | disabled | **only `CLIENT` and `MANAGER`** | the phone number stored in the user's profile; sent through Twilio |

The in-app bell notification (`IN_APP`) is the **default notification and can never be turned off**.

When a notification is created, an **asynchronous fan-out service** iterates over the external channels,
checks that the recipient has the channel configured and enabled, and sends the notification through each
available channel. A failure in one channel never affects the other channels, the notification row, or any
outer business transaction. Every external delivery attempt (success or failure) is written to a
**delivery log** (no retries). An ADMIN sees the log in a filterable table.

The spec **does not introduce any new notification types or emitters.** Existing emitters keep calling
`NotificationService.create(...)`; this spec only changes how a created notification is delivered.

### Scope boundaries

| Concern | Owner |
|---------|-------|
| `NotificationEntity`, in-app bell, `NotificationService.create`, ownership guards | FOR-05-07 (unchanged API) |
| Channel preferences, link tokens, delivery log, fan-out, channel senders, settings screen, admin log screen | **this spec** |
| Telegram notification bot (separate bot, Java webhook in `foremen-backend`, `/start link_<token>`) | **this spec** (Requirement 12) |
| Receipt bot `телеграм-бот/telegram-bot` (`foremenfakturybot`, TypeScript) | out of scope, not changed by this spec |
| Message templates (texts per notification type, RU/PL), rendering, WhatsApp template sync, template admin API and screen | **this spec** (module `service/messagetemplate`, API `/api/message-templates`) |
| Per notification-type × channel matrix | out of scope (channel-level toggles only) |
| Delivery retries, dead-letter queue, quiet hours, digests | out of scope |
| Telegram/WhatsApp inbound conversation beyond account linking | out of scope |

### Decisions taken from the product owner

- Spec name: `FOR-05-07c-notification-channels` (suffix `c` because `FOR-05-07b` already exists).
- Twilio is the provider for both WhatsApp and SMS.
- The existing Telegram receipt bot is reused; new handlers are added without changing current behavior.
- Message language follows the recipient's `users.locale` (RU / PL).
- Failed deliveries are logged and **not retried**.
- No new notification types are emitted by this spec.
- Notification texts move out of the frontend locale files into a **message template module** inside the backend (database-backed, editable by ADMIN, RU/PL). The backend renders the text **in the recipient's locale** (`users.locale`) when the notification is created; the UI no longer holds notification keys and simply shows the stored text.
- Templates are synchronized with WhatsApp (Twilio Content API) by the same module, and the same stored texts are used by every channel.
- Existing (already stored) notifications are **not** migrated.
- Only `notification.*` texts are in scope. Other UI texts and the authentication e-mails (OTP, password reset, invitations) stay as they are.
- Notification parameters (`{{seqNo}}`, `{{project}}`, `{{date}}`, `{{name}}`) get a real place, a `params` column; only the emitters that use placeholders today are changed.

## Glossary

- **Channel**: one of `IN_APP`, `EMAIL`, `TELEGRAM`, `WHATSAPP`, `SMS`. `IN_APP` is implicit and not stored.
- **External channel**: any channel except `IN_APP`.
- **Channel preference**: a `user_notification_channels` row (user, channel, enabled flag, address, linked time).
- **Linked channel**: a TELEGRAM or WHATSAPP preference that has a non-null `address` (Telegram `chat_id` / WhatsApp number).
- **Link token**: a short-lived single-use secret that proves that the person talking to the bot is the logged-in user.
- **Fan-out**: the asynchronous step that delivers a created notification to every available external channel.
- **Delivery log**: the `notification_delivery_log` table with one row per external delivery attempt.
- **Message template**: one row in `message_templates` with a unique `key` (equal to the notification `type`, e.g. `notification.offer.sent`), `text_ru`, `text_pl` and the list of allowed placeholders.
- **Placeholder**: a named parameter `{{name}}` inside a template text, filled from `notifications.params`.
- **WhatsApp template version**: a Twilio Content template created from one (template, locale, text) combination, with its approval status.
- **Available channel (for a recipient)**: the channel is allowed for the recipient's role, the provider is configured, the preference is enabled, and (for TELEGRAM/WHATSAPP) the preference is linked.

## Requirements

### Requirement 1: Settings screen and menu entry

**User Story:** As a user, I want one screen where I manage how I receive notifications, so that I can choose channels that suit me.

#### Acceptance Criteria

1. THE navigation SHALL show a root-level menu item **"Notification settings"** (route `/settings/notifications`) as the **last item of the settings section, below "Appearance"**, visible to every authenticated user.
2. THE screen SHALL show a fixed first row **"In-app notifications (bell)"** with a locked, always-on state and a hint that it cannot be disabled.
3. THE screen SHALL show one card per external channel (Email, Telegram, WhatsApp, SMS) with: the channel name, the connection status, a toggle, and the connect/disconnect action where applicable.
4. WHEN the acting user's role is neither `CLIENT` nor `MANAGER`, THE SMS card SHALL be hidden (backend also rejects it, see Requirement 5).
5. WHEN a provider is not configured on the server (`available = false` in the API), THE card SHALL be shown disabled with the hint "Channel is temporarily unavailable".
6. THE screen SHALL only read and change the acting user's own preferences; no user id is accepted from the client.

### Requirement 2: Defaults and preference model

**User Story:** As a user, I want sensible defaults, so that I receive e-mail notifications without configuring anything.

#### Acceptance Criteria

1. THE system SHALL store preferences in `user_notification_channels` with a unique pair (`user_id`, `channel`) and channel in {`EMAIL`, `TELEGRAM`, `WHATSAPP`, `SMS`}.
2. WHEN a user has no row for a channel, THE effective state SHALL be: `EMAIL` enabled; `TELEGRAM`, `WHATSAPP`, `SMS` disabled. No row is required for new or existing users and no data migration backfills rows.
3. THE `IN_APP` channel SHALL NOT be stored and SHALL NOT be accepted by any preference endpoint (`400 error.notificationChannel.inAppLocked`).
4. THE preference row SHALL be created lazily on the first change.
5. `GET /api/notification-channels` SHALL return, for each external channel the user may use: `channel`, `enabled`, `linked`, `maskedAddress`, `available`, `linkable` (true for TELEGRAM/WHATSAPP).

### Requirement 3: Enabling and disabling channels

**User Story:** As a user, I want to switch a channel on or off, so that I control where I am contacted.

#### Acceptance Criteria

1. WHEN the user calls `PUT /api/notification-channels/{channel}` with `{ "enabled": true|false }`, THE system SHALL persist the flag and return the updated channel state.
2. WHEN the user enables `TELEGRAM` or `WHATSAPP` that is not linked, THE system SHALL respond `409 error.notificationChannel.notLinked`.
3. WHEN the user enables `SMS` and `users.phone` is empty or is not a valid E.164 number after normalization, THE system SHALL respond `422 error.notificationChannel.phoneRequired`.
4. WHEN the user enables a channel whose provider is not configured, THE system SHALL respond `409 error.notificationChannel.unavailable`.
5. Disabling `EMAIL` SHALL be allowed (only the bell remains).
6. WHEN the user disables a linked TELEGRAM/WHATSAPP channel, THE link SHALL be kept so that it can be re-enabled without re-linking.

### Requirement 4: Role restriction for SMS

**User Story:** As the business, I want SMS only for clients and managers, so that SMS costs stay controlled.

#### Acceptance Criteria

1. THE SMS channel SHALL be usable only by users with role `CLIENT` or `MANAGER`.
2. WHEN any other role calls an SMS endpoint, THE system SHALL respond `403 error.notificationChannel.smsRoleForbidden`.
3. WHEN a user whose role is no longer `CLIENT`/`MANAGER` still has an enabled SMS preference, THE fan-out SHALL skip SMS for that user without writing a log row.
4. THE role rule SHALL be implemented in one place (`ChannelPolicy`) used by the preference service, the API listing, and the fan-out.

### Requirement 5: Telegram connection

**User Story:** As a user, I want to connect my Telegram, so that I get notifications in a messenger.

#### Acceptance Criteria

1. WHEN the user presses "Connect Telegram", THE client SHALL call `POST /api/notification-channels/TELEGRAM/link-token`; THE system SHALL create a link token and return `{ deepLink: "https://t.me/<bot_username>?start=link_<token>", expiresAt }`.
2. THE token SHALL be at least 128 bits of `SecureRandom` entropy, URL-safe, stored **only as a SHA-256 hash**, valid for **15 minutes**, single-use, and bound to (`user_id`, `channel`). A new token for the same user and channel invalidates earlier unused ones.
3. WHEN the user opens the deep link and presses Start, THE backend SHALL handle the Telegram update itself through the notification bot webhook (Requirement 12) and consume the token with `{ token, chatId }` taken from the update.
4. THE internal endpoint `POST /api/internal/notification-channels/telegram/link` and the shared secret `NOTIFICATION_INTERNAL_SECRET` are removed; the webhook is protected by the Telegram secret token (Requirement 12.2).
5. WHEN the token is valid, THE system SHALL store `chatId` as the preference `address`, set `enabled = true`, mark the token used, and return `{ status: "LINKED", locale }` to the webhook handler; THE notification bot SHALL then confirm in the user's language.
6. WHEN the token is unknown, expired or used, THE system SHALL return `{ status: "INVALID" }` and the notification bot SHALL tell the user to generate a new link.
7. WHEN the `chatId` is already linked to a different user, THE system SHALL replace that link (a Telegram chat belongs to one user at a time) and disable the previous user's TELEGRAM preference.
8. THE settings screen SHALL poll `GET /api/notification-channels` every 3 seconds (max 15 minutes) while a link token is pending and switch the card to "Connected" once `linked = true`.
9. WHEN the user presses "Disconnect", THE system SHALL call `DELETE /api/notification-channels/TELEGRAM/link`, which clears `address` and sets `enabled = false`.

### Requirement 6: WhatsApp connection (Twilio)

**User Story:** As a user, I want to connect WhatsApp, so that I get notifications there.

#### Acceptance Criteria

1. WHEN the user presses "Connect WhatsApp", THE system SHALL create a link token as in Requirement 5.2 and return `{ code, whatsappNumber, deepLink: "https://wa.me/<number>?text=LINK%20<code>", expiresAt }`, where `code` is an 8-character uppercase code from an unambiguous alphabet.
2. THE user SHALL send `LINK <code>` from their WhatsApp to the configured Twilio WhatsApp number.
3. THE backend SHALL expose the Twilio inbound webhook `POST /api/public/twilio/whatsapp`; it SHALL verify the `X-Twilio-Signature` header with the Twilio auth token and respond `403` on an invalid signature without touching any data.
4. WHEN the inbound text matches `LINK <code>` and the code is valid, THE system SHALL store the sender number (`From`, `whatsapp:+E164`) as the preference `address`, set `enabled = true`, mark the token used, and reply through TwiML in the user's locale.
5. WHEN the code is invalid or expired, THE reply SHALL say so in Russian and Polish (the locale is unknown for an unknown code).
6. WHEN the inbound text is anything else, THE webhook SHALL reply with a short help text and change nothing.
7. THE disconnect behavior SHALL match Requirement 5.9.
8. A WhatsApp number linked to a different user SHALL be re-bound as in Requirement 5.7.

### Requirement 7: Asynchronous fan-out

**User Story:** As the platform, I want delivery to happen in the background, so that business operations are never slowed down or broken by messaging providers.

#### Acceptance Criteria

1. WHEN `NotificationService.create(...)` persists a notification, THE system SHALL publish a `NotificationCreatedEvent(notificationId, recipientUserId)`.
2. A listener on `AFTER_COMMIT` (with `fallbackExecution = true`) running on a dedicated executor (`@Async("notificationChannelExecutor")`) SHALL perform the fan-out.
3. THE fan-out SHALL load the recipient, iterate the registered `NotificationChannelSender`s, and for each: check availability (Glossary), render the message, send, and write a delivery log row.
4. IF publishing the event or submitting to the executor fails (for example the queue is full), THEN `NotificationService.create` SHALL still return normally and the failure SHALL be logged at WARN.
5. IF one sender throws, times out or returns an error, THEN the remaining channels SHALL still be attempted, a `FAILED` log row SHALL be written, and no exception SHALL propagate to the caller, to the outer transaction, or to the in-app notification.
6. THE fan-out SHALL NOT retry a failed delivery.
7. THE executor SHALL be bounded (core 2, max 8, queue 500); a rejected task SHALL be logged and dropped.
8. EACH provider call SHALL have a connect timeout of 3 s and a read timeout of 10 s.
9. THE `IN_APP` channel is already fulfilled by the stored notification and SHALL NOT appear in the delivery log.
10. WHEN the recipient has no available external channel, THE fan-out SHALL do nothing and write no log rows.

### Requirement 8: Message rendering and composition

**User Story:** As a recipient, I want a readable message in my language with a link, so that I understand the notification outside the application.

#### Acceptance Criteria

1. WHEN `NotificationService.create(...)` is called, THE system SHALL render the template for the notification `type` in the **recipient's locale** (`users.locale`, RU or PL) with the supplied `params`, and SHALL store the result in the new `notifications.title` column together with the raw `params` (jsonb, nullable). The existing signature `create(recipientId, type, body, deepLink)` keeps working; an overload `create(recipientId, type, params, body, deepLink)` is added.
2. THE `notifications.body` column keeps its current meaning (free text such as a rejection reason); `title` carries the localized template text.
3. WHEN the template for a `type` is missing or rendering fails, THE system SHALL use the generic template `notification.generic` ("Новое уведомление" / "Nowe powiadomienie"), log the type key at WARN, and still create the notification.
4. WHEN a placeholder has no value in `params`, THE rendering SHALL substitute an empty string and log a WARN with the key and placeholder name.
5. THE rendering SHALL be a plain `{{name}}` substitution (no expressions, no HTML); values are inserted as plain text.
6. EXTERNAL channels SHALL compose their message from the stored `title`, the `body` (if not blank) and the link: `title` + newline + `body`; WHEN the notification has a `deepLink`, THE message SHALL end with the absolute URL `<public-base-url><deepLink>`; WHEN it has none, no link is added (mirrors the bell: clickable only with a link).
7. EMAIL SHALL use a Thymeleaf template (`templates/mail/notification.html`) with the same title/body/link and a localized subject (`notification.email.subjectPrefix` template + title); TELEGRAM, WHATSAPP free-form and SMS SHALL use plain text.
8. SMS text SHALL be limited to 320 characters; longer text is truncated with `…` and the link kept.
9. THE locale used for rendering is fixed at creation time; a later change of the user's locale or of the template does not change stored notifications.
10. A unit test SHALL fail when an emitted `TYPE_*` constant has no template row (RU and PL non-blank) in the seed.

### Requirement 9: Channel senders

#### Acceptance Criteria

1. THE system SHALL define `NotificationChannelSender { NotificationChannel channel(); boolean isConfigured(); SendResult send(UserEntity recipient, ChannelAddress address, RenderedMessage message); }` with one implementation per external channel.
2. **EMAIL**: send to `users.email` through Twilio SendGrid (Mail Send v3 API) WHEN `SENDGRID_API_KEY` and `SENDGRID_FROM_EMAIL` are set; OTHERWISE through the existing Spring Mail (SMTP) setup.
3. **TELEGRAM**: call Telegram Bot API `sendMessage` for the stored `chat_id` with the bot token; link previews disabled.
4. **WHATSAPP**: call Twilio Messages API with `From=whatsapp:<twilio number>` and `To=<stored address>`. THE sender SHALL ask the template module for an **active WhatsApp template version** for (type, recipient locale): the newest version with status `APPROVED` whose text hash equals the hash of the template's current text. WHEN one exists, THE sender SHALL send with `ContentSid` and `ContentVariables` (works outside the 24-hour window). OTHERWISE THE sender SHALL send free-form text (works only inside the 24-hour window) and a Twilio window error SHALL be logged as `FAILED`.
5. **SMS**: call Twilio Messages API to the E.164 phone from the user profile, using `messaging-service-sid` or `from`.
6. Provider secrets SHALL come from environment variables and SHALL NOT appear in logs, the delivery log or API responses.
7. A sender whose provider is not configured SHALL report `isConfigured() = false` and SHALL be skipped silently by the fan-out and shown as `available = false` in the API.

### Requirement 10: Delivery log

**User Story:** As an admin, I want to see what was sent to whom and whether it worked, so that I can diagnose delivery problems.

#### Acceptance Criteria

1. FOR every external delivery attempt THE system SHALL insert one `notification_delivery_log` row with: `notification_id` (nullable FK, `ON DELETE SET NULL`), `user_id`, `channel`, `status` (`SENT` | `FAILED`), `body` (the rendered text actually sent), `error_message` (null on success; provider error truncated to 1000 characters and stripped of credentials), `created_at`.
2. THE log row SHALL be written in its own transaction so that a log failure is only logged and never propagates.
3. THE log SHALL survive the deletion of the user's in-app notification (user clears the bell).
4. THE log SHALL NOT be user-editable; there is no create/update/delete API.
5. Log retention and cleanup are out of scope; indexes SHALL exist on `created_at`, `user_id`, `channel`, `status`.

### Requirement 11: Admin delivery-log screen

**User Story:** As an admin, I want a searchable table of deliveries.

#### Acceptance Criteria

1. THE system SHALL expose a read-only paged resource `GET /api/notification-delivery-log` guarded by ABAC resource `NOTIFICATION_DELIVERY_LOG` (READ for `ADMIN` only).
2. THE admin menu SHALL show a "Notification delivery log" item (route `/notification-log`) gated by `NOTIFICATION_DELIVERY_LOG` / `READ`.
3. THE table SHALL have columns: **User**, **Date**, **Channel**, **Status**, **Text**, and an additional **Error** column.
4. THE table SHALL support filters:
   - **User**: a reference filter with a dropdown and search-as-you-type over users (existing DataTable reference filter);
   - **Channel**: an enum filter with a searchable option list (EMAIL, TELEGRAM, WHATSAPP, SMS);
   - **Status**: an enum filter with a searchable option list (SENT, FAILED);
   - **Text**: a plain text "contains" filter on the rendered body (case-insensitive);
   - **Date**: sortable (default sort: newest first) and filterable by range (existing date filter).
5. THE channel and status option labels SHALL be localized (RU/PL); the filter SHALL send the raw enum value.
6. THE endpoint SHALL return the user's display name (not e-mail or phone) in the **User** column.

### Requirement 12: Telegram notification bot in the backend

**User Story:** As a user, I want to connect Telegram through the Foremen notification bot, so that linking works without depending on the receipt bot.

#### Acceptance Criteria

1. THE backend SHALL expose `POST /api/public/telegram/webhook` receiving Telegram Bot API updates for the notification bot.
2. THE endpoint SHALL accept only requests whose `X-Telegram-Bot-Api-Secret-Token` header equals the configured webhook secret (constant-time comparison); otherwise it SHALL answer 401 and touch no data. WHEN the webhook secret is not configured, THE endpoint SHALL answer 403.
3. WHEN a private-chat message is `/start link_<token>` (token matching `^[A-Za-z0-9_-]{20,64}$`), THE backend SHALL consume the token through `ChannelLinkService` (the `link_` prefix stripped; same rules as Requirement 5.5-5.7) and reply with `sendMessage` in the user's locale: the linked confirmation, or the invalid/expired text.
4. WHEN the message is `/start` without payload, `/help`, or any other text, THE notification bot SHALL reply with a short help text in RU and PL and change nothing. THE backend SHALL ignore updates from non-private chats and updates without a message.
5. THE endpoint SHALL answer 200 to Telegram for every authenticated request; processing errors SHALL be logged at WARN without the token, so that Telegram does not retry endlessly.
6. WHEN `foremen.notifications.telegram.webhook-url` and the webhook secret are both set, THE backend SHALL register the webhook with Telegram `setWebhook` at application startup (url `<public-base>/api/public/telegram/webhook`, `secret_token`, `allowed_updates=["message"]`); the registration is idempotent, and a failure is logged at WARN and does not stop startup. OTHERWISE THE backend SHALL NOT register the webhook.
7. THE reply texts SHALL live in backend `messages*.properties` (RU and PL) under the keys `notification.telegram.linked`, `notification.telegram.invalid`, `notification.telegram.help` and `notification.telegram.error`.
8. THE receipt bot (`телеграм-бот/telegram-bot`, `foremenfakturybot`) SHALL NOT be changed by this spec.

### Requirement 13: Security and privacy

#### Acceptance Criteria

1. ALL channel-preference endpoints SHALL operate only on the acting user (derived from the JWT) and SHALL never expose another user's data.
2. Link tokens SHALL be stored hashed, compared in constant time, expire after 15 minutes, be single-use, and be rate-limited to 10 issued tokens per user per hour (`429 error.notificationChannel.tooManyLinkRequests`).
3. THE API SHALL return only a **masked** address (`+48 ••• ••• 123`; Telegram chat id as "connected" without the numeric id).
4. `/api/public/telegram/**` and `/api/public/twilio/**` SHALL be reachable without a JWT but SHALL be protected by the Telegram secret token and the Twilio signature respectively; both SHALL be excluded from `PermissionResource` validation as intentionally unguarded controllers.
5. THE delivery log body and addresses SHALL NOT be exposed to dashboard datasets or the AI assistant; the `NOTIFICATION_DELIVERY_LOG` and `NOTIFICATION_CHANNELS` resource codes SHALL be added to the `DatasetCoverage` exclusion list with a one-line justification.
6. THE system SHALL NOT log message bodies at INFO level; only ids, channel and status.

### Requirement 14: Internationalization

#### Acceptance Criteria

1. **Backend entities.** `message_templates` has two i18n fields: `text_ru` and `text_pl` (NOT NULL, non-blank, max 900 characters each). `message_template_whatsapp`, `user_notification_channels` and `notification_link_tokens` have no translatable fields. `notification_delivery_log.body` and `notifications.title` store the already-localized text sent to or shown to the recipient (data, not i18n fields).
2. **Backend error codes and messages** SHALL be i18n keys resolved from `messages*.properties` (RU/PL), listed in §Error codes.
3. **Notification texts** SHALL live only in `message_templates` (seeded RU/PL for every existing notification type, plus `notification.generic` and `notification.email.subjectPrefix`). They SHALL NOT be duplicated in `messages*.properties` or in the frontend locale files. The WhatsApp link-reply texts (see design) stay in `messages*.properties` because they are webhook replies, not notifications.
4. **Frontend**: every label, button, placeholder, hint, status and error on the three new screens (notification settings, delivery log, message templates) SHALL come from the locale files `ru.json` and `pl.json` under the `notificationSettings.*`, `notificationLog.*` and `messageTemplates.*` namespaces (full list in the design, section Frontend i18n). Navigation labels use `nav.settings.notifications`, `nav.admin.notificationLog` and `nav.admin.messageTemplates`.
5. **Frontend notification keys are removed.** The `notification.*` block is deleted from `ru.json` and `pl.json`; the bell shows `notification.title` from the API. For legacy rows (`title` is null) the bell shows `body` when present, otherwise the localized `notifications.row.legacyTitle`.
6. **Notification bot**: the reply texts live in backend `messages*.properties` (RU and PL), keys `notification.telegram.*` (design, section Telegram notification bot (backend)).

### Requirement 15: ABAC and entity checklist

#### Acceptance Criteria

1. THREE new resources SHALL be seeded by Liquibase with the idempotent `onFail="MARK_RAN"` pattern: `NOTIFICATION_CHANNELS` (self-service), `NOTIFICATION_DELIVERY_LOG` (admin) and `MESSAGE_TEMPLATES` (admin).
2. `NOTIFICATION_CHANNELS` SHALL grant `READ`, `UPDATE`, `CREATE` (link-token issue) and `DELETE` (unlink) to **every** role; `NOTIFICATION_DELIVERY_LOG` SHALL grant `READ` to `ADMIN` only; `MESSAGE_TEMPLATES` SHALL grant `READ` and `UPDATE` to `ADMIN` only (no `CREATE`/`DELETE`: keys are defined by code). The ADMIN rows are seeded for matrix completeness.
3. Concrete controllers SHALL carry `@PermissionResource` with per-handler `@RequiresPermission` / `@PermissionOperation` so that `PermissionAnnotationValidator` classifies them COMPLETE; the public webhook controllers carry none.
4. NONE of the entities is project-scoped: `getProjectIdPath()` is not implemented (global/self-service resources).
5. `DatasetCoverageTest` SHALL pass with the three new codes on the exclusion list. `SensitiveFieldGuardTest` SHALL keep passing: `notifications.title` and `notifications.params` are not exposed by `NotificationsDataset`.

### Requirement 16: Message template store and service

**User Story:** As the platform, I want one place for notification texts, so that every channel and the UI show the same wording.

#### Acceptance Criteria

1. THE system SHALL store templates in `message_templates` (`id`, unique `key`, `text_ru`, `text_pl`, `allowed_params` jsonb array, `whatsapp_sync` boolean default true, audit columns).
2. THE seed SHALL contain a template for **every** key of the current frontend `notification.*` block (RU from `ru.json`, PL from `pl.json`) plus `notification.generic` and `notification.email.subjectPrefix`. `allowed_params` is seeded from the placeholders found in the texts (`seqNo`, `project`, `date`, `name`).
3. THE module `com.foremen.service.messagetemplate` SHALL expose `MessageTemplateService.render(String key, Locale locale, Map<String,Object> params)` returning the rendered text, and `get(key)`. Callers are in-process (no HTTP hop).
4. THE service SHALL cache templates in memory (key to texts) and evict the cache on update.
5. Rendering rules are those of Requirement 8.3 to 8.5.
6. `AmendmentNotificationEmitter` (`seqNo`, `project`, `date`) and the dashboard widget-deactivated emitter (`name`) SHALL pass their values as `params`; no other emitter is changed. The amendment emitter SHALL stop duplicating the identity in `body`.

### Requirement 17: Message template admin API and screen

**User Story:** As an admin, I want to review and correct notification wording without a deployment.

#### Acceptance Criteria

1. `GET /api/message-templates` SHALL return a paged read-only list guarded by `MESSAGE_TEMPLATES` / `READ` (ADMIN), with `key`, `textRu`, `textPl`, `allowedParams`, `whatsappSync`, and the WhatsApp status per locale (`NONE`, `PENDING`, `APPROVED`, `REJECTED`, `OUTDATED`).
2. `PUT /api/message-templates/{id}` SHALL update `textRu`, `textPl` and `whatsappSync`, guarded by `MESSAGE_TEMPLATES` / `UPDATE`.
3. THE update SHALL be rejected with `422` when a text is blank (`error.messageTemplate.blank`), is longer than 900 characters (`error.messageTemplate.tooLong`), contains a placeholder not in `allowed_params` (`error.messageTemplate.unknownPlaceholder`), or has unbalanced braces. The `key` and `allowed_params` are not editable.
4. THE menu SHALL show "Message templates" (route `/message-templates`) in the admin section gated by `MESSAGE_TEMPLATES` / `READ`.
5. THE screen SHALL be a table (search by key and text) with an edit dialog (RU and PL text areas, placeholder chips from `allowedParams`, live preview with sample values, WhatsApp sync switch) and the WhatsApp status badges.
6. A saved change SHALL affect only notifications created afterwards.

### Requirement 18: WhatsApp template synchronization

**User Story:** As an admin, I want the notification texts to be approved in WhatsApp automatically, so that messages can be sent outside the 24-hour window.

#### Acceptance Criteria

1. THE table `message_template_whatsapp` SHALL hold one row per (template, locale, version): `template_id`, `locale`, `version`, `text_hash`, `twilio_content_sid`, `approval_name`, `status` (`PENDING`, `APPROVED`, `REJECTED`, `UNKNOWN`), `rejection_reason`, `submitted_at`, `checked_at`, `variable_names` (ordered list).
2. THE sync SHALL, for every template with `whatsapp_sync = true` and for each locale, compute the hash of the WhatsApp text (criterion 3); WHEN there is no row with that hash, THE sync SHALL create a Twilio Content template (`twilio/text`, language `ru`/`pl`) and submit it for WhatsApp approval (category `UTILITY`, unique lowercase name `foremen_<key>_<locale>_v<version>`), storing a `PENDING` row.
3. THE WhatsApp text SHALL be the template text with named placeholders converted to positional variables in order of first appearance, followed by a fixed tail with one extra variable for the notification body and link, and a closing static word, so a variable is never at the start or end (WhatsApp rule). The extra variable carries `body` and the absolute link joined by a space with line breaks removed, and falls back to the public base URL when both are empty.
4. THE sync SHALL refresh the status of every `PENDING` row from Twilio (approved / rejected / pending) and store the rejection reason.
5. Older versions SHALL be kept; a version whose hash differs from the template's current text is reported as `OUTDATED` and is never used for sending.
6. THE sync SHALL run (a) on the admin actions `POST /api/message-templates/sync` (all) and `POST /api/message-templates/{id}/sync` (one), guarded by `MESSAGE_TEMPLATES` / `UPDATE`, (b) every 15 minutes for `PENDING` rows when `foremen.notifications.twilio.template-sync.enabled=true`, and (c) after a template text update for that template.
7. THE sync SHALL be a no-op, returning `available=false`, when Twilio is not configured. A Twilio error for one template SHALL be recorded on that row and SHALL NOT stop the others.
8. THE status badges and the sync buttons SHALL appear on the admin screen (Requirement 17.5).

### Requirement 19: Notification bell shows stored text

#### Acceptance Criteria

1. THE notification API SHALL return `title` (stored, localized text) for each notification.
2. THE bell SHALL render `title` as the headline and `body` below it when present; it SHALL NOT call `t(notification.type)`.
3. FOR legacy rows without `title` THE bell SHALL show `body` when present, otherwise the localized "Notification" text (`notifications.row.legacyTitle`). No data migration is performed.
4. Existing click/not-clickable behavior (`deepLink`, `resolveNotificationLink`) SHALL be unchanged.

### Requirement 20: Provider delivery-status webhooks

**User Story:** As an admin, I want the delivery log to show whether a message actually reached the recipient, so that I can tell an accepted message from a delivered, bounced or undelivered one.

#### Acceptance Criteria

1. THE `notification_delivery_log` table SHALL have nullable columns `provider_message_id` (indexed), `delivery_status`, `delivery_status_at` and `delivery_error` (max 1000). The existing `status` (SENT|FAILED) SHALL keep meaning "provider accepted or rejected the send call"; `delivery_status` SHALL hold the later provider report, and null SHALL mean no report yet.
2. THE `delivery_status` SHALL be one of DELIVERED, DEFERRED, BOUNCED, DROPPED, SPAM_REPORT, UNDELIVERED, FAILED.
3. WHEN the EMAIL sender sends through SendGrid, THE sender SHALL generate a random UUID reference per send, pass it as custom argument `foremen_ref`, and store it as `provider_message_id`. THE SMTP fallback SHALL store no `provider_message_id`.
4. WHEN the SMS or WhatsApp sender sends through Twilio, THE sender SHALL store the returned Message SID as `provider_message_id` and, WHERE the status-callback URL is configured, SHALL set `StatusCallback` on the message.
5. WHEN `POST /api/public/sendgrid/events` is called, THE system SHALL verify the SendGrid Signed Event Webhook (ECDSA P-256 over timestamp + raw body; headers `X-Twilio-Email-Event-Webhook-Signature` and `X-Twilio-Email-Event-Webhook-Timestamp`) with the configured public key. IF the signature is missing or invalid, or the timestamp is more than 10 minutes from the current time, THEN THE system SHALL answer 403 and change no data.
6. WHEN `POST /api/public/twilio/status` is called, THE system SHALL verify `X-Twilio-Signature` against the configured status-callback URL with the Twilio auth token. IF the signature is invalid, THEN THE system SHALL answer 403.
7. THE system SHALL map SendGrid events as: delivered→DELIVERED, deferred→DEFERRED, bounce→BOUNCED, dropped→DROPPED, spamreport→SPAM_REPORT; processed, open, click and all other events SHALL be ignored. THE system SHALL map Twilio `MessageStatus` as: delivered or read→DELIVERED, undelivered→UNDELIVERED, failed→FAILED; queued, sending, sent and accepted SHALL be ignored.
8. THE system SHALL never replace a final `delivery_status` (every value except DEFERRED) with DEFERRED. Among final values, THE system SHALL ignore an event whose provider timestamp is older than the stored `delivery_status_at`. Processing the same event twice SHALL give the same result as processing it once.
9. THE system SHALL store the provider error (SendGrid `reason`, Twilio `ErrorCode`) in `delivery_error`, truncated to 1000 characters, with credentials stripped.
10. IF an event carries a reference that matches no log row, THEN THE system SHALL ignore the event and answer 200 so that the provider does not retry. WHEN a batch contains some unknown references, THE system SHALL still apply the events with known references.
11. IF the SendGrid public key is not configured, THEN THE SendGrid endpoint SHALL answer 403. IF the status-callback URL is not configured, THEN THE senders SHALL send without `StatusCallback` and THE Twilio status endpoint SHALL answer 403.
12. THE two endpoints SHALL be reachable without JWT and SHALL carry no `@PermissionResource` annotations (intentionally unguarded, protected by signatures, cf. Requirement 13.4). THE endpoints SHALL NOT log message bodies or addresses.
13. THE admin delivery-log screen SHALL show a **Delivery** column with the localized `delivery_status` (empty while no report exists), `delivery_error` as a tooltip, and a searchable enum filter on that column.
14. THE SendGrid Event Webhook SHALL be configured through the SendGrid API (events delivered, deferred, bounce, dropped, spamreport; signature verification on), and its public key SHALL be stored as a secret.

### Requirement 21: Admin management of users' notification channels

**User Story:** As an admin, I want to see and change every user's notification channels in one table, so that I can fix delivery settings without logging in as the user.

#### Acceptance Criteria

1. THE admin navigation ("system" section) SHALL contain the item "Notification settings of users" with route `/admin/notification-channels`, shown only to users granted the new ABAC resource `NOTIFICATION_CHANNELS_ADMIN` with `READ` (ADMIN only).
2. WHEN an admin calls `GET /api/admin/notification-channels`, THE system SHALL return a paged list with sorting and a search by user name or e-mail, one row per active user, with an optional filter by role. Each row SHALL contain `userId`, the user display name, the role, and for each of `EMAIL`, `SMS`, `TELEGRAM`, `WHATSAPP`: `enabled`, `linked` (TELEGRAM/WHATSAPP), `available` (provider configured and role allowed; SMS only for `CLIENT`/`MANAGER`), and for SMS whether a valid phone exists.
3. THE response of the admin list SHALL NOT contain raw e-mail addresses, phone numbers or chat ids; where an address is shown it SHALL be masked as in Requirement 13.3.
4. WHEN an admin calls `PUT /api/admin/notification-channels/{userId}/{channel}` with `{ "enabled": true|false }`, THE system SHALL persist the flag and return the updated cell state; the endpoint SHALL be guarded by `NOTIFICATION_CHANNELS_ADMIN` with `UPDATE`.
5. THE admin SHALL be able to enable and disable `EMAIL` for any user.
6. WHEN an admin enables `SMS` for a user, THE system SHALL require that the user's role allows SMS, that `users.phone` is a valid E.164 number after normalization, and that the SMS provider is configured; otherwise THE system SHALL respond with the same error as Requirements 3 and 4 (`403 error.notificationChannel.smsRoleForbidden`, `422 error.notificationChannel.phoneRequired`, `409 error.notificationChannel.unavailable`). Disabling `SMS` SHALL always be allowed.
7. IF an admin sends `enabled=true` for `TELEGRAM` or `WHATSAPP`, THEN THE system SHALL respond `403 error.notificationChannel.adminCannotEnable` and change nothing.
8. WHEN an admin disables `TELEGRAM` or `WHATSAPP` for a user, THE system SHALL set `enabled = false` and keep the stored address, so that the user's own screen shows the channel as linked but off and the user can turn it on again.
9. IF the channel in the admin request is `IN_APP`, THEN THE system SHALL respond `400 error.notificationChannel.inAppLocked`; `IN_APP` SHALL NOT be shown in the admin table.
10. WHEN an admin changes a channel, THE system SHALL write one record to the existing audit log with the acting admin, the target user, the channel, and the old and new `enabled` values, and SHALL NOT create a notification for the target user.
11. THE admin table SHALL show the columns User, Role, Email, SMS, Telegram, WhatsApp; each channel cell SHALL be a switch, and a click SHALL send the change immediately, apply it optimistically, and on an error roll the switch back and show a toast with the error message.
12. WHILE a TELEGRAM or WHATSAPP channel is OFF, THE switch SHALL be disabled with the tooltip "Only the user can turn this on", and with a "not connected" hint when the channel is not linked; WHILE it is ON, THE switch SHALL be enabled so that the admin can turn it off.
13. WHILE SMS is unavailable for the row (role not allowed, no valid phone, or provider not configured), THE SMS switch SHALL be disabled with a tooltip naming the reason; WHILE a provider is not configured, THE switches of that channel SHALL be shown disabled.
14. THE frontend SHALL take all texts of the screen from `ru.json` and `pl.json` under `adminNotificationChannels.*` and the navigation label from `nav.admin.notificationChannels`; THE backend error `error.notificationChannel.adminCannotEnable` SHALL be defined in `messages*.properties` (RU/PL).
15. THE new resource `NOTIFICATION_CHANNELS_ADMIN` SHALL be seeded (RU and PL names) with `READ` and `UPDATE` for `ADMIN` in a new idempotent changeset (next free number after the highest existing, expected `410`), registered last in the changelog; the controller SHALL carry `@PermissionResource("NOTIFICATION_CHANNELS_ADMIN")` with per-handler permissions; the code SHALL be added to the `DatasetCoverage` exclusion list with a one-line justification.

## Notifications

This spec **emits no new notification types**. It changes how the texts of existing types are stored and
how the created notifications are delivered. Existing emitters keep calling `NotificationService.create(...)`;
only the amendment and widget-deactivated emitters additionally pass `params` (Requirement 16.6). The only
user-visible messages produced by this feature itself are the transactional replies inside
Telegram/WhatsApp during linking, which are bot replies and not persisted notifications.

## Error codes (i18n keys, RU/PL)

| HTTP | Key |
|------|-----|
| 400 | `error.notificationChannel.inAppLocked` |
| 400 | `error.notificationChannel.unknownChannel` |
| 403 | `error.notificationChannel.adminCannotEnable` |
| 403 | `error.notificationChannel.smsRoleForbidden` |
| 409 | `error.notificationChannel.notLinked` |
| 409 | `error.notificationChannel.unavailable` |
| 422 | `error.notificationChannel.phoneRequired` |
| 429 | `error.notificationChannel.tooManyLinkRequests` |
| 404 | `error.messageTemplate.notFound` |
| 422 | `error.messageTemplate.blank` |
| 422 | `error.messageTemplate.tooLong` |
| 422 | `error.messageTemplate.unknownPlaceholder` |
