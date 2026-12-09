# Тест-кейсы: FOR-05-07c — Каналы доставки уведомлений

## Назначение и характер спеки

Спека имеет **API-поверхность** и **браузерные экраны**:

- **API** — против работающего в Docker приложения (`http://localhost:8080`, auth под `/api/auth`).
- **UI** — экран «Настройки уведомлений» (`/settings/notifications`) и админский экран «Журнал доставки уведомлений» (`/notification-log`) на `http://localhost:3000`, исполняются браузерным движком.
- **Внешние провайдеры** (Telegram Bot API, Twilio) в тестовом окружении подменяются стабами: backend запускается с `TELEGRAM_*`/`TWILIO_*`, указывающими на локальный mock-сервер (`http://localhost:9099`), который записывает входящие вызовы и умеет отвечать 200 / 4xx / таймаутом. Реальные отправки в CI не выполняются. SMTP — тестовый MailHog (`:8025`).

**Результат прогона — MD-репорты с таблицами** (шаг → запрос/действие → ожидание → факт → статус). Скриншоты не требуются.

Покрываемые требования: R1–R19.

## Запуск окружения

1. `docker compose up` в корне: `postgres`, `liquibase` (миграции `403`–`404`), `backend` (:8080, профиль `docker`), `frontend` (:3000).
2. Дополнительно поднять mock провайдеров (:9099) и MailHog; переменные backend: `TELEGRAM_BOT_TOKEN=test`, `TELEGRAM_BOT_USERNAME=foremen_test_bot`, `TELEGRAM_WEBHOOK_SECRET=test-webhook-secret` (`TELEGRAM_WEBHOOK_URL` не задан, регистрация webhook отключена), `TWILIO_ACCOUNT_SID=ACtest`, `TWILIO_AUTH_TOKEN=test-token`, `TWILIO_SMS_FROM=+48000000000`, `TWILIO_WHATSAPP_FROM=+48000000001`, `TWILIO_WHATSAPP_WEBHOOK_URL=http://localhost:8080/api/public/twilio/whatsapp`.
3. Первый ADMIN: `FOREMEN_ADMIN_CREATE=true`, `FOREMEN_ADMIN_EMAIL`, `FOREMEN_ADMIN_PASSWORD`.
4. Токены ролей: алиасы `ADMIN`, `MANAGER`, `CLIENT`, `FOREMAN`, `WORKER`, `FINANCIER`, `USER_B` (второй пользователь той же роли для проверки владения).
5. Mock провайдеров дополнительно имитирует Twilio Content API (`POST /v1/Content`, `POST /v1/Content/{sid}/ApprovalRequests/whatsapp`, `GET /v1/Content/{sid}/ApprovalRequests`) с управляемым статусом (`pending`/`approved`/`rejected`); backend запускается с `TWILIO_TEMPLATE_SYNC_ENABLED=false` (синхронизация вызывается вручную).
5a. Для вызова Twilio-webhook тест сам считает `X-Twilio-Signature` (HMAC-SHA1 по URL + отсортированным параметрам с `TWILIO_AUTH_TOKEN`).
6. Триггер уведомления: любое событие, создающее нотификацию (например, `NotificationService.create` через действие оферты FOR-05-07: отправка оферты клиенту создаёт нотификацию клиенту). Для изолированных проверок используется тестовый хелпер `POST /api/test-support/notifications` (только профиль `docker`/`test`), если доступен; иначе — действие оферты.

## Стратегия повторяемости

**Генератор `run-id` + teardown. Применяется ко ВСЕМ группам.**

- **Генератор:** пользователи создаются на каждый прогон с email `test+{role}-{run-id}@example.com`, телефон клиента/менеджера `+4850{run-id-7-цифр}`; chat id Telegram — `9{run-id-9-цифр}`.
- **Teardown:** отключить и отвязать все каналы тестовых пользователей (`DELETE /api/notification-channels/{channel}/link`), удалить созданные нотификации владельцами, деактивировать пользователей. Строки `notification_delivery_log` принадлежат тестовым пользователям и удаляются каскадом при удалении пользователя; сид (ресурсы/роли) не меняется.
- Каждая группа опирается на этот блок (`Повторяемость: генератор run-id + teardown`).

### Общий Setup

- **S0.** Логин ADMIN → `POST /api/auth/login` → 200, `accessToken`.
- **S1.** Создать пользователей `CLIENT`, `MANAGER`, `FOREMAN`, `USER_B` с `run-id`; у CLIENT и MANAGER заполнить `phone`.
- **S2.** Очистить журнал mock-провайдеров (`DELETE http://localhost:9099/calls`) и MailHog.

---

## Группа A. Настройки каналов (API)

### TC-A1. Значения по умолчанию
**Предусловия:** S0–S1, у FOREMAN нет строк в `user_notification_channels`.
1. `GET /api/notification-channels` под FOREMAN → 200; ожидание: EMAIL `enabled=true`; TELEGRAM, WHATSAPP `enabled=false`, `linked=false`, `linkable=true`; **SMS отсутствует** в списке.
2. `GET /api/notification-channels` под CLIENT → 200; ожидание: те же значения + SMS `enabled=false`.
3. `GET /api/notification-channels` под MANAGER → SMS присутствует.

### TC-A2. In-app нельзя выключить
1. `PUT /api/notification-channels/IN_APP` `{"enabled":false}` под FOREMAN → **400** `error.notificationChannel.inAppLocked`.
2. `PUT /api/notification-channels/FAX` → **400** `error.notificationChannel.unknownChannel`.
3. `GET /api/notification-channels` → в ответе нет `IN_APP`.

### TC-A3. Выключение и включение EMAIL
1. `PUT .../EMAIL` `{"enabled":false}` под FOREMAN → 200, `enabled=false`.
2. `GET` → EMAIL `enabled=false`.
3. `PUT .../EMAIL` `{"enabled":true}` → 200, `enabled=true`.

### TC-A4. Включение непривязанного Telegram/WhatsApp
1. `PUT .../TELEGRAM` `{"enabled":true}` под FOREMAN → **409** `error.notificationChannel.notLinked`.
2. `PUT .../WHATSAPP` `{"enabled":true}` → **409** `error.notificationChannel.notLinked`.

### TC-A5. SMS: ограничение по ролям
1. `PUT .../SMS` `{"enabled":true}` под FOREMAN → **403** `error.notificationChannel.smsRoleForbidden`.
2. То же под WORKER и FINANCIER → **403**.
3. `PUT .../SMS` `{"enabled":true}` под CLIENT (телефон заполнен) → 200, `enabled=true`.
4. То же под MANAGER → 200.

### TC-A6. SMS без телефона
**Предусловия:** CLIENT2 без `phone` (или с `123`).
1. `PUT .../SMS` `{"enabled":true}` → **422** `error.notificationChannel.phoneRequired`.
2. Заполнить корректный телефон `+48 500 100 200` в профиле → повтор → 200.

### TC-A7. Владение данными
1. Под USER_B вызвать `GET /api/notification-channels` → в ответе только состояние USER_B (после TC-A3 у FOREMAN EMAIL выключен, у USER_B — включён).
2. Попытка передать чужой `userId` query-параметром → параметр игнорируется (данные текущего пользователя).
3. Запрос без токена → **401**.

---

## Группа B. Подключение Telegram

