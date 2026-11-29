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
