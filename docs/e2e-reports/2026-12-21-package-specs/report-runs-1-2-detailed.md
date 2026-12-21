# E2E-отчёт: FOR-05-15 (пакетная смета) и FOR-11-08 (закупка пакетных материалов)

| Параметр | Значение |
|---|---|
| Дата | 2026-12-21 (прогон 1 и прогон 2) |
| Run-id | прогон 1: `1797881753`; прогон 2: `1797885349` |
| Стек | локальный Docker: frontend `http://localhost:3000`, backend `:8080` (профиль `docker`). Перед прогоном 2 стек пересобран с исправлениями D1–D5, во время прогона не пересобирался |
| Пользователи | ADMIN `cto+1@loaders.dev`; клиент `client+1797885349@example.com` (вход по OTP, код прочитан из таблицы `otp_tokens`) |
| Способ | только браузер (Playwright MCP, отдельный browser context для клиента). Вне браузера: чтение OTP из БД и чтение файлов |
| Стратегия повторяемости | генератор (имена проектов и e-mail клиентов с run-id), чистка не нужна |

Проекты прогона 2:

| Проект | id | Клиент | Назначение |
|---|---|---|---|
| `E2E-PKG-1797885349` | 11725 | `client+1797885349@example.com` | основной пакетный проект: «Łazienka» 30 м², пакет «Norma (COMFORT)», ручная работа 7.08 с плиткой, повторное «Zastosuj pakiet» → разбиение 20 + 10 м². Переведён в `ACTIVE` |
| `E2E-NOPKG-1797885349` | 11727 | `client+1797885349-2@example.com` | TC-03 (снятие пакета), регресс без пакета, затем `ACTIVE` (FOR-11-08 TC-R1) и `COMPLETED` (FOR-05-15 TC-05 шаг 3) |
| `E2E-PKG2-1797885349` | 11728 | `client+1797885349-3@example.com` | вспомогательный пакетный проект: выбор материала в оферте до `ACTIVE` (TC-04 шаги 2–3, TC-07 шаг 2), проформа (FOR-11-08 TC-07) |
| `E2E-PKG-1797881753` (прогон 1) | 11722 | — | только FOR-11-08 TC-R2: проект, синхронизированный до исправлений |

Справочники в прогоне 2 не менялись. Изменение из прогона 1 (`Własna ilość` = 20 у «płytka podłogowa» в Norma, группа «Płytki Ściany») использовано повторно и по-прежнему не откачено.

## Итог прогона 2

| Спека | ✅ Пройдено | ❌ Провалено | ⏭ Пропущено | ⛔ Заблокировано | Всего |
|---|---|---|---|---|---|
| FOR-05-15 | 8 (TC-01, 02, 03, 06, 09, 10, R1, R2) | 4 (TC-04, 05, 07, 08) | 0 | 0 | 12 |
| FOR-11-08 | 4 (TC-01, 02, R1, R2) | 1 (TC-08) | 0 | 5 (TC-03 … TC-07) | 10 |

Сравнение с прогоном 1: FOR-05-15 — 3 ✅ / 3 ❌ / 6 ⛔ → 8 ✅ / 4 ❌ / 0 ⛔; FOR-11-08 — 2 ✅ / 1 ❌ / 1 ⏭ / 6 ⛔ → 4 ✅ / 1 ❌ / 5 ⛔. D1, D2, D3 и D5 исправлены, вход клиентом работает (D4 обойдён чтением OTP). Клиентские шаги теперь выполняются, и они выявили новые дефекты в согласовании: клиент не может открыть каталог в оферте (N1), выбор при `ACTIVE` попадает не в ту позицию или отклоняется (N2, N3), а позиция `PACKAGE` не доходит до `ACCEPTED` ни одним путём (N4). Из-за N4 всё финансирование FOR-11-08 (TC-03 … TC-06) по-прежнему заблокировано. TC-07 FOR-11-08 заблокирован окружением: генерация PDF проформы отвечает 502.

![](screenshots/R2-FOR0515-TC02-1-tile-split-20-10.png)

## FOR-05-15 — пакетная смета и согласование материалов (прогон 2)