### TC-B1. Успешное подключение
**Предусловия:** S0–S2, FOREMAN.
1. `POST /api/notification-channels/TELEGRAM/link-token` → 200; `deepLink` начинается с `https://t.me/foremen_test_bot?start=link_`; `expiresAt` ≈ now+15 мин. Сохранить `token` из deepLink.
2. `POST /api/public/telegram/webhook` с заголовком `X-Telegram-Bot-Api-Secret-Token: test-webhook-secret` и телом Update `{"update_id":1,"message":{"chat":{"id":<chat id>,"type":"private"},"text":"/start link_<token>"}}` → 200; mock Telegram получил `sendMessage` с `chat_id=<chat id>` и текстом «✅ Telegram подключён…» (или PL-вариант) по локали пользователя.
3. `GET /api/notification-channels` под FOREMAN → TELEGRAM `linked=true`, `enabled=true`, `maskedAddress` не содержит chat id целиком.
4. БД: в `notification_link_tokens` нет открытого токена в явном виде (хранится 64-символьный hex-хэш), `used_at` заполнен.

### TC-B2. Токен одноразовый
1. Повторить шаг 2 из TC-B1 с тем же токеном → 200; mock получил `sendMessage` с текстом «Ссылка недействительна или устарела…»; привязка не меняется.

### TC-B3. Просроченный/неизвестный токен
1. Webhook с текстом `/start link_<20+ случайных символов A–Za-z0-9_->` → 200; ответ «Ссылка недействительна…».
2. Ускорить истечение (изменить `expires_at` в БД тестовым скриптом) и повторить webhook с токеном → ответ «Ссылка недействительна…».

### TC-B4. Секрет webhook
1. `POST /api/public/telegram/webhook` без `X-Telegram-Bot-Api-Secret-Token` → **401**.
2. С неверным секретом → **401**; mock Telegram не получил вызовов, привязка не изменилась.
3. Backend запущен без `TELEGRAM_WEBHOOK_SECRET` → тот же запрос → **403**.

### TC-B5. Новый токен инвалидирует старый
1. Выпустить токен T1, затем токен T2 для того же пользователя.
2. Отправить webhook с T1 → ответ «недействительна»; с T2 → ответ «подключён».

### TC-B6. Перепривязка чата другому пользователю
1. FOREMAN привязан к chat `C`. USER_B выпускает токен и подтверждает его webhook-ом с тем же chat `C` → ответ «подключён».
2. `GET` под FOREMAN → TELEGRAM `linked=false`, `enabled=false`. Под USER_B → `linked=true`.

### TC-B7. Отвязка
1. `DELETE /api/notification-channels/TELEGRAM/link` под USER_B → 204.
2. `GET` → TELEGRAM `linked=false`, `enabled=false`, `maskedAddress=null`.

### TC-B8. Выключение без отвязки
1. Привязать Telegram, `PUT .../TELEGRAM` `{"enabled":false}` → 200; `linked` остаётся `true`.
2. `PUT .../TELEGRAM` `{"enabled":true}` → 200 без повторной привязки.

### TC-B9. Лимит выпуска токенов
1. Выпустить 10 токенов за час → 200.
2. 11-й → **429** `error.notificationChannel.tooManyLinkRequests`.

---

## Группа C. Подключение WhatsApp (Twilio)

### TC-C1. Успешное подключение
1. `POST /api/notification-channels/WHATSAPP/link-token` → 200; `code` — 8 символов A–Z/2–9, `whatsappNumber`, `deepLink` вида `https://wa.me/...?text=LINK%20<code>`.
2. `POST /api/public/twilio/whatsapp` (form: `From=whatsapp:+48500111222`, `Body=LINK <code>`) с корректной `X-Twilio-Signature` → 200, TwiML с текстом «WhatsApp подключён» / «WhatsApp został połączony» по локали пользователя.
3. `GET` → WHATSAPP `linked=true`, `enabled=true`, номер замаскирован.

### TC-C2. Неверная подпись
1. Тот же запрос с неверной `X-Twilio-Signature` → **403**; привязка не изменилась.
2. Запрос без заголовка → **403**.

### TC-C3. Неверный код
1. `Body=LINK ZZZZZZZZ` с корректной подписью → 200, TwiML «Код недействителен…» на русском и польском; привязки нет.
2. Повтор использованного кода → то же.

### TC-C4. Произвольный текст
1. `Body=привет` → 200, TwiML с подсказкой `LINK <код>`; состояние не меняется.

### TC-C5. Регистр и пробелы
1. `Body="  link  <code-в-нижнем-регистре> "` → привязка выполнена (код нормализуется).

### TC-C6. Перепривязка номера
1. Номер, привязанный к FOREMAN, подтверждается пользователем USER_B → у FOREMAN привязка снята, `enabled=false`.

---

## Группа D. Асинхронная доставка (fan-out)

**Повторяемость:** генератор run-id + teardown.

### TC-D1. Только EMAIL по умолчанию
**Предусловия:** FOREMAN с настройками по умолчанию.
1. Создать нотификацию FOREMAN (через триггер).
2. Подождать до 10 с. MailHog получил 1 письмо на email FOREMAN; тема содержит заголовок на языке `users.locale`; в теле — заголовок, текст и абсолютная ссылка (если у нотификации есть `deepLink`).
3. Mock провайдеров: 0 вызовов Telegram/Twilio.
4. `GET /api/notification-delivery-log?filter=user.id==<FOREMAN>` под ADMIN → 1 строка: `channel=EMAIL`, `status=SENT`.
5. `GET /api/notifications` под FOREMAN → нотификация в колокольчике присутствует.

### TC-D2. Нотификация без ссылки
1. Создать нотификацию без `deepLink`.
2. Письмо/сообщения не содержат ссылки; в колокольчике нотификация не кликабельна.

### TC-D3. Все каналы включены
**Предусловия:** CLIENT: EMAIL on, Telegram привязан и включён, WhatsApp привязан и включён, SMS включён.
1. Создать нотификацию CLIENT.
2. В течение 10 с: 1 письмо; 1 вызов Telegram `sendMessage` с нужным `chat_id`; 1 вызов Twilio Messages `To=whatsapp:+...`; 1 вызов Twilio Messages `To=+4850...` (SMS).
3. Журнал: 4 строки `SENT` по каналам EMAIL, TELEGRAM, WHATSAPP, SMS.

### TC-D4. Отключённый канал не используется
1. Выключить Telegram у CLIENT (`PUT ... enabled=false`), создать нотификацию.
2. Вызовов Telegram нет, строки в журнале по TELEGRAM нет.

### TC-D5. Падение одного канала не влияет на остальные
**Предусловия:** mock Telegram отвечает 500; остальные — 200.
1. Создать нотификацию CLIENT (все каналы включены).
2. Журнал: TELEGRAM → `FAILED` с `errorMessage`, остальные три — `SENT`.
3. Нотификация в колокольчике существует; ответ на исходное действие-триггер (например, отправка оферты) был успешным (200).
4. Повторных попыток нет: у mock Telegram ровно 1 вызов.

### TC-D6. Таймаут провайдера
**Предусловия:** mock Twilio отвечает с задержкой 20 с.
1. Создать нотификацию CLIENT с включённым SMS.
2. Исходное действие вернулось быстро (< 2 с) — доставка асинхронна.
3. Через ≈ 15 с в журнале SMS → `FAILED`; остальные каналы `SENT`.

### TC-D7. Сбой не откатывает внешнюю транзакцию
1. Выполнить бизнес-действие, создающее нотификацию, при падающих всех внешних каналах (все mock = 500, SMTP недоступен).
2. Бизнес-действие успешно завершено, его данные сохранены; журнал содержит `FAILED` по каждому доступному каналу.

