# Тест-кейсы: FOR-05-04b-gdrive-project-import — импорт проекта из Google Drive

Тип спеки: **UI + API**. API-кейсы (части A) выполняются как HTTP-запросы к `http://localhost:8080` против Docker-стека. UI-кейсы (части B) выполняет браузерный движок против `http://localhost:3000`. Результат прогона: MD-отчёт с таблицами (шаблон в конце файла). Скриншоты не требуются.

Требования спеки: 20 (тест-кейсы); кейсы покрывают также требования 1–19, 21, 22 (ссылки на сценарии ниже).

## Статус готовности UI

UI подключён. Лист «Новый проект» (`ProjectFormSheet`) показывает `CreateModeSwitch` и `GdriveImportStep` (с `DriveFileBrowser`). Страница проекта (`ProjectWorkspacePage`) монтирует `ProjectImportBanner` (баннер, панель хода, диалог отчёта, отмена) и `ImportLockProvider`. Поведение блокировки во время импорта:

- кнопка «Редактировать проект» в `WorkspaceHeader` отключена, пока импорт идёт;
- остальные действия правки не отключаются: запрос уходит на backend, ответ 409 `error.gdriveImport.locked` показывается сообщением «Проект заблокирован: импорт ещё не завершён…» (через `buildApiError` в `src/lib/api-client.ts`), а не общей ошибкой.

UI-кейсы (B) входят в итог «пройдено/провалено». Дополнительно действуют API-эквиваленты (части A) и Vitest-тесты в `features/gdrive-import/__tests__`.

## Окружение и подготовка

- Стек: `docker compose up` (postgres :5432, liquibase, backend :8080 профиль `docker`, frontend :3000). Первый ADMIN: `FOREMEN_ADMIN_CREATE=true`, `FOREMEN_ADMIN_EMAIL`, `FOREMEN_ADMIN_PASSWORD`. Токен: `POST /api/auth/login`.
- Профиль `docker` включает `foremen.gdrive-import.drive-stub=true` и `ai-stub=true` (`application-docker.yml`, переопределяются `FOREMEN_GDRIVE_IMPORT_DRIVE_STUB` и `FOREMEN_GDRIVE_IMPORT_AI_STUB`).
- **Stub Drive (`StubDriveClient`).** Отдаёт плоский список файлов `*.xlsx` из папки, смонтированной в контейнер backend как `/gdrive-stub` (`foremen.gdrive-import.drive-stub-pattern = file:/gdrive-stub/*.xlsx`; в `docker-compose.yml` это `${GDRIVE_STUB_DIR:-./docs}:/gdrive-stub:ro` при `FOREMEN_GDRIVE_IMPORT_ENABLED=true`, см. `operations.md`). Id файла: `stub-<имя файла без .xlsx>`, например `noakowskiego16.xlsx` → `stub-noakowskiego16`. Подпапок нет: `folderId` не пустой → пустой список. Поиск `query` — подстрока имени. `serviceAccountEmail` = `foremen-stub@example.iam.gserviceaccount.com`. Любой запрос на копирование файла закупки отдаёт PNG 1×1. Несуществующий id → 404 `error.gdrive.notFound`.
- **Образцы книг (предусловие прогона).** По умолчанию compose монтирует `./docs`, и stub отдаёт реальные файлы `docs/*.xlsx` под id `stub-<имя файла без .xlsx>` (например, `stub-_Noakowskiego 16, 00-664 Warszawa`). Чтобы id в кейсах ниже совпадали, перед `docker compose up` создать папку с файлами ниже и указать её в `GDRIVE_STUB_DIR` (пересборка образа не нужна, достаточно перезапустить backend):
  - `lok254.xlsx` ← `docs/lok.254, Karola Taylora 15, 02-495 Warszawa DOP (Pakiet Comfort).xlsx`;
  - `noakowskiego16.xlsx` ← `docs/_Noakowskiego 16, 00-664 Warszawa.xlsx`;
  - либо урезанные копии, полученные `foremen-backend/src/test/python/gdrive_import/tools/make_fixtures.py`.
  Без `GDRIVE_STUB_DIR` заменить в кейсах `stub-lok254` и `stub-noakowskiego16` на фактические id из `GET /api/gdrive/files`.
- **Производные фикстуры дефектов** (кладутся в ту же папку `GDRIVE_STUB_DIR`, создаются правкой копии образца; без них соответствующие кейсы помечаются «нет фикстуры»): `broken.xlsx` (не книга Excel, текст с расширением `.xlsx`), `no-oferta.xlsx` (нет листов `Oferta` и `Wymiary`), `broken-rozliczenie.xlsx`, `broken-workers.xlsx` (нет разбираемой `Lista pracowników`), `broken-oferta.xlsx` (нет разбираемой таблицы `Oferta`), `defects.xlsx` (две строки `Oferta` с неизвестной работой, анекс с суммой без галочки, платёж в евро), `mismatch.xlsx` (цена в `Oferta` изменена, сумма не сходится с `Suma`).
- **Ограничения stub в docker**, из-за которых часть сценариев проверяется только тестами, а не прогоном:
  - `error.gdrive.forbidden`, `tooLarge`, `unsupportedType` (422) и `unavailable` (502) stub не воспроизводит; они проверяются в `GoogleDriveClientTest` и `GdriveImportControllerTest`. В прогоне воспроизводится только `notFound` (404) и `notConfigured` (503).
  - Stub AI (`StubAiReparseClient`) возвращает результат скрипта без изменений и не исправляет данные. Путь «скрипт не сошёлся → AI исправил» проверяется в `SheetParseOrchestratorTest`, `AiReparseClientTest`, `GdriveImportPipelineIT`, а не в docker (см. TC-PARSE-03).
  - Проверка файла на старте (`POST /api/projects/import/gdrive`) смотрит только метаданные: файл существует, не папка, тип xlsx/Google Sheets. Испорченное содержимое (`broken.xlsx`, `no-oferta.xlsx`) обнаруживается уже в job: проект при этом создан, job получает `FAILED`.
