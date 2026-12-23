# Requirements Document

## Introduction

This spec (**FOR-05-16-package-works-table**) adds a **"Package works"** tab to the assortment page
(`/assortment`). An admin edits, per package, the volume of every work that the package includes. The
screen recalculates the package price per m² for a reference apartment of 50 m². The package price
then flows into the estimate prepared for the package, and the estimate gets a special construction
material row "Package consumption".

It is bug round 2, item 5 of FOR-05-04-UI, split into its own spec because it adds new tables, seed
data, a pricing change and a new estimate row.

It builds on FOR-05-04 (package apply), FOR-05-15 (per-line package pricing, origin `PACKAGE`/`MANUAL`)
and the package material assortment of FOR-05-04-UI. The consumer of the "Package consumption" row is
**FOR-06-14-purchases-to-proforma**.

### Decisions taken with the product owner

| # | Question | Decision |
|---|---|---|
| D1 | Cell scope | One volume per (package, work). No room-type dimension; the room-type attribute already lives on the work |
| D2 | Percentages and design price | Global defaults: construction materials 20% of works, design 50 PLN/m². An admin can override both per package |
| D3 | Works outside the package | A work with no volume in the package is not added to the estimate. A work added to the estimate by hand is "over package" (FOR-05-15 origin `MANUAL`) |
| D4 | Package construction materials | Not taken from consumption norms. They are a single "Package consumption" row priced at the construction materials percent of the package works (default 20%). Consumption norms apply only to over-package works |
| D5 | Package consumption row | A special generic construction material (no specific product) with the mark "package", priced as in D4. Purchases are linked to it later |
| D6 | Finishing materials | The package assortment sets the limit for the whole object (`AssortmentPositionPriceEntity.maxQty`). The excess is a separate "additional" line without the "package" mark |
| D7 | Source data | The workbook `Matrix Foremen v3.0.xlsx`, sheet "Oferta pakiety 50m2" (volumes for 50 m²). Quantity columns: G = `budget` (Start), L = `norm` (Comfort), Q = `lux` (Prestige). A work is in a package only when its quantity cell is > 0. The extracted rows are stored in `seed/package-works-seed.csv` of this spec |
| D8 | Room order | A package volume is distributed as in FOR-05-15 (`mergePackageMaterials`): rooms with the smallest need first, each capped at its own need. The rooms are those of the room types bound to the work; a work with no room type goes to all rooms |
| D9 | Estimate prices | An estimate with a package shows two separate prices: the package price and the over-package price |

## Glossary

- **Package**: `OfferPackageEntity` (codes `budget`, `norm`, `lux` = Start, Comfort, Prestige; the list comes from the database and may change).
- **Package_Work_Volume**: the volume of one work item included in one package.
- **Reference_Area**: 50 m², used on this screen only.
- **Works_Net_Per_M2**: Σ(volume × work price per unit) / Reference_Area, net.
- **Package_Price_Per_M2**: Works + construction materials + design + finishing materials, per m².
- **Package_Consumption_Row**: the generic construction material row with the "package" mark.
- **Over_Package_Price**: the sum of over-package works, their construction materials from the consumption norms, and over-package finishing materials ("additional").

## Requirements

### Requirement 1: Package works tab

**User Story:** As an admin, I want a table of works by package, so that I can see and edit what each package includes.

#### Acceptance Criteria

1. THE assortment page SHALL show a tab "Package works" next to the package material assortment, guarded by the existing assortment permission.
2. THE tab SHALL list works in rows, grouped by work group as in "Standard work sets", and packages in columns. THE columns SHALL be built from the active packages in the database in their order.
3. EACH work row SHALL show the work's unit of measure in its own column. EACH package cell SHALL show the volume of the work in that package. An empty cell means the work is not in the package.
4. WHEN an admin edits cells, THE tab SHALL stage the changes, highlight changed cells, and show Save and Cancel, as in the package assortment. Nothing SHALL be sent before Save.
5. A volume SHALL be a number >= 0 with up to 3 decimals. An invalid value SHALL block Save and show an inline error.
6. A reader without UPDATE permission SHALL see the table read-only.

### Requirement 2: Price calculation

#### Acceptance Criteria

1. FOR each package, THE work cost of a row SHALL be the work's catalog net price per unit × the volume in the cell. WHEN the cell is empty, THE row SHALL show no cost for that package and SHALL NOT take part in any subtotal of that package.
2. FOR each package, THE tab SHALL show subtotals: works net total, Works_Net_Per_M2, construction materials (default 20% of works), design (default 50 PLN/m²), finishing materials per m² from the package assortment, and Package_Price_Per_M2.
3. THE percentage and the design price SHALL come from the package override when set, otherwise from the global default.
4. THE tab SHALL recalculate all figures from staged values without a request, and SHALL show the saved figures after Save.
5. THE tab SHALL let an admin edit the global defaults and the package overrides, with the same staging and Save.
6. THE package `zlM2` cache (FOR-05-04-UI) SHALL be updated on Save to Package_Price_Per_M2.