### TC-D8. SMS не отправляется не-клиентам/менеджерам
1. В БД искусственно включить SMS у FOREMAN (обход API, строка `enabled=true`).
2. Создать нотификацию FOREMAN → вызовов Twilio SMS нет, строки журнала нет.

### TC-D9. Локаль сообщения
1. Пользователь с `locale=PL` получает нотификацию: `title` в `GET /api/notifications` на польском; письмо, Telegram, SMS — на польском.
2. Пользователь с `locale=RU` → всё на русском.
3. Пользователь меняет локаль RU → PL: ранее созданные нотификации остаются на русском, новые — на польском.
4. Тип без шаблона (тестовый тип `notification.test.unknown`) → `title` = «Новое уведомление» / «Nowe powiadomienie», нотификация создана, в логе backend WARN с ключом типа.

### TC-D10. Длинный текст в SMS
1. Нотификация с `body` > 400 символов → SMS-текст ≤ 320 символов, оканчивается ссылкой (если она есть), обрезка отмечена «…».

### TC-D11. Удаление нотификации из колокольчика
1. Пользователь удаляет нотификацию → строки журнала сохраняются, `notification_id` становится `NULL`.

### TC-D12. Нет доступных внешних каналов
1. Выключить EMAIL у пользователя; создать нотификацию → ни провайдеры, ни журнал не затронуты, колокольчик работает.

---

## Группа E. Журнал доставки (API)

### TC-E1. Доступ
1. `GET /api/notification-delivery-log` под ADMIN → 200.
2. Под MANAGER, CLIENT, FOREMAN → **403**.
3. Без токена → **401**.

### TC-E2. Состав полей
1. Любая строка содержит `id`, `user.name` (без email/телефона), `createdAt`, `channel`, `status`, `body`, `errorMessage`.

### TC-E3. Фильтры
**Предусловия:** данные из D3/D5 (все каналы, есть `FAILED`).
1. Фильтр по пользователю (`user.id`) → только его строки.
2. Фильтр `channel` = TELEGRAM → только TELEGRAM; мульти-значение TELEGRAM + SMS → оба.
3. Фильтр `status` = FAILED → только `FAILED`.
4. Фильтр по тексту `body` (подстрока, другой регистр) → строки, содержащие подстроку.
5. Комбинация user + channel + status → пересечение.
6. Диапазон дат, не содержащий прогон → пустой результат.

### TC-E4. Сортировка и пагинация
1. По умолчанию сортировка `createdAt desc`; `size=2` → корректные страницы и `totalElements`.