- Каталог работ заполнен (коды `LP` из `Oferta` есть в `work_items.code`).
- Роли и токены: ADMIN, MANAGER с правом создания проектов (`PROJECTS:CREATE`), пользователь без `PROJECTS:CREATE` (FOREMEN), второй менеджер без доступа к проекту.

## Стратегия повторяемости

- **Генератор данных:** `run-id` = timestamp `yyyyMMddHHmmss`. Имя проекта в запросе импорта: `IMP-{run-id}-lok254`, `IMP-{run-id}-noak16`, `IMP-{run-id}-<фикстура>`. Каждый импорт всегда создаёт новый проект, поэтому повторный прогон не конфликтует с прошлым.
- **Teardown:** после терминального статуса job удалить проект (`DELETE /api/projects/{id}`) и убедиться, что `GET /api/projects/{id}` отвечает 404. Пока job идёт, проект заблокирован (409 `error.gdriveImport.locked`), поэтому удалять нужно только после терминального статуса или отмены. Работники, созданные импортом (`imported=true`), удаляются или деактивируются списком из отчёта; предсоздаваемые для TC-TEAM-02 пользователи удаляются в конце набора. Если удаление проекта запрещено правилами, проект оставляют, а имя с `run-id` исключает пересечение.
- Каждый набор кейсов указывает **Setup** и **Teardown**.

Обозначения: **A** — API-кейс, **B** — UI-кейс.

---

## Группа 1. Список файлов Drive и доступ

Setup: токены ADMIN, MANAGER, FOREMEN; stub Drive включён. Teardown: не требуется (проекты не создаются).

### TC-DRV-01 (A) Список файлов
1. `GET /api/gdrive/files` с токеном MANAGER. Ожидание: 200, `items` содержит `noakowskiego16.xlsx` и `lok254.xlsx` с `id = stub-<имя>`, `isFolder=false`, `mimeType` xlsx; `nextPageToken = null`; `serviceAccountEmail = foremen-stub@example.iam.gserviceaccount.com`.
2. `GET /api/gdrive/files?query=noak`. Ожидание: в `items` только `noakowskiego16.xlsx`.
3. `GET /api/gdrive/files?folderId=any`. Ожидание: 200, пустой `items` (в stub нет подпапок), `serviceAccountEmail` заполнен.

### TC-DRV-02 (A) Права
1. `GET /api/gdrive/files` с токеном FOREMEN (нет `PROJECTS:CREATE`). Ожидание: 403.
2. Без токена. Ожидание: 401.
3. `POST /api/projects/import/gdrive` с FOREMEN. Ожидание: 403, проект не создан.

### TC-DRV-03 (A) Drive не настроен
Setup: backend запущен с `FOREMEN_GDRIVE_IMPORT_DRIVE_STUB=false` и `FOREMEN_GDRIVE_IMPORT_ENABLED=false`. Teardown: вернуть профиль docker по умолчанию.
1. `GET /api/gdrive/files`. Ожидание: 503, код `error.gdrive.notConfigured`.
2. `POST /api/projects/import/gdrive` с любым `fileId`. Ожидание: 503 `error.gdrive.notConfigured`, проект не создан (список проектов не вырос).

### TC-DRV-04 (A) Ошибки Drive при запуске
1. `POST /api/projects/import/gdrive` с `{fileId: "stub-no-such-file"}`. Ожидание: 404 `error.gdrive.notFound`, проект не создан.
2. `POST` с пустым `fileId`. Ожидание: 400 `error.gdriveImport.fileRequired`, проект не создан.
3. Коды `forbidden`, `tooLarge`, `unsupportedType` (422) и `unavailable` (502): в docker не воспроизводятся, подтверждаются `GoogleDriveClientTest` и `GdriveImportControllerTest`. Статус кейса: «покрыто тестами».

