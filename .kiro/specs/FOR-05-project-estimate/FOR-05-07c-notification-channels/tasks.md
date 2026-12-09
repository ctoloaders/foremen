# Implementation Plan: FOR-05-07c — Notification channels and message templates

## Overview

Adds EMAIL / TELEGRAM / WHATSAPP / SMS delivery to the generic notification service, a per-user settings
screen, an asynchronous fan-out with a delivery log (no retries), an admin log table, and a backend
**message template module** (DB-backed RU/PL texts, admin screen, WhatsApp template sync). Notification
texts are rendered in the recipient's locale at creation and stored in `notifications.title`; the
frontend no longer holds notification keys.

The work spans these code locations (per `.kiro/steering/git-repo-structure.md`):

- **Backend + migrations + spec** (root repo), including the Telegram notification bot (Java, in
  `foremen-backend`, group 10). The receipt bot `телеграм-бот/telegram-bot` is out of scope.
- **Frontend** (`foremen-frontend/`, nested repo): committed from inside `foremen-frontend/`.

Entity-creation checklist (`entity-creation-rules`): three new managed resources `NOTIFICATION_CHANNELS`
(self-service), `NOTIFICATION_DELIVERY_LOG` (admin read-only) and `MESSAGE_TEMPLATES` (admin read/update).
All are seeded by `404`, annotated with `@PermissionResource`, not project-scoped (no
`getProjectIdPath()`), and added to the `DatasetCoverage` exclusion list.

Migrations start at `403` (current head `402`): `403` channel tables, `404` resource seeds, `405`
notification `title`/`params`, `406` template tables, `407` template seed. All append to `changelog.xml`,
so they are scheduled in separate waves.

Test-run policy: only affected test classes with `--tests`, output to `/tmp/for-05-07c-test.log`, results
read from the JUnit XML.

## Tasks

- [ ] 1. Database and ABAC
  - [x] 1.1 Create changeset `403-notification-channels.xml` with `user_notification_channels`, `notification_link_tokens`, `notification_delivery_log` (columns, FKs, unique and partial-unique constraints, indexes) using `tableExists` preconditions with `MARK_RAN`; register last in `changelog.xml`.
    - _Requirements: 2.1, 5.2, 10.1, 10.5_
  - [x] 1.2 Create changeset `404-seed-notification-channel-resources.xml`: resources `NOTIFICATION_CHANNELS`, `NOTIFICATION_DELIVERY_LOG`, `MESSAGE_TEMPLATES` (ru/pl names and descriptions), role matrix grants, idempotent `SELECT COUNT(*)` preconditions; register last in `changelog.xml`.
    - _Requirements: 15.1, 15.2_
  - [x] 1.3 Add `NotificationChannel`, `DeliveryStatus` enums, entities `UserNotificationChannelEntity`, `NotificationLinkTokenEntity`, `NotificationDeliveryLogEntity` and their DAOs.
    - _Requirements: 2.1, 5.2, 10.1_
  - [x] 1.4 Create changesets `405-notifications-title-params.xml` and `406-message-templates.xml` (`notifications.title/params`, `message_templates`, `message_template_whatsapp`); add `title`/`params` to `NotificationEntity` and the notification API model; add `MessageTemplateEntity`, `MessageTemplateWhatsAppEntity`, `WhatsAppTemplateStatus` and DAOs; register changesets last in `changelog.xml`.
    - _Requirements: 8.1, 16.1, 18.1_
  - [x] 1.5 Write `scripts/generate-message-templates-seed.py` and generate `407-seed-message-templates.xml` from the `notification` block of `ru.json` and `pl.json` (all 80 keys, `allowed_params` from placeholders) plus `notification.generic` and `notification.email.subjectPrefix`; the script fails on a key missing in one locale; register the changeset last in `changelog.xml`.
    - _Requirements: 16.2, 14.3_