### TC-E5. Только чтение
1. `POST/PUT/DELETE /api/notification-delivery-log` → **405**/**403**.

---

## Группа F. UI: настройки уведомлений

**Повторяемость:** генератор run-id + teardown. Исполняется браузерным движком.

### TC-F1. Меню
1. Логин FOREMAN → в боковом меню в разделе настроек последний пункт «Настройки уведомлений» (RU) / «Ustawienia powiadomień» (PL), ниже «Оформление».
2. Пункт виден также ADMIN, CLIENT, MANAGER.
3. Клик → открывается `/settings/notifications`.

### TC-F2. Содержимое экрана для FOREMAN
1. Видна строка «В приложении (колокольчик)» с отметкой «Всегда включено»; переключателя нет.
2. Карточки: Электронная почта (включено), Telegram (не подключено), WhatsApp (не подключено). **Карточки SMS нет.**
3. В карточке почты показан адрес учётной записи.

### TC-F3. SMS для клиента/менеджера
1. Логин CLIENT → карточка SMS видна, показан номер из профиля; переключатель работает.
2. У клиента без телефона при включении SMS показана ошибка «Укажите корректный номер телефона в профиле», переключатель возвращается в «выключено».

### TC-F4. Переключение EMAIL
1. Выключить переключатель почты → тост об успехе / состояние «Выключено»; обновить страницу → состояние сохранилось.
2. Включить обратно.

### TC-F5. Подключение Telegram
1. Нажать «Подключить» в карточке Telegram → диалог с кнопкой «Открыть Telegram» и текстом «Ожидаем подтверждения…», показан срок действия.
2. Эмулировать подтверждение (`POST /api/public/telegram/webhook` с секретом и Update `/start link_<token>` из ссылки) → в течение ~3–6 с диалог закрывается, карточка показывает «Подключено», переключатель включён.
3. Нажать «Отключить» → карточка «Не подключено».

### TC-F6. Подключение WhatsApp
1. Нажать «Подключить» → диалог показывает текст «LINK XXXXXXXX», номер и кнопку «Открыть WhatsApp».
2. Эмулировать входящее сообщение webhook → карточка становится «Подключено».
3. Закрыть диалог до подтверждения → опрос прекращается (в сетевом журнале нет запросов каждые 3 с).

### TC-F7. Истёкший токен
1. Открыть диалог, искусственно истечь токен, подождать → сообщение «Время ожидания истекло. Создайте новую ссылку.»; кнопка создания новой ссылки доступна.

### TC-F8. Недоступный провайдер
1. Запустить backend без `TWILIO_*` → карточки WhatsApp и SMS отображаются отключёнными с подсказкой «Канал временно недоступен»; кнопки подключения неактивны.

### TC-F9. Локализация
1. Переключить язык RU ↔ PL → все тексты экрана (заголовки, статусы, кнопки, подсказки, ошибки) переведены, ключей `notificationSettings.*` в интерфейсе не видно.

---

## Группа G. UI: журнал доставки (ADMIN)

### TC-G1. Меню и доступ
1. ADMIN видит пункт «Журнал доставки уведомлений» в админском разделе; открывается `/notification-log`.
2. FOREMAN/CLIENT: пункта нет; прямой переход на `/notification-log` → страница 403.

### TC-G2. Таблица
1. Колонки: Пользователь, Дата, Канал, Статус, Текст, Ошибка; новейшие записи сверху.
2. Значения канала и статуса локализованы (RU/PL).

### TC-G3. Фильтр по пользователю
1. Открыть фильтр «Пользователь» → выпадающий список с полем поиска; ввести часть имени → список сужается; выбрать пользователя → таблица содержит только его записи.

### TC-G4. Фильтры канала и статуса
1. Фильтр «Канал»: ввести «tele» в поиске опций → остаётся Telegram; выбрать → строки только Telegram.
2. Фильтр «Статус»: ввести «ошиб» → остаётся «Ошибка» (FAILED); выбрать → только неуспешные.

### TC-G5. Текстовый фильтр
1. Ввести подстроку текста нотификации → отображаются записи, где `body` содержит подстроку; регистр не важен.

### TC-G6. Сброс фильтров
1. Сбросить все фильтры → таблица возвращается к полному списку.

---

## Группа H. Telegram-бот уведомлений (backend webhook)

Бот уведомлений — отдельный бот в `foremen-backend` (локально `@forementestbot`), не бот чеков `foremenfakturybot`; бот приёма чеков (`телеграм-бот/telegram-bot`) вне области этой спеки: не тестируется и не меняется. Эндпоинт `POST /api/public/telegram/webhook` (открыт без JWT) принимает только Update с типом `message`; ответы на недействительную ссылку и подсказка двуязычные (RU, пустая строка, PL), подтверждение подключения — на языке пользователя (тексты `notification.telegram.*` в `messages*.properties`).

**Повторяемость:** генератор run-id (уникальные токены и `chat id` на прогон) + teardown (`DELETE /api/notification-channels/TELEGRAM/link`). Все webhook-запросы идут с заголовком `X-Telegram-Bot-Api-Secret-Token: test-webhook-secret`, если не указано иное; ответы бота проверяются по записям mock Telegram (`sendMessage`).

### TC-H1. Подсказка вместо привязки
1. Webhook с `/start` без payload (private) → 200; один `sendMessage` с текстом помощи (`notification.telegram.help`): блок RU, пустая строка, блок PL; состояние каналов не изменилось.
2. Webhook с `/help` → то же.
3. Webhook с произвольным текстом `привет` и с `/start abc123` (payload не начинается с `link_`) → то же.

### TC-H2. Привязка через webhook
1. Выпустить токен (`POST .../TELEGRAM/link-token`), отправить Update `/start link_<token>` (private) → 200; `sendMessage` «✅ Telegram подключён…» на языке пользователя.
2. `GET /api/notification-channels` → TELEGRAM `linked=true`, `enabled=true`.
3. Токен принимается и в форме `/start@foremen_test_bot link_<token>` (суффикс имени бота).
4. Пользователь с ролью CLIENT (не работник) тоже может привязаться.

### TC-H3. Недействительная ссылка
1. Update `/start link_<неизвестный токен из 20–64 символов A–Za-z0-9_->` → 200; `sendMessage` с текстом `notification.telegram.invalid` (RU + пустая строка + PL).
2. Токен не по шаблону `^[A-Za-z0-9_-]{20,64}$` (`link_abc`, 19 символов, 65 символов, `link_` без токена, токен с символом `!`) → 200; тот же двуязычный ответ «недействительна» (не подсказка помощи), привязка не выполняется.
3. Граничные значения: токены ровно 20 и ровно 64 символа проходят проверку формата (для неизвестного токена ответ тот же «недействительна»).

### TC-H4. Групповой чат и не-сообщения
1. Update `/start link_<валидный токен>` с `chat.type=group` (и `supergroup`, `channel`) → 200; `sendMessage` не вызывался; токен остался неиспользованным.
2. Update без объекта `message` (например `edited_message`, `callback_query`) или с `message` без `chat.id` → 200; без вызовов Telegram.
3. Private-сообщение без текста (фото, стикер) → 200; отправлена подсказка помощи.

### TC-H5. Всегда 200 для аутентифицированных запросов
1. Битый JSON и пустое тело с корректным секретом → 200; вызовов Telegram нет (chat id неизвестен), в логах нет токена привязки.
2. mock Telegram отвечает 500 на `sendMessage` → webhook всё равно отвечает 200, в логах WARN без токена и без `TELEGRAM_BOT_TOKEN`.
3. Неверный/отсутствующий секрет → 401, ненастроенный секрет → 403 (см. TC-B4); обработчик не вызывается.

### TC-H6. Регистрация webhook при старте
1. Запустить backend с `TELEGRAM_WEBHOOK_URL=https://example.test/api/public/telegram/webhook` и секретом → mock Telegram получил `setWebhook` с `url`, `secret_token`, `allowed_updates=["message"]`.
2. Перезапустить backend → повторный `setWebhook` без ошибок.
3. mock Telegram отвечает 500 на `setWebhook` → backend стартует, в логах WARN.
4. Любой из `TELEGRAM_WEBHOOK_URL`, `TELEGRAM_WEBHOOK_SECRET`, `TELEGRAM_BOT_TOKEN` не задан → `setWebhook` не вызывается, backend стартует, в логе INFO о пропуске регистрации (без значений секретов).

### TC-H7. Старый внутренний endpoint удалён
1. `POST /api/internal/notification-channels/telegram/link` (с произвольным заголовком внутреннего секрета и без него) → не 2xx (эндпоинт удалён: 401/403/404), привязка не выполняется.
2. Для привязки Telegram достаточно `TELEGRAM_BOT_TOKEN`, `TELEGRAM_BOT_USERNAME`, `TELEGRAM_WEBHOOK_SECRET`; отдельного секрета внутреннего канала в конфигурации backend и docker-compose нет.

---

## Группа I. Безопасность и ABAC

### TC-I1. Матрица прав
1. `GET /api/resources` под ADMIN → есть `NOTIFICATION_CHANNELS` и `NOTIFICATION_DELIVERY_LOG`.
2. Роль матрицы: `NOTIFICATION_CHANNELS` — CREATE/READ/UPDATE/DELETE у всех ролей; `NOTIFICATION_DELIVERY_LOG` — READ только у ADMIN.
3. Повторный запуск миграций (`liquibase update`) не создаёт дубликатов.

### TC-I2. Секреты
1. Ответы API и строки `notification_delivery_log` не содержат значений `TWILIO_AUTH_TOKEN`, `TELEGRAM_BOT_TOKEN`, `TELEGRAM_WEBHOOK_SECRET`.
2. Логи backend на уровне INFO не содержат текстов нотификаций и токенов привязки.

### TC-I3. Dashboard
1. `GET /api/dashboard/datasets` не содержит датасетов журнала доставки или каналов.

---

## Группа J. Шаблоны сообщений (API)

**Повторяемость:** генератор run-id + teardown. Тест правит один тестовый шаблон (`notification.workReport.approved`) и в teardown возвращает исходные тексты (`PUT` со значениями, сохранёнными в Setup).

### TC-J1. Сид и доступ
1. `GET /api/message-templates?size=200` под ADMIN → 200; содержит все ключи из блока `notification` фронтенда (80) + `notification.generic` + `notification.email.subjectPrefix`; у каждого `textRu` и `textPl` непустые.
2. Под MANAGER/CLIENT/FOREMAN → **403**; без токена → **401**.
3. `POST`/`DELETE /api/message-templates` → **405**/**403** (создание и удаление недоступны).

### TC-J2. Рендер с параметрами
1. Создать аннекс и отправить на подпись → нотификация MANAGER: `title` на языке получателя содержит номер аннекса и название проекта (нет `{{`), `params` содержит `seqNo` и `project`.
2. `body` аннекса не дублирует идентификацию аннекса.
3. Нотификация «виджет отключён» содержит имя виджета в `title`.

### TC-J3. Редактирование шаблона
1. `PUT /api/message-templates/{id}` `{textRu:"Отчёт принят {{run-id}}", textPl:..., whatsappSync:true}` → **422** `error.messageTemplate.unknownPlaceholder` (параметр не в `allowedParams`).
2. Пустой `textRu` → **422** `error.messageTemplate.blank`; текст 901 символ → **422** `error.messageTemplate.tooLong`; `{{name` → **422**.
3. Корректный новый текст без placeholder (например, «Отчёт утверждён [<run-id>]») → 200; `GET` возвращает новый текст.
4. Новая нотификация этого типа содержит новый текст; нотификация, созданная до правки, — старый.
5. Teardown: вернуть исходные тексты.

### TC-J4. Кэш
1. Сразу после `PUT` (без перезапуска backend) новая нотификация использует новый текст.

### TC-J5. Ограничение полей
1. `PUT` с изменённым `key` или `allowedParams` в теле → значения игнорируются/отклоняются; ключ и список параметров не меняются.

---

## Группа K. Синхронизация с WhatsApp (API, Twilio Content stub)

### TC-K1. Первичная синхронизация
**Предусловия:** у шаблона нет версий; mock Content API отвечает `approved` с задержкой.
1. `POST /api/message-templates/{id}/sync` под ADMIN → 200; mock получил `POST /v1/Content` (язык `ru` и `pl`, тип `twilio/text`, переменные позиционные `{{1}}…`, в конце — хвостовая переменная и статичное слово) и `POST …/ApprovalRequests/whatsapp` (категория `UTILITY`, имя в нижнем регистре).
2. `GET /api/message-templates` → статусы `PENDING` для RU и PL.
3. Mock переводит статус в `approved`; `POST …/sync` ещё раз → `APPROVED`.

