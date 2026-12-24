# Bug report: FOR-06-05-materials-matrix

Screen URL: https://dev.foremen.eu/projects/5/materialsMatrix

## Round 1 (2026-11-29)

- [x] 1. A purchased material linked to a work group, or to a work group and a work, is shown as its own row, with no plan percent
  - Triage: observed — the matrix rows are only planned materials (one row per branch and concrete material). A purchase that is not one of those materials does not appear, and every row has a fulfilment percent against the plan. Expected — a purchase linked to a work category, or to a work category plus a work item, is an extra row: the purchased material, the group (and the work when set), the purchased quantity and amount. That row has no plan percent and no plan bar. Planned-material rows stay as they are. Layer: both. Suspect: the materials-matrix read model and `MaterialsMatrix` row rendering. The link itself is FOR-06-04 Round 1.
  - This changes R1, which says the matrix is plan-versus-fact for planned materials only and drops every other purchase line.
  - _Requirements: FOR-06-05 R1, R5_
  - _Depends on: none_ (needs the FOR-06-04 work-group link to exist before a row can appear)
- [x] V1. Validate Round 1 in the browser
  - After a purchase is linked to a work category, and another to a category plus a work, both appear on the materials matrix as their own rows. Neither row shows a plan percent. A planned material row still shows its percent.
  - _Depends on: 1_
  - Checked locally: the linked receipt is its own row, "PRACE WSTĘPNE, DEMONTAŻE", labelled "bez % planu".

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — extra rows in the read model and the matrix. Starts after the FOR-06-04 link is saved.
- **Wave 2:** V1 — browser validation, depends on 1.

## Round 2 (2026-12-24)

Screen URL: https://dev.foremen.eu/projects/32/materialsMatrix

- [~] 12. Temporarily hide the "Materiały" tab
  - Triage: observed, `workspace-tab-materialsMatrix` is shown to every user with `PURCHASES` READ on an `ACTIVE` or `COMPLETED` project. Expected, the tab is not shown for now and can be switched back on without code changes to the panel. Layer: frontend. Suspect: `features/project-workspace/workspaceTabs.ts` (entry `materialsMatrix`), `config/feature-flags.ts`.
  - Fix plan: reuse the existing build-time flag mechanism of `marginMatrix` (`featureFlag` on the tab entry). Add `projectMaterialsMatrix` (on only when `VITE_FEATURE_PROJECT_MATERIALS_MATRIX === "true"`) and set it on the tab. The panel, the backend read model and the dashboard widgets stay untouched. A direct URL `/projects/{id}/materialsMatrix` then falls back like any unavailable tab. Tests: the workspace tab tests that list the execution tabs get the flag off by default.
  - _Requirements: FOR-06-05 R6 (tab surface)_
  - _Depends on: none_
- [~] V2. Validate Round 2 in the browser
  - On `/projects/32`: the "Materiały" tab is gone from the tab bar; the other execution tabs are unchanged; opening `/projects/32/materialsMatrix` does not render the matrix.
  - _Depends on: 12_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 12.
- **Wave 2:** V2.

## Round 2 - validation results (2026-12-24)

- 12: implemented with the flag `projectMaterialsMatrix` (`VITE_FEATURE_PROJECT_MATERIALS_MATRIX`, off unless set to "true"). Tab resolver tests: with the flag off the tab is absent and `purchases` stays; with it on the tab is back (1224 frontend tests pass with the flag on in vitest). Deployed to dev (Cloud Build SUCCESS for frontend and backend, containers healthy). Not looked at in a browser on dev (no dev login), so the item stays `[~]`: open `/projects/32` and confirm the "Materiały" tab is gone.