- [ ] 2. Configuration and message templates
  - [x] 2.1 Add the `com.twilio.sdk:twilio` dependency to `build.gradle`; add `NotificationChannelsProperties` (including `template-sync.enabled/interval`), the `foremen.notifications.*` block in `application.yml`, env variables in `docker-compose.yml`, and `NotificationChannelExecutorConfig` (bean `notificationChannelExecutor`).
    - _Requirements: 7.7, 7.8, 9.6, 9.7, 18.6_
  - [x] 2.2 Implement `MessageTemplateService` (placeholder parser, `render`, `renderSafe` with `notification.generic` fallback, cache with eviction, validation) and `ChannelMessageComposer`; add `templates/mail/notification.html`.
    - _Requirements: 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8, 16.3, 16.4, 16.5_
  - [x] 2.3 Change `NotificationService.create` (new overload with `params`, render and store `title`/`params`); update `AmendmentNotificationEmitter` and the dashboard widget-deactivated emitter to pass `params`; keep `NotificationsDataset` free of `title`/`params`.
    - _Requirements: 8.1, 8.9, 16.6, 15.5_
  - [x] 2.4 Implement `MessageTemplateAdminService` and `MessageTemplateController` (paged list with WhatsApp status per locale, update with validation, cache eviction, error codes).
    - _Requirements: 17.1, 17.2, 17.3, 17.6, 15.3_
  - [x] 2.5 Implement `WhatsAppTemplateSyncService`, `WhatsAppTemplateSyncScheduler` and `MessageTemplateSyncController`: first verify the WhatsApp template rules in the current Twilio documentation and adjust the text builder; then implement text and variable building, hashing, Content create, approval submit, status refresh, `activeVersion`, no-op when not configured, per-template error isolation, sync after text update.
    - _Requirements: 18.1, 18.2, 18.3, 18.4, 18.5, 18.6, 18.7_

- [ ] 3. Channel services and API
  - [x] 3.1 Implement `ChannelPolicy` and `ChannelPreferenceService` (defaults, enable/disable validation, SMS role gate, E.164 normalization, address masking, unlink).
    - _Requirements: 2.2, 2.3, 2.4, 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 4.1, 4.2, 4.4, 13.3_
  - [x] 3.2 Implement `NotificationChannelSender` and the four senders (`EmailChannelSender`, `TelegramChannelSender`, `WhatsAppChannelSender` using the active template version with free-form fallback, `SmsChannelSender`) with timeouts and credential-safe error messages.
    - _Requirements: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.7_
  - [x] 3.3 Implement `NotificationCreatedEvent`, `NotificationFanOutListener`, `NotificationFanOutService`, `DeliveryLogWriter`; add the guarded event publication to `NotificationService.create` (after the task 2.3 change).
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.9, 7.10, 10.1, 10.2, 10.3_
  - [x] 3.4 Implement `ChannelLinkService` (issue with rate limit, consume Telegram, consume WhatsApp, rebinding) and controllers `NotificationChannelsController`, `InternalNotificationLinkController`, `TwilioWhatsAppWebhookController`; allow `/api/internal/**` and `/api/public/twilio/**` in the security config; add the WhatsApp reply texts to `messages*.properties`.
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.9, 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.8, 13.1, 13.2, 13.4, 15.3_
  - [x] 3.5 Implement `NotificationDeliveryLogService` and `NotificationDeliveryLogController` (read-only, user/channel/status/text/date filters, user display name); add the three resource codes to the `DatasetCoverage` exclusion list.
    - _Requirements: 10.4, 11.1, 11.4, 11.6, 13.5, 15.3, 15.5_

- [ ] 4. Telegram bot (additive)
  - Superseded by group 10 (reverted): the TypeScript receipt bot is not changed; linking moved to the backend notification bot.
  - [x] 4.1 Add `src/handlers/link.ts`, `src/services/backend-link.ts`, the two optional config variables, register the handler before the existing `/start` in `src/bot.ts`, update `deploy.sh` and the env example, and write `link.test.ts` proving the existing `/start` flow is reached unchanged for non-link payloads.
    - _Requirements: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7, 14.6_