| # | Тест-кейс | Шаг | Действие | Ожидание | Факт | Статус | Скриншот |
|---|---|---|---|---|---|---|---|
| 1 | TC-01 | 1 | 11725: «Norma (COMFORT)» → «Zastosuj pakiet» → «Zapisz» | Признак пакета, сумма = ставка × площадь | «Pakiet zastosowany: Norma (COMFORT)», 587,08 × 30,00 = 17 612,40 | ✅ | [TC01-1](screenshots/R2-FOR0515-TC01-1-package-header.png) |
| 2 | TC-01 | 2 | Строки работ-членов пакета | Метка «Pakiet» | Метка «Pakiet» у 7.01, 7.02, 7.09, 7.14 и др. | ✅ | [TC01-2](screenshots/R2-FOR0515-TC01-2-badge-vs-manual.png) |
| 3 | TC-01 | 3 | Вручную 7.08 после применения пакета | Без метки, цена каталога | 7.08 без метки, 214,50 × 30 = 6 435,00; «Roboty poza pakietem 6 435,00», «Razem netto z pakietem 24 047,40» | ✅ | [TC02-1](screenshots/R2-FOR0515-TC02-1-cell-708.png) |
| 4 | TC-01 | 4 | Клиент открывает оферту «Offer 2» (снимок) | Пакетные строки 0, ручная с ценой, итог = пакет + ручные | Netto 24 047,40 = 17 612,40 + 6 435,00; у пакетных работ «Pakiet — —», 7.09 «0,00», 7.08 «6 435,00» | ✅ | [TC01-4](screenshots/R2-FOR0515-TC01-4-client-snapshot.png) |
| 5 | TC-02 | 1 | Ячейка 7.08 после повторного «Zastosuj pakiet» | 20 м² «Z pakietu» + 10 м² с ценой | Две строки «płytka podłogowa»: 20 м² «Z pakietu» и 10 м² с «Zakres cen: 387,00 – 2 106,70». Всего 30 м² (в прогоне 1 было 20 + 32) | ✅ | [TC02-1b](screenshots/R2-FOR0515-TC02-1-tile-split-20-10.png) |
| 6 | TC-02 | 2 | Вилка цен (ADMIN) | Вилка только у сверхпакетной строки | «Zakres cen» только у строки 10 м², у строки «Z pakietu» вилки нет | ✅ | [TC02-1b](screenshots/R2-FOR0515-TC02-1-tile-split-20-10.png) |
| 7 | TC-02 | 3 | Клиент открывает оферту | Вилки нет | В тексте страницы клиента нет «Zakres cen» | ✅ | [TC04-0](screenshots/R2-FOR0515-TC04-0-client-offer-pkg-row.png) |
| 8 | TC-03 | 1 | 11727: применить, сохранить, «Usuń pakiet», сохранить, перезагрузить | Признак снят, все строки с ценой, меток нет | Шапки пакета нет, меток «Pakiet» 0 (все категории раскрыты), «Roboty razem 4 840,00». Нетронутые пакетные ячейки удалены (так задумано в `removePackage`) | ✅ | [TC03-0](screenshots/R2-FOR0515-TC03-0-applied.png), [TC03-1](screenshots/R2-FOR0515-TC03-1-removed.png) |
| 9 | TC-04 | 1 | Клиент (OFFERED): «Wybierz materiał z pakietu» у пакетной «płytka podłogowa» | Каталог типа без цен | «Brak dostępu do listy». `GET /api/finishing-materials?page=0&size=20&sort=model%2Casc&query=type.id%3D%3D37` → **403** `error.access.denied`. Сортировка уже `model,asc`: D1 исправлен, но клиенту каталог закрыт | ❌ N1 | [TC04-1](screenshots/R2-FOR0515-TC04-1-picker-403.png) |
| 10 | TC-04 | 1b | Тот же список под ADMIN (пакетный проект) | Каталог типа без цен | 200, 20 позиций «płytka podłogowa», цен в пунктах нет | ✅ | [TC04-1c](screenshots/R2-FOR0515-TC04-1c-admin-pkg-picker.png) |
| 11 | TC-04 | 2 | 11728 (DRAFT), под ADMIN: «Przycisk» → «Grohe Arena Cosmopolitan» (товар с тегом Norma) | Согласовано, 0, метка «Pakiet» | `quote` → `{"overPackage":false,"surcharge":0}`, `choose-concrete` 200; строка «Przycisk · Pakiet · Grohe Arena…», `data-package=true`, Netto 17 612,40 без изменений | ✅ (ADMIN вместо клиента) | [TC04-2](screenshots/R2-FOR0515-TC04-2-draft-pkg-choice.png) |
| 12 | TC-04 | 3 | 11728: «Miska WC» → товар вне пакета | Диалог «доплата X», после подтверждения строка сверх пакета с ценой | Диалог «Inny materiał (z dopłatą)… Dopłata: 1 299,99», после «Potwierdź wybór»: «Miska WC · Poza pakietem · 1 299,99 · Cersanit Zen…», `data-package=false`. Netto оферты осталось 17 612,40 (см. N8) | ✅ | [TC04-3a](screenshots/R2-FOR0515-TC04-3-surcharge-dialog.png), [TC04-3b](screenshots/R2-FOR0515-TC04-3-over-package-row.png) |
| 13 | TC-05 | 1 | Выбор в DRAFT / READY_TO_OFFER / APPROVED | 200 | DRAFT: 200 (строки 11–12). READY_TO_OFFER и APPROVED в форме проекта не выставить (есть только Szkic/Aktywny/Wstrzymany/Zakończony/Anulowany) | ⏭ (частично) | — |
| 14 | TC-05 | 2 | 11725 `ACTIVE`, под ADMIN: пакетная «płytka podłogowa» (20 м²) → Tubądzin Cielo e Terra Beige (тег Norma) | Материал попадает в позицию `PACKAGE` 20 м², она `ACCEPTED` | `quote` → `overPackage:false`, `choose-concrete` 200. Но материал и `ACCEPTED` получила позиция **AGREED 10 м²** (7571), а позиция `PACKAGE` 20 м² (7572) осталась «Zaplanowano / материал не выбран» | ❌ N2 | [TC05-2](screenshots/R2-FOR0515-TC05-2-wrong-position-accepted.png) |
| 15 | TC-05 | 2b | 11725 `ACTIVE`: «Przycisk» (только пакет) → Grohe Arena Cosmopolitan | Позиция `PACKAGE` → `ACCEPTED` | `choose-concrete` → **409** `error.position.illegal.transition`; toast «Nie udało się wczytać oferty.» | ❌ N3, N7 | [TC05-2b](screenshots/R2-FOR0515-TC05-2b-pkg-only-409.png) |
| 16 | TC-05 | 3 | 11727 → «Zakończony», выбор материала в оферте | 409 `error.approval.outsideWindow` | 409 `error.approval.outsideWindow` («Zatwierdzanie materiałów nie jest dostępne na tym etapie projektu.»), но на экране toast «Nie udało się wczytać oferty.» | ✅ (бэкенд) / N7 | [TC05-3](screenshots/R2-FOR0515-TC05-3-completed-409.png) |
| 17 | TC-06 | 1 | Клиент: список отделки в оферте | Строительных материалов нет | 19 типов, нет Hydroizolacja, Narzędzie diamentowe, Taśma uszczelniająca (в ячейке 7.08 они «Budowlane»). «Silikon» в списке есть; в UI нельзя различить одноимённые типы отделки и стройки | ✅ (с оговоркой) | [TC04-0](screenshots/R2-FOR0515-TC04-0-client-offer-pkg-row.png) |
| 18 | TC-07 | 1 | Клиент в `OFFERED`: `/projects/11725/positionApprovals` | Страница согласования доступна | Редирект на `/projects/11725/rooms`; у клиента вкладки только «Pomieszczenia, Oferty, Harmonogram, Podpisanie dokumentów». Вкладка «Zatwierdzanie pozycji» появилась только после `ACTIVE` | ❌ N5 | [TC07-1](screenshots/R2-FOR0515-TC07-1-client-approvals.png), [TC07-2](screenshots/R2-FOR0515-TC07-2-client-approvals-active.png) |
| 19 | TC-07 | 2 | 11728: согласованные строки (Przycisk в пакете, Miska WC сверх пакета) → `ACTIVE`, синхронизация | Согласованные строки → `ACCEPTED` с выбранным материалом | Miska WC: `AGREED / ACCEPTED`, Cersanit Zen ✅. Przycisk: `PACKAGE / PLANNED` с Grohe Arena — **не** `ACCEPTED` | ❌ N4 | [TC07-2s](screenshots/R2-FOR0515-TC07-2-sync-after-active.png) |
| 20 | TC-08 | 1 | Клиент: ИИ-импорт по ссылке lazienkaplus.pl (плитка Tubądzin Beige) | Материал создан с типом «Плитка» | `POST /api/project-materials/ai/import-client` 200, диалог «Co zrobić z materiałem? Cielo e Terra Beige Mat płytka podłogowa…» | ✅ | [TC08-2](screenshots/R2-FOR0515-TC08-2-ai-sheet.png) |
| 21 | TC-08 | 2 | Выбор результата | «Заменить» и «Добавить как согласованный» | Кнопки «Zamień materiał z listy» и «Dodaj jako zatwierdzony» | ✅ | [TC08-2](screenshots/R2-FOR0515-TC08-2-ai-sheet.png) |
| 22 | TC-08 | 3 | «Zamień materiał z listy» | Позиция `ACCEPTED` с новым материалом, история | Список позиций не показан, сразу `POST /api/project-materials/3548/apply` → **409** `error.purchasePosition.variant.stageNotAllowed` («Na tym etapie zamiana wymaga ponownej akceptacji klienta.»). Сообщения на экране нет. Единственная позиция того же типа — `AGREED / ACCEPTED` 7571 (`PACKAGE` в цели не входит) | ❌ N6 | [TC08-3](screenshots/R2-FOR0515-TC08-3-replace-candidates.png) |
| 23 | TC-08 | 4 | Колокольчик менеджера | «Клиент заменил…» | Замена не прошла | ⛔ | — |
| 24 | TC-09 | 1–2 | «Dodaj jako zatwierdzony», планировщик ADMIN | Позиция `AGREED`, `ACCEPTED`, CLIENT_AI, готова к проформе | `apply` 200 `{"mode":"ADD","kind":"POSITION","targetId":7600}`; в планировщике «Cielo e Terra Beige… 1 м² · Lazienkaplus.pl · Zaakceptowano · Do proformy» | ✅ | [TC09-2](screenshots/R2-FOR0515-TC09-2-planner.png) |
| 25 | TC-09 | 3 | Колокольчик менеджера | «Клиент добавил согласованный материал: …» | У ADMIN уведомления нет, в «Dziennik dostarczania powiadomień» записи тоже нет. В команде проекта нет менеджера, ADMIN, по всей видимости, не получатель | ⛔ (данные) | [TC09-3](screenshots/R2-FOR0515-TC09-3-bell.png) |
| 26 | TC-10 | 1 | ИИ-импорт товара без совпадения типа (ссылка привела к «CTLS szynoprzewód 200 cm») | Только «Добавить как согласованный» | «Brak materiału tego typu na liście», кнопка только «Dodaj jako zatwierdzony» | ✅ | [TC08-1](screenshots/R2-FOR0515-TC08-1-ai-import.png) |
| 27 | TC-10 | 2 | `apply {REPLACE, targetId другого типа}` → 422 | 422 `typeMismatch` | Из UI не вызвать: «Zamień» предлагается только при совпадении типа | ⏭ | — |
| 28 | TC-R1 | 1 | 11727 без пакета: оферта | Все строки с ценой, меток нет, итог как раньше | «Pakiet nie wybrany», Netto 4 840,00 = «Robocizna 4 840,00». 22 строки отделки: 0 `data-package=true`, 0 надписей «Poza pakietem», подпись выбора «Wybierz materiał» | ✅ (D5 исправлен) | [TC-R1](screenshots/R2-FOR0515-TC-R1-1-nopkg-offer.png) |
| 29 | TC-R2 | 1 | 11725 → «Marża» | Маржа по каталогу, пакетные строки не обнулены | План: Przychód 35 812,00, Koszt 14 320,00, Marża 21 492,00 · 60 %. Пакетная «Zabezpieczenie…» 298,50 / 120,00 / 178,50 (59,8 %) | ✅ | [TC-R2](screenshots/R2-FOR0515-TC-R2-1-margins.png) |

