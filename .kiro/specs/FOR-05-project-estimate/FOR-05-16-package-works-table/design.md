# Design Document: FOR-05-16 — Package works table

Paths: BE `foremen-backend/src/main/java/com/foremen`, FE `foremen-frontend/src`.

## Data model (changesets take the next free numbers, registered last)

| Change | Table / column | Notes |
|---|---|---|
| Work volume per package | new `package_work_volumes (id, offer_package_id FK, work_item_id FK, volume NUMERIC(14,3) NOT NULL, UNIQUE(offer_package_id, work_item_id))` | Row = work is in the package. Base entity columns |
| Package overrides | `offer_packages.construction_materials_percent NUMERIC(6,2) NULL`, `offer_packages.design_price_per_m2 NUMERIC(14,2) NULL` | Null = use the global default |
| Global defaults | `app_settings` style row, or reuse `offer_project_settings` if it is global. Keys `PACKAGE_CONSTRUCTION_MATERIALS_PERCENT=20`, `PACKAGE_DESIGN_PRICE_PER_M2=50` | Decide at implementation by inspecting `OfferProjectSettingsEntity`; add a table only if none fits |
| Package mark | `construction_materials.package_consumption BOOLEAN NOT NULL DEFAULT false`, `construction_material_types.package_consumption BOOLEAN NOT NULL DEFAULT false` | One seeded generic type and one generic material "Расход с/м по пакету" / "Zużycie m.b. pakietu" |
| Seed | volumes from the sheet | Changeset with `MARK_RAN` precondition; data file in `database_files/data/` |

`package_work_volumes` is saved through the assortment package-works endpoint, not a generic CRUD resource. The assortment permission guards it. `DatasetCoverageTest` needs no change because no new `resources` code is seeded.

## Backend

### Package works API

- `GET /api/assortment/package-works` → `{ packages: [{id, code, name, constructionPercent, designPricePerM2, effectiveConstructionPercent, effectiveDesignPricePerM2}], groups: [{workCategoryId, name, works: [{workItemId, name, unit, workType, catalogPriceNet, volumes: {packageId → number|null}}]}], defaults }`. `unit` is shown in its own column (R1.3); `catalogPriceNet` is the work's single catalog net price per unit (R2.1).
- `PUT /api/assortment/package-works` with the staged changes `{ volumes: [{packageId, workItemId, volume|null}], packageOverrides: [{packageId, constructionPercent|null, designPricePerM2|null}], defaults?: {...} }`. One transaction. `null` volume deletes the row.
- `PackageWorksService` validates (volume ≥ 0, scale 3, ids exist, package active), saves, recalculates `offer_packages.zl_m2` through `PackagePriceCalculator`, writes the audit entry.

### Price calculator

`PackagePriceCalculator.compute(packageId, referenceArea = 50)`:

```
worksNet      = Σ over works with a volume in the package: volume[w, package] × catalogPriceNet[w]
                (an empty cell has no cost and is left out of every subtotal)
worksPerM2    = worksNet / area
constructionM2 = worksPerM2 × effectiveConstructionPercent / 100
designM2      = effectiveDesignPricePerM2
finishingM2   = Σ over package assortment positions (maxQty × avgPrice) / area   (existing FOR-05-04 rule)
pricePerM2    = worksPerM2 + constructionM2 + designM2 + finishingM2
```

The same class feeds `EstimatePackagePricing` so the screen and the estimate agree. The finishing term reuses the existing `zlM2` finishing computation; if it already includes works, the calculator replaces the old formula, and `EstimatePackagePricing` reads the new `zlM2`.

### Estimate application

- `EstimateAssignmentService.applyPackage`: works come from `package_work_volumes` with volume > 0. Works not in the table are not added (replaces the `WorkPackageOverrideEntity.member` rule; membership stays as a fallback only when a package has no volumes, to keep old data working).
- **Work volume distribution** (R4.1, R4.2, D8). For each package work:
  - Candidate rooms are those whose room type is one of the work's room types; a work with no room type uses all rooms.
  - `need[room]` is the work quantity the room needs (the quantity the matrix would assign without a package).
  - The package volume is water-filled with the FOR-05-15 rule (`mergePackageMaterials` / `mergePosition`): rooms with the smallest need first, each `allocation[room] = min(need[room], remaining)`. Extract the existing water-fill into a shared helper so works and finishing materials use one implementation.
  - A room's allocation becomes a line with origin `PACKAGE` and client price 0. A room's remainder `need − allocation` becomes a line of the same work with origin `MANUAL`, priced at the catalog price.
