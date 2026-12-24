# Bug report: FOR-05-16-package-works-table

Screen URL: https://dev.foremen.eu/projects/13/estimate

## Round 1 (2026-12-24)

- [ ] 13. The package price per m² comes from the current data of the "Package works" tab and is frozen only when the project becomes ACTIVE
  - Triage: observed, `[data-testid="estimate-package-price-m2"]` ("209,42") shows `offer_packages.zl_m2`, a stored cache. `EstimatePackagePricingService.pricingOf` reads `offerPackage.getZlM2()`. The cache is rewritten only by `PackageWorksService.save` and by the assortment position save (`AssortmentPositionService`), so it goes stale when anything else behind the price changes (a work price in the catalog, a package assortment price or quantity edited elsewhere, a new active package). It also never freezes: an ACTIVE or COMPLETED project follows later edits of the package table. Expected: until the project is ACTIVE the price is computed from the current `/assortment?tab=package-works` data (volumes, work prices, construction percent, design price, package finishing), and from the moment of activation it stays at the value it had. Layer: both. Suspect: `EstimatePackagePricingService.pricingOf`, `EstimateMatrixAssembler.packageSummary`, `PackageWorksService.priceOf` / `finishingPerM2` / `catalogPrices` (the live calculation already exists there), `ProjectActivationService.activate` / `activateForImport`, `ProjectActivationSignal`, `ProjectEntity`.
  - Fix plan: (1) extract the live calculation of one package into a reusable `PackagePriceService.currentPricePerM2(packageId)` (reuses `PackagePriceCalculator`, `PackageWorksService` helpers), no write. (2) New columns `projects.package_price_m2 NUMERIC(14,2) NULL` and `projects.package_price_frozen_at TIMESTAMPTZ NULL`, changeset next free number, registered last, back-filling every project that is already ACTIVE or later and has a package with the current `offer_packages.zl_m2`. (3) A listener on `ProjectActivatedEvent` (published by all three activation paths) writes the frozen value of the applied package in the same transaction; removing or changing the package on an ACTIVE project does not change a frozen value of the same package. (4) `pricingOf` uses the frozen value when set, otherwise the live value; the estimate matrix, offer prices and offer snapshot totals all go through `pricingOf`, so they agree. (5) `offer_packages.zl_m2` stays as a cache for lists (assortment page); it is no longer the source for an estimate.
  - Side effect to confirm: until activation an offer that was already sent shows its own price from the offer snapshot (FOR-05-07b stores totals), so a sent offer does not move. A project in DRAFT, READY_TO_OFFER, OFFERED or APPROVED follows the table, so the next "Prepare offer" picks up the new price.
  - _Requirements: FOR-05-16 R2.6, R4.3, R4.7_
  - _Depends on: none_
- [ ] V1. Validate Round 1 in the browser
  - On a DRAFT project with a package: change a volume on `/assortment?tab=package-works`, Save, reopen the estimate, the price per m² equals the table figure. Change a work price in the catalog, the estimate figure follows without opening the package table. Activate the project, then change the table again: the estimate keeps its price. A project that was ACTIVE before the fix keeps its current price.
  - _Depends on: 13_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 13.
- **Wave 2:** V1.
