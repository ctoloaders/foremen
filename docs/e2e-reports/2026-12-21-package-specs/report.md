# E2E-отчёт (финальный): FOR-05-15 (пакетная смета) и FOR-11-08 (закупка пакетных материалов)

| Параметр | Значение |
|---|---|
| Даты | 2026-12-21 … 2026-12-22 |
| Run-id | прогон 1: `1797881753`; прогон 2: `1797885349`; прогон 3: `1797890762` |
| Стек | локальный Docker: frontend `http://localhost:3000`, backend `:8080` (профиль `docker`). Прогон 3 идёт на стеке с исправлениями D1–D5 и N1–N11, без пересборки во время прогона |
| Пользователи | ADMIN `cto+1@loaders.dev`; менеджер Marek Nowak (в команде 11729); клиенты `client+1797890762@example.com` (11729) и `client+pkg3-1797890762@example.com` (11730). Вход клиента по OTP, код читался из `otp_tokens` |
| Способ | только браузер (Playwright MCP). Вне браузера: чтение OTP из БД и чтение файлов |
| Стратегия повторяемости | генератор: имена проектов и e-mail клиентов содержат run-id, чистка не нужна |
| Подробности прогонов 1–2 | [report-runs-1-2-detailed.md](report-runs-1-2-detailed.md) (прежний текст отчёта без изменений) |

## Проекты прогона 3
| Проект | id | Клиент | Назначение |
|---|---|---|---|
| `E2E-PKG-1797890762` | 11729 | `client+1797890762@example.com`, менеджер Marek Nowak | основной: пакет «Norma (COMFORT)», разбиение плитки 20 + 10 м², оферта 1 отправлена и принята, `ACTIVE`, транш WORKS 10 000 оплачен |
| `E2E-PKG3-1797890762` | 11730 | `client+pkg3-1797890762@example.com` | перепроверка N11 до `ACTIVE` (оферта `OFFERED`), затем `COMPLETED` для FOR-05-15 TC-05 шаг 3 |
| `E2E-NOPKG-1797890762` | 11731 | нет | FOR-05-15 TC-03 и TC-R1; затем `ACTIVE` (через «Mimo to przekaż do realizacji») для FOR-11-08 TC-R1 |
| `E2E-PKG-1797881753` (прогон 1) | 11722 | — | FOR-11-08 TC-R2 (повторная синхронизация старого проекта) |

## Итог прогона 3
Правило подсчёта: тест-кейс считается ✅, если все шаги, выполнимые из UI, прошли. Шаги без пути в UI отмечены ⏭ в таблицах шагов.

| Спека | ✅ Пройдено | ⚠ С оговоркой | ⏭ Пропущено | ⛔ Заблокировано | ❌ Провалено | Всего |
|---|---|---|---|---|---|---|
| FOR-05-15 | 10 (TC-01, 02, 03, 04, 06, 07, 08, 09, R1, R2) | 2 (TC-05, TC-10: по одному шагу без пути в UI) | 0 | 0 | 0 | 12 |
| FOR-11-08 | 7 (TC-01, 02, 03, 07, 08, R1, R2: TC-07 после прогона 5, N12 закрыт) | 1 (TC-04: блок по лимиту сработал в UI, ответ 409 из UI недостижим) | 2 (TC-05, TC-06) | 0 | 0 | 10 |

Динамика по прогонам:

| Спека | Прогон 1 | Прогон 2 | Прогон 3 |
|---|---|---|---|
| FOR-05-15 | 3 ✅ / 3 ❌ / 6 ⛔ | 8 ✅ / 4 ❌ | 12 ✅ (2 с оговоркой) / 0 ❌ / 0 ⛔ |
| FOR-11-08 | 2 ✅ / 1 ❌ / 1 ⏭ / 6 ⛔ | 4 ✅ / 1 ❌ / 5 ⛔ | 7 ✅ (1 с оговоркой) / 0 ❌ / 2 ⏭ / 1 ⛔; после прогона 4: 8 ✅ (2 с оговоркой) / 0 ❌ / 2 ⏭ / 0 ⛔ |

После прогона 4 N10 закрыт (окружение исправлено). Открыты N12 (у сверхпакетной плитки 10 м² нет цены для клиента, проформа → 409) и N13 (дата наличной оплаты «из будущего» около полуночи). Остаются шаги без пути в UI (статусы `READY_TO_OFFER`/`APPROVED`, ответ 422 при замене, ответ 409 при превышении лимита, параллельные запросы, отмена профинансированной позиции).