### TC-DRV-05 (B) Опция импорта и выбиралка файла в листе нового проекта
Компоненты: `CreateModeSwitch`, `GdriveImportStep`, `DriveFileBrowser` в `ProjectFormSheet`.
Setup: логин менеджера. Teardown: проект не создаётся (кейс завершается до «Начать импорт»).
1. «Проекты» → «Новый проект». Ожидание: переключатель «Вручную» / «Импорт из Google Drive».
2. Выбрать «Импорт из Google Drive». Ожидание: кнопка «Выбрать файл на Google Drive», поля названия и адреса необязательны, подсказка о блокировке проекта на время импорта.
3. Открыть выбиралку. Ожидание: диалог «Выбор файла на Google Drive», в списке видны `.xlsx`, показан e-mail сервисного аккаунта; поиск `noak` оставляет `noakowskiego16.xlsx`; «Показать ещё» отсутствует (одна страница).
4. Выбрать файл. Ожидание: диалог закрыт, в форме «Выбран файл: …», кнопка «Начать импорт» активна; до выбора файла кнопка неактивна.
5. Переключить язык на PL. Ожидание: все тексты на польском.
6. Drive не настроен (TC-DRV-03). Ожидание: опция «Импорт из Google Drive» неактивна, показано пояснение «Импорт из Google Drive не настроен».
7. Под пользователем без `PROJECTS:CREATE`. Ожидание: кнопки «Новый проект» нет.
8. Stub с пустым списком. Ожидание: пояснение с e-mail сервисного аккаунта.

---

## Группа 2. Запуск, ход и блокировка импорта

Setup: `run-id`, токен MANAGER, фикстуры `noakowskiego16.xlsx`, `lok254.xlsx`. Teardown: после терминального статуса удалить проект.

### TC-JOB-01 (A) Запуск `noakowskiego16.xlsx` и завершение
1. `POST /api/projects/import/gdrive` `{fileId: "stub-noakowskiego16", projectName: "IMP-{run-id}-noak16"}`. Ожидание: 200 и `{projectId, jobId}`; ответ приходит до окончания импорта.
2. `GET /api/projects/{projectId}`. Ожидание: проект существует сразу, имя `IMP-{run-id}-noak16`, статус `DRAFT`, создатель — вызвавший пользователь.
3. `GET /api/projects/{projectId}/import/gdrive/current`, опрос раз в 500 мс. Ожидание: `status` проходит `QUEUED` → `RUNNING` → терминальный (`COMPLETED` или `COMPLETED_WITH_WARNINGS`); `fileName = noakowskiego16.xlsx`; `overall.sectionsDone` не уменьшается и достигает `sectionsTotal = 11`.
4. После завершения `GET /api/projects/{projectId}`. Ожидание: статус `ACTIVE`.
5. Повторить для `lok254.xlsx` с именем `IMP-{run-id}-lok254`. Ожидание: то же поведение.
6. Без `projectName`. Ожидание: имя проекта берётся из имени файла.

### TC-JOB-02 (A) Состояния раздела и порядок зависимостей
1. Опрашивать `current` каждые 500 мс, сохраняя `sections[].code`, `status`, `stage`. Ожидание: в ответе все 11 разделов `PROJECT, ROOMS, ESTIMATE, OFFER, ANNEXES, TEAM, SCHEDULE, WORK_REPORTS, MATERIALS, PAYMENTS, DELIVERIES`; у каждого поля `tabs`, `dependsOn`, `status`, `stage`.
2. Последовательность стадий раздела. Ожидание: `WAITING → PARSING → WRITING → терминальная` (`COMPLETED`, `COMPLETED_WITH_WARNINGS`, `FAILED`, `SKIPPED`, `CANCELLED`); стадия не возвращается назад.
3. Порядок по графу `dependsOn`. Ожидание: раздел не начинает `PARSING` до завершения всех своих зависимостей; цепочка ROOMS → ESTIMATE → OFFER → (ANNEXES, PAYMENTS) соблюдена.
4. Параллельность. Ожидание: в какой-то момент выполняются несколько разделов; одновременно не более `section-pool-size` (4). Если импорт завершается быстрее интервала опроса, шаг помечается «не наблюдаемо» и подтверждается `GdriveImportCoordinatorTest`.

### TC-JOB-03 (A) Счётчики done / total / remaining
1. Раздел в стадии `PARSING`. Ожидание: `total = null`, `remaining = null`.
2. Раздел в стадии `WRITING`. Ожидание: `total` задан; `done = succeeded + warned + skipped + failed`; `remaining = total − done`; `done` между опросами не уменьшается.
3. Терминальный раздел. Ожидание: `done = total`, `remaining = 0`. Исключение: раздел `FAILED` или `SKIPPED` (счётчики описывают, что успело выполниться; `SKIPPED` с зависимостью имеет `failureCode = dependencyFailed:<РАЗДЕЛ>` или `jobEnded`).
4. Раздел `MATERIALS`. Ожидание: `secondary` с `code = filesCopied`, `done ≤ total`, значение растёт.
5. Окончание `WAITING`. Ожидание: у `WAITING`-раздела `done = 0`.

### TC-JOB-04 (A) Блокировка проекта на время импорта
Setup: импорт запущен (TC-JOB-01), опрос `current`. Teardown: как обычно.
1. Пока `status` не терминальный, выполнить изменяющие запросы к проекту: `PUT /api/projects/{id}`, создание комнаты, изменение сметы, добавление участника, создание закупки/платежа. Ожидание: каждый отклонён 409 `error.gdriveImport.locked`.
2. Те же `GET`. Ожидание: 200, чтение работает.
3. Запросы к другому проекту. Ожидание: не затронуты.
4. Сразу после терминального статуса повторить запрос из шага 1. Ожидание: проходит.
5. Блокировка после сбоя и отмены (TC-JOB-06, TC-JOB-08). Ожидание: снимается.
6. Если job слишком быстрый для шага 1, применить увеличенную задержку stub или ссылаться на `GdriveImportJobLockIT`; в отчёте указать «не наблюдаемо».