![](screenshots/R2-FOR0515-TC04-1-picker-403.png)
![](screenshots/R2-FOR0515-TC05-2-wrong-position-accepted.png)

## FOR-11-08 — закупка пакетных материалов (прогон 2)

| # | Тест-кейс | Шаг | Действие | Ожидание | Факт | Статус | Скриншот |
|---|---|---|---|---|---|---|---|
| 1 | TC-01 | 1 | 11725 → `ACTIVE`, `/deliveries?project=11725` | `PACKAGE` 20 м² + `AGREED` 10 м² | «płytka podłogowa» 20 м² с меткой «Pakiet» и 10 м² без метки. Позиции только из пакета (Przycisk, Stelaż, Miska WC, Brodzik, Umywalka, Bateria) — с меткой «Pakiet». «płytka ścienna» 28 м² «Pakiet» + 2 м². Всего 21 позиция | ✅ (D2, D3 исправлены) | [TC01-0](screenshots/R2-FOR1108-TC01-0-deliveries.png) |
| 2 | TC-01 | 2 | «Odśwież z kosztorysu» | Новых позиций нет | «Z kosztorysu: nowe 0, zaktualizowane 0, bez zmian 21, oznaczone 0» | ✅ | [TC01-2](screenshots/R2-FOR1108-TC01-2-resync.png) |
| 3 | TC-02 | 1 | Позиция `PACKAGE` в `PLANNED`: действия | Нет «Opłać z wpłat…» и «Wyślij do zakupu» | Кнопка «Wybierz materiał», меню «Zaproponuj wybór z pakietu», «Historia decyzji». Финансирования и отправки закупщику нет | ✅ | [TC02-1](screenshots/R2-FOR1108-TC02-1-pkg-actions.png) |
| 4 | TC-02 | 2 | `fund-from-works` → 409 | 409 `notEligible` | Только API; в UI действия нет, планировщик отдаёт `allowedActions = [EDIT, DELETE, CANCEL, REPLACE_VARIANT]` | ⏭ (шаг) | — |
| 5 | TC-03 | 0 | Подготовка `PACKAGE` в `ACCEPTED`: «Zaproponuj wybór z pakietu» (две плитки Tubądzin) → клиент «Wybierz tę opcję» → «Akceptuję» | Позиция `ACCEPTED` | `send-choice` 200, `POST /api/position-approvals/client/rounds/3263/accept` 204. В «Historia uzgodnień» стоит «Wybór z pakietu — Zaakceptowana … klient», но позиция 7572 осталась `PACKAGE / PLANNED` («Zaplanowano»), `allowedActions` без `FUND_FROM_WORKS`, «Wyślij do uzgodnienia» неактивна. Другие пути тоже не дают `ACCEPTED` (TC-05/TC-07 FOR-05-15, N2–N4) | ⛔ N4 | [TC03-1](screenshots/R2-FOR1108-TC03-1-proposed.png), [TC08-1](screenshots/R2-FOR1108-TC08-1-client-approvals.png), [TC03-2](screenshots/R2-FOR1108-TC03-2-accepted-actions.png) |
| 6 | TC-03 | 1–2, 4 | Диалог финансирования, подтверждение, колокольчик | Цифры бюджета, `WITH_BUYER`, уведомление | Действия финансирования нет (N4). Транш WORKS и приёмку работ не создавали: без доступного действия их не проверить | ⛔ | — |
| 7 | TC-03 | 3 | Карточка пакетной позиции 7572 (персонал) | «Pakiet», «Cena katalogowa», разница с ценой закупки | «Zaplanowano · Pakiet», «Cena katalogowa 3160,60 / 158,03», история «Wybór z pakietu — Zaakceptowana». Строки разницы нет: нет цены закупки | ✅ (частично) | [TC03-3](screenshots/R2-FOR1108-TC03-3-material-card.png) |
| 8 | TC-04 | 1 | Превышение лимита | 409 `capExceeded` | Нет `ACCEPTED PACKAGE` (N4) | ⛔ | — |
| 9 | TC-05 | 1 | Два параллельных финансирования | Один 200, второй 409 | Нет `ACCEPTED PACKAGE` (N4) | ⛔ | — |
| 10 | TC-06 | 1–2 | Отмена, фактическая цена | Финансирование снято / 90 × 20 | Нет `ACCEPTED PACKAGE` (N4) | ⛔ | — |
| 11 | TC-07 | 1 | 11728: `AGREED / ACCEPTED` «Miska WC» → «Do proformy» → «Utwórz i wystaw» | Позиция `IN_PROFORMA` | Проформа #1388 создана (`POST /api/client-payments/materials` 200), но выставление `POST /api/client-payments/1388/issue` → **502** `error.proforma.pdf.failed` («Nie udało się wygenerować PDF.»), повтор тоже 502. Проформа осталась «Wersja robocza», позиция `ACCEPTED` | ⛔ (окружение: PDF) | [TC07-1](screenshots/R2-FOR1108-TC07-1-proforma-dialog.png), [TC07-1b](screenshots/R2-FOR1108-TC07-1b-proforma-draft-502.png) |
| 12 | TC-07 | 2 | Оплата проформы → `WITH_BUYER` | `WITH_BUYER` | Проформа не выставлена | ⛔ | — |
| 13 | TC-07 | 3 | `PACKAGE` в проформу | Недоступна | У строк `PACKAGE` нет «Do proformy» (только «Wybierz materiał» / «Wyślij do uzgodnienia»); диалог проформы содержит только Miska WC | ✅ (частично) | [TC07-1](screenshots/R2-FOR1108-TC07-1-proforma-dialog.png) |
| 14 | TC-08 | 1 | Клиент: согласование 11725 | У пакетной плитки нет цен и суммы финансирования; у плитки сверх пакета цена показана | Пакетная плитка (20 м², выбор из двух опций и после выбора) показана без цен ✅. Плитки сверх пакета (`AGREED / ACCEPTED` 10 м², 138,76) и позиции CLIENT_AI 7600 в списке клиента нет ни в одном фильтре («Do decyzji», «Zaakceptowane», «Wszystkie») | ❌ N9 | [TC08-1](screenshots/R2-FOR1108-TC08-1-client-approvals.png), [TC08-3](screenshots/R2-FOR1108-TC08-3-client-all.png) |
| 15 | TC-R1 | 1 | 11727 без пакета → `ACTIVE` → /deliveries | Только `AGREED`, финансирования нет | 8 позиций, все `AGREED / PLANNED`, меток «Pakiet» 0, `FUND_FROM_WORKS` нет ни у одной позиции | ✅ | [TC-R1](screenshots/R2-FOR1108-TC-R1-1-nopkg-positions.png) |
| 16 | TC-R2 | 1 | 11722 (синхронизирован в прогоне 1, до исправления) → «Odśwież z kosztorysu» | Старые позиции сохранились, пакетная часть создана | До: 19 `AGREED / PLANNED`. Toast «nowe 9, zaktualizowane 2, bez zmian 10, oznaczone 7». После: все 19 старых id на месте, добавлено 6 `PACKAGE / PLANNED`. Плитка «płytka podłogowa» осталась одной `AGREED` 10 м²: смета 11722 несёт разбиение прогона 1 | ✅ | [TC-R2](screenshots/R2-FOR1108-TC-R2-1-old-project-resync.png) |