- [ ] 5. Frontend
  - [x] 5.1 Create `features/notification-settings` API module and types (`getChannels`, `setEnabled`, `issueLinkToken`, `unlink`) and the polling hook.
    - _Requirements: 1.6, 2.5, 5.8_
  - [x] 5.2 Build `NotificationSettingsPage`, `ChannelCard`, `InAppLockedRow`, `LinkTelegramDialog`, `LinkWhatsAppDialog` (locked in-app row, per-channel toggle, SMS hidden for other roles, unavailable state, error messages).
    - _Requirements: 1.2, 1.3, 1.4, 1.5, 3.1, 5.8, 6.1_
  - [x] 5.3 Wire navigation and routes: `/settings/notifications` as the last item of the settings section (all users); `/notification-log` and `/message-templates` in the admin section gated by `NOTIFICATION_DELIVERY_LOG` READ and `MESSAGE_TEMPLATES` READ; update `router.tsx`, `navigation.ts`, `route-permissions.ts`.
    - _Requirements: 1.1, 11.2, 17.4_
  - [x] 5.4 Build `NotificationLogPage` on `DataTable` with columns user/date/channel/status/text/error and filters (user reference dropdown with search, channel and status searchable enum filters, text contains, date); add the optional `searchable` flag to the enum filter if absent.
    - _Requirements: 11.3, 11.4, 11.5_
  - [x] 5.5 Add the `notificationSettings.*`, `notificationLog.*`, `messageTemplates.*`, `nav.settings.notifications`, `nav.admin.notificationLog`, `nav.admin.messageTemplates`, `notifications.row.legacyTitle` keys to `ru.json` and `pl.json` exactly as listed in the design.
    - _Requirements: 14.4, 19.3_
  - [x] 5.6 Build `features/message-templates` (`MessageTemplatesPage` table with search, `TemplateEditDialog` with placeholder chips and preview, `WhatsAppStatusBadge`, sync-all and sync-one actions shown only with UPDATE permission, server validation errors).
    - _Requirements: 17.1, 17.2, 17.3, 17.5, 18.8_
  - [x] 5.7 Change `NotificationBell` to show `title` (legacy fallback to `body` or `notifications.row.legacyTitle`), add `title` to the notification type, delete the `notification` block from `ru.json` and `pl.json`, add a guard test against remaining `t('notification.` usages, update bell tests.
    - _Requirements: 14.5, 19.1, 19.2, 19.3, 19.4_

- [ ] 6. Tests
  - [x] 6.1 Backend tests for fan-out: property tests P1–P3 (isolation, availability, log completeness), `create` never throws on publish/executor failure, integration test with stub senders.
    - _Requirements: 7.4, 7.5, 7.6, 7.10, 10.1_
  - [x] 6.2 Backend tests: preference service and controller (defaults, validations, SMS role gate, ownership), link service and endpoints (P4 token safety, internal secret, Twilio signature valid/invalid, rebinding), delivery-log filters and ADMIN-only access, `DatasetCoverageTest`, `SensitiveFieldGuardTest`, permission validator startup.
    - _Requirements: 2, 3, 4, 5, 6, 11, 13, 15_
  - [x] 6.3 Frontend tests: settings page states and dialogs, navigation visibility, log table columns and filters, templates page and edit dialog, bell title and legacy fallback.
    - _Requirements: 1, 5.8, 11, 17, 19_
  - [x] 6.4 Backend tests for templates: parser/render/validation units, property test P5 (render safety), seed completeness test for every emitted `TYPE_*`, locale-at-creation test, admin API (ADMIN only, validation errors, cache eviction), sync service against a Twilio Content stub (create, approve, reject, outdated after edit, Twilio down, not configured), `activeVersion` selection, emitters pass `params`.
    - Remaining: `MessageTemplateControllerIntegrationTest` cannot boot the context until task 3.2 provides an `ObjectMapper` bean for `TelegramChannelSender`/`WhatsAppChannelSender` (it passed 8/8 with a temporary test-local bean); re-run it once 3.2 is fixed, then check this leaf.
    - _Requirements: 8.3, 8.4, 8.9, 8.10, 16, 17, 18_