### TC-JOB-05 (A) Повторный запуск
1. Запустить импорт того же `fileId` дважды подряд. Ожидание: создаются два разных проекта и два job (каждый импорт создаёт новый проект).
2. `current` для проекта без job (созданного вручную). Ожидание: 404 `error.gdriveImport.notFound`; то же для `report`.
3. Статус кода `error.gdriveImport.alreadyRunning` (409) относится к повторному запуску для проекта с активным job; через публичный API он не достижим (старт всегда создаёт проект). Покрыто `GdriveImportPipelineIT`.

### TC-JOB-06 (A) Отмена
1. Запустить импорт и сразу `POST /api/projects/{id}/import/gdrive/cancel`. Ожидание: 204.
2. Опрос `current`. Ожидание: `status = CANCELLED`; выполняющиеся разделы завершаются `CANCELLED`, ожидающие `SKIPPED`; уже записанные данные сохранены.
3. `POST …/cancel` повторно. Ожидание: 409 `error.gdriveImport.notActive`.
4. `POST …/cancel` для проекта без job. Ожидание: 404 `error.gdriveImport.notFound`.
5. `POST …/cancel` с токеном без `PROJECTS:UPDATE`. Ожидание: 403.
6. Блокировка после отмены. Ожидание: снята (правка проекта проходит).
7. Уведомление об отмене. Ожидание: не создаётся.
8. Если job успевает завершиться до отмены, шаг 1 вернёт 409: тогда повторить с большей задержкой stub или пометить «не наблюдаемо».

### TC-JOB-07 (A) Права на чтение и отмену
1. `GET …/current` и `…/report` с токеном менеджера, который не состоит в проекте. Ожидание: 404 `error.entity.not.found`.
2. Те же запросы без `PROJECTS:READ`. Ожидание: 403.
3. ADMIN читает `current` и `report` любого проекта. Ожидание: 200.

### TC-JOB-08 (A) Файл с испорченным содержимым
Требует фикстуры `broken.xlsx`, `no-oferta.xlsx`; AI stub не вмешивается.
1. `POST` с `stub-broken`. Ожидание: 200 (проверка при старте смотрит только метаданные); job завершается `FAILED`, `failureCode` указывает на ошибку разбора (`error.gdriveImport.parseFailed`).
2. `POST` с `stub-no-oferta`. Ожидание: аналогично, `FAILED`.
3. После сбоя. Ожидание: проект остаётся (с тем, что успело создаться), блокировка снята, уведомление `notification.gdriveImport.failed` создано (см. TC-NOT-01).
4. Teardown: удалить оба проекта.

### TC-JOB-09 (A) Зависший job (перезапуск backend)
1. Запустить импорт; во время `RUNNING` перезапустить контейнер `backend`. Ожидание: после старта sweep переводит job в `FAILED` с `failureCode = error.gdriveImport.interrupted`, разделы не остаются в `RUNNING`, проект разблокирован.
2. Таймаут job (`job-timeout`, 2 ч) в docker не воспроизводится; покрыто `GdriveImportCoordinatorTest`.

### TC-JOB-10 (B) Запуск и баннер в UI
Компоненты: форма запуска в `ProjectFormSheet`; `ProjectImportBanner` и `ImportLockProvider` на `ProjectWorkspacePage`.
Setup: `run-id`, логин менеджера. Teardown: удалить проект.
1. «Новый проект» → «Импорт из Google Drive» → выбрать `noakowskiego16.xlsx`, ввести название `IMP-{run-id}-noak16` → «Начать импорт». Ожидание: лист закрыт, открыта страница проекта, виден баннер «Идёт импорт файла «noakowskiego16.xlsx»» и «Разделов завершено: N из 11».
2. «Показать ход импорта». Ожидание: панель «Ход импорта по разделам»: строка на каждый из 11 разделов (названия, стадия, полоса прогресса, «X из Y выполнено, осталось Z», счётчики «Успешно / с замечаниями / пропущено / ошибок»); у `PARSING` «Подсчёт элементов…»; у `WAITING` «Ждёт: …»; у `MATERIALS` «Файлов скопировано: N из M».
3. Редактирование. Ожидание: кнопка «Редактировать проект» в шапке отключена с подсказкой «Идёт импорт». Остальные действия правки (например, добавить участника, изменить позицию закупки) не отключены: при попытке backend отвечает 409, а UI показывает «Проект заблокирован: импорт ещё не завершён…», а не общую ошибку.
4. Завершение раздела «Помещения». Ожидание: данные вкладки обновляются без перезагрузки страницы (`useImportSectionRefresh`).
5. Завершение job. Ожидание: баннер «Импорт завершён» с текстом «N из M элементов импортировано без замечаний», кнопка «Открыть отчёт»; кнопка «Редактировать проект» снова активна, действия правки проходят без 409.
6. «Отменить импорт» → подтвердить (на втором запуске). Ожидание: баннер «Импорт отменён», разблокировка.
7. PL: все тексты переведены.

---

## Группа 3. Сбои разделов и строк

Setup: фикстуры из списка выше; AI stub не исправляет данные; `run-id`. Teardown: удалить проекты.

