# Bug report: FOR-11-00-procurement-foundation

Screen URL: http://localhost:3000/ (dashboard widgets of FOR-11-00 R24)

## Round 1 (2026-11-16)

Source: e2e run of `foremen-qa-auto/e2e/tests/for11/00-procurement-foundation` (74 passed, 3 skipped as
bugs, 1 environment skip). Evidence and repro details: `tests/for11/00-procurement-foundation/FINDINGS.md`.
The planner "Dodaj pozycję" bug found by this suite is owned by FOR-11-01 and tracked there (BUG-3).

- [x] 1. Dashboard widget links (ROW / KPI → `/deliveries`) never work
  - Triage: observed: clicking a row of "Najbliższe dostawy" (FOREMAN) or the KPI of "U kupca" (BUYER) does nothing, URL stays `/`; expected: navigation to `/deliveries` per the seeded `links`. Layer: both. Suspect: `GET /api/dashboard` returns placements without the widget config; `DashboardGrid`/`WidgetTile` accept an optional `configs` prop that no caller passes, so tiles render with a config without `links`/`presentation`. Affects every seeded widget with links (also FOR-10 R10).
  - Files: `foremen-backend/.../controller/DashboardController.java`, `service/dashboard/PlacementView`, `foremen-frontend/src/features/dashboard/components/DashboardGrid.tsx`, `WidgetTile.tsx`, `app/pages/DashboardPage.tsx`.
  - Test: `ui-dashboard.e2e.ts` TC-B5-01 (skipped as BUG-2 in FINDINGS).
  - _Requirements: R24.2; FOR-10 R10_
  - _Depends on: none_
- [x] 2. Widgets show the raw status `WITH_BUYER` instead of the localized stage name
  - Triage: observed: the status column of "Najbliższe dostawy" and the legend of "Zakupy wg etapów" show `WITH_BUYER` in PL and RU; expected: the stage label ("U kupca" / "У закупщика"). Layer: frontend. Suspect: `features/dashboard/renderers/shared.tsx` (`useCellFormatter` renders `format: STATUS` as plain text), pie/chart renderers.
  - Test: TC-B5-01 status check (skipped as BUG-3 in FINDINGS).
  - _Requirements: R24.2, R12_
  - _Depends on: 1_ (same renderers, presentation block comes with the config)
- [x] V1. Validate Round 1
  - Rebuild, remove `.skip` from the BUG tests of the folder, run `npx e2e run tests/for11/00-procurement-foundation`.
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1
- **Wave 2:** 2
- **Wave 3:** V1

## Round 1 — fixes and validation results (2026-11-16)

| Bug | Fix | Files |
|-----|-----|-------|
| 1 | `PlacementView` gets a `render` hint `{title, columns:[{field,format}], links, presentation}` for AVAILABLE placements only (null otherwise; never dataset/filters/measures, not named `config`, so FOR-10 TC-A9-13 still holds). `WidgetTile` builds its config from it, so links work; route permissions still apply. | `service/dashboard/PlacementView.java`, `DashboardLayoutService.java`; `features/dashboard/types/dashboard.ts`, `components/WidgetTile.tsx` |
| 2 | `useCellFormatter` translates `STATUS` values (and status-like `ENUM` columns) with the `purchasePlanner.stage.*` keys; tables, pie legend/tooltip and chart tables use it. | `features/dashboard/renderers/shared.tsx` |

Tests: `DashboardRenderHintsTest` (new), `DashboardControllerIntegrationTest`, `DashboardLayoutServiceTest`,
`DashboardPlacementsDefaultsNotificationsIntegrationTest`; vitest `status-labels.test.tsx` (new).
Validation: stack rebuilt; `npx e2e run tests/for10 tests/for11` — 505 passed, 0 failed after the toast-timeout
fix in FOR-11-02 tests, 9 skipped (environment / not automated); the BUG tests of
`tests/for11/00-procurement-foundation/ui-dashboard.e2e.ts` and `ui-i18n-bugs.e2e.ts` run unskipped and pass.
Note: the PL widget label for `WITH_BUYER` is now "U zakupowca" (planner dictionary) while a widget title says
"U kupca"; wording alignment is left to the product owner.

## Round 2 (2026-12-24)
Decisions from the user (2026-12-24): shop gross minus shop VAT 23% gives the purchase net; the project VAT (or a per-position VAT) gives the client gross. The data fix for existing materials is NOT wanted: leaf 2 is dropped.
Screen URL: https://app.foremen.eu/projects/3/positionApprovals (client price) and the staff Purchases tab of the same project. Reported from the client call (item 7: product card, gross vs net, project VAT). The client-side consumers are in FOR-11-02 Round 8, the planner form in FOR-11-01 Round 5.
Model: shop gross B -> purchase net NZ = round2(B / 1.23) -> client gross BZK = round2(NZ x (1 + sale VAT of the position)). The sale VAT of a position defaults to the project VAT (`projects.vat_rate_id`) and can be chosen per position (`purchase_positions.sale_vat_rate_id`, already present, R7.1).
- [x] 1. Shop price model: a pure helper for gross -> net -> client gross, and the project VAT as the default sale VAT of a position
  - Triage: observed, the 23 / 8 factors were repeated as literals in `SlotCatalog`, `ClientViewAssembler` (analogs forced to 8), `ClientMaterialChoiceService.add` and `PurchasePositionService` / `EstimateSyncService` defaults; expected, one helper and the project VAT as the default. Layer: backend (+ frontend helper `position-approval/lib/shop-price.ts`).
  - Fix: `ShopPriceMath` (`netFromShopGross`, `netFromGross`, `grossFromNet`, `shopGrossFromNet`, `clientGrossFromShopGross`, `round2`) and `ProjectVatDefaults` (`saleVat`, `saleVatRate`, `find`); the literal defaults replaced.
  - Locale: none. Notifications: none.
  - _Requirements: FOR-11-00 R7.4, R7.7, R3.3_
  - _Depends on: none_
- [ ] 2. Optional data fix: materials already imported with the shop gross in `purchasePrice` / `costNet`
  - Dropped by the user (2026-12-24): existing materials are not corrected. Not implemented.
  - _Requirements: FOR-11-00 R7.4_
  - _Depends on: 1_
- [x] V2. Validate Round 2 in the browser (leaf 1; leaf 2 dropped)
  - _Depends on: 1_
## Parallel execution plan (waves) - Round 2
- **Wave 1:** 1.
- **Wave 2:** V2.
## Round 2 - validation results (2026-12-24)
- 1: PASS. Project 2 (VAT 8%): the manual import form with 499,95 stored 406,46 as `purchase_price`, `cost_net` and `retail_net` with `retail_gross` 499,95, and the client card shows 438,98 (no double VAT). A link import of 194,39 stored 158,04 net. The manager's analog dialog follows the same model (299,99 -> 243,89 -> client 263,40). A per-position VAT of 23% chosen in "Wybierz materiał" was saved on position 7398 while the others kept 8%.
- 2: dropped by the user; left unchecked on purpose. V2 closes the round on leaf 1 alone.
- Note: this section was rewritten on 2026-12-24 after a concurrent write corrupted it (fragments of FOR-11-01 Round 5 were mixed in); Round 1 is unchanged.
