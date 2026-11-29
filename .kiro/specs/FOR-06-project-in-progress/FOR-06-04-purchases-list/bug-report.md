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