### TC-SEC-01 (A) Сбой одного раздела
1. Импорт `broken-rozliczenie.xlsx`. Ожидание: `PAYMENTS` в `FAILED` с кодом ошибки разбора; остальные разделы завершились; job `COMPLETED_WITH_WARNINGS` или `FAILED` по правилам вердикта (см. TC-REV-03); блокировка снята.
2. Импорт `broken-workers.xlsx`. Ожидание: `TEAM` `FAILED`; `SCHEDULE` и `WORK_REPORTS` `SKIPPED` с `failureCode = dependencyFailed:TEAM`; `ROOMS`, `ESTIMATE`, `MATERIALS`, `DELIVERIES` завершены.
3. Импорт `broken-oferta.xlsx`. Ожидание: `ESTIMATE` `FAILED`, зависимые разделы `SKIPPED` с `dependencyFailed:…`, job `FAILED`.

### TC-SEC-02 (A) Сбой строки не останавливает раздел
1. Импорт образца с двумя дефектами в `Mat. budowlane` (недоступная ссылка и нечисловая сумма). Ожидание: `MATERIALS` `COMPLETED_WITH_WARNINGS`; строка с нечисловой суммой в `skipped`; остальные строки созданы; `done = total`. Недоступная ссылка: закупка создана без файла, в отчёте `purchaseFileCopyFailed`.

### TC-SEC-03 (A) Отмена между единицами
1. Отмена во время `WRITING` раздела `ESTIMATE` (увеличить задержку stub). Ожидание: выполняющиеся разделы заканчивают текущую единицу и получают `CANCELLED`, ожидающие `SKIPPED`, job `CANCELLED`.

---

## Группа 4. Разбор: скрипты и AI

### TC-PARSE-01 (A) Скрипты разбирают оба файла
1. Импорт `lok254.xlsx` и `noakowskiego16.xlsx`, затем `GET …/report`. Ожидание: у групп разделов `parseMethod = SCRIPT`; валидаторы `PASS` (`ofertaVsSumaTotal`, `wymiaryFloorSum` и др. из списка в отчёте).

### TC-PARSE-02 (A) Особенности структуры
1. `lok254.xlsx`: два столбца `salon` в `Wymiary`. Ожидание: комнаты `salon` и `salon 2`, в отчёте `roomNameDuplicate`.
2. `noakowskiego16.xlsx`: столбец с заголовком `0.0`. Ожидание: комната со сгенерированным именем, `roomNameGenerated`.
3. `Harmonogram dostaw`: у файлов две раскладки. Ожидание: поставки обоих файлов разобраны.
4. Имя работника в `Lista pracowników` с хвостовым пробелом. Ожидание: лист найден по имени.

### TC-PARSE-03 (A) Откат на AI
1. Импорт `mismatch.xlsx` в docker (stub AI возвращает результат скрипта). Ожидание: валидатор `ofertaVsSumaTotal` в отчёте `FAIL`, AI-исправление **не** происходит; сценарий «AI исправил данные» в docker не проверяется и покрыт `SheetParseOrchestratorTest`, `AiReparseClientTest`, `GdriveImportPipelineIT`.
2. Запуск с `FOREMEN_GDRIVE_IMPORT_AI_REPARSE_ENABLED=false`. Ожидание: AI не вызывается; при провале валидатора существенной группы job `FAILED` с `error.gdriveImport.parseFailed`, проект сохранён, создано уведомление `notification.gdriveImport.failed`.

### TC-PARSE-04 (A) Несущественная группа
1. Импорт с несходящимися суммами в `Rozliczenie`, AI отключён. Ожидание: job `COMPLETED_WITH_WARNINGS`; раздел `PAYMENTS` записан, валидатор `rozliczenieTotals` в отчёте `FAIL`/`WARN`.

---

## Группа 5. Помещения, смета, оферта

Setup: импорт `noakowskiego16.xlsx`, проект `IMP-{run-id}-noak16`. Teardown: удалить проект.

### TC-EST-01 (A) Помещения
1. `GET /api/projects/{id}/rooms`. Ожидание: комнаты по ненулевым столбцам `Wymiary`; столбцы `AUTO` и `sum` не стали комнатами; сумма площадей пола соответствует итогу `Wymiary` (137.59 для Noakowskiego, допуск 0.01).
2. Геометрия и медиа. Ожидание: геометрии и медиа нет, у комнат маркер AI-импорта.
3. Чекпоинты `roomsCreated`, `floorAreaMatches` в отчёте. Ожидание: `PASSED`; `unmappedMetric` — в списке при наличии неизвестных метрик.

### TC-EST-02 (A) Смета по `Oferta`
1. Получить смету проекта. Ожидание: строки с количеством > 0; коды `LP` совпадают с каталогом; количества по комнатам из столбцов комнат; одна строка может уйти на первую комнату (`quantityToFirstRoom`).
2. Сумма сметы. Ожидание: равна договору из `Suma` минус стоимость строк из `unmatchedWorks` (допуск 1.00); при расхождении в отчёте есть `reconciliation.estimateTotalMismatch`.
3. Пояснение к ячейке («Почему»). Ожидание: AI-маркер, лист, строка и способ сопоставления.
4. Цена в файле отличается от каталога. Ожидание: в смете цена из файла, в отчёте `priceDifference`, цена в каталоге не изменена.