### TC-K2. Отправка по одобренному шаблону
**Предусловия:** TC-K1 выполнен; CLIENT с привязанным WhatsApp.
1. Создать нотификацию этого типа.
2. Mock Twilio Messages получил запрос с `ContentSid` и `ContentVariables` (значения параметров и хвост «body + ссылка» без переводов строк); в журнале `SENT`.

### TC-K3. Шаблон не одобрен
1. Статус версии `pending` → отправка идёт свободным текстом (запрос без `ContentSid`).
2. Статус `rejected` с причиной → `GET /api/message-templates` показывает `REJECTED` и `rejectionReason`; отправка — свободным текстом.
3. Если mock Twilio Messages отвечает ошибкой окна 24 часов → журнал `FAILED` с текстом ошибки, повторов нет.

### TC-K4. Правка текста делает версию устаревшей
1. После `APPROVED` изменить `textRu` (TC-J3) → автоматически создана новая версия `PENDING` (синхронизация после обновления), прежняя версия — `OUTDATED`.
2. Создать нотификацию: отправка по свободному тексту, **не** по старой версии (нет `ContentSid`).
3. Когда новая версия `APPROVED` → следующая отправка идёт по её `ContentSid`.

### TC-K5. Переключатель синхронизации
1. `PUT` с `whatsappSync=false` → при `POST /sync` (все) для этого шаблона вызовов Content API нет.

### TC-K6. Ошибка Twilio для одного шаблона
1. Mock Content API отвечает 500 для одного ключа → этот шаблон получает статус `UNKNOWN` с причиной; остальные шаблоны синхронизированы.

### TC-K7. Twilio не настроен
1. Backend без `TWILIO_*` → `POST /api/message-templates/sync` → 200 с `available=false`, вызовов нет.

### TC-K8. Идемпотентность
1. Повторный `POST /sync` без изменений текстов не создаёт новых версий и новых вызовов `POST /v1/Content`.

### TC-K9. Права
1. `POST /api/message-templates/sync` под не-ADMIN → **403**.

---

## Группа L. UI: шаблоны сообщений (ADMIN)

### TC-L1. Меню и таблица
1. ADMIN видит пункт «Шаблоны сообщений» в админском разделе; страница `/message-templates` открывается; остальные роли — пункта нет, прямой переход → 403.
2. Колонки: Ключ, Текст (RU), Текст (PL), WhatsApp (RU), WhatsApp (PL), Синхронизировать с WhatsApp; плашки статусов локализованы.
3. Поиск по части ключа и по части текста сужает таблицу.

### TC-L2. Редактирование
1. «Редактировать» → диалог с текстами RU/PL, чипами доступных параметров (для шаблона без параметров — «В этом шаблоне нет параметров»), предпросмотром.
2. Клик по чипу вставляет `{{name}}` в позицию курсора.
3. Ввести недопустимый параметр → «Недопустимый параметр в тексте», сохранение невозможно.
4. Сохранить корректный текст → тост «Шаблон сохранён», строка обновлена; в диалоге виден комментарий «Изменения применяются только к новым уведомлениям.»

### TC-L3. Синхронизация
1. «Синхронизировать» в строке → статус WhatsApp меняется на «На проверке»; после смены статуса в mock и повторной синхронизации — «Одобрен».
2. «Синхронизировать все с WhatsApp» → тост «Синхронизация запущена».
3. Для отклонённой версии в диалоге показана «Причина отказа: …».
4. Без настроенного Twilio тост «Twilio не настроен».

### TC-L4. Локализация
1. Переключить RU ↔ PL → все подписи экрана переведены, ключей `messageTemplates.*` не видно.

---

## Группа M. UI: колокольчик с сохранённым текстом

### TC-M1. Заголовок из API
1. Пользователь получает нотификацию → колокольчик показывает `title` как заголовок; `body` — второй строкой (если есть).
2. В DOM/сетевых запросах нет обращений к ключам `notification.*`; в `ru.json`/`pl.json` блока `notification` нет (проверка по бандлу).

### TC-M2. Старые нотификации
1. Нотификация, созданная до миграции (`title IS NULL`) с `body` → показывается `body`.
2. Без `title` и без `body` → «Уведомление» / «Powiadomienie».
3. Кликабельность определяется только `deepLink` (как раньше).

---

## Группа N. Статусы доставки провайдеров (Требование 20, API)

**Повторяемость:** генератор run-id + teardown. `provider_message_id` для EMAIL создаёт сам backend (UUID), тест читает его из `notification_delivery_log` (через `GET /api/notification-delivery-log`, поле `providerMessageId` недоступно клиенту, поэтому ссылку тест берёт из тела запроса к mock SendGrid, `custom_args.foremen_ref`). Для SMS/WhatsApp SID берётся из ответа mock Twilio. Teardown общий (см. «Стратегия повторяемости»).

**Дополнительное окружение:** `SENDGRID_API_KEY=SG.test`, `SENDGRID_FROM_EMAIL=noreply@example.com`, `SENDGRID_EVENT_WEBHOOK_PUBLIC_KEY=<base64 DER публичный ключ тестовой EC P-256 пары>`, `TWILIO_STATUS_CALLBACK_URL=http://localhost:8080/api/public/twilio/status`; mock провайдеров (:9099) принимает `POST /v3/mail/send`. Тест сам подписывает тело событий приватным ключом (ECDSA SHA-256 по конкатенации строки заголовка `timestamp` и сырого тела, подпись base64 DER) и считает `X-Twilio-Signature` (URL для подписи = значение `TWILIO_STATUS_CALLBACK_URL`, параметры формы).

**Заголовки SendGrid-вебхука:** `X-Twilio-Email-Event-Webhook-Signature` (подпись) и `X-Twilio-Email-Event-Webhook-Timestamp` (unix-секунды; допустимое расхождение с часами backend ±10 минут). Поле `timestamp` внутри события (unix-секунды) — время события, используется для монотонности; заголовок `Timestamp` — только для подписи и проверки свежести.

**Коды ответа (оба эндпоинта):** подлинный запрос → **всегда 200** с пустым телом (в т. ч. при неизвестной ссылке, неразбираемом JSON, неинформативном событии, сбое обработки отдельного события); неверная/отсутствующая подпись, устаревший timestamp, ненастроенный ключ/URL/токен → **403**. **401 не возвращается** (эндпоинты открыты без JWT).

### TC-N1. Принятое письмо без отчёта
**Предусловия:** S0–S2, у FOREMAN включён EMAIL.
1. Создать нотификацию FOREMAN → ожидание: mock SendGrid получил запрос, `custom_args.foremen_ref` — UUID.
2. `GET /api/notification-delivery-log` (ADMIN) → строка EMAIL `status=SENT`, `deliveryStatus=null`.

### TC-N2. SendGrid: delivered с корректной подписью
1. `POST /api/public/sendgrid/events` с массивом `[{"event":"delivered","foremen_ref":"<ref>","timestamp":<now>}]`, заголовки `X-Twilio-Email-Event-Webhook-Signature` (корректная подпись) и `X-Twilio-Email-Event-Webhook-Timestamp` (=now) → **200**, пустое тело.
2. Журнал: `deliveryStatus=DELIVERED`, `deliveryStatusAt` заполнен, `status` остался `SENT`.

