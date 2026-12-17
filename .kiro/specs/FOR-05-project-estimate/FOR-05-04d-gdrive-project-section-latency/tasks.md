# Implementation Plan: Gdrive import PROJECT section latency and cancel (FOR-05-04d)

## Background

On dev the PROJECT section of a Google Drive import stayed in PARSING for more than 12 minutes while the
job had `cancel_requested = true`. `StatusSignalReader` (FOR-05-04c task 22.1) reads every parse group one
after another, and a failing seeded script makes `ScriptCatalogRunner` generate new scripts with the AI
(1-2 minutes each). The cancel flag is never checked inside that loop.

## Tasks

- [x] 1. Status detection without AI and with cancellation
  - [x] 1.1 Detection-only parse path in `StatusSignalReader`
    - Status detection must not trigger AI script generation or the AI re-parse. Use the active catalogue
      scripts only (or the job's cached `ParseOutcome`); a group whose script fails is "not read" (no signal,
      not in `groupsRead`). The writing sections keep the full AI path unchanged.
    - Unit test: a failing seeded script during detection never calls the generator or the AI.
    - _Requirements: 27 (project status detection), 22 (script catalogue)_
  - [x] 1.2 Honour `cancel_requested` in the parse loops
    - Check the job's cancel flag between groups in `StatusSignalReader` and between generation attempts in
      `ScriptCatalogRunner` (and between AI re-parse steps in `SheetParseOrchestrator` when simple). On cancel
      stop promptly and end the section through the existing mechanism, with no new status.
    - Unit test: cancel before or between groups stops the reader and the runner without further generator calls.
    - _Requirements: 8 (job cancellation)_
- [x] 2. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature
    grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group, MD report
    template). API scenarios against the Dockerized app: import start, cancel while the PROJECT section runs,
    detection with a non-matching workbook.
  - _Requirements: 1.1, 1.2_

- [x] 3. Harmonogram dostaw: keep the product link and its comment, import the product by link
  - [x] 3.1 Persist the Link column and the row comment
    - In `DeliveriesSectionWriter` (and the `DOSTAW` parser script if the column is not extracted) make sure
      every row's product link (usually column "Link") is always stored on the created material and on the
      purchase position, so it can be reused later; a link longer than the column must not be dropped
      (store it in a dedicated long field or the note). Carry over the row comment text into the position
      note. Report entries for rows whose link could not be stored.
    - Unit tests: link kept as is, long link kept, comment copied, row without link/comment unchanged.
    - _Requirements: FOR-05-04b R13 (deliveries section)_
  - [x] 3.2 Import the product by its link (producer and picture)
    - For a row that has a link, reuse the existing "import by link" component of the product catalogue
      (see `MaterialAiController` `/api/project-materials/ai/import` and the apply-analog flow of
      `PositionVariantController`) instead of writing new scraping code, to fill the producer and download the
      picture of the created material. Run it in the background of the section so a slow or failing shop page
      never blocks or fails the import: soft-fail with a report entry, keep the link. Respect the AI feature
      configuration rule (`AiFeatureCatalog`) if a new Gemini call is needed, and the stub switches.
    - Unit tests: producer and image filled on success, the section continues and reports on failure/timeout,
      cancel stops further link imports.
    - _Requirements: FOR-05-04b R13_
- [x] 4. Harmonogram dostaw: import planned materials that have no first variant yet
  - [x] 4.1 Detect and parse the planned-materials block
    - At the bottom of the sheet there can be planned materials at the earliest stage that have no first
      variant (no product yet). Extend the `DOSTAW` parser to detect that block and return rows with the room and
      the material type (and quantity, comment, link if present).
    - Unit tests on a fixture with and without the block.
    - _Requirements: FOR-05-04b R13_
  - [x] 4.2 Create positions for the approval workflow
    - In `DeliveriesSectionWriter` create a purchase position for each planned row, in the stage used by the
      existing position-approval workflow for positions without a first variant, linked to the room and the
      material type. Determine the work the material is expected for from room plus material type through the
      work/material-consumption norms, set the position's work link when the match is unique, else leave it unset and
      report `plannedMaterialWorkUnresolved`. Idempotent (natural key), tagged for the section's delete, counted in the
      section totals and shown in the report.
    - _Requirements: FOR-05-04b R13, FOR-11 position approvals_
  - [x] 4.3 Refresh the seeded parser script when the packaged one changes
    - `ScriptCatalogSeeder` skips a group that already has a version, so databases that already hold the
      `DOSTAW` seed never get the planned-materials parser of 4.1. At startup compare the packaged script
      source with the ACTIVE `SEED` version (hash); when it differs and that version has no AI-generated
      successor in use, insert the packaged source as a new `SEED` version and make it ACTIVE (older versions
      stay as history). Idempotent, logged, covered for every group.
    - Unit tests: unchanged source does nothing, changed source adds a new active SEED version, AI versions are
      not touched.
    - _Requirements: FOR-05-04c R1_
- [x] 5. Extend test-cases.md
  - Add the scenarios for tasks 3 and 4 to `test-cases.md` (link stored, producer and picture imported, planned
    positions created and visible in the approval list, rerun idempotency), following the
    `.kiro/steering/test-cases.md` standard.
  - _Requirements: FOR-05-04b R13_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2"] },
    { "id": 2, "tasks": ["2"] },
    { "id": 3, "tasks": ["3.1"] },
    { "id": 4, "tasks": ["3.2"] },
    { "id": 5, "tasks": ["4.1"] },
    { "id": 6, "tasks": ["4.2"] },
    { "id": 7, "tasks": ["4.3"] },
    { "id": 8, "tasks": ["5"] }
  ]
}
```