### TC-EST-03 (A) Неизвестные работы
1. Импорт `defects.xlsx`. Ожидание: строки с неизвестным `LP` и названием не созданы, в отчёте `unmatchedWorks` с `sheet` и `row`.

### TC-EST-04 (A) Оферта и статусы
1. Оферта проекта. Ожидание: создана из сметы, статус `APPROVED`, помечена как импортированная (чекпоинты `offerCreated`, `offerApproved`).
2. Исходящие сообщения. Ожидание: клиенту не отправлено ни уведомлений, ни писем, документов на подпись нет.
3. Статус проекта `ACTIVE` (чекпоинт `projectActive`).

---

## Группа 6. Анексы

### TC-ANX-01 (A) `noakowskiego16.xlsx`
1. `GET /api/projects/{id}/amendments`. Ожидание: активные анексы 1, 2 и 3 (флаг TRUE и есть строки), `seqNo` 1..3.
2. Суммы анексов. Ожидание: совпадают с суммами блоков файла в пределах допуска (проверять по значению в отчёте `annexSums`).
3. Анекс 4 (флаг FALSE, сумма 929.50). Ожидание: не создан, в отчёте `annexSkippedNotActive`.
4. Статус анексов `EFFECTIVE`; дата из заголовка `ANEKS N z dnia`, при её отсутствии `annexWithoutDate`.

### TC-ANX-02 (A) `lok254.xlsx`
1. Ожидание: создан анекс 1 (36 строк); анексы с флагом FALSE не созданы и перечислены в `annexSkippedNotActive`.
2. Строка с отрицательным количеством. Ожидание: создана как уменьшение.

### TC-ANX-03 (A) Итоговая сверка
1. Чекпоинт `estimatePlusAnnexesMatchesSuma`. Ожидание: смета + активные анексы = `Suma` в пределах допуска, иначе расхождение указано в `moneyChecks`.

---

## Группа 7. Команда, график, отчёты о выполнении

### TC-TEAM-01 (A) Создание работников без входа
Setup: пользователей с именами из файла нет. Teardown: удалить созданных импортом пользователей.
1. После импорта `GET /api/projects/{id}/members`. Ожидание: каждый лист работника — участник проекта с ролью `WORKER`.
2. Созданные пользователи. Ожидание: `imported=true`, без пароля; `POST /api/auth/login` для них отказывает; приглашения и письма не отправлялись.

### TC-TEAM-02 (A) Существующий работник
Setup: создать пользователя `Дима` (роль `WORKER`). Teardown: удалить его.
1. Импорт `lok254.xlsx`. Ожидание: второй `Дима` не создан, существующий добавлен в команду.
2. Создать двух пользователей с одним именем и повторить импорт. Ожидание: в отчёте `workerAmbiguous`, работник пропущен в отчётах о выполнении.

### TC-TEAM-03 (A) Имя без листа
1. В `Lista pracowników` имя без листа. Ожидание: в отчёте `workerWithoutSheet`, пользователь не создан.

### TC-SCH-01 (A) График работ
1. `GET /api/projects/{id}/schedule`. Ожидание: полоса на каждую категорию с ненулевыми днями или суммой; даты из `Harmonogram prac`; категории с нулём без полосы.
2. Назначения. Ожидание: на полосе стоят участники, у которых есть строки категории (`assignmentsCreated`).
3. Категории без дат. Ожидание: `scheduleWithoutDates` в отчёте.

### TC-REP-01 (A) Отчёты о выполненных работах
1. `GET /api/projects/{id}/work-reports`. Ожидание: отчёт на каждую строку работника с количеством > 0 и найденной работой; статус `SUBMITTED`, ни одного `APPROVED` (чекпоинт `noApprovedReports`).
2. Период. Ожидание: даты категории из графика, `performedTo` не позже сегодняшней даты.
3. Распределение по комнатам. Ожидание: сумма по комнатам равна количеству строки, остаток округления на последней комнате.
4. Цены. Ожидание: `payrollBasePrice` = цена из листа работника, `clientUnitPrice` = цена строки сметы.
5. Начисления зарплаты. Ожидание: ни одного начисления не создано.
6. Строка, которую не удалось сопоставить. Ожидание: в отчёте `workerLineUnmatched` с именем работника.

---

## Группа 8. Материалы, платежи, поставки

### TC-MAT-01 (A) Закупки `noakowskiego16.xlsx`
1. Список закупок проекта. Ожидание: один документ на строку с брутто > 0; шапки и итоги пропущены.
2. Поля. Ожидание: поставщик = `Sklep / Magazyn`, дата = `Data`, сумма = брутто, одна строка с описанием.
3. Сумма. Ожидание: равна итогу вкладки в пределах допуска (чекпоинт `totalMatchesSheet`).
4. Файл-источник. Ожидание: у закупки со ссылкой на Drive есть файл в нашем хранилище; в stub это PNG 1×1, ссылка Drive в закупке не используется.
5. Один файл Drive в двух строках. Ожидание: файл скопирован один раз (счётчик `filesCopied`), оба документа ссылаются на один объект.
6. Строка без даты. Ожидание: дата начала проекта и `purchaseWithoutDate`.
7. Строка без ссылки. Ожидание: документ без файла.
8. OCR. Ожидание: документы в финальном статусе, в очередь OCR не попали.