## FOR-05-15 — пакетная смета и согласование материалов (прогон 3)
| # | Тест-кейс | Шаг | Действие | Ожидание | Факт | Статус | Скриншот |
|---|---|---|---|---|---|---|---|
| 1 | TC-01 | 1 | 11729: «Norma (COMFORT)» → «Zastosuj pakiet» → «Zapisz» | Признак пакета, сумма = ставка × площадь | 587,08 × 30 = 17 612,40, плашка «Pakiet zastosowany» | ✅ | [TC01-1](screenshots/R3-FOR0515-TC01-1-package-badge.png) |
| 2 | TC-01 | 2 | Строки работ пакета и вручную добавленная 7.08 | Метка «Pakiet» у пакетных, у ручной нет | Метка у пакетных; 7.08 без метки, 6 435,00 | ✅ | [TC01-2](screenshots/R3-FOR0515-TC01-2-badge-vs-manual.png), [TC01-3](screenshots/R3-FOR0515-TC01-3-header-extras.png) |
| 3 | TC-01 | 3 | Клиент открывает оферту | Пакетные работы 0, пакет одной суммой | Пакетные работы без цен, ручная 7.08 = 6 435,00, пакет одной суммой | ✅ | [TC01-4a](screenshots/R3-FOR0515-TC01-4-offer-lump-sum.png), [TC01-4b](screenshots/R3-FOR0515-TC01-4-client-offer-lump-sum-zero-prices.png) |
| 4 | TC-02 | 1 | Повторное «Zastosuj pakiet», ячейка плитки | 20 м² «Z pakietu» + 10 м² с ценой | Две строки: 20 м² «Z pakietu» и 10 м² с диапазоном цен | ✅ | [TC02-1](screenshots/R3-FOR0515-TC02-1-tile-split-20-10.png) |
| 5 | TC-02 | 2–3 | Вилка у ADMIN и у клиента | Вилка только у сверхпакетной строки, клиент её не видит | У клиента вилки цен нет | ✅ | [TC01-4b](screenshots/R3-FOR0515-TC01-4-client-offer-lump-sum-zero-prices.png) |
| 6 | TC-03 | 1 | 11731: применить пакет, сохранить, «Usuń pakiet», сохранить, перезагрузить | Признак снят, все строки с ценой, меток нет | Плашки пакета нет, `data-package=true` 0, «Roboty razem 4 840,00» | ✅ | [TC03-0](screenshots/R3-FOR0515-TC03-0-package-applied.png), [TC03-1](screenshots/R3-FOR0515-TC03-1-package-removed.png) |
| 7 | TC-04 | 1 | Клиент 11729: «Wybierz materiał z pakietu» | Каталог типа без цен | 200, список без цен (N1 исправлен) | ✅ | [TC04-1](screenshots/R3-FOR0515-TC04-1-client-picker-no-prices.png) |
| 8 | TC-04 | 2 | Выбор материала из ассортимента (ADMIN, DRAFT) | Согласовано, 0, метка «Pakiet» | Строка с меткой «Pakiet», итог не изменился | ✅ | [TC04-2](screenshots/R3-FOR0515-TC04-2-pkg-choice-admin.png) |
| 9 | TC-04 | 3 | Материал вне пакета | Диалог «доплата X», затем строка с ценой | «Dopłata: 1 299,99», после подтверждения строка «Poza pakietem». Итог оферты 24 047,40 → 26 241,39 (N8 исправлен) | ✅ | [TC04-3a](screenshots/R3-FOR0515-TC04-3-surcharge-dialog.png), [TC04-3b](screenshots/R3-FOR0515-TC04-3-offer-total-with-surcharge.png) |
| 10 | TC-05 | 1 | Выбор при `READY_TO_OFFER` / `APPROVED` | 200 | В форме проекта есть только Szkic / Aktywny / Wstrzymany / Zakończony / Anulowany | ⏭ | — |
| 11 | TC-05 | 2 | Выбор при `ACTIVE` | Выбор через позицию закупки, `ACCEPTED`, смета не меняется | Позиции `PACKAGE` стали `ACCEPTED` после `ACTIVE` (N2–N4 исправлены) | ✅ | [FOR-11-08 TC01-1](screenshots/R3-FOR1108-TC01-1-positions-after-active.png) |
| 12 | TC-05 | 3 | 11730 в `COMPLETED`, клиент выбирает материал у «Miska WC» | Отказ `error.approval.outsideWindow` | `GET /api/offers/3901/finishing/232937/quote?materialId=118` → 409. Сообщение «Zatwierdzanie materiałów nie jest dostępne na tym etapie projektu.» прочитано из DOM (N7 исправлен). Выбор не сохранился | ✅ | [TC05-3](screenshots/R3-FOR0515-TC05-3-completed-outside-window.png): плашка к моменту снимка скрылась, видно, что «Miska WC» без выбора и проект «Zakończony» |
| 13 | TC-06 | 1 | Клиент открывает оферту | Строительных материалов в списке нет | Только отделочные строки | ✅ | [TC04-1](screenshots/R3-FOR0515-TC04-1-client-picker-no-prices.png) |
| 14 | TC-07 | 1 | Клиент в `OFFERED` открывает «Zatwierdzanie pozycji» | Вкладка доступна до `ACTIVE` (N5) | Вкладка есть, страница открывается | ✅ | [TC07-1](screenshots/R3-FOR0515-TC07-1-client-approvals-before-active.png) |
| 15 | TC-08 | 1–3 | Клиент даёт ссылку на товар → «Zamień materiał z listy» | Выбор позиции, замена, `ACCEPTED` | Лист «Zamień / Dodaj», `apply` 200, позиция `ACCEPTED` (N6 исправлен) | ✅ | [TC08-1](screenshots/R3-FOR0515-TC08-1-ai-replace-or-add-sheet.png), [TC08-3](screenshots/R3-FOR0515-TC08-3-ai-replaced-accepted.png) |
| 16 | TC-08 | 4 | Уведомления менеджера | Менеджеру пришли уведомления | В журнале записи для Marek Nowak | ✅ | [TC08-4](screenshots/R3-FOR0515-TC08-4-manager-notifications-log.png) |
| 17 | TC-09 | — | Сценарий TC-09 | По тест-кейсу | Выполнен без расхождений | ✅ | — |
| 18 | TC-10 | 1 | Товар без совпадения типа | Только «Dodaj jako zatwierdzony» | Лист: «Brak materiału tego typu na liście», единственная кнопка «Dodaj jako zatwierdzony» | ✅ | [TC10-1](screenshots/R3-FOR0515-TC10-1-ai-no-type-match-add-only.png) |
| 19 | TC-10 | 2 | Ответ 422 при замене | 422 | Пути в UI нет (только API) | ⏭ | — |
| 20 | TC-R1 | 1 | 11731 без пакета: оферта | Все строки с ценой, меток нет, итог как раньше | «Pakiet nie wybrany», Netto 4 840,00 = «Robocizna wg ceny efektywnej 4 840,00», «Poza pakietem» 0, `data-package=true` 0, подпись «Wybierz materiał» | ✅ | [TC-R1](screenshots/R3-FOR0515-TC-R1-1-nopkg-offer.png) |
| 21 | TC-R2 | 1 | Вкладка «Marża» на 11729 | Маржа по каталогу | Выручка по работам 35 812,00 | ✅ | [TC-R2](screenshots/R3-FOR0515-TC-R2-1-margins.png) |

