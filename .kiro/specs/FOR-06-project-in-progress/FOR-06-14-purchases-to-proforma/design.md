# Design Document: FOR-06-14 — Purchases to proforma

Paths: BE `foremen-backend/src/main/java/com/foremen`, FE `foremen-frontend/src`.

## Data model (changesets take the next free numbers, registered last in `changelog.xml`)

| Change | Table / column | Notes |
|---|---|---|
| Proforma type | `client_proformas.type VARCHAR(32) NOT NULL DEFAULT 'POSITIONS'` | Enum `ProformaType`: `POSITIONS`, `CONSTRUCTION_MATERIALS` |
| Proforma mark on a purchase line | `procurement_lines.client_proforma_id BIGINT NULL` FK to `client_proformas(id)`, index | Null = not invoiced |
| Draft settings | `client_proformas.purchase_mode VARCHAR(8) NULL` (`LINE`, `DAY`), `client_proformas.markup_percent NUMERIC(5,2) NOT NULL DEFAULT 0 CHECK (markup_percent >= 0)`, `client_proformas.vat_rate_id BIGINT NULL` FK `vat_rates` | Set only for `CONSTRUCTION_MATERIALS`; `purchase_mode` is required for that type |
| Draft sources | new table `client_proforma_purchases (id, proforma_id FK, procurement_line_id FK UNIQUE, client_gross_override NUMERIC(14,2) NULL)` | One row per source Purchase_Line. The unique key blocks a line in two proformas. The override is the edited Line_Mode price |
| Day price overrides | new table `client_proforma_purchase_days (proforma_id FK, purchase_day DATE, client_gross_override NUMERIC(14,2) NOT NULL, PRIMARY KEY (proforma_id, purchase_day))` | Edited Day_Mode prices |
| Row to source link | new table `client_proforma_line_purchases (proforma_line_id FK, proforma_purchase_id FK, PRIMARY KEY (proforma_line_id, proforma_purchase_id))` | Rebuilt with the rows; one row to one source (Line_Mode) or to all sources of the day (Day_Mode) |
| Proforma line without a position | `client_proforma_lines.position_id` becomes nullable; add `client_proforma_lines.kind VARCHAR(16) NOT NULL DEFAULT 'POSITION'` (`POSITION`, `PURCHASE`, `PURCHASE_DAY`) | `description`, `quantity`, `unit_name`, `unit_sale_net`, VAT and gross columns already exist |

The new tables are children of an existing managed entity. They have no REST resource of their own, so no ABAC resource and no dataset is needed. `DatasetCoverageTest` stays green.

The sources, the mode, the VAT rate, the Markup and the overrides are the state of a Materials_Draft. The `client_proforma_lines` rows and their links are derived from that state on every save and frozen on issue.

## Backend

### Package consumption mark

`ProcurementLine` is linked to an estimate construction material through the FOR-06-04 matching. The package row of FOR-05-16 is a `ConstructionMaterialEntity` generic row with `packageConsumption = true`. `PurchaseLineSelectability` (new, pure) returns `SELECTABLE`, `INVOICED`, `PACKAGE`, `NO_PRICE` for a line:

```
if line.clientProformaId != null           -> INVOICED
if line.matchedMaterial is packageConsumption -> PACKAGE
if line.unitPrice == null && lineTotal == null -> NO_PRICE
else                                       -> SELECTABLE
```

A line not matched to any planned work or material is `SELECTABLE`.

### Read model

`PurchaseLineDto` gets `selectability`, `clientProformaId`, `clientProformaNumber`, `clientProformaStatus` (draft or issued, for the two marks of R1.2 and R1.7), `purchaseDay`.

### Endpoints

In the proforma controller (resource already seeded by FOR-11-03):

- `GET /api/projects/{projectId}/proformas/materials-drafts` → the project's Materials_Drafts `{id, number, createdDate, linesCount, totalGross}` for the target picker. Drafts of type `POSITIONS` are not returned.
- `POST /api/projects/{projectId}/proformas/from-purchases` — create a new draft or add to an existing one:

  ```
  { targetProformaId?: number,                      // absent = new draft
    procurementLineIds: [number],
    mode?: "LINE" | "DAY", vatRateId?, markupPercent?, // used for a new draft only
    lines?: [{ procurementLineId, clientGross }],      // edited Line_Mode prices (new draft)
    days?: [{ day, clientGross }] }                    // edited Day_Mode prices (new draft)
  → { proformaId, resetDays: [date] }
  ```

- `PUT /api/projects/{projectId}/proformas/{id}/purchases-draft` — save the full draft state from the editor (R2.10, R3.5):

  ```
  { mode, vatRateId, markupPercent,
    lines: [{ procurementLineId, clientGross | null }], // omitted source lines are removed from the draft
    days: [{ day, clientGross }] }
  ```

- Issue stays `POST /api/client-payments/{id}/issue` (FOR-11-03), with the language.