### TC-MAT-02 (A) Чужая или недоступная ссылка
1. Ссылка не на хост Google (`https://example.com/x.pdf`). Ожидание: файл не скачивался, `purchaseLinkRejected`.
2. Ссылка на недоступный файл (в stub такой нет; кейс покрыт `DriveFileCopierTest`). Ожидание: закупка без файла, `purchaseFileCopyFailed`.

### TC-PAY-01 (A) Платежи `noakowskiego16.xlsx`
1. График платежей. Ожидание: транши по строкам `PŁATNOŚCI` с суммами.
2. Строки `Zapłacone = TRUE`. Ожидание: по каждой платёж с датой `Data wystawienia`, привязанный к траншу (`paidMarked`).
3. Строки в евро, мебель, текст. Ожидание: пропущены, в отчёте `paymentRowSkipped` с листом и строкой.
4. Суммы траншей и платежей совпадают с `Rozliczenie` (`totalsMatchSummary`).

### TC-PAY-02 (A) `lok254.xlsx`: план в процентах
1. Ожидание: транши с процентами плана, оплаченные отмечены, неоплаченные (например `Faktura #5`) остаются неоплаченными.

### TC-DEL-01 (A) Поставки
1. `lok254.xlsx`, заказы `Zamówienie 1..11`. Ожидание: заявка на закупку на заказ; статусы: `Dostarczone` → принято, `Zamowione` → заказано, `Rezygnacja` → отменено, пусто/`Nowe`/`Oczekuje akceptacji` → запланировано; неизвестный статус → `deliveryStatusUnknown`.
2. Количество `4.5m2 +zapas`. Ожидание: 4.5, `+zapas` в заметке.
3. Количество или цена `хз`. Ожидание: количество 1, `deliveryQuantityUnparsed`.
4. `noakowskiego16.xlsx` (раскладка B). Ожидание: позиции по заголовкам столбцов.
5. Ссылки магазинов сохранены как в файле; складских движений и приёмки нет.

---

## Группа 9. Отчёт, ревью, уведомления, i18n

### TC-RPT-01 (A) Отчёт
1. `GET /api/projects/{id}/import/gdrive/report`. Ожидание: `jobId`, `projectId`, `fileName`, `sections` с `validators`, `checkpoints`, `lists`, `parseMethod`; списки с `sheet` и `row`.
2. Отчёт во время работы job. Ожидание: `review` отсутствует (строится по окончании).
3. Безопасность. Ожидание: нет токенов Drive, нет текстов ячеек длиннее лимита.

### TC-REV-01 (A) Чекпоинты и счёт
Setup: импорт `noakowskiego16.xlsx`. Teardown: удалить проект.
1. `review.checkpoints`. Ожидание: все чекпоинты всех 11 разделов (включая прошедшие), у каждого `code`, `section`, `result` (`PASSED`/`WARNED`/`FAILED`/`SKIPPED`), `passed`, `total`.
2. `review.score`. Ожидание: `itemsTotal` = сумма `total` по разделам, `itemsSucceeded` = сумма `succeeded`, `itemsWarned`, `itemsSkipped`, `itemsFailed` аналогично; `checkpointsPassed ≤ checkpointsTotal`.
3. `review.moneyChecks`. Ожидание: коды `estimateTotal`, `annexTotal`, `paymentsTotal`, `purchasesTotal`; у каждой `expected`, `actual`, `difference`.

### TC-REV-02 (A) Пронумерованные проблемы
1. Импорт `defects.xlsx` (неизвестная работа в двух строках, анекс с суммой без флага, платёж в евро). Ожидание: `review.problems` содержит три группы, `no` = 1, 2, 3 без пропусков.
2. Порядок. Ожидание: `ERROR` раньше `WARNING`; внутри группы по порядку разделов, затем по сумме влияния.
3. Группировка. Ожидание: две строки неизвестной работы объединены в одну проблему с двумя `rows` и суммой в `impact.amount`.
4. У каждой проблемы есть `actionCode`.
5. Более 50 проблем (фикстура с массовыми расхождениями; без неё — `ProblemGrouperPropertyTest`). Ожидание: 50 записей, последняя `moreProblems`.

### TC-REV-03 (A) Вердикты
1. Образец без дефектов. Ожидание: `SUCCESS`.
2. Только предупреждения (закупка без даты). Ожидание: `SUCCESS_WITH_WARNINGS`.
3. Один раздел `FAILED` или не сошлась денежная сверка при завершённой смете. Ожидание: `PARTIAL`.
4. Сбой `Oferta` (`broken-oferta.xlsx`). Ожидание: `FAILED`.
5. Отмена. Ожидание: `CANCELLED`.

### TC-REV-04 (A) Ревью без AI
1. Повторный `GET report` с отключённым AI. Ожидание: ревью то же, вызовов модели нет (ревью строится без AI).

### TC-NOT-01 (A) Уведомления
1. Успех. Ожидание: инициатору создано уведомление типа `notification.gdriveImport.completed`, ссылка на проект.
2. Сбой. Ожидание: `notification.gdriveImport.failed`.
3. Отмена. Ожидание: уведомления нет.
4. Повторный вызов терминатора не дублирует уведомление (`GdriveImportNotificationEmitterTest`).
5. Текст в колокольчике на RU и PL (B): ключи `notification.gdriveImport.completed` и `notification.gdriveImport.failed` есть в `ru.json` и `pl.json` (проверено в задаче 8); сверить текст в колокольчике на обоих языках.