- [ ] 9. Delivery-status webhooks
  - [x] 9.1 Create changeset `408-delivery-log-provider-status.xml` (`columnExists` preconditions with `MARK_RAN`, index on `provider_message_id`, registered last after `407`); add the four fields to `NotificationDeliveryLogEntity`, the enum `ProviderDeliveryStatus`, and `deliveryStatus`, `deliveryStatusAt`, `deliveryError` to the delivery-log API model.
    - _Requirements: 20.1, 20.2_
  - [x] 9.2 Add `providerMessageId` and `ok(String id)` to `SendResult`; make `EmailChannelSender` add custom argument `foremen_ref` on the SendGrid path; make `SmsChannelSender` and `WhatsAppChannelSender` set `StatusCallback` (when configured) and return the SID; make `DeliveryLogWriter` store `provider_message_id`; add the config keys `sendgrid.event-webhook-public-key` and `twilio.status-callback-url` and the `docker-compose.yml` env passthrough.
    - _Requirements: 20.3, 20.4, 20.11_
  - [x] 9.3 Implement `DeliveryStatusService.apply(providerMessageId, status, eventTime, error)` with the SendGrid and Twilio status mapping and the monotonic rules (`REQUIRES_NEW`, never throws per event, error truncation and credential stripping).
    - _Requirements: 20.7, 20.8, 20.9, 20.10_
  - [x] 9.4 Implement `SendGridEventSignatureVerifier`, `SendGridEventWebhookController` and the `SecurityConfig` `permitAll` for `/api/public/sendgrid/**`.
    - _Requirements: 20.5, 20.11, 20.12_
  - [x] 9.5 Implement `TwilioStatusCallbackController` (Twilio `RequestValidator`, status-callback URL from config).
    - _Requirements: 20.6, 20.11, 20.12_
  - [x] 9.6 Frontend: add the Delivery column with tooltip and the searchable enum filter to the notification log, and the i18n keys `notificationLog.column.delivery` and `notificationLog.deliveryStatus.*` in `ru.json` and `pl.json`.
    - _Requirements: 20.13_
  - [x] 9.7 Backend tests: signature verification valid, invalid and stale (generate an EC key pair in the test), mapping and monotonic property test, unknown refs answer 200 while known refs in the same batch are applied, Twilio signature valid and invalid, an end-to-end integration test, and a unit test of `EmailChannelSender` SendGrid path versus SMTP fallback with a stubbed HTTP endpoint.
    - _Requirements: 20.3, 20.5, 20.6, 20.7, 20.8, 20.10, 9.2_
  - [x] 9.8 Frontend tests for the Delivery column, tooltip and filter.
    - _Requirements: 20.13_
  - [x] 9.9 Ops: configure the SendGrid Event Webhook through the API with signature verification, load the public key and `TWILIO_STATUS_CALLBACK_URL` into Secret Manager and `.secrets/twilio.env`, and verify with a real e-mail.
    - _Requirements: 20.14_
  - [x] 9.10 Update `test-cases.md` with the delivery-status scenarios.
    - _Requirements: 20.1–20.14_
  - [x] 9.11 Checkpoint: compile backend and frontend, run the affected test classes only, and check `git status` in both repos.
    - _Requirements: 20.1–20.14_

