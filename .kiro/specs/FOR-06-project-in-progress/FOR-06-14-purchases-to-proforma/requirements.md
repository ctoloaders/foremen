# Requirements Document

## Introduction

This spec (**FOR-06-14-purchases-to-proforma**) lets a manager turn purchased construction materials
into a draft client proforma straight from the purchases list (FOR-06-04). The manager ticks
purchase lines, sees the total, and creates a draft `ClientProforma` of the new type
`CONSTRUCTION_MATERIALS` (FOR-11-03). The proforma is shown in the common proforma list on the payments tab.

It is bug round 2, item 3 of FOR-06-04, split into its own spec because it adds a proforma type, a
line-to-proforma link and a "proforma issued" mark on purchase lines.

It depends on **FOR-05-16-package-works-table** for the package consumption row (a construction
material with the "package" mark). Without that row every purchase line is selectable.

### Decisions taken with the product owner

| # | Question | Decision |
|---|---|---|
| D1 | Proforma entity | The existing `ClientProforma` (FOR-11-03) with a new type `CONSTRUCTION_MATERIALS` |
| D2 | Package consumption | "Package consumption" is a special generic construction material with the "package" mark. Receipt lines are linked to it from the estimate. A line linked to it is **not** selectable. A line not linked to it, or not linked to any planned work of the estimate, is selectable |
| D3 | Day grouping | Another view of the same lines. The proforma keeps a link to every underlying purchase line |
| D4 | Re-issue | A purchase line that already has a proforma cannot be selected or invoiced again |
| D5 | VAT | Selectable. Default: project VAT; if the project has none, 8% |
| D6 | Prices | Proforma prices are gross. Net is recalculated from gross |
| D7 | Client price | Editable per row. Default client price = purchase price × (1 + Markup / 100) |
| D8 | Markup | One percentage per draft applied to all rows, default 0%, never negative. Changing it recalculates only rows the manager did not edit |
| D9 | Draft lifecycle | As in procurement proformas (FOR-11-03 Round 3 #1): lines go into a new draft or are added to an existing draft of the same project and type; the draft keeps mode, VAT, markup and edited prices until it is issued in its current mode |
| D10 | Type purity | A proforma holds only lines of its own type: a `CONSTRUCTION_MATERIALS` draft takes only purchase lines, a `POSITIONS` draft only purchase positions |
| D11 | Day price on append | When lines are added to a day that already has a row, the day price is reset to the new default and the manager is told |
| D12 | Delivery charge | None for `CONSTRUCTION_MATERIALS` proformas |

## Glossary

- **Purchase_Line**: a `ProcurementLine` (FOR-06-03/04).
- **Selectable_Line**: a Purchase_Line with no proforma link, not linked to a package-marked construction material, and with a price.
- **Line_Mode**: one proforma row per selected line.
- **Day_Mode**: one proforma row per purchase day, with the number of lines and the sum.
- **Purchase_Day**: the calendar date of the source document's `uploadedAt` in the project time zone.
- **Markup**: the draft's percentage added to the purchase price to get the default client price; a number >= 0 with up to 2 decimals, default 0.
- **Materials_Draft**: a `ClientProforma` in status `DRAFT` and of type `CONSTRUCTION_MATERIALS`.

## Requirements

### Requirement 1: Selection on the purchases list

**User Story:** As a manager, I want to tick purchase lines and see the total, so that I know what I am about to invoice.

#### Acceptance Criteria

1. THE purchases list SHALL show a checkbox on every Selectable_Line, for a caller with `PURCHASES` UPDATE and `CLIENT_PAYMENTS` (proforma create) permission on an `ACTIVE` project.
2. A Purchase_Line that already has a proforma SHALL show a "Proforma issued" mark with the proforma number and no checkbox.
3. A Purchase_Line linked to a package-marked construction material SHALL show a "Package consumption" mark and no checkbox.
4. WHEN lines are ticked, THE panel SHALL show the count and the total purchase sum of the selection.
5. THE selection SHALL survive a page change of the list (FOR-06-04 R2 pagination) and SHALL be cleared after a successful create or add to a draft.
7. A Purchase_Line in a Materials_Draft SHALL show a "In draft proforma" mark with the draft number and no checkbox.
6. A "Select all on page" checkbox SHALL tick only Selectable_Lines of the current page.

### Requirement 2: Create-proforma form

**User Story:** As a manager, I want to choose how the proforma lists the purchases, so that the client sees either every position or one row per day.

#### Acceptance Criteria

1. THE form SHALL offer two modes, Line_Mode and Day_Mode, and show the same selected lines in both.
2. IN Line_Mode, EACH row SHALL show name, quantity, unit, purchase price and an editable client price. The default client price SHALL be the purchase price × (1 + Markup / 100).
3. IN Day_Mode, EACH row SHALL be named "Purchase of day DD.MM.YYYY" (localized), SHALL show the number of lines and the sum, and SHALL have an editable client price for the whole row. The default SHALL be the sum of purchase prices × (1 + Markup / 100).
4. THE form SHALL offer a VAT rate selector. The default SHALL be the project VAT rate, or 8% if the project has none.
5. THE client prices SHALL be gross. THE form SHALL show net, VAT and gross totals, with net recalculated from gross.
6. WHEN the mode is switched, THE form SHALL keep the VAT rate and the Markup and SHALL reset client prices only for rows the user did not edit.
7. THE form SHALL not allow a client price below 0.
8. THE form SHALL offer a Markup field applied to all rows, default 0%. A Markup SHALL be a number >= 0 with up to 2 decimals; a negative or invalid value SHALL block saving and show an inline error. WHEN the Markup changes, THE form SHALL recalculate the client price of every row the user did not edit and SHALL keep the edited ones.
9. THE form SHALL offer no delivery charge.
10. THE same form SHALL open for an existing Materials_Draft from the payments tab, showing its lines, mode, VAT rate, Markup and edited prices, and SHALL allow removing lines.

### Requirement 3: Draft proforma creation

**User Story:** As a manager, I want to collect purchase lines into a draft proforma, add more lines to it later, and issue it in the mode I choose, so that one proforma can cover several purchases.

#### Acceptance Criteria

1. WHEN the form is confirmed, THE form SHALL let the manager choose the target: a new draft, or an existing Materials_Draft of the same project. Drafts of other types SHALL NOT be offered. THE existing drafts SHALL be listed only when there are any (as in FOR-11-03 Round 3 #1).
2. WHEN the target is an existing Materials_Draft, THE backend SHALL add the selected Purchase_Lines to the draft's lines and SHALL keep its mode, VAT rate, Markup and the edited client prices of rows that did not change.
3. WHEN, in Day_Mode, an added line falls on a Purchase_Day that already has a row, THE client price of that day row SHALL be reset to the new day sum × (1 + Markup / 100), and THE form SHALL tell the manager that the day price was reset.
4. THE draft SHALL store its source Purchase_Lines, its mode (Line_Mode or Day_Mode), its VAT rate, its Markup and the client prices the manager edited. THE proforma rows SHALL be built from them by the mode.
5. WHILE the proforma is `DRAFT`, THE manager SHALL be able to switch the mode, change the VAT rate, the Markup and client prices, and remove source lines. A removed line SHALL lose its proforma mark and become selectable again.
6. THE form SHALL offer "Save draft" and "Create and issue". Issuing SHALL use the FOR-11-03 issue flow (language, number, PDF) and SHALL freeze the rows in the draft's current mode; after that the proforma SHALL NOT change.
7. EVERY proforma row SHALL keep a link to each source Purchase_Line: one row to one line in Line_Mode, one row to all lines of the day in Day_Mode.
8. THE backend SHALL mark every source Purchase_Line with the proforma id in the same transaction as the create or update.
9. IF a selected line already has a proforma, is package-marked, or does not belong to the project, OR the target is not a Materials_Draft of this project, THEN THE backend SHALL reject the whole request with 409/400 and an i18n error key, and SHALL change nothing. A proforma SHALL hold only lines of its own type.
10. IF the Markup is negative or has more than 2 decimals, THEN THE backend SHALL reject the request with 400 `error.proforma.markup.invalid`.
11. THE proforma SHALL appear in the project's proforma list of the payments tab and SHALL follow the FOR-11-03 issue, cancel and payment flow.
12. WHEN a draft is deleted or a proforma is cancelled, THE backend SHALL clear the proforma mark of its source Purchase_Lines, so that they become selectable again.
13. THE proforma SHALL store VAT per row and totals net/VAT/gross computed from the gross client prices with the rounding rule of FOR-11-03.

### Requirement 4: Permissions, stage and audit

#### Acceptance Criteria

1. THE endpoint SHALL be guarded by `@PermissionResource` of the proforma resource (create) and the project-scope check.
2. THE endpoint SHALL work only on an `ACTIVE` project.
3. THE creation, every draft update (added or removed lines, mode, VAT, Markup, prices) and the issue SHALL be written to the audit log like other proforma changes.

### Requirement 5: i18n and compatibility

#### Acceptance Criteria

1. EVERY new label, error and mark SHALL have PL and RU keys.
2. THE change SHALL be additive: existing proformas get type `POSITIONS` (the FOR-11-03 default), existing purchase lines have no proforma mark.
3. THE purchases list SHALL keep its read-only behaviour for callers without the permission.
4. THE new keys SHALL include:

| Key | PL | RU |
|---|---|---|
| `purchases.proforma.markup` | Narzut, % | Надбавка, % |
| `purchases.proforma.target` | Dodaj do | Добавить в |
| `purchases.proforma.targetNew` | Nowa proforma | Новая проформа |
| `purchases.proforma.targetDraft` | Szkic {{number}} z {{date}} | Черновик {{number}} от {{date}} |
| `purchases.proforma.dayPriceReset` | Cena dnia {{date}} została przeliczona po dodaniu pozycji | Цена дня {{date}} пересчитана после добавления позиций |
| `error.proforma.targetNotDraft` | Proforma nie jest szkicem. | Проформа не является черновиком. |
| `error.proforma.targetWrongType` | Do tej proformy nie można dodać zakupów materiałów budowlanych. | В эту проформу нельзя добавить закупки стройматериалов. |
| `error.proforma.markup.invalid` | Narzut musi być liczbą nieujemną z maksymalnie 2 miejscami po przecinku. | Надбавка должна быть неотрицательным числом не более чем с 2 знаками после запятой. |

### Requirement 6: Notifications

#### Acceptance Criteria

1. THE feature SHALL emit no new notifications: the manager creates and issues the draft personally, and the client is told about an issued proforma by the existing FOR-11-03 flow.