### `ProformaFromPurchasesService`

1. Lock the target proforma (`PESSIMISTIC_WRITE`) when present and the selected `procurement_lines`. Check project, stage `ACTIVE`, selectability of each line, and that the target is a Materials_Draft of this project (`error.proforma.targetNotDraft`, `error.proforma.targetWrongType`).
2. Validate `markupPercent`: `>= 0`, scale <= 2, else 400 `error.proforma.markup.invalid`. Reject a delivery charge for this type.
3. New draft: insert the proforma (`DRAFT`, `CONSTRUCTION_MATERIALS`, mode, VAT default from `ProjectVatDefaultResolver`, markup), one `client_proforma_purchases` row per line, the overrides from the request.
4. Existing draft: insert `client_proforma_purchases` rows for the new lines. In Day_Mode, delete the `client_proforma_purchase_days` override of every day that receives a new line and return those days in `resetDays` (R3.3). Mode, VAT, markup and other overrides stay.
5. Set `procurement_lines.client_proforma_id` for the new lines.
6. Rebuild the rows (`ProformaPurchaseRowsBuilder`) and the totals; write the audit entry.

`ProformaPurchaseRowsBuilder` (pure):

```
markup     = draft.markupPercent / 100
Line_Mode: one PURCHASE row per source
           gross = source.override ?? round2(line.purchaseGross × (1 + markup))
Day_Mode:  one PURCHASE_DAY row per purchaseDay, quantity = number of sources of the day
           gross = dayOverride ?? round2(Σ purchaseGross of the day × (1 + markup))
net        = gross / (1 + vat / 100), rounded per FOR-11-03 (ProformaTotals)
```

The editor PUT replaces sources (removed ones clear `client_proforma_id`), overrides, mode, VAT and markup, then rebuilds. A changed markup does not touch overrides, so edited rows keep their price (R2.8).

### Type purity

`ClientProformaService` (FOR-11-03 positions) rejects updates of a `CONSTRUCTION_MATERIALS` proforma, and `ProformaFromPurchasesService` rejects a `POSITIONS` target. The positions dialog lists only `POSITIONS` drafts (its draft query gets `type=POSITIONS`).

### Issue, cancel, delete

- Issue freezes the rows: after `ISSUED` the PUT and the add path answer `error.proforma.targetNotDraft`.
- `ProformaCancelService` and draft delete clear `procurement_lines.client_proforma_id` and delete the sources, overrides and links.
- `ProformaPdfService` renders `PURCHASE` and `PURCHASE_DAY` lines with `description`, no position-specific fields, and no delivery line.

### Default VAT

`ProjectVatDefaultResolver`: project VAT rate if set, else the 8% rate from `vat_rates`.

## Frontend

- `features/project-execution/purchases`: `selection` state held in the panel, kept across pages; checkbox column; selection bar (count, total, "Create proforma").
- `components/CreateProformaDialog.tsx`, modelled on `client-payments/proforma/components/ProformaCreateDialog.tsx`:
  - target picker "Add to: New proforma / Draft № … of …" fed by `materials-drafts`, shown only when drafts exist;
  - for a new draft: mode toggle, Markup field (default 0, `>= 0`, 2 decimals, inline error), VAT select, rows with editable gross price, totals; no delivery charge;
  - for an existing draft: a summary of what is added; after the call, a toast per `resetDays` entry (`purchases.proforma.dayPriceReset`);
  - buttons "Save draft" and "Create and issue" (issue calls the FOR-11-03 endpoint with the UI language).
- `ProformaPurchasesEditor` opened from the payments tab for a Materials_Draft: same table, mode, Markup, VAT, prices, remove line; saves through the PUT.
- Pure helper `purchaseRows(state)` mirrors `ProformaPurchaseRowsBuilder` (shared test vectors).
- Marks "Proforma issued: №", "In draft proforma: №" and "Package consumption".
- Payments tab proforma list shows the type column and opens `PURCHASE` / `PURCHASE_DAY` lines.

## Errors

`error.proforma.fromPurchases.alreadyInvoiced`, `.packageLine`, `.noPrice`, `.wrongProject`, `.empty`, `.notActive`; `error.proforma.targetNotDraft`, `error.proforma.targetWrongType`, `error.proforma.markup.invalid`.

## Notifications

None (requirements R6).

## Testing

- Unit: `PurchaseLineSelectability`; `ProformaPurchaseRowsBuilder` (markup 0 and 10% in both modes, override kept when the markup changes, day reset); `ProformaTotals` from gross.
- Integration (Testcontainers): new draft in both modes; add to an existing draft keeps mode, VAT, markup and overrides; append to an overridden day resets it and returns `resetDays`; editor PUT removes a line and clears its mark; negative markup → 400; `POSITIONS` target → 409; double invoicing rejected; issue freezes; cancel and delete clear the marks.
- Frontend: selection, target picker, mode switch, markup recalculation keeps edited rows, totals, reset toast.
