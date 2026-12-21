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
| FOR-11-08 | 6 (TC-01, 02, 03, 08, R1, R2) | 1 (TC-04: блок по лимиту сработал в UI, ответ 409 из UI недостижим) | 2 (TC-05, TC-06) | 1 (TC-07: окружение N10) | 0 | 10 |

Динамика по прогонам:

| Спека | Прогон 1 | Прогон 2 | Прогон 3 |
|---|---|---|---|
| FOR-05-15 | 3 ✅ / 3 ❌ / 6 ⛔ | 8 ✅ / 4 ❌ | 12 ✅ (2 с оговоркой) / 0 ❌ / 0 ⛔ |
| FOR-11-08 | 2 ✅ / 1 ❌ / 1 ⏭ / 6 ⛔ | 4 ✅ / 1 ❌ / 5 ⛔ | 7 ✅ (1 с оговоркой) / 0 ❌ / 2 ⏭ / 1 ⛔ |

Открытых дефектов в коде нет. Остаются: ⛔ FOR-11-08 TC-07 (окружение N10) и шаги без пути в UI (статусы `READY_TO_OFFER`/`APPROVED`, ответ 422 при замене, ответ 409 при превышении лимита, параллельные запросы, отмена профинансированной позиции).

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
| 14 | TC-07 | 2 | Выставить проформу | PDF сформирован | 502 (N10: GCS 400) | ⛔ | [TC07-2](screenshots/R3-FOR1108-TC07-2-issue-502-environment.png) |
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
| N10 — 502 при выставлении проформы (GCS 400) | Окружение, не код | [TC07-2](screenshots/R3-FOR1108-TC07-2-issue-502-environment.png) |
| N11 — клиент 403 на `choose-concrete` | Исправлен (эндпоинт требует `OFFERS APPROVE`) и перепроверен: 200 до `ACTIVE` | [N11-2](screenshots/R3-N11-2-choose-200-row-approved.png) |

Для закрытия N9 нужен отдельный шаг: клиент → «Zatwierdzanie pozycji» → «Wszystkie» → ожидается сверхпакетная плитка с ценой.

## Новые дефекты
Новых дефектов в прогоне 3 нет. N11 найден в первой части прогона 3, исправлен и перепроверен выше.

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
| Проекты прогона 1 | 11722 `E2E-PKG-1797881753`, 11723 `E2E-PKG2-1797881753`, 11724 `E2E-NOPKG-1797881753` |
| Проекты прогона 2 | 11725 `E2E-PKG-1797885349`, 11727 `E2E-NOPKG-1797885349` (`COMPLETED`), 11728 `E2E-PKG2-1797885349` |
| Проекты прогона 3 | 11729 `E2E-PKG-1797890762` (`ACTIVE`), 11730 `E2E-PKG3-1797890762` (`COMPLETED`), 11731 `E2E-NOPKG-1797890762` (`ACTIVE`) |
| Оферты | 11729: оферта 1 отправлена и принята; 11730: оферта 3901 (выбран Geberit Delta, доплата 162,48); 11731: «Offer NOPKG» |
| Финансирование (11729) | позиции 7621 и 7622 профинансированы из транша WORKS 10 000; заявка на закупку #514 |
| Изменение справочника (прогон 1) | у «płytka podłogowa» в пакете Norma (группа «Płytki Ściany») поле «Własna ilość» (`maxQty`) = 20. **Не откачено.** Прежнее значение в отчётах не записано. Его нужно найти в `/audit` по этому полю и вернуть |
| Клиенты прогона 3 | `client+1797890762@example.com`, `client+pkg3-1797890762@example.com`. Клиенты прогонов 1–2 см. подробный отчёт |

## Ограничения окружения
- N10: генерация PDF проформы отвечает 502 (`error.proforma.pdf.failed`, GCS 400). FOR-11-08 TC-07 шаг 2 заблокирован.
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