### TC-N3. SendGrid: подпись отсутствует / неверна / время устарело
1. Без заголовков → **403**, `deliveryStatus` не изменился. Только один из двух заголовков → **403**. Пустое тело → **403**.
2. Подпись от другого ключа или невалидный base64 в подписи → **403**.
3. Корректная подпись, но заголовок `Timestamp` старше 10 минут (и в будущем более чем на 10 минут) → **403**; нечисловой `Timestamp` → **403**. Граница: расхождение 9 минут → 200.
4. Изменить один байт тела после подписи → **403**.

### TC-N4. SendGrid: ключ не настроен
1. Перезапустить backend с пустым `SENDGRID_EVENT_WEBHOOK_PUBLIC_KEY`; любой запрос на `/api/public/sendgrid/events` (в т. ч. с «правильной» подписью) → **403**, данные не менялись.
2. Вернуть ключ (teardown) и перезапустить backend.

### TC-N5. Сопоставление событий SendGrid
1. По одному отправить `deferred`, `bounce`, `dropped`, `spamreport` (для разных писем) → DEFERRED, BOUNCED, DROPPED, SPAM_REPORT соответственно; `reason` сохранён в `deliveryError` (если `reason` нет — берётся `response`). Имя события нечувствительно к регистру (`Delivered` → DELIVERED).
2. События `processed`, `open`, `click`, `unsubscribe` (не несут итога доставки) → **200**, `deliveryStatus` не меняется.

### TC-N6. Монотонность
Правила: финальный статус (DELIVERED, BOUNCED, DROPPED, SPAM_REPORT, UNDELIVERED, FAILED) никогда не заменяется на DEFERRED (независимо от времени); среди финальных событие старше сохранённого `deliveryStatusAt` игнорируется, новее — применяется; финальный поверх сохранённого DEFERRED применяется всегда; два DEFERRED сравниваются по времени (старее игнорируется); идентичное событие — no-op. Событие `timestamp` берётся из тела события.
1. Письмо получило `delivered` (время T). Затем `deferred` (время T+1) → статус остаётся DELIVERED.
2. Затем `bounce` с временем T−60 с → статус остаётся DELIVERED (событие старее).
3. Затем `bounce` с временем T+60 с → статус BOUNCED, `deliveryStatusAt` = T+60 (новее финальное побеждает).
4. Другое письмо в DEFERRED, затем `delivered` → DELIVERED (DEFERRED заменяется финальным).
5. Письмо в DEFERRED (время T), затем `deferred` с временем T−60 → остаётся прежнее `deliveryStatusAt`.
6. Повторить одно и то же событие `delivered` дважды → результат тот же, `deliveryStatusAt` не меняется.
7. Событие без поля `timestamp` → **200**, применяется с временем получения.

### TC-N7. Неизвестные ссылки и пакет
1. Событие с `foremen_ref`, которого нет в журнале → **200**, данные не менялись.
2. Пакет из трёх событий (неизвестная ссылка, известная ссылка `delivered`, событие без `foremen_ref`) → **200**; известная строка получила DELIVERED (ошибка в одном событии не прерывает остальные).
3. Подписанное тело, не являющееся JSON (`not json`), и подписанный JSON-объект вместо массива → **200**, данные не менялись.

### TC-N8. Ошибка провайдера: усечение и очистка
1. Событие `bounce` с `reason` длиной 3000 символов, содержащим подстроку `SG.secretkey123` → **200**; `deliveryError` не длиннее 1000 символов и не содержит ключа.

### TC-N9. Twilio: status callback с корректной подписью
**Предусловия:** SMS-сообщение клиенту (CLIENT с телефоном), mock Twilio вернул `Sid=SM<run-id>` и получил `StatusCallback`.
Время события Twilio в запросе не передаётся: `deliveryStatusAt` = время получения callback backend-ом, поэтому порядок определяется порядком прихода.
1. `POST /api/public/twilio/status` (form `application/x-www-form-urlencoded`: `MessageSid`, `MessageStatus=delivered`) с верным `X-Twilio-Signature` → **200**, пустое тело; `deliveryStatus=DELIVERED`.
2. `MessageStatus=undelivered`, `ErrorCode=30003` для другого сообщения → UNDELIVERED, `deliveryError` содержит `30003` (с `ErrorMessage` — `30003: <текст>`).
3. `MessageStatus=failed` → FAILED; `read` → DELIVERED (для WhatsApp-сообщения); `queued`/`sending`/`sent`/`accepted` → **200**, статус не меняется.
4. Финальный статус не заменяется промежуточным: после `delivered` пришёл `sent` → DELIVERED; после `delivered` пришёл `undelivered` (позже) → UNDELIVERED (новее финальное побеждает, как в TC-N6.3).
5. Неизвестный `MessageSid` или отсутствие `MessageSid` → **200**, данные не менялись.

### TC-N10. Twilio: неверная подпись и URL не настроен
1. Неверный `X-Twilio-Signature` → **403**, данные не менялись. Без заголовка → **403**. Подпись, посчитанная для другого URL или с изменённым параметром формы → **403**.
2. Backend с пустым `TWILIO_STATUS_CALLBACK_URL`: сообщение (SMS и WhatsApp) уходит без `StatusCallback` (mock Twilio не получил параметр), эндпоинт → **403** даже при «правильной» подписи.
3. Вернуть `TWILIO_STATUS_CALLBACK_URL` (teardown), перезапустить backend.

### TC-N11. Открытость эндпоинтов и приватность
1. Оба эндпоинта доступны без JWT (ответ определяется подписью: **200** или **403**, но не **401**).
2. Журнал backend не содержит тел сообщений и адресов получателей в записях этих запросов.

### TC-N12. EMAIL: SMTP fallback
1. Backend без `SENDGRID_API_KEY`: уведомление уходит в MailHog; строка журнала `status=SENT`, `deliveryStatus=null` и событий для неё не приходит.

---

## Группа O. UI: колонка «Доставка» в журнале (ADMIN)

**Повторяемость:** генератор run-id; строки журнала создаются через группу N (по одной со статусами DELIVERED, BOUNCED, UNDELIVERED и одна без отчёта); teardown общий.

### TC-O1. Колонка и значения
1. Открыть `/notification-log` (ADMIN) → есть колонка «Доставка» (RU) / «Dostarczenie» (PL).
2. Строки: «Доставлено», «Отклонено получателем», «Не доставлено»; у строки без отчёта ячейка пустая. Статусы-неуспехи (BOUNCED, DROPPED, SPAM_REPORT, UNDELIVERED, FAILED) выделены красным (`text-destructive`), DELIVERED и DEFERRED («Отложено») — обычным цветом.
3. Переключить язык на PL → «Dostarczono», «Odrzucono przez odbiorcę», «Niedostarczono».
4. Остальные значения (i18n `notificationLog.deliveryStatus.*`): DEFERRED «Отложено»/«Odroczono», DROPPED «Отброшено»/«Odrzucono», SPAM_REPORT «Отмечено как спам»/«Oznaczono jako spam», FAILED «Сбой доставки»/«Błąd dostarczenia».

### TC-O2. Подсказка с ошибкой
1. Навести курсор на ячейку со статусом BOUNCED → тултип содержит текст `deliveryError`.
2. У строки без ошибки тултипа нет.