![](screenshots/R2-FOR1108-TC03-2-accepted-actions.png)
![](screenshots/R2-FOR1108-TC03-3-material-card.png)

## Статус дефектов прогона 1

| Дефект | Статус | Доказательство |
|---|---|---|
| D1 — выбор материала в оферте 500 (`sort=name,asc`) | Исправлен | Запрос теперь `sort=model%2Casc`; ADMIN получает 200 и 20 позиций ([TC04-1b](screenshots/R2-FOR0515-TC04-1b-admin-picker-200.png), [TC04-1c](screenshots/R2-FOR0515-TC04-1c-admin-pkg-picker.png)). Клиент получает 403, это новый дефект N1 |
| D2 — без выбранного товара нет позиций `PACKAGE` | Исправлен | 11725 без конкретных товаров: 20 м² «Pakiet» + 10 м², 9 позиций `PACKAGE` ([TC01-0](screenshots/R2-FOR1108-TC01-0-deliveries.png)); на старом проекте 11722 ресинхронизация добавила 6 `PACKAGE` |
| D3 — остаток 32 вместо 10 | Исправлен | Ячейка 7.08: 20 «Z pakietu» + 10 м² ([TC02-1b](screenshots/R2-FOR0515-TC02-1-tile-split-20-10.png)); закупка: `PACKAGE` 20 + `AGREED` 10. Пакетная `PACKAGE`-позиция без цены для клиента |
| D4 — OTP клиента недоступен | Обойдён (не код) | Код прочитан из `otp_tokens` по разрешённой команде, вход клиентом работает |
| D5 — пакетные надписи в оферте без пакета | Исправлен | 11727: 0 «Poza pakietem», подпись «Wybierz materiał» ([TC-R1](screenshots/R2-FOR0515-TC-R1-1-nopkg-offer.png)) |

