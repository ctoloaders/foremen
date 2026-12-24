# Bug report: FOR-06-06-margin-matrix

Screen URL: https://dev.foremen.eu/projects/5/marginMatrix

## Round 1 (2026-11-29)

- [x] 1. A purchased material linked to a work group, or to a work group and a work, enters the margin as the receipt net of the receipt VAT, against the client price net of the project VAT
  - Triage: observed — `Linked_Material_Cost` is the sum of `ProcurementLine.lineTotal` for lines matched to a planned material. A line linked only to a work category or a work item is not in that sum, and the receipt total is not reduced by the VAT printed on the receipt. Expected — for such a line, the cost is the receipt amount minus the VAT on that receipt (example: 23 percent). The client sale price is the gross price. Its net is that gross divided by the project's VAT (example: 8 percent). The margin takes the difference of those two nets. Layer: both. Suspect: `Margin` material-cost assembly, the margin overall row.
  - Worked example to confirm at approval: receipt gross 123, receipt VAT 23 percent → cost net 100. Client gross 108, project VAT 8 percent → sale net 100. Margin on that line is sale net minus cost net. The receipt VAT is the rate on the document, not the project rate. Planned-material lines keep the current linked-cost rule unless this example is meant to cover them too.
  - _Requirements: FOR-06-06 R3_
  - _Depends on: none_ (needs the FOR-06-04 work-group link before such a line exists)
- [x] V1. Validate Round 1 in the browser
  - A purchase linked to a work category, with a known receipt VAT and a client gross price, changes the margin overall by sale-net minus receipt-net, using the project VAT for the sale net and the receipt VAT for the cost. The row is visible in the margin explanation, not only inside an indirect-expense bucket.
  - _Depends on: 1_
  - Checked locally: receipt 123 at 23% and client 108 at the project 8% show as "Zakup do grupy robót (marża)" 0.00, which is sale net 100 minus cost net 100.

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — margin math for a work-group purchase. Starts after the FOR-06-04 link is saved.
- **Wave 2:** V1 — browser validation, depends on 1.

## Round 2 (2026-11-30)

Screen: `http://localhost:3000/projects/9617/marginMatrix`

- [x] 1. The seniority bonus is part of the project margin only when it was in force at report approval
  - Triage: observed — fact labour cost is `Base_Cost × (1 + member tier uplift)`. `users.seniority_pct` is ignored (FOR-07-06 R2.5 leaves this matrix unchanged), and the percent can be edited later, so today's value is not the value at approval. Expected — fact labour cost is `Base_Cost × (1 + member tier uplift + seniorityPct)` using the seniority percent that was active when that report was approved. Plan cost stays the base tier and does not add seniority. A report approved while the percent was 0 stays without the bonus even if the percent is raised afterwards. Layer: backend. Suspect: `MarginMatrixService` fact-cost resolution, a snapshot written when a report is approved.
  - Already-approved reports have no snapshot. Default: they stay without a seniority bonus. A one-time backfill from the current percent is a separate choice.
  - The tier itself stays the project membership worker type. The user worker type edited on the payroll card is not what this matrix uses.
  - _Requirements: FOR-06-06 fact labour cost (R1, R4)_
  - _Depends on: none_
- [x] V2. Validate Round 2 in the browser
  - On `/projects/9617/marginMatrix`, an approved report whose worker had a seniority percent at approval increases the fact labour cost by that percent. Raising the percent afterwards does not change that report's cost. A report approved at 0 percent does not gain the bonus.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — snapshot seniority at approval and use it in the fact labour cost.
- **Wave 2:** V2 — browser validation.

## Round 2 — validation results

On `/projects/9617/marginMatrix`, work "Zabezpieczenie na czas prac…" shows plan cost 240.00 and fact cost 396.00 while every approved report has a null seniority snapshot.

Setting `seniority_pct_at_approval = 0.10` on report 310 only raised that report's derived cost from 132 to 144 (10% of the 120 base) and the work fact cost from 396 to 408. Plan cost stayed 240. The snapshot was set back to null, and the matrix returned to 396. Reports approved earlier stay without the bonus.

## Round 3 (2026-12-23)
Screen URL: https://app.foremen.eu/projects/3 (project page tab strip; execution tab `/projects/3/marginMatrix`). Reported from the client call.
- [x] 1. Temporarily disable the "Marża" tab on the project page
  - Triage: observed, `WORKSPACE_TABS` declares `marginMatrix` (execution) and `margins` (design) unconditionally, and `resolveDesignSelectorTabs` filters by permission only and ignores `visibleFor`, so hiding only one entry still leaks the tab into the execution-stage design selector. Expected, no margin tab anywhere on the project page, a direct URL falls back to the default visible tab, and one switch turns it back on. Layer: frontend. Suspect: `features/project-workspace/workspaceTabs.ts`, `state/resolveWorkspaceTabs.ts`, `state/resolveDesignSelectorTabs.ts`, `types.ts`, new `config/feature-flags.ts`, `vite-env.d.ts`.
  - Fix plan: `FEATURE_FLAGS.projectMargin` read from `VITE_FEATURE_PROJECT_MARGIN` (default `false`). Add `featureFlag` to the tab contract, set it on `margins` and `marginMatrix`, and apply one shared `isTabEnabled(tab, project)` (flag plus `visibleFor`) in both resolvers. `resolveActiveTab` then resolves a hidden tab URL to the default tab. Keep `MarginsTab`, `MarginMatrixPanel`, the `MARGIN_MATRIX` resource, the backend margin endpoints and margin calculation untouched. Check that no seeded dashboard widget links to a hidden tab (`dashboard-widgets/lib/builder.ts`) and skip disabled tabs in link generation. The same flag hides the design `margins` tab owned by FOR-05-06 (see its Round 1); this leaf adds the flag and the shared predicate.
  - _Requirements: FOR-06-06 (margin matrix tab visibility)_
  - _Depends on: none_
- [x] V3. Validate Round 3 in the browser
  - On a project in each stage: no margin tab in the strip or the design selector; `/projects/<id>/marginMatrix` and `/margins` open the default tab; every other tab still shows. With `VITE_FEATURE_PROJECT_MARGIN=true` the tabs return.
  - _Depends on: 1_
## Parallel execution plan (waves) - Round 3
- **Wave 1:** 1.
- **Wave 2:** V3.
## Round 3 - validation results (2026-12-24)
- 1: PASS. ACTIVE project 2 as ADMIN: no "Marża" tab in the strip or in the "Projektowanie" selector; `/projects/2/marginMatrix` and `/projects/2/margins` open the default tab. The flag-on case is covered by `isTabEnabled.test.ts` (vitest sets `VITE_FEATURE_PROJECT_MARGIN=true` for the existing resolver tests).