### TC-O3. Фильтр
1. Открыть фильтр колонки «Доставка» → 7 опций (enum со строкой поиска, `enumSearchable`): DELIVERED, DEFERRED, BOUNCED, DROPPED, SPAM_REPORT, UNDELIVERED, FAILED с локализованными подписями.
2. Ввести «достав» в поиске опций → остаются опции, чьи подписи содержат подстроку («Доставлено», «Не доставлено», «Сбой доставки»); выбрать «Доставлено» → только строки DELIVERED.
3. Сбросить фильтр → полный список. Строки без отчёта (`deliveryStatus=null`) при активном фильтре не показываются.

---

## Группа P. Админ-управление каналами пользователей (Требование 21, API + UI)
**Эндпоинты:** `GET /api/admin/notification-channels?page&size&sort(name|role)&query&role` (ответ: страница Spring `{content[], totalElements, ...}`, строка `{userId, userName, role, channels:{EMAIL,SMS,TELEGRAM,WHATSAPP,IN_APP}}`); `PUT /api/admin/notification-channels/{userId}/{channel}` с телом `{enabled}` → **200** с ячейкой. Ячейка: `{enabled, available, linked?, hasValidPhone?, unavailableReason?: ROLE|NO_PHONE|PROVIDER_OFF}`; `linked` есть только у TELEGRAM/WHATSAPP, `hasValidPhone` только у SMS, поля со значением `null` в JSON не приходят.

**Повторяемость:** генератор run-id (`RID` = timestamp; пользователи `test+{role}-{RID}@example.com`, имена `P-{RID} …`) + teardown. Teardown обязателен в конце каждого кейса и возвращает исходные настройки:
- EMAIL/SMS: `PUT /api/admin/notification-channels/{userId}/{channel}` с исходным `enabled`;
- TELEGRAM/WHATSAPP: «вкл» восстанавливает сам пользователь через `PUT /api/notification-channels/{channel}` `{enabled:true}` (админ включить не может; привязка при выключении сохраняется);
- тестовые пользователи деактивируются в конце прогона (после этого `PUT` по ним даёт **404**).

**Предусловия (Setup S0–S1 + P-Setup):** ADMIN-токен `ADM`; созданы с `RID`:
- `CLIENT_P` (роль CLIENT, валидный телефон, привязан Telegram через TC-B1 и включён);
- `MANAGER_P` (MANAGER, валидный телефон);
- `MANAGER_NP` (MANAGER без телефона);
- `FOREMAN_P` (FOREMAN, телефона нет);
- `USER_B` (CLIENT без привязок);
- токены MANAGER/FOREMAN/CLIENT для TC-P5.

### TC-P1. Список (API)
1. `GET /api/admin/notification-channels?size=50&query={RID}` под ADM → **200**; `content` содержит пять тестовых пользователей, у каждого `userId`, `userName`, `role`, `channels.EMAIL/SMS/TELEGRAM/WHATSAPP` с `enabled` и `available`.
2. Проверить тело целиком: нет e-mail (`@example.com`), телефонов (`+48`), chat id/адресов WhatsApp (поиск по значениям из Setup) → не найдено. Для TELEGRAM/WHATSAPP только булев `linked`: у `CLIENT_P` TELEGRAM `linked=true`, у `USER_B` `linked=false`.
3. SMS: `FOREMAN_P` → `available=false`, `unavailableReason=ROLE`; `MANAGER_NP` → `available=true`, `hasValidPhone=false`, `unavailableReason=NO_PHONE` (SMS без телефона остаётся «доступным», причина — NO_PHONE); `MANAGER_P` и `CLIENT_P` → `available=true`, `hasValidPhone=true`, `unavailableReason` отсутствует.
4. Фильтры: `?query={RID}` → только тестовые пользователи (поиск по имени/e-mail, регистр не важен); `?query={RID}&role=MANAGER` → только `MANAGER_P`, `MANAGER_NP`; `?query=нет-такого-{RID}` → пустой `content`, **200**.
5. Сортировка и страницы: `sort=name,asc` и `sort=name,desc` → обратный порядок; `sort=role,asc` → упорядочено по коду роли; `sort=password,asc` (неизвестное поле) → **200**, порядок по умолчанию (name); `?size=2&page=0` и `page=1` (с `query={RID}`) → по ≤2 строки, `totalElements=5`, страницы не пересекаются.
6. Неактивный пользователь: деактивировать `USER_B` → `?query={RID}` больше не содержит `USER_B`.

### TC-P2. Email и SMS (API)
1. `PUT .../{CLIENT_P}/EMAIL` `{enabled:false}` → **200**, `enabled=false`; `GET /api/notification-channels` под CLIENT_P показывает EMAIL выкл. Teardown: `{enabled:true}` → **200**.
2. `PUT .../{MANAGER_P}/SMS` `{enabled:true}` → **200**, `enabled=true`, `hasValidPhone=true`; затем `{enabled:false}` → **200** (teardown).
3. `PUT .../{FOREMAN_P}/SMS` `{enabled:true}` → **403** `error.notificationChannel.smsRoleForbidden`; состояние SMS в списке не изменилось.
4. `PUT .../{MANAGER_NP}/SMS` `{enabled:true}` → **422** `error.notificationChannel.phoneRequired`; `{enabled:false}` → **200** (выключение разрешено всегда).
5. `PUT .../{CLIENT_P}/IN_APP` с `{enabled:false}` и с `{enabled:true}` → **400** `error.notificationChannel.inAppLocked`.
6. Прочие ошибки: канал `FAX` → **400** `error.notificationChannel.unknownChannel`; `PUT .../{CLIENT_P}/EMAIL` без тела, с `{}` или `{enabled:null}` → **400**; `PUT .../999999999/EMAIL` → **404** `error.entity.not.found`; то же для деактивированного пользователя → **404** `error.entity.not.found`.
7. (Только если окружение позволяет выключить SMS-провайдер, иначе ⏭) `PUT .../{MANAGER_P}/SMS` `{enabled:true}` → **409** `error.notificationChannel.unavailable`; в списке у `MANAGER_P` `unavailableReason=PROVIDER_OFF`; `{enabled:false}` → **200**. Teardown: вернуть конфигурацию провайдера.

### TC-P3. Telegram/WhatsApp: только выключение (API)
1. `PUT .../{CLIENT_P}/TELEGRAM` `{enabled:false}` → **200**, `enabled=false`, `linked=true`; под CLIENT_P `GET /api/notification-channels`: TELEGRAM `linked=true`, `enabled=false` (привязка сохранена).
2. `PUT .../{CLIENT_P}/TELEGRAM` `{enabled:true}` → **403** `error.notificationChannel.adminCannotEnable`; состояние не изменилось.
3. `PUT .../{USER_B}/WHATSAPP` `{enabled:true}` (не привязан) → **403** `adminCannotEnable`; `{enabled:false}` → **200**, `linked=false`.
4. Teardown: CLIENT_P включает Telegram сам (`PUT /api/notification-channels/TELEGRAM` `{enabled:true}`) → **200** без повторной привязки; в админском списке `enabled=true`, `linked=true`.

### TC-P4. Аудит и отсутствие уведомления (API)
1. Выполнить TC-P2.1 → в журнале аудита (`GET /api/audit`, класс сущности `USER_NOTIFICATION_CHANNEL`, `entityId={CLIENT_P}`) есть запись: операция UPDATE, `performedBy` = id ADMIN, снимки до/после `{"userId":…,"channel":"EMAIL","enabled":true}` → `enabled:false`. На каждое успешное изменение ровно одна запись; отклонённые запросы (403/422/409/400/404) записей не создают.
2. `GET /api/notifications` под CLIENT_P → уведомления об изменении нет; новых строк в `notification_delivery_log` для пользователя нет.