### TC-RPT-02 (B) Диалог отчёта
Компонент: `GdriveImportReportDialog`, открывается из `ProjectImportBanner` кнопкой «Открыть отчёт».
1. После импорта `noakowskiego16.xlsx` нажать «Открыть отчёт». Ожидание: сверху вердикт и счёт («X из Y элементов…», «N из M чекпоинтов»), таблица чекпоинтов с ожидаемым и фактическим значением, пронумерованные проблемы с переведёнными советами, денежные сверки, валидаторы, разделы с бейджем «Скрипт»/«AI».
2. Для импорта без проблем. Ожидание: сообщение об отсутствии проблем.
3. PL и RU. Ожидание: для каждого кода отчёта, проблемы и совета есть перевод.

### TC-I18N-01 (A) Паритет RU/PL
1. Сверить ключи `gdriveImport.*` в `foremen-frontend/src/locales/ru.json` и `pl.json` (скриптом сравнения наборов ключей) и сообщения `error.gdrive*` и `error.gdriveImport*` в `messages_ru.properties` и польском файле сообщений. Ожидание: наборы совпадают, пустых значений нет.

### TC-SEC-04 (A) Безопасность
1. Менеджер без доступа к проекту. Ожидание: см. TC-JOB-07.
2. Книга с внешними ссылками и макросами. Ожидание: внешние ссылки не загружаются, макросы не выполняются (проверяется `ScriptRunnerTest`).
3. Логи backend после прогона. Ожидание: нет содержимого ячеек и токенов.

---

## Регрессия

Setup: чистый стек, токен MANAGER, `run-id`. Teardown: удалить созданные проекты.

### TC-REG-01 (A) Ручное создание проекта
1. `POST /api/projects` без импорта. Ожидание: проект создан как раньше, `GET …/import/gdrive/current` отвечает 404 `error.gdriveImport.notFound`, правки не блокируются.

### TC-REG-02 (A) Блокировка не остаётся
1. Для исходов успех, сбой, отмена, перезапуск с sweep выполнить правку проекта. Ожидание: правка проходит, 409 `error.gdriveImport.locked` не возвращается.

### TC-REG-03 (A) Анексы и зарплата на импортированном проекте
1. Создать новый анекс вручную. Ожидание: создаётся открытый анекс со следующим `seqNo`.
2. Утвердить импортированный отчёт о работе. Ожидание: начисление зарплаты создаётся как для обычного отчёта.

### TC-REG-04 (A) Пользователи
1. Список пользователей. Ожидание: импортированные работники видны с признаком `imported`, приглашений не получали; остальные пользователи не изменены.

### TC-REG-05 (B) Ручное создание проекта в UI
1. Создать проект вручную через форму. Ожидание: поведение прежнее, переключатель по умолчанию «Вручную».

### TC-REG-06 (A) Смежные функции: AI-смета (FOR-05-04)
1. «Создать смету» по чертежу на новом проекте. Ожидание: поведение не изменилось; на проекте с активным импортом действие отклонено 409 `error.gdriveImport.locked`.

---

## Шаблон MD-отчёта прогона

Run-id: `<yyyyMMddHHmmss>`. Дата: `<дата>`. Стенд: `docker compose`, профиль `docker`, stub Drive и stub AI. Стратегия повторяемости: генератор имён проектов `IMP-{run-id}-…` + teardown (удаление проектов и импортированных пользователей после терминального статуса job).

### Таблица шагов

| # | Тест-кейс | Шаг | Запрос/Действие | Ожидание | Факт | Статус |
|---|-----------|-----|-----------------|----------|------|--------|
| 1 | TC-DRV-01 | 1 | GET /api/gdrive/files | 200, items с `stub-…`, serviceAccountEmail | | |
| 2 | TC-JOB-01 | 1 | POST /api/projects/import/gdrive | 200 + projectId, jobId | | |
| 3 | TC-JOB-01 | 3 | GET …/current до терминального статуса | COMPLETED / COMPLETED_WITH_WARNINGS | | |
| 4 | TC-JOB-04 | 1 | PUT /api/projects/{id} во время импорта | 409 error.gdriveImport.locked | | |

Статусы: ✅ пройден, ❌ провален, ⏭ пропущен, ⛔ заблокирован (нет фикстуры или окружения), 📎 покрыто тестами (не воспроизводится в docker).

### Сводка по разделам импорта

| Файл | Раздел | Статус | Стадия | done / total | Предупреждения | Пропущено | Ошибки | Метод разбора |
|------|--------|--------|--------|--------------|----------------|-----------|--------|---------------|
| noakowskiego16.xlsx | ROOMS | | | | | | | |

### Сводка ревью

| Файл | Вердикт | Элементов (успешно / всего) | Чекпоинтов (пройдено / всего) | Проблем |
|------|---------|-----------------------------|-------------------------------|---------|
| noakowskiego16.xlsx | | | | |

Итог: X пройдено / Y провалено / Z пропущено / W заблокировано / V покрыто тестами. Run-id: `<…>`. Стратегия повторяемости: `<генератор + teardown>`.