## Новые дефекты

### N1 (high). Клиенту закрыт каталог отделки в оферте: 403
- Шаги: клиент `client+1797885349@example.com` → `/projects/11725/pricing` → «Offer 2» → у пакетной «płytka podłogowa» открыть «Wybierz materiał z pakietu».
- Ожидание: каталог типа без цен (TC-04 шаг 1).
- Факт: «Brak dostępu do listy». `GET /api/finishing-materials?page=0&size=20&sort=model%2Casc&query=type.id%3D%3D37` → 403 `{"message":"Dostęp zabroniony. Brak wymaganych uprawnień.","code":"error.access.denied"}`. Console: `Failed to load resource: 403 @ /api/finishing-materials?...`.
- Доказательство: [TC04-1](screenshots/R2-FOR0515-TC04-1-picker-403.png).
- Слой: backend permissions или frontend. `OfferFinishingChoice.tsx` (`optionsPath="/api/finishing-materials"`, около строки 118) вызывает админский CRUD-эндпоинт, а у роли CLIENT нет `FINISHING_MATERIALS / READ`. Нужен грант для CLIENT (с проверкой, что цены скрыты) или клиентский эндпоинт каталога. Тот же компонент использует `ClientEstimateFinishingList`.

### N2 (high). Выбор при `ACTIVE` на пакетной строке меняет сверхпакетную позицию
- Шаги: 11725 `ACTIVE` → оферта → пакетная «płytka podłogowa» (строка 227573, 20 м²) → «Tubądzin Cielo e Terra Beige Mat… 119,8x59,8» (тег Norma).
- Ожидание: материал и `ACCEPTED` у позиции `PACKAGE` 20 м² (ключ `T:<id>:PKG`).
- Факт: `quote` → `{"overPackage":false,"surcharge":0}`, `choose-concrete` 200. Материал и `ACCEPTED` получила `AGREED` 10 м² (7571, цена 138,76), `PACKAGE` 7572 осталась `PLANNED` без материала.
- Доказательство: [TC05-2](screenshots/R2-FOR0515-TC05-2-wrong-position-accepted.png).
- Слой: backend. `ClientMaterialChoiceService.positionOfRow` (строки 245–258) берёт первую позицию с префиксом `T:<typeId>` и не различает суффикс `:PKG` и флаг `appliedFromPackage` строки.

