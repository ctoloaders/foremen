# Bug report: FOR-06-04-purchases-list

Screen URL: https://dev.foremen.eu/projects/5/purchases

## Round 1 (2026-11-29)

- [x] 1. A purchased material can be linked not only to a material already assigned to work on the estimate. It can be linked to a work group, or to a work group plus a specific work
  - Triage: observed — reconciliation (`MANUAL_MATCHED`) points a purchase line at one planned concrete material (`ProcurementLine.matchedMaterialId`). A line that is not that material can only be classified as an unplanned expense (complaint, fuel, unforeseen, and the other `UnplannedExpenseCategory` values). Expected — the same line can be linked to a work category alone, or to a work category and one work item, without a planned material. The materials matrix and the margin matrix read this link (those screens are their own rounds). Layer: both. Suspect: `ProcurementLine` match fields, the purchases re-link dialog.
  - Product change, not a defect against R2. R2 only re-links to a planned material. This round adds a second target: work category, optionally with a work item. It does not replace the existing material match or the unplanned-expense categories.
  - _Requirements: FOR-06-04 R2, R4, R6_
  - _Depends on: none_
- [x] 2. If no suitable planned material is found, AI auto-detection is the fallback
  - Triage: observed — a line that does not match a planned material stays unmatched until someone classifies it by hand. Expected — after the planned-material match finds nothing suitable, an AI suggestion proposes the work category, and the work item when it can, and the user can accept that link. The manual material match, the manual work-group link, and the unplanned-expense categories stay available. Layer: both. Suspect: the purchase match step and the re-link dialog.
  - Fallback only. It does not replace a confident planned-material match.
  - _Requirements: FOR-06-04 R2, R4_
  - _Depends on: 1_
- [x] V1. Validate Round 1 in the browser
  - On the local purchases tab: link one receipt line to a work category only, and another to a work category plus a work item. Both save and stay after reload. A line can still be matched to a planned material, and can still be marked unplanned. A line with no suitable planned material gets an AI suggestion of a work category, and of a work item when the suggestion has one, and accepting it saves that link.
  - _Depends on: 1, 2_
  - Checked locally on project 2: the receipt line has the work-group selects, the receipt VAT and the client gross, and "Dobierz grupę" stores the suggested category. The line stays linked after reload.

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — the new link target on the purchase line and in the re-link dialog.
- **Wave 2:** 2 — AI fallback when no planned material fits. Same match flow as 1.
- **Wave 3:** V1 — browser validation, depends on 1 and 2.

## Round 2 (2026-12-23)

Screen URL: https://dev.foremen.eu/projects/36/purchases

- [x] 1. Add a label to every filter, with i18n
  - Triage: observed — the three filters in `[data-testid="purchases-filters"]` show only the selected value ("Wszystkie", "Wszystkie", "Wszystkie"), so the user cannot tell which filter is which. Expected — each filter has a visible label from `pl.json` / `ru.json`. Layer: frontend. Suspect: `PurchasesPanel.tsx`, `components/*Filters*`, `locales/pl.json`, `locales/ru.json`.
  - _Requirements: FOR-06-04 R1_
  - _Depends on: none_
- [x] 2. Add pagination, and remember filters and pagination
  - Triage: observed — `[data-testid="purchases-list"]` loads the whole list and resets filters on return. Expected — server or client pagination (page, page size) and filters plus page persisted across navigation and reload (URL search params, or per-project session storage, matching how other tables in the app remember state). Layer: both if the list endpoint is not paged yet, otherwise frontend. Suspect: `PurchasesPanel.tsx`, `api/*`, the procurement lines list endpoint and its service.
  - _Requirements: FOR-06-04 R1_
  - _Depends on: 1_