- [ ] 10. Telegram notification bot (backend)
  - [x] 10.1 Extract `TelegramBotClient` (`sendMessage`, `setWebhook`; shared Bot API base URL, token and timeouts) and make `TelegramChannelSender` use it; add config keys `webhook-secret` / `webhook-url` (env `TELEGRAM_WEBHOOK_SECRET` / `TELEGRAM_WEBHOOK_URL`); remove `internal-secret` and `NOTIFICATION_INTERNAL_SECRET` from `application.yml`, `docker-compose.yml` and the properties record.
    - _Requirements: 12.2, 12.6_
  - [x] 10.2 Implement `TelegramUpdateHandler` and `TelegramBotWebhookController`; add the `notification.telegram.*` texts to `messages*.properties` (RU, PL); allow `/api/public/telegram/**` in `SecurityConfig`; delete `InternalNotificationLinkController` and its `/api/internal/**` `permitAll` if nothing else uses it.
    - _Requirements: 12.1, 12.2, 12.3, 12.4, 12.5, 12.7, 13.4_
  - [x] 10.3 Implement `TelegramWebhookRegistrar` on `ApplicationReadyEvent` (idempotent `setWebhook` with `secret_token` and `allowed_updates=["message"]`; WARN on failure; no-op when url or secret is empty).
    - _Requirements: 12.6_
  - [x] 10.4 Tests: secret header valid / invalid / unconfigured, `/start link_<token>` valid and invalid, help for other text, group chat ignored, always 200, registrar idempotent and failure-tolerant; update or remove tests that reference the internal endpoint (the internal-secret cases in `NotificationChannelsIntegrationTest`). Run only the affected test classes.
    - _Requirements: 12, 13.4_
  - [x] 10.5 Ops: set `TELEGRAM_WEBHOOK_SECRET` (generated) and `TELEGRAM_WEBHOOK_URL` (ngrok) in `.secrets/twilio.env`, load them into Secret Manager, restart the backend, and verify linking end to end with `@forementestbot`.
    - _Requirements: 12_
  - [x] 10.6 Update `test-cases.md`: replace the bot-flow cases with backend webhook cases.
    - _Requirements: 12_
  - [x] 10.7 Checkpoint: compile the backend, run the affected test classes only, and check `git status` in the root repo.
    - _Requirements: 12, 13.4_

- [ ] 11. Fix: team notification texts and delivery error field
  - [x] 11.1 Seed RU/PL templates for the four team types (`notification.team.memberAssigned`, `statusChanged`, `memberRemoved`, `workerTypeChanged`) in idempotent changeset `409-seed-team-message-templates.xml` registered last; make `ProjectMemberService` pass `params` (`project` = project name; `role` / `status` / `workerType` = display name) with a null `body` instead of the technical `projectId=… role=…` body; remove the four types from `KNOWN_GAPS` in `MessageTemplateSeedCompletenessTest`.
    - _Requirements: 8.1, 8.10, 16.2, 16.6_
  - [x] 11.2 Store `delivery_error` only for non-`DELIVERED` statuses (a SendGrid `response` such as `250 2.0.0 OK` on a delivered event is not an error).
    - _Requirements: 20.9_
  - [x] 11.3 Tests: affected ProjectMemberService notification tests, seed completeness, DeliveryStatusService / SendGrid controller tests for 11.2. Run only affected classes.
    - _Requirements: 8.10, 20.9_
  - [x] 11.4 Rebuild the local frontend and backend containers and verify: a member-assigned SMS/e-mail shows the template text, and the delivery-log screen shows the Delivery column with DELIVERED.
    - _Requirements: 8, 20.13_
- [ ] 12. Admin management of users' notification channels
  - [x] 12.1 Add changeset `410-seed-notification-channels-admin-resource.xml` seeding `NOTIFICATION_CHANNELS_ADMIN` (RU/PL names) with ADMIN `READ` + `UPDATE` (idempotent `MARK_RAN`, registered last in `changelog.xml`); add the code to the `DatasetCoverage` exclusion list.
    - _Requirements: 21.1, 21.15_
  - [x] 12.2 Implement `AdminNotificationChannelService` and `AdminNotificationChannelController` (list with search, role filter, paging and sorting in two queries; PUT with rules: EMAIL both ways, SMS enable checks, TELEGRAM/WHATSAPP disable only with `403 error.notificationChannel.adminCannotEnable`, address kept), audit row, no user notification, `messages*.properties` key (RU/PL).
    - _Requirements: 21.2, 21.3, 21.4, 21.5, 21.6, 21.7, 21.8, 21.9, 21.10, 21.14, 21.15_
  - [x] 12.3 Frontend: `features/admin-notification-channels` page, `ChannelSwitchCell` with disabled states and tooltips, optimistic toggle with rollback and toast, API hooks, route `/admin/notification-channels`, nav item in the system section gated by `NOTIFICATION_CHANNELS_ADMIN` READ, `route-permissions.ts`, i18n RU/PL.
    - _Requirements: 21.1, 21.11, 21.12, 21.13, 21.14_
  - [x] 12.4 Backend tests: list (no raw addresses, availability flags, search, role filter), PUT rules including 403 for enabling Telegram/WhatsApp, SMS checks, audit row, ADMIN-only access (403 for other roles), `PermissionAnnotationValidator`, `DatasetCoverageTest`. Run only the affected classes.
    - _Requirements: 21_
  - [x] 12.5 Frontend tests: switch states and tooltips, optimistic toggle and rollback, Telegram/WhatsApp cannot be turned on, nav visibility.
    - _Requirements: 21.11, 21.12, 21.13_
  - [x] 12.6 Update `test-cases.md` with admin channel-management scenarios.
    - _Requirements: 21_
  - [x] 12.7 Rebuild the local frontend and backend containers and verify the screen in the running app.
    - _Requirements: 21_