### N3 (high). Выбор при `ACTIVE` на чисто пакетной строке → 409
- Шаги: 11725 `ACTIVE` → оферта → «Przycisk» (только `PACKAGE`) → «Grohe Arena Cosmopolitan…» (`overPackage:false`).
- Ожидание: позиция `PACKAGE` → `ACCEPTED` (R4.6).
- Факт: `POST /api/offers/3897/finishing/227575/choose-concrete` → 409 `error.position.illegal.transition`.
- Доказательство: [TC05-2b](screenshots/R2-FOR0515-TC05-2b-pkg-only-409.png).
- Слой: backend. `ClientMaterialChoiceService.replaceOnPosition` (строка 229) пропускает только `SourcingPath.AGREED`.

### N4 (high, блокер FOR-11-08 TC-03…TC-06). Позиция `PACKAGE` не доходит до `ACCEPTED`
- Путь А (до `ACTIVE`): 11728 DRAFT, пакетная «Przycisk» согласована в оферте (`overPackage:false`) → `ACTIVE`. Ожидание: `ACCEPTED`. Факт: `PACKAGE / PLANNED` 7581 с выбранным материалом. Сверхпакетная Miska WC при этом `AGREED / ACCEPTED` ([TC07-2s](screenshots/R2-FOR0515-TC07-2-sync-after-active.png)).
- Путь Б (`ACTIVE`): см. N2 и N3.
- Путь В (`ACTIVE`, раунд «Zaproponuj wybór z pakietu»): клиент принял опцию (`rounds/3263/accept` 204), история «Zaakceptowana», позиция 7572 осталась `PLANNED` ([TC03-2](screenshots/R2-FOR1108-TC03-2-accepted-actions.png), [TC03-3](screenshots/R2-FOR1108-TC03-3-material-card.png)).
- Следствие: действия `FUND_FROM_WORKS` нет ни у одной позиции, сценарии финансирования не запустить.
- Слой: backend. По implementation notes FOR-05-15 `EstimateSyncService.create` ставит `ACCEPTED` только для `client_approved` строки с путём `AGREED`. Принятие раунда выбора из пакета для `PACKAGE` возвращает позицию в `PLANNED` (FOR-11-02 / `PositionApprovalService`), хотя дизайн FOR-11-08 предполагает ребро `PACKAGE: PLANNED → ACCEPTED`.