### TC-P5. Доступ (API)
1. `GET /api/admin/notification-channels` и `PUT .../{CLIENT_P}/EMAIL` `{enabled:true}` под MANAGER, FOREMAN, CLIENT → **403**; без токена → **401**; настройки не изменились.
2. Под ADM доступ есть (TC-P1, TC-P2).

### TC-P6. UI: экран и переключатели (ADMIN)
Данные из P-Setup; строки находятся поиском по `{RID}`.
1. Войти как ADMIN → меню «Система» содержит «Настройки уведомлений пользователей» → клик → `/admin/notification-channels`; колонки: Пользователь, Роль, Email, SMS, Telegram, WhatsApp.
2. Ввести `{RID}` в поиск («Поиск по имени или e-mail») → остаются пять тестовых пользователей; ввести отсутствующее значение → «Пользователи не найдены». Выпадающий список «Роль» содержит пустой пункт и 10 кодов: ADMIN, MANAGER, FOREMAN, WORKER, FINANCIER, CLIENT, OTHER, ESTIMATOR, SALESMAN, BUYER; выбрать MANAGER → только `MANAGER_P`, `MANAGER_NP`; сбросить роль → снова пять.
3. Email у `CLIENT_P`: клик → переключается сразу; после перезагрузки страницы состояние сохранено. Teardown: вернуть вкл.
4. Telegram у `CLIENT_P` (вкл, привязан): переключатель активен; клик → выкл. После этого переключатель неактивен, при наведении подсказка «Включить может только сам пользователь»; клик не включает (запросов `PUT` нет). Teardown: пользователь включает сам (TC-P3.4).
5. WhatsApp у `USER_B` (не привязан): переключатель выкл и неактивен, подсказка «Включить может только сам пользователь», рядом подпись «Не подключён». У `CLIENT_P` с привязанным Telegram подписи нет.
6. SMS: у `FOREMAN_P` переключатель неактивен, подсказка «SMS недоступны для этой роли»; у `MANAGER_NP` (выкл) неактивен, подсказка «У пользователя нет корректного телефона»; у `MANAGER_P` активен: клик → вкл, повторный клик → выкл (teardown). Если SMS уже включён у пользователя, для которого включение теперь запрещено (роль/телефон), переключатель активен и выключение разрешено.
7. Откат при ошибке: перехватить `PUT /api/admin/notification-channels/*` с ответом 500; клик по Email у `CLIENT_P` → переключатель сразу меняется, затем возвращается в исходное положение, виден toast «Не удалось изменить настройку». Снять перехват (teardown).
8. Переключить язык на PL → заголовок, колонки, подсказки, подпись «не подключён» и пункт меню на польском; вернуть RU.

### TC-P7. UI: доступ
1. Войти как MANAGER → в меню «Система» пункта «Настройки уведомлений пользователей» нет (виден только при праве `NOTIFICATION_CHANNELS_ADMIN:READ`); прямой переход на `/admin/notification-channels` → отказ в доступе или редирект, успешного `GET /api/admin/notification-channels` в сети нет.
2. Войти как ADMIN → пункт меню есть (контроль TC-P6.1).

---

## Регрессия
### TC-R6. Пользовательские настройки после админских изменений (Требование 21)
**Повторяемость:** данные и teardown как в группе P (RID, `CLIENT_P`).
1. После TC-P3.1 экран `/settings/notifications` у CLIENT_P показывает Telegram «подключён», переключатель выкл; пользователь включает его сам без повторной привязки (TC-P3.4) → **200**, в админском списке `enabled=true`.
2. После TC-P2.1 (админ выключил EMAIL) пользователь видит EMAIL выкл и может включить сам; админский список отражает его выбор.
3. Самостоятельные эндпоинты `PUT /api/notification-channels/{channel}` ведут себя как в группе A (в т.ч. `409 notLinked`, `422 phoneRequired`); админские правила на них не влияют.
4. Рассылка (группа D) для пользователя с выключенным админом каналом: этот канал не используется, остальные доставляются.

### TC-R1. Колокольчик (FOR-05-07 R13)
0. Отметка прочитано/непрочитано, удаление и счётчик непрочитанных работают так же, как до изменений.
1. Создать нотификацию → `GET /api/notifications` под владельцем: она в списке, `unreadCount` +1.
2. `PATCH`/`DELETE` чужой нотификации → **403** `error.notification.forbidden` (поведение не изменилось).
3. Отметка прочитано/непрочитано работает.

### TC-R2. Бизнес-транзакции эмиттеров
1. Действия, создающие нотификации (оферта, отчёты о работе, документы) выполняются успешно и без задержки при полностью недоступных внешних каналах.

### TC-R3. Приём чеков в Telegram
1. Бот приёма чеков вне области спеки и не затрагивается; проверяется только, что `POST /api/public/telegram/webhook` не меняет поведение других публичных эндпоинтов (`/api/public/twilio/*`, `/api/public/sendgrid/*`).

### TC-R4. Раздел настроек
1. Страницы `/settings/appearance`, `/settings/ai`, `/client-profile` открываются и порядок пунктов меню прежний; новый пункт добавлен последним.

### TC-R5. Журнал доставки и существующий Twilio WhatsApp webhook (Требование 20)
1. `status` (SENT/FAILED) и его фильтр в журнале работают как раньше; новые поля (`deliveryStatus`, `deliveryStatusAt`, `deliveryError`) не влияют на запись строк и не меняют `status`.
2. `POST /api/public/twilio/whatsapp` с верной подписью по-прежнему привязывает номер (TC-C1), с неверной → **403** (TC-C2).
3. Рассылка (группа D) с недоступным SendGrid не влияет на другие каналы, ошибка попадает в журнал как FAILED.

---

## Шаблон MD-репорта прогона

**Run-id:** `<timestamp/uuid>` · **Стратегия повторяемости:** генератор run-id + teardown · **Окружение:** docker compose + mock провайдеров

| # | Тест-кейс | Шаг | Запрос/Действие | Ожидание | Факт | Статус |
|---|-----------|-----|-----------------|----------|------|--------|
| 1 | TC-A1 | 1 | GET /api/notification-channels (FOREMAN) | 200, EMAIL on, SMS отсутствует | | |
| 2 | TC-B1 | 2 | POST /api/public/telegram/webhook (/start link_…) | 200, sendMessage «подключён» | | |
| 3 | TC-D5 | 2 | Журнал после падения Telegram | TELEGRAM FAILED, остальные SENT | | |

**Итог:** X пройдено / Y провалено / Z пропущено.

**Сводка по группам:**

| Группа | Всего | ✅ | ❌ | ⏭ |
|--------|-------|----|----|----|
| A. Настройки каналов | 7 | | | |
| B. Telegram | 9 | | | |
| C. WhatsApp | 6 | | | |
| D. Fan-out | 12 | | | |
| E. Журнал (API) | 5 | | | |
| F. UI настройки | 9 | | | |
| G. UI журнал | 6 | | | |
| H. Бот | 6 | | | |
| I. Безопасность | 3 | | | |
| J. Шаблоны (API) | 5 | | | |
| K. WhatsApp-синхронизация | 9 | | | |
| L. UI шаблоны | 4 | | | |
| M. UI колокольчик | 2 | | | |
| N. Статусы доставки (API) | 12 | | | |
| O. UI колонка «Доставка» | 3 | | | |
| P. Админ-управление каналами (API + UI) | 7 | | | |
| Регрессия | 6 (TC-R1..R6) | | | |