- **Construction materials** (R4.3, D4). `PACKAGE` lines get no construction materials from the consumption norms. `MANUAL` lines (remainders and works added by hand) seed construction materials from the norms as today (`EstimateMaterialSeeder`).
- **Package consumption row** (R4.4, D5). New `PackageConsumptionService` adds one row per estimate with the generic package construction material: `appliedFromPackage = true`, `origin = PACKAGE`, no concrete product, price = `effectiveConstructionPercent / 100 × package works cost`, where the package works cost is Σ over `PACKAGE` lines of quantity × catalog price. The row is rebuilt on every apply.
- **Finishing materials** (R4.5, D6). `mergePackageMaterials` reads the limit for the whole object from `AssortmentPositionPriceEntity.maxQty` (already so after FOR-05-15 R2). Quantities up to the limit carry `appliedFromPackage = true`; the excess is a separate line without the mark, priced as "additional".
- **Estimate prices** (R4.7, R4.8, D9). `EstimatePackagePricing` returns two prices instead of one total:
  - `packagePrice = Package_Price_Per_M2 × apartmentArea` (the stored `offer_packages.zl_m2`).
  - `overPackagePrice = Σ MANUAL work lines + Σ their construction materials from the norms + Σ finishing lines without the package mark`.
  - The estimate summary also exposes the package works volume, the package consumption row, the package finishing quantities and the over-package construction materials and finishing materials as min-max ranges (existing `MoneyRange`).
- Re-applying the package rebuilds `PACKAGE` lines and the consumption row and keeps `MANUAL` lines added by hand (R4.9). Remainder lines created by the distribution are rebuilt with it.

### Rows for the purchases screen

`ConstructionMaterialDto.packageConsumption` and `PlannedMaterialOption.packageConsumption` are exposed so FOR-06-04 and FOR-06-14 can read the mark.

## Frontend

- `features/assortment/components/PackageWorksTab.tsx` and `PackageWorksTable.tsx`: grouped rows, package columns, editable cells with staged-change highlighting, subtotal footer, Save/Cancel bar, global defaults and per-package overrides panel.
- `features/assortment/state/packageWorksStaging.ts`: pure reducer plus `computePrices(staged)` so the footer recalculates locally; matches the backend calculator (shared test vectors).
- Tabs: add to `AssortmentPage.tsx`; deep link `/assortment?tab=package-works`.
- i18n PL/RU for all labels.

## Seed procedure

Source: sheet "Oferta pakiety 50m2" of `Matrix Foremen v3.0.xlsx` (the workbook is not committed). Layout found in the sheet:

| Column | Content |
|---|---|
| A | LP (work code; Excel stores it as a number, so `2.10` reads as `2.1` — pad the part after the dot to 2 digits) |
| B | Work name (PL) |
| D / E | Unit / sheet price per unit |
| G, H, I | `budget` (Start): quantity, unit, value |
| L, M, N | `norm` (Comfort): quantity, unit, value |
| Q, R, S | `lux` (Prestige): quantity, unit, value |
| J-K, O-P, T-U rows 2-15 | Summary panel: works per m², 20%, finishing ("mat wyk"), Total, design ("Projekt" 50), SUM |
| W-Z | Consumption norms of materials (not used by this seed) |

Group header rows have an integer LP and no unit; they are skipped.

The rows with a quantity > 0 in at least one package are already extracted into `seed/package-works-seed.csv` (77 rows; columns `sheet_row, sheet_code, work_item_id, db_code, name_pl, unit, budget, norm, lux`). Every row was matched to exactly one active work item by normalized name on localhost, dev and prod, with the same `work_item_id` everywhere.

Changeset:

1. Copy the CSV to `database_files/data/package-works-seed.csv`.
2. Load it into a temporary table, resolve `work_item_id` again by normalized `name_pl` (abort the changeset when a name resolves to 0 or more than 1 work item), and insert one `package_work_volumes` row per non-empty package cell: package by code `budget` / `norm` / `lux`, volume rounded half-up to 3 decimals.
3. Precondition `MARK_RAN` when `package_work_volumes` already has rows for these packages.
4. Expected result: 162 rows (47 + 57 + 58).

Known sheet anomalies, handled as follows:

- `7.28` "Silikonowanie narożników" has a quantity in all packages but is left out of the sheet total, and its value cell holds a constant 1144. It is seeded (rule: a quantity means the work is in the package).
- `8.07` "Gładzie x1 - glify okienne lub wnęki" has a value 7059.25 in Comfort and Prestige but no quantity. It is not seeded.
- `13.01` "Koordynacja zakupów…" (unit %, price 0) has no work item. It is skipped.
- `1.03` has fractional quantities from a formula in Comfort (0.5482…) and Prestige (0.4437…). They are rounded to 0.548 and 0.444.

## Testing

- Unit: `PackagePriceCalculator` vectors (empty cells excluded), staging reducer, work volume distribution: package volume 10 over rooms needing 6/4/3 → `PACKAGE` 3 + 4 + 3, `MANUAL` remainder 3 in the room needing 6; room-type filter; a work without room type uses all rooms.
- Integration: PUT/GET round trip; apply package with volumes (`PACKAGE` lines without norm construction materials, `MANUAL` remainders with norm construction materials, one consumption row at 20% of package works); finishing excess as "additional"; two estimate prices; re-apply keeps hand-added `MANUAL` lines.
- Frontend: staged edit, invalid value blocks Save, footer recalculation, unit column.