### N5 (medium). Страница согласования клиента недоступна до `ACTIVE`
- Шаги: клиент, проект 11725 в `OFFERED` → `/projects/11725/positionApprovals`.
- Ожидание: страница доступна во всём Approval_Window (R5.1), отделочные строки сметы.
- Факт: редирект на `/projects/11725/rooms`; вкладки клиента «Pomieszczenia, Oferty, Harmonogram, Podpisanie dokumentów». «Zatwierdzanie pozycji» появилась только в `ACTIVE`.
- Доказательство: [TC07-1](screenshots/R2-FOR0515-TC07-1-client-approvals.png), [TC07-2](screenshots/R2-FOR0515-TC07-2-client-approvals-active.png).
- Слой: frontend. Вкладка `positionApprovals` в `workspaceTabs.ts` (около строки 293) имеет `stage: 'execution'`, поэтому до `ACTIVE` её нет.

### N6 (medium). ИИ-замена на `ACCEPTED` позиции → 409 без сообщения
- Шаги: клиент, 11725 `ACTIVE` → «Adres strony produktu» = ссылка на Tubądzin Beige → «Zapisz materiał» → «Zamień materiał z listy».
- Ожидание: выбор позиции, позиция `ACCEPTED` с новым материалом, прежний в истории (TC-08 шаг 3; implementation notes: цели — `AGREED` в `PLANNED / PROPOSED / ACCEPTED`).
- Факт: шаг выбора позиции не показан, `POST /api/project-materials/3548/apply` → 409 `error.purchasePosition.variant.stageNotAllowed`, на экране сообщения нет.
- Доказательство: [TC08-3](screenshots/R2-FOR0515-TC08-3-replace-candidates.png).
- Слой: backend (`PositionVariantService.replace` с `Actor.MANUAL` не разрешает замену на `ACCEPTED`, а кандидаты её включают) и frontend (ошибка не показана).

### N7 (low). Ошибки выбора материала показаны как «Nie udało się wczytać oferty.»
- Шаги: 409 `error.approval.outsideWindow` (11727 COMPLETED) или 409 `error.position.illegal.transition` (N3).
- Ожидание: локализованный текст ошибки («Zatwierdzanie materiałów nie jest dostępne na tym etapie projektu.»).
- Факт: toast «Nie udało się wczytać oferty.».
- Доказательство: [TC05-3](screenshots/R2-FOR0515-TC05-3-completed-409.png).
- Слой: frontend, обработка ошибки мутации в `OfferFinishingChoice`.

### N8 (medium, требует решения). Выбор сверх пакета не меняет итог оферты
- Шаги: 11728, «Miska WC» → Cersanit Zen, «Dopłata: 1 299,99» → «Potwierdź wybór».
- Ожидание (R1.4): итог = пакет + сверхпакетные строки.
- Факт: ответ `choose-concrete` `totalNet 17612.40`, на карточке Netto 17 612,40; строка показывает 1 299,99 отдельно.
- Доказательство: [TC04-3b](screenshots/R2-FOR0515-TC04-3-over-package-row.png).
- Слой: backend. Implementation notes: «Material rows are not part of the offer totals map». Нужно решить, входит ли доплата за материал в итог оферты.

### N9 (low). Клиент не видит сверхпакетные и CLIENT_AI позиции на странице согласования
- Шаги: клиент, 11725 → «Zatwierdzanie pozycji» → «Wszystkie».
- Ожидание (FOR-11-08 TC-08): плитка сверх пакета с ценой.
- Факт: в списке только пакетная позиция 20 м². `AGREED / ACCEPTED` 7571 (138,76) и CLIENT_AI 7600 не показаны.
- Доказательство: [TC08-3](screenshots/R2-FOR1108-TC08-3-client-all.png).
- Слой: frontend / read model клиента (FOR-11-02), вероятно, показывает только позиции с раундом согласования.

### Окружение и наблюдения
- Проформа: `POST /api/client-payments/1388/issue` → 502 `error.proforma.pdf.failed` (локально не работает генерация PDF).
- Почта: в «Dziennik dostarczania powiadomień» отправка e-mail падает с `SMTPSendFailedException 550-5.7.1 Invalid credentials for relay`.
- Уведомления «Klient dodał…» не проверены: в командах тестовых проектов нет менеджера.
- У клиента в шапке проекта виден непереведённый ключ `projects.status.OFFERED`.
- `GET /api/projects/{id}/import/gdrive/current` → 404 при каждом открытии проекта (шум в консоли).
- В пакете Norma у «płytka podłogowa» нет ни одного товара с тегом пакета, кроме Tubądzin Cielo e Terra (Beige/Blu… 119,8x59,8). Все плитки Domino (Blink, Malena, Puntini) помечены «Budżet (START)», поэтому для Norma они «вне пакета» с доплатой.