### Requirement 3: Seed data

#### Acceptance Criteria

1. THE system SHALL seed Package_Work_Volumes for packages `budget`, `norm`, `lux` from `seed/package-works-seed.csv` (sheet "Oferta pakiety 50m2", columns G, L, Q): 47 works for `budget`, 57 for `norm`, 58 for `lux`, 77 distinct works. A work SHALL get a volume in a package only when the sheet quantity of that package is > 0.
2. THE seed SHALL resolve each work item by its normalized Polish name (case-insensitive, whitespace collapsed), not by the sheet code: the sheet codes of three works differ from the database (`5.06`/`5.08` are `5.05`/`5.07`; `10.06`, `10.08`, `10.11` have no code).
3. THE seed SHALL be idempotent (`MARK_RAN` precondition) and SHALL not overwrite values an admin saved.
4. Volumes SHALL be rounded half-up to 3 decimals (`1.03` gets 0.548 in `norm` and 0.444 in `lux`).
5. THE seed SHALL skip the sheet row `13.01` "Koordynacja zakupów i dostaw chemii budowlanej z wniesieniem" (unit %, price 0): it has no work item.
6. THE seed SHALL set the global defaults 20% and 50 PLN/m².
7. AFTER the seed, at the current catalog prices and package finishing prices, THE tab SHALL show (Reference_Area 50 m²):

| Package | Works | Works net total | Works per m² | Construction 20% per m² | Finishing per m² | Design | Package_Price_Per_M2 |
|---|---|---|---|---|---|---|---|
| `budget` | 47 | 29 004.56 | 580.0912 | 116.0182 | 332.27 | 50 | 1 078.38 |
| `norm` | 57 | 43 860.49 | 877.2098 | 175.4420 | 542.83 | 50 | 1 645.48 |
| `lux` | 58 | 51 999.43 | 1 039.9887 | 207.9977 | 1 086.88 | 50 | 2 384.87 |

   The sheet itself shows 1 068.33 / 1 634.24 / 2 372.94. The difference comes from three sources: the sheet total leaves out row `7.28` "Silikonowanie narożników", which has a quantity (18.4 / 19.6 / 20.8 mb × 22 PLN); the sheet uses the rounded finishing figures 332 / 542 / 1086; and the sheet price of `1.01` is 9.90, the catalog price is 9.95.

### Requirement 4: Estimate for a package

#### Acceptance Criteria

1. WHEN a package is applied (FOR-05-04), THE estimate SHALL contain only works that have a volume > 0 in the package. THE system SHALL distribute each work's Package_Work_Volume over the rooms of the room types bound to the work (all rooms when the work has none), in the order of D8. These lines SHALL have origin `PACKAGE` and price 0 (FOR-05-15).
2. WHEN the rooms need more of a work than its Package_Work_Volume, THE remainder SHALL be an over-package line of the same work with origin `MANUAL`, priced at the catalog price.
3. Package lines SHALL NOT add construction materials from consumption norms. Over-package lines, and works added by hand, SHALL add construction materials from the consumption norms.
4. THE estimate SHALL contain one "Package consumption" row: kind construction material, the mark "package", no specific product, priced at the construction materials percent of the package works cost.
5. Finishing material quantities up to the package assortment limit for the whole object (`maxQty`) SHALL carry the "package" mark. The excess SHALL be a separate line without the mark, priced as "additional".
6. WHEN a work is added to the estimate by hand after the package was applied, THE line SHALL have origin `MANUAL` and be priced over package.
7. THE estimate SHALL show two prices: the package price = Package_Price_Per_M2 × apartment area, and the Over_Package_Price.
8. THE estimate SHALL show: the volume of package works; the "Package consumption" row; the quantity of package finishing materials; the package price; the cost of over-package works; the estimated over-package construction materials cost and the estimated finishing materials cost, as price ranges as today.
9. Re-applying the package SHALL keep `MANUAL` lines.

### Requirement 5: Consumers

#### Acceptance Criteria

1. THE Package_Consumption_Row SHALL expose `packageConsumption = true` so that FOR-06-14 can exclude purchase lines linked to it.
2. THE purchase re-link picker (FOR-06-04) SHALL offer the Package_Consumption_Row as a target.
3. THE client offer SHALL show the Package_Consumption_Row as part of the package, without a separate price.

### Requirement 6: i18n, permissions, audit

#### Acceptance Criteria

1. EVERY label and error SHALL have PL and RU keys.
2. THE new endpoints SHALL be guarded by the existing assortment permission resource; no new resource is introduced for volumes. If a new managed entity gets its own CRUD, `entity-creation-rules` apply.
3. A save SHALL be written to the audit log with the old and new values.
4. THE feature SHALL emit no notifications: the tab is an admin configuration screen, and applying a package is an action of the user who sees the result at once.