## FOR-11-08 — закупка пакетных материалов (прогон 3)
| # | Тест-кейс | Шаг | Действие | Ожидание | Факт | Статус | Скриншот |
|---|---|---|---|---|---|---|---|
| 1 | TC-01 | 1 | 11729 → `ACTIVE` → «Dostawy» | `PACKAGE` 20 + `AGREED` 10 | Позиции созданы | ✅ | [TC01-1](screenshots/R3-FOR1108-TC01-1-positions-after-active.png) |
| 2 | TC-01 | 2 | «Odśwież z kosztorysu» | Новых позиций нет | 0 новых | ✅ | [TC01-2](screenshots/R3-FOR1108-TC01-2-resync-no-new.png) |
| 3 | TC-02 | 1 | `PACKAGE` в `PLANNED` | Нет финансирования и отправки закупщику | Действий нет | ✅ | [TC01-1](screenshots/R3-FOR1108-TC01-1-positions-after-active.png) |
| 4 | Подготовка | — | Транш WORKS 10 000 оплачен | Бюджет для финансирования | Оплачено 10 000 | ✅ | [S2](screenshots/R3-FOR1108-S2-works-tranche-paid.png) |
| 5 | TC-03 | 1 | Диалог «Opłać z wpłat za prace» | Показаны бюджет и лимит | Оплачено за работы 10 000, нераспределено 10 000, лимит 5000, сумма 3160,60 | ✅ | [TC03-1](screenshots/R3-FOR1108-TC03-1-funding-dialog-budget.png) |
| 6 | TC-03 | 2 | Подтвердить оплату | Позиция профинансирована, передана закупщику | Позиция у закупщика (7621/7622, заявка #514) | ✅ | [TC03-2](screenshots/R3-FOR1108-TC03-2-funded-with-buyer.png) |
| 7 | TC-03 | 3 | Карточка у закупщика | «Pakiet» и цена каталога | «Pakiet», «Cena katalogowa 3160,60 / 158,03» | ✅ | [TC03-3](screenshots/R3-FOR1108-TC03-3-buyer-card-pakiet-catalog-price.png) |
| 8 | TC-03 | 4 | Журнал уведомлений | Уведомления отправлены | Записи есть; e-mail не доходит из-за SMTP (окружение) | ✅ | [TC03-4](screenshots/R3-FOR1108-TC03-4-notification-log.png) |
| 9 | TC-03 | 5 | Диалог второй позиции | Остаток по лимиту | Уже 3832,18, сумма 1499,00, «Pozostało» 1167,82 | ✅ (см. расхождения) | [TC03-5](screenshots/R3-FOR1108-TC03-5-funding-dialog-second-position.png) |
| 10 | TC-04 | 1 | Позиция на 1499,00 при остатке 1167,82 | Отказ при превышении лимита | Диалог: «Kwota pozycji przekracza pozostały limit», «Opłać» неактивна. Ответ 409 из UI недостижим | ⚠ | [TC04-1](screenshots/R3-FOR1108-TC04-1-cap-exceeded-dialog.png) |
| 11 | TC-05 | — | Параллельные запросы | Проходит один | Из UI не воспроизвести | ⏭ | — |
| 12 | TC-06 | — | Отмена профинансированной позиции | Возврат в бюджет | В UI нет действия отмены у профинансированной позиции; сквозной путь через заказ не пробовали | ⏭ | — |
| 13 | TC-07 | 1 | Диалог проформы | В списке только `AGREED` | `PACKAGE` не предлагается | ✅ | [TC07-1](screenshots/R3-FOR1108-TC07-1-proforma-dialog-agreed-only.png) |
| 14 | TC-07 | 2 | Выставить проформу | PDF сформирован | Прогон 3: 502 (N10: GCS 400). Прогон 4: проформа выставлена, PDF открывается, оплата → `WITH_BUYER`; для плитки 10 м² — 409 (N12) в прогоне 4; в прогоне 5 N12 исправлен, проформы выставлены (см. «Перепроверка N12 (прогон 5)») | ✅ | [TC07-2](screenshots/R3-FOR1108-TC07-2-issue-502-environment.png), [R4-TC07-3](screenshots/R4-TC07-3-proforma-issued.png) |
| 15 | TC-08 | 1–2 | Клиент: выбор из пакета и «Wszystkie» | У пакета цен нет | Выбор без цен; в «Wszystkie» цен пакета нет | ✅ | [TC08-1](screenshots/R3-FOR1108-TC08-1-client-package-choice-no-prices.png), [TC08-2](screenshots/R3-FOR1108-TC08-2-client-all-no-package-prices.png) |
| 16 | TC-R1 | 1 | 11731 без пакета → `ACTIVE` → «Dostawy» | Только `AGREED`, финансирования нет | 8 позиций «Wymaganie», меток «Pakiet» 0, действий финансирования 0 | ✅ | [TC-R1](screenshots/R3-FOR1108-TC-R1-1-nopkg-positions.png) |
| 17 | TC-R2 | 1 | 11722 → «Odśwież z kosztorysu» | Старые позиции на месте, лишних нет | 28 позиций до и после; на первой странице у 6 позиций метка «Pakiet» (добавлены ресинхронизацией в прогоне 2), 7 помечены «Usunięto z kosztorysu» (смета 11722 несёт разбиение из прогона 1). Повторная синхронизация позиций не добавила | ✅ | [TC-R2](screenshots/R3-FOR1108-TC-R2-1-old-project-resync.png) |

## Ключевые скриншоты
Пакет в смете (бейдж «Pakiet», 587,08 × 30):

![](screenshots/R3-FOR0515-TC01-1-package-badge.png)

Разбиение плитки 20 + 10 м²:

![](screenshots/R3-FOR0515-TC02-1-tile-split-20-10.png)

Оферта клиента: пакет одной суммой, пакетные работы 0:

![](screenshots/R3-FOR0515-TC01-4-client-offer-lump-sum-zero-prices.png)

Выбор материала из пакета клиентом, без цен:

![](screenshots/R3-FOR0515-TC04-1-client-picker-no-prices.png)

Диалог доплаты:

![](screenshots/R3-FOR0515-TC04-3-surcharge-dialog.png)

Страница согласования у клиента до `ACTIVE`:

![](screenshots/R3-FOR0515-TC07-1-client-approvals-before-active.png)

ИИ: «Zamień / Dodaj»:

![](screenshots/R3-FOR0515-TC08-1-ai-replace-or-add-sheet.png)

Диалог финансирования с бюджетом:

![](screenshots/R3-FOR1108-TC03-1-funding-dialog-budget.png)

Превышение лимита:

![](screenshots/R3-FOR1108-TC04-1-cap-exceeded-dialog.png)

Карточка закупщика: «Pakiet» и цена каталога:

![](screenshots/R3-FOR1108-TC03-3-buyer-card-pakiet-catalog-price.png)

Клиент: пакет без цен:

![](screenshots/R3-FOR1108-TC08-2-client-all-no-package-prices.png)

Перепроверка N11 (до `ACTIVE`): выбор материала и результат.

![](screenshots/R3-N11-1-client-choose-before-active.png)

![](screenshots/R3-N11-2-choose-200-row-approved.png)

## Перепроверка N11
Проект 11730 `E2E-PKG3-1797890762` в статусе `OFFERED` (до `ACTIVE`), оферта 3901 отправлена. Клиент `client+pkg3-1797890762@example.com` у строки «Przycisk» выбрал «Geberit Delta przycisk…» (вне пакета, доплата 162,48) и подтвердил диалог. `GET /api/offers/3901/finishing/232935/quote?materialId=105` → 200, затем `POST /api/offers/3901/finishing/232935/choose-concrete` → **200**. Строка показывает выбранный товар и «Poza pakietem 162,48». **N11 исправлен.**

## Перепроверка после обновления кредов (прогон 4)
Дата: 2026-12-22 00:25–00:30 CET (21.12 23:25–23:30 UTC). Стек не пересобирался, backend перезапущен после обновления кредов Google. Пользователь ADMIN `cto+1@loaders.dev`, проект 11729 `E2E-PKG-1797890762` (`ACTIVE`). Только браузер; ошибки сервера прочитаны в `docker compose logs backend`.

| Шаг | Действие | Ожидание | Факт | Статус | Скриншот |
|---|---|---|---|---|---|
| 1 | «Dostawy» → у плитки `AGREED` 10 м² (позиция 7620) «Do proformy» | Диалог «Nowa proforma», доступны только позиции `AGREED` | Диалог открыт. У позиций `PACKAGE` чекбокс неактивен и нет «Do proformy». У плитки «Cena dla klienta» 0,00, в списке позиций «—» | ✅ | [R4-TC07-1](screenshots/R4-TC07-1-proforma-dialog.png) |
| 2 | «Utwórz i wystaw» для плитки 10 м² | Проформа выставлена, позиция `IN_PROFORMA` | `POST /api/client-payments/materials` → 409 `error.proforma.position.noSalePrice`, в диалоге «Pozycja 7 620 nie ma ceny sprzedaży lub stawki VAT.» У позиции нет цены продажи (N12). До PDF и GCS запрос не дошёл | ❌ | [R4-TC07-2](screenshots/R4-TC07-2-issue-409-no-sale-price.png) |
| 3 | «Proformy» → черновик #1391 (позиция `AGREED` «Cersanit Zen miska WC», 1403,99, `IN_PROFORMA` с прогона 3) → «Wystaw klientowi» → «Wystaw proformę» (PDF: polski) | PDF сформирован, проформа выставлена | Проформа PF/2026/001091 «Wystawiona», дата 22.12.2026. В логе генерация PDF без ошибок, 502 нет. **N10 закрыт** | ✅ | [R4-TC07-3](screenshots/R4-TC07-3-proforma-issued.png) |
| 4 | «Pobierz PDF» | PDF открывается | PDF открыт в новой вкладке: PF/2026/001091, 1 позиция, нетто 1299,99, VAT 8 %, брутто 1403,99 PLN | ✅ | [R4-TC07-4](screenshots/R4-TC07-4-pdf-opened.png) |
| 5 | «Zaznacz płatność» → «Gotówka», 1403,99, дата по умолчанию 22.12.2026 | Платёж записан | 400 `error.proforma.cash.paidOnFuture`, «Data płatności nie może być z przyszłości.» Сервер в UTC (21.12), браузер в CET (22.12) (N13) | ⚠ | [R4-TC07-5](screenshots/R4-TC07-5-cash-400-paidOnFuture.png) |
| 6 | Повтор с датой 21.12.2026, заметка «E2E run4 TC-07» | Проформа оплачена | «Opłacona», 1403,99 / 1403,99; «Opłacono 1403,99, Dokumentów: 1» | ✅ | [R4-TC07-6](screenshots/R4-TC07-6-proforma-paid.png) |
| 7 | «Dostawy» и «Tablica zaopatrzeniowca» | Позиция `WITH_BUYER`, на доске закупщика | В «Dostawy» статус «U zakupowca: do zakupu» со ссылкой PF/2026/001091. На доске карточка «Cersanit Zen miska WC… 1 szt. · 1299,99» | ✅ | [R4-TC07-7](screenshots/R4-TC07-7-buyer-board-with-buyer.png) |

Итог прогона 4: путь «проформа → PDF → оплата → `WITH_BUYER`» работает, N10 закрыт. Для плитки 10 м² из тест-кейса проформа не создаётся: у позиции 7620 нет `salePrice`/`saleVatRate` (N12, вероятно код: синхронизация сверхпакетного остатка). В UI цену позиции задать нельзя (в «Więcej działań» только «Zapisz „kupuje sam”» и «Historia decyzji»). TC-07: ⚠ (шаги тест-кейса пройдены на другой позиции `AGREED`, на плитке шаг 1 падает с 409). Тестовые данные: проформа PF/2026/001091 (черновик #1391) оплачена наличными 1403,99, «Kasa glowna (PLN)», 21.12.2026.

## Перепроверка N12 (прогон 5)
Дата: 2026-12-22 00:40–00:46 CET (21.12 23:40–23:46 UTC). Стек не пересобирался. Проект 11729 `E2E-PKG-1797890762` (`ACTIVE`). Клиент `client+1797890762@example.com` (OTP из `otp_tokens`), затем ADMIN `cto+1@loaders.dev`. Только браузер. Исправление действует для НОВЫХ выборов; позиции 7620 и 7639 до замены имели пустую цену.
| Шаг | Действие | Ожидание | Факт | Статус | Скриншот |
|---|---|---|---|---|---|
| 1 | Клиент, «Zatwierdzanie pozycji»: «Adres strony produktu» = ссылка Tubądzin Cielo e Terra Beige Mat → «Zapisz materiał» → «Dodaj jako zatwierdzony» | Новая позиция `AGREED` с ценой для клиента = цена магазина | Лист «Co zrobić z materiałem?», новая позиция 1 м² «Zaakceptowano»: нетто 154,79, VAT 8 %, брутто 167,17 (позиция 7648) | ✅ | [R5-N12-1](screenshots/R5-N12-1-ai-sheet.png), [R5-N12-2](screenshots/R5-N12-2-added-with-price.png) |
| 2 | Тот же импорт → «Zamień materiał z listy» (сверхпакетная плитка 10 м², позиция 7620, `AGREED`) | Цена клиента = цена магазина | Позиция 7620 стала «Cielo e Terra Beige Mat 119,8x59,8 cm», 10 м², нетто 154,79, брутто 167,17, razem 1671,73 | ✅ | [R5-N12-3](screenshots/R5-N12-3-replace-with-price.png) |
| 3 | ADMIN, «Dostawy»: «Do proformy» у позиции 7648 → «Utwórz i wystaw» | Проформа выставлена, нет `noSalePrice` | PF/2026/001092 «Wystawiona», 167,17. В логе backend ошибок нет, PDF сформирован | ✅ | [R5-N12-4](screenshots/R5-N12-4-proforma-create.png), [R5-N12-5](screenshots/R5-N12-5-proforma-issued.png) |
| 4 | «Pobierz PDF» у PF/2026/001092 | PDF открывается | Открылась новая вкладка с PDF (blob) | ✅ | [R5-N12-6](screenshots/R5-N12-6-pdf-opened.png) (снимок списка; вкладка PDF открыта) |
| 5 | «Do proformy» у позиции 7620 (плитка 10 м² из прогона 4) → «Utwórz i wystaw» | Проформа выставлена, нет 409 | PF/2026/001093 «Wystawiona», 1671,73. 409 `noSalePrice` нет | ✅ | [R5-N12-7](screenshots/R5-N12-7-two-proformas.png) |
Итог: **N12 исправлен** для новых выборов. Цена магазина в листе импорта не показывается, поэтому равенство проверено по совпадению цены обеих позиций (154,79 нетто) с ценой в карточке; прямого сравнения с ценой на сайте не было. Новых дефектов нет. В логе при переходе сразу после входа два 500 `Broken pipe` (`/api/procurement/projects`, `/api/purchase-positions/planner`): прерванные запросы при смене страницы, не дефект.
## Статус дефектов
| Дефект | Статус | Доказательство |
|---|---|---|
| D1 — 500 в выборе материала (`sort=name,asc`) | Исправлен | У клиента 200 ([TC04-1](screenshots/R3-FOR0515-TC04-1-client-picker-no-prices.png)) |
| D2 — нет позиций `PACKAGE` в синхронизации | Исправлен | `PACKAGE` + `AGREED` ([TC01-1](screenshots/R3-FOR1108-TC01-1-positions-after-active.png)) |
| D3 — остаток сверх пакета не уменьшался на `maxQty` | Исправлен | 20 «Z pakietu» + 10 м² ([TC02-1](screenshots/R3-FOR0515-TC02-1-tile-split-20-10.png)) |
| D4 — OTP клиента только в БД | Не код: OTP читается из `otp_tokens` разрешённой командой | Вход клиентом в прогонах 2–3 |
| D5 — пакетные надписи в оферте без пакета | Исправлен | 11731: «Poza pakietem» 0 ([TC-R1](screenshots/R3-FOR0515-TC-R1-1-nopkg-offer.png)) |
| N1 — клиенту закрыт каталог (403) | Исправлен | Клиент получает 200 ([TC04-1](screenshots/R3-FOR0515-TC04-1-client-picker-no-prices.png)) |
| N2 — выбор при `ACTIVE` попадает не в ту позицию | Исправлен | `PACKAGE` → `ACCEPTED` в 11729 |
| N3 — выбор при `ACTIVE` на пакетной строке → 409 | Исправлен | То же |
| N4 — `PACKAGE` не доходит до `ACCEPTED` (блокер FOR-11-08) | Исправлен | Финансирование выполнено ([TC03-2](screenshots/R3-FOR1108-TC03-2-funded-with-buyer.png)) |
| N5 — страница согласования недоступна до `ACTIVE` | Исправлен | [TC07-1](screenshots/R3-FOR0515-TC07-1-client-approvals-before-active.png) |
| N6 — ИИ-замена на `ACCEPTED` → 409 без сообщения | Исправлен | `apply` 200, `ACCEPTED` ([TC08-3](screenshots/R3-FOR0515-TC08-3-ai-replaced-accepted.png)) |
| N7 — ошибка выбора как «Nie udało się wczytać oferty.» | Исправлен | При `COMPLETED` показан текст «Zatwierdzanie materiałów nie jest dostępne na tym etapie projektu.» |
| N8 — доплата не входит в итог оферты | Исправлен | Итог 24 047,40 → 26 241,39 ([TC04-3b](screenshots/R3-FOR0515-TC04-3-offer-total-with-surcharge.png)) |
| N9 — клиент не видит сверхпакетные и CLIENT_AI позиции | Отдельно в прогоне 3 не перепроверялся (узкий охват). В «Wszystkie» у клиента цен пакета нет ([TC08-2](screenshots/R3-FOR1108-TC08-2-client-all-no-package-prices.png)) | — |
| N10 — 502 при выставлении проформы (GCS 400) | Закрыт в прогоне 4 (окружение: креды Google обновлены). Проформа PF/2026/001091 выставлена, PDF загружен | [R4-TC07-3](screenshots/R4-TC07-3-proforma-issued.png), [R4-TC07-4](screenshots/R4-TC07-4-pdf-opened.png) |
| N12 — у сверхпакетной позиции `AGREED` плитки 10 м² (позиция 7620) нет цены для клиента: «Utwórz i wystaw» → 409 `error.proforma.position.noSalePrice` | Закрыт (прогон 5): цена клиента берётся из цены магазина при ИИ-импорте; для новых выборов проформы PF/2026/001092 и 001093 выставлены | [R5-N12-5](screenshots/R5-N12-5-proforma-issued.png), [R5-N12-7](screenshots/R5-N12-7-two-proformas.png) |
| N13 — оплата наличными: дата по умолчанию 22.12.2026 (браузер, CET) отклонена как будущая (сервер в UTC, 21.12 23:27) → 400 `error.proforma.cash.paidOnFuture` | Открыт, код, низкий приоритет (часовой пояс). Обход: выбрать 21.12 | [R4-TC07-5](screenshots/R4-TC07-5-cash-400-paidOnFuture.png) |
| N14 — картинки материалов на экране выбора не грузятся (неподписанные CDN-ссылки `imageUrl`/`photoUrl`) | Исправлен (прогон 7): ссылки подписаны (`X-Goog-Signature`), картинки грузятся (200), миниатюра открывает диалог | [R7-TC11-1](screenshots/R7-TC11-1-row-thumbnail.png), [R7-TC11-2](screenshots/R7-TC11-2-full-image-dialog.png) |
| N11 — клиент 403 на `choose-concrete` | Исправлен (эндпоинт требует `OFFERS APPROVE`) и перепроверен: 200 до `ACTIVE` | [N11-2](screenshots/R3-N11-2-choose-200-row-approved.png) |

Для закрытия N9 нужен отдельный шаг: клиент → «Zatwierdzanie pozycji» → «Wszystkie» → ожидается сверхпакетная плитка с ценой.

## Новые дефекты
Новых дефектов в прогоне 3 нет. N11 найден в первой части прогона 3, исправлен и перепроверен выше. В прогоне 4 найдены N12 и N13 (см. «Статус дефектов» и раздел прогона 4).

## Расхождения тест-кейсов
- FOR-11-08 TC-03: тест-кейс ожидает остаток после финансирования. В дизайне «Pozostało» = лимит − уже профинансировано (до текущей позиции): 5000 − 3832,18 = 1167,82 при сумме позиции 1499,00. Формулировку в `test-cases.md` нужно поправить. Это не дефект.
- FOR-05-15 TC-05 шаг 1: статусы `READY_TO_OFFER` и `APPROVED` нельзя выставить в форме проекта. Проверяется только через API.
- FOR-05-15 TC-05 шаг 3: в UI виден текст сообщения и 409 на `quote`; код `error.approval.outsideWindow` в интерфейсе не показывается.
- FOR-05-15 TC-10 шаг 2: ответ 422 из UI недостижим.
- FOR-11-08 TC-04: ответ 409 при превышении лимита из UI недостижим, диалог блокирует «Opłać» заранее. Нужна API-проверка.
- FOR-11-08 TC-05 и TC-06: у шагов нет пути в UI (параллельные запросы, отмена профинансированной позиции).
- Перевод проекта в `ACTIVE` из формы требует «Mimo to przekaż do realizacji», если проект не готов (нет команды, нет договора). В предусловиях тест-кейсов это не описано.

## Тестовые данные
| Данные | Значение |
|---|---|
| Фото в справочнике (прогон 6, не откачены) | Тестовые PNG загружены через «Prześlij obraz»: «Cersanit Zen miska WC … S701-428» (id 118, красная шахматка), «Blink beige» płytka ścienna (id 391) и «Blink beige» płytka podłogowa (синяя шахматка). Проект 11732 `E2E-PKG-IMG-1797893000`, клиент `client+img1797893000@example.com`, оферта 3903 |
| Проекты прогона 1 | 11722 `E2E-PKG-1797881753`, 11723 `E2E-PKG2-1797881753`, 11724 `E2E-NOPKG-1797881753` |
| Проекты прогона 2 | 11725 `E2E-PKG-1797885349`, 11727 `E2E-NOPKG-1797885349` (`COMPLETED`), 11728 `E2E-PKG2-1797885349` |
| Проекты прогона 3 | 11729 `E2E-PKG-1797890762` (`ACTIVE`), 11730 `E2E-PKG3-1797890762` (`COMPLETED`), 11731 `E2E-NOPKG-1797890762` (`ACTIVE`) |
| Оферты | 11729: оферта 1 отправлена и принята; 11730: оферта 3901 (выбран Geberit Delta, доплата 162,48); 11731: «Offer NOPKG» |
| Финансирование (11729) | позиции 7621 и 7622 профинансированы из транша WORKS 10 000; заявка на закупку #514 |
| Изменение справочника (прогон 1) | у «płytka podłogowa» в пакете Norma (группа «Płytki Ściany») поле «Własna ilość» (`maxQty`) = 20. **Не откачено.** Прежнее значение в отчётах не записано. Его нужно найти в `/audit` по этому полю и вернуть |
| Позиции 7620 и 7639 | до прогона 5 имели пустую цену (исправление действует только для новых выборов). В прогоне 5 у 7620 материал заменён через ИИ-импорт, цена появилась (167,17 брутто); 7639 не менялась и осталась без цены. Новая позиция 7648 (плитка 1 м²). Проформы PF/2026/001092 (7648) и PF/2026/001093 (7620) выставлены, не оплачены |
| Клиенты прогона 3 | `client+1797890762@example.com`, `client+pkg3-1797890762@example.com`. Клиенты прогонов 1–2 см. подробный отчёт |

## Ограничения окружения
- N10: в прогоне 3 генерация PDF проформы отвечала 502 (`error.proforma.pdf.failed`, GCS 400). После обновления локальных кредов Google и перезапуска backend (прогон 4) выставление и загрузка PDF работают. Ограничение снято.
- Время: сервер в UTC, браузер в CET. Около полуночи даты расходятся на сутки (см. N13).
- Доставка e-mail: в «Dziennik dostarczania powiadomień» отправка падает с `SMTPSendFailedException 550-5.7.1 Invalid credentials for relay`.
- В браузере один контекст: при смене ADMIN и клиента нужен выход и повторный вход.
- Короткоживущие плашки (toast) могут не попадать на скриншот. Текст сообщений тогда прочитан из DOM и указан в таблицах.

## Приложение: прогоны 1 и 2 (кратко)
Полный текст с шагами, ссылками и описанием дефектов: [report-runs-1-2-detailed.md](report-runs-1-2-detailed.md).

### Прогон 1 (`1797881753`)
Проекты 11722, 11723, 11724. Главный блокер — вход клиентом (D4).

| Спека | ✅ | ❌ | ⏭ | ⛔ | Всего |
|---|---|---|---|---|---|
| FOR-05-15 | 3 (TC-01, TC-03, TC-R2) | 3 (TC-02, TC-04, TC-R1) | 0 | 6 (TC-05 … TC-10) | 12 |
| FOR-11-08 | 2 (TC-02, TC-R1) | 1 (TC-01) | 1 (TC-R2) | 6 (TC-03 … TC-08) | 10 |

Дефекты: D1 — 500 в выборе материала; D2 — нет позиций `PACKAGE`; D3 — остаток сверх пакета не уменьшался на `maxQty`; D4 — OTP только в БД; D5 — пакетные надписи в оферте без пакета.

### Прогон 2 (`1797885349`)
Проекты 11725, 11727, 11728. Стек пересобран с исправлениями D1–D5.

| Спека | ✅ | ❌ | ⏭ | ⛔ | Всего |
|---|---|---|---|---|---|
| FOR-05-15 | 8 (TC-01, 02, 03, 06, 09, 10, R1, R2) | 4 (TC-04, 05, 07, 08) | 0 | 0 | 12 |
| FOR-11-08 | 4 (TC-01, 02, R1, R2) | 1 (TC-08) | 0 | 5 (TC-03 … TC-07) | 10 |

Новые дефекты: N1 (клиенту закрыт каталог, 403), N2 и N3 (выбор при `ACTIVE`), N4 (`PACKAGE` не доходит до `ACCEPTED`, блокер FOR-11-08), N5 (вкладка согласования до `ACTIVE`), N6 (ИИ-замена → 409), N7 (текст ошибки), N8 (доплата не входит в итог), N9 (клиент не видит сверхпакетные позиции). Проформа: 502 (позже N10, окружение).

## Картинки материалов на экране выбора (прогон 6, TC-11)
Дата: 2026-12-22 01:11–01:31 CET. Стек не пересобирался. Run-id `1797893000`, стратегия повторяемости: генератор (имя проекта и e-mail клиента содержат run-id). Только браузер; OTP клиентов читался из `otp_tokens`.

Подготовка:
- Новый проект `E2E-PKG-IMG-1797893000` (id 11732), клиент `client+img1797893000@example.com`. Смета создана ИИ («Łazienka» 30 м²), пакет «Norma (COMFORT)» применён и сохранён, оферта 3903 отправлена («Wyślij mimo to»), проект в `OFFERED`.
- У материалов каталога на локальном стеке фото не было: на 604 строках «Materiały wykończeniowe» нет ни одной картинки, и в ответах выбора у клиента `photoUrl: null` у всех строк. Поэтому ADMIN загрузил тестовые PNG через «Prześlij obraz» трём материалам: «Cersanit Zen miska WC … S701-428» (id 118), «Blink beige» (płytka ścienna, id 391) и «Blink beige» (płytka podłogowa). **Эти фото остались в справочнике, не откачены.**
- Для шага 5 на 11729 (`ACTIVE`) ADMIN в «Dostawy» у позиции `PACKAGE` «płytka ścienna» (7632) выбрал «Zaproponuj wybór z pakietu» с вариантами Blink beige и Blink grey: `POST /api/position-approvals/staff/send-choice` → 200, раунд 3266 `PACKAGE_CHOICE` открыт.

| Шаг | Действие | Ожидание | Факт | Статус | Скриншот |
|---|---|---|---|---|---|
| 1 | Клиент 11732 открывает оферту | У строки с выбранным материалом слева миниатюра на высоту строки; у строк без выбора пустое место той же ширины | Пустой слот 40×40 у строк без выбора есть (`span.h-10.w-10`), строки выровнены. У «Miska WC» с выбранным S701-428 вместо картинки значок «Brak zdjęcia» (`offer-finishing-thumb-234699-none`). `GET /api/offers/3903` отдаёт `imageUrl` = `https://storage.googleapis.com/foremen-dev-media-42938/finishing-materials/fc07c6cd-….png` без подписи, браузер не загружает картинку (`Image.onerror`), и срабатывает запасной значок (N14) | ❌ N14 | [R6-TC11-1](screenshots/R6-TC11-1-row-thumbnails.png) |
| 2 | Кликнуть миниатюру строки | Диалог с полной картинкой и названием, закрывается по Esc | Слот с запасным значком — это `span`, а не кнопка. Клик ничего не открывает. Диалог на этом экране проверить нельзя, пока не исправлен N14. Тот же диалог в раунде закупки (шаг 5) работает | ❌ N14 | [R6-TC11-1](screenshots/R6-TC11-1-row-thumbnails.png) |
| 3 | Открыть дропдаун у пакетной строки «Miska WC» (и «płytka ścienna») | У каждого варианта миниатюра или значок «Нет фото», цен нет | `GET /api/offers/3903/finishing/234699/materials?page=0&size=20&sort=model,asc` → 200, у каждой строки есть поле `photoUrl`, у всех `retailNet: null`. У S701-428 `photoUrl` заполнен (URL без подписи), у остальных `null`. В списке у всех вариантов значок «Brak zdjęcia» (`async-select-option-no-image`), у S701-428 тоже, потому что картинка не загрузилась (N14). Цен нет | ⚠ (значок и поле есть, картинка не загружается из-за N14) | [R6-TC11-3](screenshots/R6-TC11-3-dropdown-thumbnails.png), [R6-TC11-3b](screenshots/R6-TC11-3b-dropdown-tile-thumbnails.png) |
| 4 | Выбрать S701-428 (материал с фото) | Миниатюра в строке обновилась | `GET …/quote?materialId=118` → 200, `POST …/choose-concrete` → 200. В строке «Cersanit Zen mis… S701-428» и галочка, слот слева сменился с пустого на значок «Brak zdjęcia». Самой картинки нет (N14) | ❌ N14 | [R6-TC11-4](screenshots/R6-TC11-4-row-after-choice.png) |
| 5 | Клиент 11729 `client+1797890762@example.com`, «Zatwierdzanie pozycji», раунд «Wybór z pakietu»: клик по миниатюре Blink beige | Полная картинка открывается, радиокнопка не переключается | Миниатюра загружена (подписанный URL, `naturalWidth` 240). Кнопка «Powiększ zdjęcie» открыла диалог с заголовком «Blink beige» и картинкой. Esc закрыл диалог. Обе радиокнопки остались `false`, «Wybierz tę opcję» неактивна. У Blink grey без фото миниатюры нет | ✅ | [R6-TC11-5a](screenshots/R6-TC11-5a-package-choice-round.png), [R6-TC11-5b](screenshots/R6-TC11-5b-package-choice-full-image.png) |

Строки оферты: у строк без выбора пустой слот, у «Miska WC» значок «Brak zdjęcia» вместо картинки:

![](screenshots/R6-TC11-1-row-thumbnails.png)

Полная картинка (раунд «Wybór z pakietu» на 11729; в оферте диалог не открывается из-за N14):

![](screenshots/R6-TC11-5b-package-choice-full-image.png)

Дропдаун выбора у «Miska WC»: значки перед вариантами, цен нет:

![](screenshots/R6-TC11-3-dropdown-thumbnails.png)

### Дефекты прогона 6
- **N14 (medium, код backend).** Клиентский экран выбора отделки получает ссылку на картинку без подписи. `ClientFinishingCatalogService.java:106` (`photoUrl` в выборе материала) и `ClientOfferReadModelAssembler.java:269` (`imageUrl` строки оферты) вызывают `imageStorage.toCdnUrl(...)`. Этот метод строит `cdnBase + "/" + key`. Локальный бакет `foremen-dev-media-42938` закрыт, поэтому браузер не загружает картинку. Админский список материалов (`FinishingMaterialServiceMapper.java:225`) и раунд закупки (`ClientViewAssembler.java:72,106`, `PositionVariantService.java:173`) вызывают `imageStorage.readableUrl(...)` и получают подписанный URL, там картинки видны. Из-за N14 на экране оферты вместо миниатюры всегда значок «Brak zdjęcia», и диалог полной картинки не открывается (TC-11 шаги 1, 2, 4). Вероятное исправление: `readableUrl` в двух клиентских местах. Если на prod CDN публичный, там дефект может не проявиться; на локальном стеке и dev он есть.
- Наблюдение (не дефект по TC-11): в раунде «Wybór z pakietu» у варианта без фото (Blink grey) нет ни пустого слота, ни значка, и названия вариантов не выровнены. На экране оферты пустой слот есть.

Итог TC-11 (прогон 6): 1 ✅ (шаг 5), 1 ⚠ (шаг 3), 3 ❌ (шаги 1, 2, 4, общая причина N14). Отклонение от правил прогона: один раз картинка запрошена `curl` по URL из ответа API, чтобы проверить код ответа (403). Затем то же самое проверено в браузере (`new Image()` → `onerror`).

## Прогон 7 (после исправления N14)
Дата: 2026-12-22 01:38–01:42 CET. Backend пересобран, стек в прогоне не пересобирался. Проект 11732, оферта 3903 (`OFFERED`), клиент `client+img1797893000@example.com` (OTP из `otp_tokens`). Только браузер. Стратегия повторяемости: данные не создаются, повторный запуск перезаписывает выбор плитки в строке.
| Шаг | Действие | Ожидание | Факт | Статус | Скриншот |
|---|---|---|---|---|---|
| 1 | Клиент 11732 открывает «Oferty» | Миниатюра выбранного S701-428 на высоту строки | У «Miska WC» слева миниатюра 38×38 в строке высотой 58, картинка загружена. `imageUrl` подписан (`X-Goog-Signature`, `X-Goog-Expires=3600`), запрос картинки → 200 | ✅ | [R7-TC11-1](screenshots/R7-TC11-1-row-thumbnail.png) |
| 2 | Клик по миниатюре | Диалог с полной картинкой и названием, Esc закрывает | Миниатюра теперь кнопка. Диалог «Cersanit Zen miska WC z deską wolnoopadającą S701-428 · Cersanit» с картинкой. Esc закрыл | ✅ | [R7-TC11-2](screenshots/R7-TC11-2-full-image-dialog.png) |
| 3 | Открыть выбор у строки «płytka ścienna» | У вариантов миниатюры; у Blink beige картинка, у остальных значок «нет фото» | `GET /api/offers/3903/finishing/233976/materials?page=0&size=20&sort=model,asc` → 200. У «Blink beige» картинка загружена (подписанный URL, 200), у «Blink beige STR», «brown», «graphite», «grey» значок «нет фото». Строка «Poza pakietem», поэтому в вариантах есть цена (73,00). Пакетную строку с плиткой не открывали | ✅ | [R7-TC11-3](screenshots/R7-TC11-3-dropdown-tile.png) |
| 4 | Выбрать «Blink beige» | Миниатюра в строке обновилась | В строке картинка Blink beige (`naturalWidth` 240, URL подписан), отметка выбора, поле «73,00 - Blink beige» | ✅ | [R7-TC11-4](screenshots/R7-TC11-4-row-after-choice.png) |

Сеть (`browser_network_requests`): все запросы картинок `storage.googleapis.com/foremen-dev-media-42938/finishing-materials/*.png?X-Goog-Algorithm=…&X-Goog-Signature=…` → 200.
Итог прогона 7: TC-11 шаги 1–4 ✅ (4/4). N14 исправлен.

Строка после выбора Blink beige:
![](screenshots/R7-TC11-4-row-after-choice.png)

Диалог полной картинки:
![](screenshots/R7-TC11-2-full-image-dialog.png)

Выбор у плитки с миниатюрами:
![](screenshots/R7-TC11-3-dropdown-tile.png)