- [x] 7. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group, MD report template). The spec has both API surface (against the Dockerized app, provider calls stubbed) and UI screens (browser-engine scenarios). Result artifacts are MD reports with tables.
  - _Requirements: 1–19_

- [x] 8. Checkpoint
  - Compile backend and bot, run the affected test classes only, confirm both git repos have the intended changes staged, and confirm that the existing Telegram receipt flow tests still pass.

## Task Dependency Graph

```json{
  "waves": [
    {
      "id": 0,
      "tasks": [
        "1.1",
        "2.1"
      ]
    },
    {
      "id": 1,
      "tasks": [
        "1.2",
        "1.3"
      ]
    },
    {
      "id": 2,
      "tasks": [
        "1.4",
        "3.1"
      ]
    },
    {
      "id": 3,
      "tasks": [
        "1.5",
        "2.2",
        "3.5"
      ]
    },
    {
      "id": 4,
      "tasks": [
        "2.3",
        "2.4",
        "2.5",
        "3.4"
      ]
    },
    {
      "id": 5,
      "tasks": [
        "3.2",
        "4.1",
        "5.1",
        "5.6",
        "6.4"
      ]
    },
    {
      "id": 6,
      "tasks": [
        "3.3",
        "5.2",
        "5.4"
      ]
    },
    {
      "id": 7,
      "tasks": [
        "5.5",
        "6.1",
        "6.2"
      ]
    },
    {
      "id": 8,
      "tasks": [
        "5.3",
        "5.7"
      ]
    },
    {
      "id": 9,
      "tasks": [
        "6.3"
      ]
    },
    {
      "id": 10,
      "tasks": [
        "7"
      ]
    },
    {
      "id": 11,
      "tasks": [
        "8"
      ]
    },
    {
      "id": 12,
      "tasks": [
        "9.1"
      ]
    },
    {
      "id": 13,
      "tasks": [
        "9.2",
        "9.3",
        "9.6"
      ]
    },
    {
      "id": 14,
      "tasks": [
        "9.4",
        "9.5"
      ]
    },
    {
      "id": 15,
      "tasks": [
        "9.7",
        "9.8"
      ]
    },
    {
      "id": 16,
      "tasks": [
        "9.9",
        "9.10"
      ]
    },
    {
      "id": 17,
      "tasks": [
        "9.11"
      ]
    },
    {
      "id": 18,
      "tasks": [
        "10.1"
      ]
    },
    {
      "id": 19,
      "tasks": [
        "10.2",
        "10.3"
      ]
    },
    {
      "id": 20,
      "tasks": [
        "10.4"
      ]
    },
    {
      "id": 21,
      "tasks": [
        "10.5",
        "10.6"
      ]
    },
    {
      "id": 22,
      "tasks": [
        "10.7"
      ]
    },
    {
      "id": 23,
      "tasks": [
        "11.1",
        "11.2"
      ]
    },
    {
      "id": 24,
      "tasks": [
        "11.3"
      ]
    },
    {
      "id": 25,
      "tasks": [
        "11.4"
      ]
    },
    {
      "id": 26,
      "tasks": [
        "12.1"
      ]
    },
    {
      "id": 27,
      "tasks": [
        "12.2",
        "12.3"
      ]
    },
    {
      "id": 28,
      "tasks": [
        "12.4",
        "12.5"
      ]
    },
    {
      "id": 29,
      "tasks": [
        "12.6"
      ]
    },
    {
      "id": 30,
      "tasks": [
        "12.7"
      ]
    }
  ]
}
```