## Ограничения прогона 2
- Шаги, проверяемые только ответом API (`fund-from-works` 409, `apply` 422), из UI не вызвать: ⏭.
- Выбор материала в оферте на шагах TC-04 (2–3) и TC-05 (2) выполнен под ADMIN: под клиентом каталог закрыт (N1).
- Транш WORKS и приёмка работ не создавались: действие финансирования недоступно из-за N4, поэтому бюджет проверить нечем.
- Проекты не удалялись. 11727 оставлен в статусе «Zakończony».

## Приложение: прогон 1

Run-id `1797881753`, проекты 11722 (`E2E-PKG`), 11723 (`E2E-PKG2`, с конкретными товарами), 11724 (`E2E-NOPKG`). Главный блокер — вход клиентом (D4).

| Спека | ✅ | ❌ | ⏭ | ⛔ | Всего |
|---|---|---|---|---|---|
| FOR-05-15 | 3 (TC-01, TC-03, TC-R2) | 3 (TC-02, TC-04, TC-R1) | 0 | 6 (TC-05 … TC-10) | 12 |
| FOR-11-08 | 2 (TC-02, TC-R1) | 1 (TC-01) | 1 (TC-R2) | 6 (TC-03 … TC-08) | 10 |

| Тест-кейс | Итог прогона 1 | Скриншот |
|---|---|---|
| FOR-05-15 TC-01 | ✅ шапка пакета 17 612,40, метки «Pakiet», ручная 7.08 6 435,00; клиентская часть ⛔ | [TC-01-1](screenshots/FOR05-15-TC-01-1-package-header.png) |
| FOR-05-15 TC-02 | ❌ D3: 20 «Z pakietu» + 32 м² «Ręcznie», на «Materiały» пакетная строка 774,00 | [TC-02-1](screenshots/FOR05-15-TC-02-1-tile-split-dialog.png) |
| FOR-05-15 TC-03 | ✅ после «Usuń pakiet» меток 0, «Roboty razem 17 254,60» | [TC-03-1](screenshots/FOR05-15-TC-03-1-package-removed.png) |
| FOR-05-15 TC-04 | ❌ D1: список висит на «Ładowanie...», `sort=name,asc` → 500 | [TC-04-1](screenshots/FOR05-15-TC-04-1-picker-500-loading.png) |
| FOR-05-15 TC-05 … TC-10 | ⛔ нет входа клиентом (D4) | [S1](screenshots/FOR05-15-S1-client-otp-waiting.png) |
| FOR-05-15 TC-R1 | ❌ D5: «Poza pakietem» у каждой строки оферты без пакета | [TC-R1-1](screenshots/FOR05-15-TC-R1-1-nopkg-offer.png) |
| FOR-05-15 TC-R2 | ✅ маржа по каталогу, пакетная строка 298,50 (+59,97 %) | [TC-R2-1](screenshots/FOR05-15-TC-R2-1-margins.png) |
| FOR-11-08 TC-01 | ❌ D2: 11722 — 19 `AGREED`, плитка одной строкой 30 м²; D3: 11723 — `PACKAGE` 20 + `AGREED` 32 | [TC-01-1](screenshots/FOR11-08-TC-01-1-positions-after-active.png), [TC-01-3](screenshots/FOR11-08-TC-01-3-pkg2-positions.png) |
| FOR-11-08 TC-02 | ✅ у `PACKAGE` в `PLANNED` нет финансирования и отправки закупщику | [TC-02-1](screenshots/FOR11-08-TC-02-1-package-planned-actions.png) |
| FOR-11-08 TC-03 … TC-08 | ⛔ нет `ACCEPTED PACKAGE` и входа клиентом; карточка: «Pakiet», «Cena katalogowa 952,00 / 47,60» | [TC-03-3](screenshots/FOR11-08-TC-03-3-material-card-pakiet-catalog-price.png) |
| FOR-11-08 TC-R1 | ✅ 11724: 9 позиций, 0 меток, 0 действий финансирования | [TC-R1-1](screenshots/FOR11-08-TC-R1-1-nopkg-positions.png) |
| FOR-11-08 TC-R2 | ⏭ не было проекта, синхронизированного до релиза | — |

Дефекты прогона 1 (подробно в истории файла): D1 — 500 в выборе материала (`OfferFinishingChoice` без `sort`); D2 — плейсхолдеры без `:PKG` в синхронизации; D3 — остаток сверх пакета не уменьшался на `maxQty`; D4 — OTP только в БД; D5 — пакетные надписи в оферте без пакета. Статус после исправлений — в разделе «Статус дефектов прогона 1».
