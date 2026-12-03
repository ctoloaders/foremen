# Bug report: FOR-04-19-work-catalog-rework

## Round 1 (2026-11-27)

Screen: work catalog (`/catalog/works`, `WorkCatalogList.tsx`) as WORKER.

- [x] 1. Remove the work price from the work catalog for the WORKER role (and everywhere a WORKER can see it, including the estimate)
  - Triage: a WORKER sees work prices: the catalog's labour price column (`costCell.labourPrice`), the work
    item's `internalPrice`, `/api/work-prices` (`netPrice`), and in the estimate the per-unit work price, the
    labour value of every cell, the works subtotals/totals, the package summary and the generic estimate /
    estimate-line totals. Expected: no work price anywhere for the WORKER role. Layer: both.
  - Fix (as decided by the user): the backend clears the fields from the DTO for the WORKER role through the
    `getAdminOnlyFields()` override (the inherited masking): `WorkItemService` → `internalPrice`;
    `WorkPriceService` → `netPrice`; `EstimateService` → `totalNet`, `totalVat`, `totalGross`;
    `EstimateLineService` → `unitPrice`, `valueNet`. The override returns the fields only for the WORKER role, so
    the other non-admin-staff roles (SALESMAN, OTHER) keep their prices. Values built outside the generic read
    path are cleared for the WORKER role at the point they are built: the catalog `costCell.labourPrice`, and the
    estimate matrix (`unitPrice`, `baseUnitPrice`, cell `labour` / `baseLabour`, works subtotals and totals,
    package summary). The estimate margins endpoint is refused (403) for the WORKER role. The material cost
    ranges stay (they are not work prices). The `WORK_PRICES` grant is kept.
  - UI: for the WORKER role the catalog hides the labour price column, the work item page hides the price block,
    and the estimate hides the work price labels (per-unit price, works subtotals/totals, package summary).
  - _Requirements: FOR-04-19 catalog cost cell; FOR-05-03 estimate; FOR-03-08 API protection_
  - _Depends on: none_
- [x] V1. Validate Round 1
  - WORKER: no labour price column and no price labels in the catalog and the estimate; the APIs return the
    work-price fields as `null` and margins as 403. MANAGER/ADMIN/SALESMAN: unchanged.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — changeset, service masking and column gate (one coupled change).
- **Wave 2:** V1.

## Round 1 — validation results (2026-11-28)

Local stack (rebuilt backend and frontend), WORKER `info+valera@foremen.eu`, MANAGER `katarzyna@loaders.dev`, SALESMAN `probe.salesman@example.com`.

| Check | WORKER | MANAGER | SALESMAN |
|---|---|---|---|
| `GET /api/work-items` `costCell.labourPrice` | 0/50 non-null ✅ | 50/50 | 50/50 |
| `GET /api/work-prices` `netPrice` | 0/50 non-null ✅ | 50/50 | 50/50 |
| Estimate matrix, project 2: row `unitPrice` / cell `labour` | 0/209, 0/335 ✅ | 209/209, 335/335 | — |
| Estimate matrix `totals.works` | null; materials kept ✅ | value | — |
| `GET /api/estimates/project/2` totals | null ✅ | values | — |
| `GET /api/estimate-lines` `unitPrice` / `valueNet` | null ✅ | — | — |
| `GET /api/estimates/project/2/margins` | 403 ✅ | 200 | — |
| Catalog table (desktop) | no "Robocizna" column ✅ | "Robocizna" shown | — |
| Estimate tab, DRAFT project 8684 (worker added locally for the check, removed after) | no works total, no unit price, no group works subtotal, no "Robocizna" ✅ | — | — |

`ReadOnlyAdminService` now applies the admin-only masking on every generic read (list, by-id, extended, batch) and
rebuilds records with the masked components cleared. Tests: `WorkerPriceAndPayrollScopeTest` 6/6,
`PermissionMaskingPropertyTest`, `EstimateMatrixControllerAbacTest`, `EstimateMarginsControllerAbacTest` pass;
frontend 1419/1419 in the touched areas.

Dashboard widgets (added after the user's follow-up): a `Dataset` can now declare `workerHiddenFields()`; the
query engine treats those fields as forbidden for a WORKER caller, so a widget (or a builder preview) that selects,
filters, groups, sorts or aggregates by one of them is refused with 403 `error.dashboard.widget.disabled`
(reason `NO_ACCESS`). Declared on the datasets a WORKER can reach that carry work prices: `WORK_PRICES`
(`netPrice`), `ESTIMATES` (`totalNet`, `totalVat`, `totalGross`), `ESTIMATE_LINES` (`unitPrice`,
`unitPriceOverride`, `valueNet`). `WORK_REPORTS` has no price field; `OFFERS` / `AMENDMENT_LINES` need resources
the WORKER role does not hold. Test: `DashboardQueryEngineIntegrationTest.workerHiddenFieldRefused` (WORKER 403,
MANAGER rows) — 11/11. V1 stays open until dev is redeployed.

## Dev validation (2026-11-28)

Dev (after deploy of root `d29ccff`, frontend `ba22b13`): test users created through the app (MANAGER 20, WORKER 21, `test+qa2-*@example.com`) on test project 31 (set to ACTIVE for the checks, back to CANCELLED after; both users deactivated). On dev the WORKER role holds `PAYROLL` READ and `WORK_CATALOG` READ, but not `WORK_PRICES` or `ESTIMATE`.

| Check | WORKER 21 | MANAGER 20 |
|---|---|---|
| `GET /api/work-items` `costCell.labourPrice` | 0/50 non-null ✅ | 50/50 |
| Catalog table (browser) | no "Robocizna" column ✅ | — |
| `GET /api/work-prices` | 403 (no grant on dev) | 50/50 non-null |
| Estimate matrix / margins, project 31 | 403 (no `ESTIMATE` grant on dev) | 200, prices present |

The estimate masking and the dashboard dataset rule are covered by the local checks and tests (the WORKER role
cannot reach these resources on dev).

## Round 2 (2026-12-03)

Screen URL: https://dev.foremen.eu/catalog/works

- [~] 1. A worker sees the cost of their own works (by their worker type)
  - Triage: observed, a WORKER has no cost column in the catalog. Expected, the worker sees, for each work, the amount they are paid, taken from their worker type (and seniority). Layer: both. Backend: a read model that returns the worker's rate for each work item (FOR-06-10 worker cost rates, `WorkerCostService`), exposed only to the caller's own rate, never the sales price or other workers' rates. Frontend: a column in `WorkCatalogList.tsx` shown only for a WORKER. Open question: is the amount the rate per unit of the work, or a derived price (rate x norm)? Needs a money-visibility rule (sensitive field guard).
  - _Requirements: FOR-04-19 (catalog list); FOR-06-10 (worker rates)_
  - _Depends on: none_
- [ ] V2. Validate Round 2 in the browser
  - As a WORKER with a worker type, open `/catalog/works`: own rate is shown for each work, no sales price; as a manager nothing changes.
  - _Depends on: 1_

## Parallel execution plan (waves) - Round 2
- **Wave 1:** 1.
- **Wave 2:** V2.

## Round 2 - implementation status (2026-12-03)

Decision: the worker sees only the resulting pay (our price through the worker type and seniority). Implemented in `WorkItemService.attachCatalogData` through `WorkerCostService.unitPayResolver`: for a WORKER the labour price field carries the worker's own pay (internal price first), and the catalog column is shown as "Twoja stawka". Never the client price. Unit tests pass; not checked as a worker in the browser (no worker credentials locally). V2 stays open.