- [ ] 3. Tick purchase lines and create a draft materials proforma from the selection (moved to spec FOR-06-14-purchases-to-proforma)
  - Triage: observed — no selection on `[data-testid="purchases-list"]`. Expected, as reported:
    - A checkbox on every line. The selection shows the total sum. Proforma type is "construction materials".
    - The create-proforma form has two modes. Mode 1: one proforma row per selected line, with an editable client price (default client price = purchase price). Mode 2: lines grouped by purchase day, one row per day ("purchase of day 22.11.2026", number of lines, sum), with an editable client price (default = purchase price).
    - Each purchased line gets a "proforma issued" flag. A flagged line cannot be selected or invoiced again.
    - The proforma lands in the common proforma list (payments tab).
    - VAT is selectable; default is the project VAT, or 8% if the project has none. Proforma prices are gross; net is recalculated from gross.
    - Lines for the package consumables row (special construction material "package consumption", flag "package") are excluded from the proforma.
  - Layer: both. New link from `ProcurementLine` to the proforma, a "proforma issued" marker, a draft-proforma creation endpoint, and a dialog. Suspect: `ProcurementLine`, `PurchasesPanel.tsx`, the FOR-11-03 `ClientProforma` service and the payments tab list.
  - Feature-sized: it touches the FOR-11-03 proforma domain (entity, numbering, payments list) and FOR-05-15 (package consumption row). Proposal: move into its own spec (e.g. FOR-06-14-purchases-to-proforma) and keep this leaf as the pointer. Needs a decision from you. Open questions: (a) is the "package consumption" row from item 5 of the assortment round a prerequisite for the exclusion rule; (b) should the day-grouped proforma keep a link to each underlying line; (c) is the proforma created as a FOR-11-03 `ClientProforma` with type "construction materials", or a new type.
  - _Requirements: FOR-06-04 R1, R2 (to be amended); FOR-11-03 (proforma)_
  - Split out: requirements, design, tasks and test-cases are in `.kiro/specs/FOR-06-project-in-progress/FOR-06-14-purchases-to-proforma/`. Product decisions are recorded there. This leaf closes when that spec is done.
  - _Depends on: 2_
- [x] 4. Row edit mode: highlight the row, collect changes, show Save and Cancel
  - Triage: observed — `[data-testid="purchases-row"]` (for example "Bricoman 18/05/2026") applies each change immediately. Expected — while the user edits, the row is highlighted, changes are staged locally, and two buttons appear: Save and Cancel. Editable fields: link to a material, link to a work (when the material was not in the estimate), cost category. Save sends the staged changes; Cancel drops them. Layer: frontend, unless the current endpoints cannot take material, work and cost category in one request. Suspect: `PurchasesPanel.tsx`, the row component, the re-link dialog, the reconcile API.
  - _Requirements: FOR-06-04 R2, R4_
  - _Depends on: 1_
- [ ] V2. Validate Round 2 in the browser
  - On `/projects/36/purchases` (dev, or local with the same data): filters have labels in PL and RU; pagination works and filters and page survive a reload; a row enters edit mode with Save and Cancel; items marked FEATURE-SIZED are validated only after the split spec is approved.
  - _Depends on: 1, 2, 3, 4_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — filter labels. Same file as 2 and 4, so they follow.
- **Wave 2:** 2, 4 — pagination and edit mode. 2 touches the list query and filters; 4 touches the row component. Different files.
- **Wave 3:** 3 — proforma from selection. Needs the paginated list, since the selection and total live there.
- **Wave 4:** V2 — browser validation.

## Round 2 — validation results (2026-12-23)

Items 1, 2 and 4 checked in the browser on the local stack, project 2 (`/projects/2/purchases`), and deployed to dev (commit `fa4f282`, Cloud Build SUCCESS, new chunk is in the dev container).

- 1: the three filters show labels "Dokument", "Stan dopasowania", "Kategoria nieplanowana".
- 2: the pager shows "Wyświetlanie 1-1 z 1", "1 / 1" and a page-size select. Remembered filters and page are covered by unit tests; the browser had one page only, so a page above 1 was not exercised.
- 4: Edit turns the row amber and shows Save and Cancel. Cancel changes nothing on the server; Save closes the edit mode. Not checked on dev, because I have no dev login.
- 3: not implemented, see the new spec.
