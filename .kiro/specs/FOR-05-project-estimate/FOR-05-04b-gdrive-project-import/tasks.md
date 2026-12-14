# Implementation Plan: FOR-05-04b-gdrive-project-import — Create a project by importing a workbook from Google Drive

## Overview

Backend (root repo, `foremen-backend/`) adds a Drive client (service account), a Python parser layer with Java validators and an AI re-parse fallback, an import job with section writers that create the project and its content through existing services, and the report. Frontend (nested repo `foremen-frontend/`, committed separately) adds the "Import from Google Drive" option to the new project sheet, the Drive file browser, the progress banner and the report dialog.

Test execution rule (workspace standard `test-execution-rules.md`): run only the affected test classes with `--tests`, redirect to `/tmp/for-05-04b-test.log`, read the JUnit XML under `foremen-backend/build/test-results/test/`. Never run the full suite unless the user asks. Frontend: run only the affected Vitest files (`vitest --run <file>`). Python: `pytest` for the parser directory only.

Execution model (Requirements 3, 21, 22): the project is created first and synchronously and is locked as a whole; every tab is its own asynchronous section process with its own stage and `done`/`total`/`remaining` counters, persisted in `gdrive_import_sections`; the job ends with a review (checkpoints, score "X of Y", numbered problems). **Every section writer task (4.2 to 4.11) must:** set `total` before its first write, update the counters per committed unit through `SectionProgress`, count a failed unit without stopping the section, and return its checkpoints and list entries of design B13 for the report.

Entity-creation checklist: no new managed entity and no new ABAC resource (design D9), so steps 1 to 5 of `entity-creation-rules.md` do not apply; task 1.1 asserts this with a test. AI feature rule `ai-feature-config`: task 1.3.

Git: backend, specs, docs go to the root repo; frontend files go to the nested `foremen-frontend/` repo. Commit only when asked.

## Tasks

- [x] 1. Foundations
  - [x] 1.1 Liquibase changeset and entities
    - One changeset registered last in `changelog.xml`: `gdrive_import_jobs` and `gdrive_import_sections` (design B7) with the partial unique index for one non-terminal job per project and `UNIQUE (job_id, code)`, `users.imported`, `procurement_documents.imported`; all guarded with `tableExists`/`columnExists` and `onFail="MARK_RAN"`.
    - `GdriveImportJobEntity`, `GdriveImportStatus`, `GdriveImportSectionEntity`, `GdriveImportSectionStatus`, `GdriveImportSectionStage`, `GdriveImportJobDao` (`getProjectIdPath = "projectId"`), `GdriveImportSectionDao`, `UserEntity.imported`, `ProcurementDocumentEntity.imported` and their DTO exposure where needed.
    - Test: migration test, and a test that the `resources` seed has no new code for this spec and `DatasetCoverageTest` is unchanged.
    - _Requirements: 3.2, 3.6, 8.3, 11.6, 18.1, 21.8_
    - _Depends on: none_
  - [x] 1.2 Dependencies, configuration and runtime image
    - Add `google-api-services-drive` (version in `gradle.properties`), `GdriveImportProperties` (`foremen.gdrive-import.*`, design B8), the `gdriveImportTaskExecutor` bean (2 threads, queue 10) and the `gdriveImportSectionExecutor` bean (`section-pool-size`, default 4), `counter-flush-units`, the `application.yml` block with `enabled=false`, and the docker profile stub switches.
    - `foremen-backend/Dockerfile`: install `python3` and `python3-openpyxl` in the runtime stage.
    - _Requirements: 18.2, 4.2, 21.7_
    - _Depends on: none_
  - [x] 1.3 AI feature registration
    - Add `AiFeatureCode.GDRIVE_IMPORT_REPARSE` and its `AiFeatureCatalog` definition: names in Russian and Polish, `testable=false`, the yaml model supplier, the default instruction supplier (classpath `gdrive-import/reparse-system-prompt.md`, English), the credential endpoint. No liquibase seed.
    - Test: catalog test that the feature is registered and the seeder inserts the row.
    - _Requirements: 17.1, 17.2, 17.3_
    - _Depends on: none_

- [x] 2. Drive access
  - [x] 2.1 `DriveClient` and implementations
    - `DriveClient` interface, `GoogleDriveClient` (service account, read-only scope, paging, folder and name filters, `.xlsx` and Google Sheet filter, download, Sheet export to `.xlsx`, file copy for purchases with MIME and size checks), `DisabledDriveClient`, `StubDriveClient` (fixtures, docker profile). Error mapping to `error.gdrive.*`. No tokens or content in logs.
    - Tests: unit tests with a mocked Drive service for listing, export, size limit, forbidden and not-found mapping.
    - _Requirements: 2.1, 2.2, 2.4, 2.5, 2.6, 18.2, 18.6_
    - _Depends on: 1.2_
  - [x] 2.2 `DriveBrowseController`
    - `GET /api/gdrive/files` with `folderId`, `query`, `pageToken`; returns the service account e-mail; same permission as project creation; disabled behaviour.
    - Tests: controller tests (permission, paging, disabled).
    - _Requirements: 2.2, 2.3, 18.1_
    - _Depends on: 2.1_

- [x] 3. Parsing
  - [x] 3.1 Python parser foundation and the sheets `Wymiary`, `Suma`, `Oferta`
    - Directory `foremen-backend/src/main/resources/gdrive-import/parsers/`: `common.py` (number, date and text normalization, header search, row tracking, envelope), `headers.py` (PL/RU aliases), `wymiary.py`, `suma.py`, `oferta.py`, `run.py` (CLI: `--group`, `--workbook`). Fixture script `tools/make_fixtures.py` that builds trimmed fixture workbooks from `docs/*.xlsx`.
    - `pytest` for the contract and the quirks: duplicate room name, numeric header, empty room columns, `#N/A`, the per-room quantity columns of `Oferta`, changes and progress columns, empty `Inwestycja`.
    - _Requirements: 4.1, 4.7, 5.3, 5.4, 6.1, 6.2_
    - _Depends on: none_
  - [x] 3.2 Parsers `Dodatkowe`, `Harmonogram prac`, workers
    - `dodatkowe.py` (annex blocks, checkbox flag above `WARTOŚĆ`, date, declared sum, lines), `harmonogram_prac.py` (header dates, categories, start/end, optional Gantt cells), `workers.py` (`Lista pracowników`, names with trailing spaces, worker sheets, repeated work rows, totals, names without sheet).
    - `pytest` with the fixtures of both sample files (annex 4 flag FALSE with a sum, annexes 1 to 3 TRUE in the second file).
    - _Requirements: 6.7, 6.8, 8.1, 9.1, 9.3_
    - _Depends on: 3.1_
  - [x] 3.3 Parsers `Mat.`, `Rozliczenie`, `Harmonogram dostaw`
    - `materials.py` (both sheets, link extraction from cell text and hyperlink, skip header/sum/template rows), `rozliczenie.py` (summary block, payment rows, paid flag, issue date, plan percent, text rows), `dostaw.py` (two header rows, layout detection A/B, quantity parsing such as `4.5m2 +zapas`, `#VALUE!` and `хз`).
    - `pytest` for both layouts and for the EUR and furniture rows of the second file.
    - _Requirements: 11.1, 11.2, 12.1, 12.2, 12.3, 13.1, 13.3_
    - _Depends on: 3.1_
  - [x] 3.4 `ScriptRunner` and parse model
    - Records for the parser contract (design B3), `ScriptRunner` (`ProcessBuilder`, timeout, stdout cap, clean temp dir, no network env, scripts extracted from the classpath at startup), JSON deserialization with strict schema checks.
    - Tests: timeout, crash, invalid JSON, oversized stdout, and an end-to-end run of the real scripts on the fixtures.
    - _Requirements: 4.1, 4.2, 18.3_
    - _Depends on: 1.2, 3.1_
  - [x] 3.5 Validators
    - `Validator` interface and the nine validators of design B4, with configurable tolerances and `PASS`/`WARN`/`FAIL` results; the group to re-parse per validator.
    - Tests: unit and property tests (tolerance edges, sum identity).
    - _Requirements: 7.1, 7.2, 7.4, 5.7, 6.9, 6.10, 10.6, 11.6, 12.5_
    - _Depends on: 3.4_
  - [x] 3.6 AI re-parse
    - `SheetDumper`, `AiReparseClient`, `GeminiAiReparseClient` (model via `AiRuntimeConfig.model`, instruction via `AiRuntimeConfig.instruction`), `DisabledAiReparseClient`, `StubAiReparseClient`, the default prompt resource with the group schemas, schema-checked result parsing.
    - Tests: dump size limit keeps header rows, invalid model answer becomes a failed group, disabled client.
    - _Requirements: 4.4, 4.5, 4.6, 17.1, 17.2_
    - _Depends on: 1.3, 3.4_
  - [x] 3.7 `SheetParseOrchestrator`
    - Per group: script → structural check → validators → on FAIL one AI re-parse → validators → accept or fail, recording `parseMethod` and validator messages; the rule for `WYMIARY`/`OFERTA` (job fails) versus the other groups (accepted with the warning).
    - Tests: script passes; script fails validators and AI fixes it; both fail for essential and non-essential groups; AI disabled.
    - _Requirements: 4.3, 4.4, 4.5, 7.3_
    - _Depends on: 3.5, 3.6_

- [x] 4. Import job and section writers (backend)
  - [x] 4.1 Job service, project lock, terminator and sweep
    - `GdriveImportService` (start guard; **synchronous** creation of the project `DRAFT`, the job and one `WAITING` section row per section; early check that the file is readable before anything is created; current, cancel), the **whole-project lock** from creation until the job is terminal (`AiProjectLockGuard` pattern keyed by the active job, with an `ImportContext` marker so that the import's own writes pass), `GdriveImportJobTerminator` (job `RUNNING` to terminal only when every section is terminal, lock released in the same transaction, then notification and temp cleanup), `GdriveImportSweepService` (fails stale jobs and running sections, skips waiting sections, lifts the lock).
    - Tests: start creates project, job and section rows; every edit endpoint of the project answers the lock error while the job runs and works after; terminal update only when all sections are terminal; one job per project; cancel; sweep.
    - _Requirements: 3.1, 3.2, 3.3, 3.5, 3.6, 3.8, 18.4_
    - _Depends on: 1.1_
  - [x] 4.1a Section task framework: coordinator, progress and parse cache
    - `GdriveImportCoordinator` (downloads the workbook once, then dispatches `WAITING` sections whose dependencies are terminal by the graph of design B2, marks dependents `SKIPPED` with `dependencyFailed:<section>`, detects the end of the job), `SectionTask` (stages `PARSING` → `WRITING` → terminal, security context of the job's user copied into the task, cancel flag check), the `SectionWriter` interface (`parse`, `total`, `writeUnit`, `checkpoints`), `SectionProgress` (thread-safe counters `total/done/succeeded/warned/skipped/failed`, secondary counter, flush at most every 20 units or 1 s and at the end), `ParseCache` (one script run per group per job, lock per group).
    - Tests: dependency dispatch order and parallelism limit; a failed dependency skips dependents while independent sections continue; counters and `remaining` are correct at every flush; cancel stops running tasks between units; a unit failure does not stop the section; `total` is set before the first write.
    - _Requirements: 3.7, 21.1, 21.2, 21.3, 21.4, 21.5, 21.6, 21.7, 21.8_
    - _Depends on: 4.1, 3.4_
  - [x] 4.2 Project and rooms writer
    - Name and address resolution order, dates from the schedule, `RoomService` bulk creation with the AI-imported marker and the source column in the explanation, name de-duplication, empty column skipping, room type resolution, unmapped metrics report.
    - Tests: integration on the fixtures, including the duplicate `salon` and the numeric header.
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 21.1_
    - _Depends on: 4.1a, 3.4_
  - [x] 4.3 Estimate writer
    - `WorkMatcher` (code, PL name, RU name), estimate lines with per-room quantities, proportional fallback, labour price adjustment for price differences (verify the override mechanism first, design F1), per-cell AI meta with sheet, row and match method, materials seeded from consumption norms, `unmatchedWorks` and `priceDifference` report entries, estimate total vs `Oferta` check.
    - Tests: matcher unit tests; integration: estimate total equals `Suma` minus unmatched value on both fixtures.
    - _Requirements: 6.1, 6.2, 6.3, 6.4, 6.5, 7.5_
    - _Depends on: 4.2_
  - [x] 4.4 Offer and import-mode lifecycle
    - `ImportContext`, `ImportLifecycleService`: offer from estimate flagged imported, `APPROVED`, project `APPROVED` then `ACTIVE`, bypassing client notification, signing, e-mail and the readiness gate only where needed (design D5, F2); update the design if a guard cannot be bypassed.
    - Tests: no client notification or signing document is created; final statuses.
    - _Requirements: 6.6_
    - _Depends on: 4.3_
  - [x] 4.5 Annex writer
    - Active annex rule (TRUE flag and non-zero lines), reports for `annexSkippedNotActive` and `annexEmpty`, sequential create → add lines → `EFFECTIVE` with the date from the header, negative quantities, work matching, declared sum vs lines sum.
    - Tests: fixture 1 (annex 1 only, annex 4 reported), fixture 2 (annexes 1 to 3).
    - _Requirements: 6.7, 6.8, 6.9, 6.10_
    - _Depends on: 4.4_
  - [x] 4.6 Workers and team writer
    - `WorkerResolver` (normalization, transliteration, matched/ambiguous/none), imported worker creation without credentials and without invitation, project team membership with role `WORKER`, categories from lines, generic-name flag in the report, guard so no invitation or notification is produced for imported users.
    - Tests: resolver unit tests; integration: no invite, no password, not able to sign in.
    - _Requirements: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6_
    - _Depends on: 4.2, 3.4_
  - [x] 4.7 Schedule writer
    - Schedule bars per category from `Start`/`End` to half-days, skipping empty categories, Gantt cross-check warning, assignments of members to bars, works distribution from worker lines (Russian-name match), `workerLineUnmatched`.
    - Tests: half-day conversion unit tests; integration on the fixtures.
    - _Requirements: 9.1, 9.2, 9.3, 9.4_
    - _Depends on: 4.3, 4.6_
  - [x] 4.8 Work reports writer
    - Work reports per matched worker line, status `SUBMITTED`, period = category window clipped to today, proportional room split with the remainder on the last room, `clientUnitPrice` and `payrollBasePrice`, `progressWithoutWorker`, totals vs `Progres`.
    - Tests: property test (room split sums to the quantity); integration: no `APPROVED` report and no payroll line.
    - _Requirements: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6_
    - _Depends on: 4.3, 4.6, 4.7_
  - [x] 4.9 Materials writer and Drive file copy
    - `DriveFileCopier` (host and id validation, per-job cache, MIME and size checks, storage key), procurement documents with one line each, `imported=true`, no OCR, expense category by sheet kind, date fallback, failed copy keeps the link in the note, sums vs sheet total.
    - Tests: URL parsing unit tests (reject other hosts); integration with the stub Drive client (shared file referenced by two rows downloaded once).
    - _Requirements: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 11.7_
    - _Depends on: 2.1, 4.2_
  - [x] 4.10 Payments writer
    - Payment schedule and tranches from payment rows, paid transactions with dates (fallback chain), percent plan, skipped rows with reasons, status through the schedule service, sums vs `Rozliczenie` summary.
    - Tests: integration on both fixtures (percent plan vs invoice list, EUR and furniture rows skipped).
    - _Requirements: 12.1, 12.2, 12.3, 12.4, 12.5_
    - _Depends on: 4.4_
  - [x] 4.11 Deliveries writer
    - Purchase requests by order name, positions with parsed quantity and prices, status map, links kept, no stock movements.
    - Tests: status map unit tests; integration on both layouts.
    - _Requirements: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6_
    - _Depends on: 4.2_
  - [x] 4.12 Report storage and notifications
    - `ImportReport`, `ImportReportBuilder` and `ReportCodes` (every code listed in the requirements, with sheet and row), progressive writing of each section part into `gdrive_import_sections.part` and the job report, size limits on cell text, `GdriveImportNotificationEmitter` (completed and failed, best effort, after the won terminal update, no notification on cancel).
    - Tests: report builder, emitter (recipient, type, deep link, failure body, cancelled).
    - _Requirements: 14.1, 14.3, 14.5, 16.1, 16.2, 16.3, 16.4_
    - _Depends on: 4.1_
  - [x] 4.12a `ReviewBuilder`: checkpoints, score, verdict and numbered problems
    - `Checkpoint` model and the fixed checkpoint list per section (design B13), result rules (`PASSED`/`WARNED`/`FAILED`/`SKIPPED`, money checks within tolerance), score (items and checkpoints), verdict rules, `ProblemGrouper` (group by code and section, sum the impact, order by severity, section order and impact, cap of 50 with `moreProblems`), suggested action codes, money checks list. No AI call. Called by the terminator before the report is finalized.
    - Tests: unit and property tests (score equals the sum of section counters; problems numbered 1..n without gaps; ordering; grouping); fixture-based tests for the verdicts `SUCCESS`, `SUCCESS_WITH_WARNINGS`, `PARTIAL`, `FAILED`, `CANCELLED`.
    - _Requirements: 22.1, 22.2, 22.3, 22.4, 22.5, 22.6, 22.7_
    - _Depends on: 4.1a, 4.12_
  - [x] 4.13 `GdriveImportController`
    - `POST /api/projects/import/gdrive`, `GET .../current` (job with all sections, stages and counters, design B6), `GET .../report` (sections, checkpoints, review), `POST .../cancel`, permission checks (project creation for start, project access for reads), coded errors.
    - Tests: controller tests for permissions, forbidden file, conflict, 404, section DTO fields (`total`, `done`, `remaining`), review DTO.
    - _Requirements: 3.1, 3.4, 14.2, 18.1, 3.5, 21.4, 22.8_
    - _Depends on: 4.1, 4.12, 4.12a_
  - [x] 4.14 Pipeline wiring and backend integration tests
    - Register the orchestrator and all section writers with the coordinator by the graph of design B2; end-to-end tests with `StubDriveClient` and the stub AI client on both sample workbooks: sections run per tab and in parallel where independent, counters end at `done == total`, the whole project stays locked until the last section ends, review verdict and numbered problems per fixture, reconciliation entries, parse method, cancel and failure cases, no client-facing side effects.
    - _Requirements: 3.3, 3.7, 4.3, 7.5, 14.1, 21.2, 22.1_
    - _Depends on: 3.7, 4.5, 4.8, 4.9, 4.10, 4.11, 4.12a, 4.13_

- [x] 5. Frontend (`foremen-frontend`)
  - [x] 5.1 i18n keys, types and API client
    - Keys `gdriveImport.*` and `notification.gdriveImport.*` in `pl.json` and `ru.json` with the same key set, including one message per report code, validator, checkpoint, problem, suggested action, verdict and stage, and the progress texts ("`done` of `total`", "`remaining` left"); TypeScript types of the DTOs of design B6; hooks `useDriveFiles`, `useStartGdriveImport`, `useCurrentGdriveImport`, `useCancelGdriveImport`, `useGdriveImportReport`.
    - _Requirements: 19.2, 19.3, 14.2, 22.9_
    - _Depends on: none_
  - [x] 5.2 Create flow option and Drive file browser
    - Mode switch in `ProjectFormSheet` create mode, `GdriveImportStep`, `DriveFileBrowser` (breadcrumb, search, selection, empty state with the service account e-mail, disabled state), start and navigation to the new project.
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 2.3_
    - _Depends on: 5.1_
  - [x] 5.3 Per-section progress panel, banner and project lock in the UI
    - `GdriveImportBanner` (overall progress, Cancel with confirmation, terminal verdict and score, link to the report), `GdriveImportProgressPanel` (one row per section: tab names, stage, progress bar, "`done` of `total` done, `remaining` left", indeterminate bar while `total` is unknown, secondary counter for copied files, status chip, waiting-for chips), `useImportLock` (disables all edit actions with the "Import in progress" explanation, maps the backend lock error to a clear message), refresh of project pages when a section completes.
    - _Requirements: 15.1, 15.2, 15.3, 15.5, 3.3, 21.4_
    - _Depends on: 5.1_
  - [x] 5.3a Report dialog with the review
    - `GdriveImportReportDialog` with `ReviewSummary` (verdict, score "X of Y items", checkpoints passed, warned and skipped counts), `CheckpointList` (every checkpoint with `passed` of `total`), `ProblemList` (numbered problems with severity, impact, rows with sheet and row, suggested action), then the sections with parse method badges, validator table and lists.
    - _Requirements: 15.4, 22.2, 22.3, 22.5, 22.8_
    - _Depends on: 5.1_
  - [x] 5.4 Frontend flow tests
    - Vitest: option visibility and disabled state, browser dialog navigation and selection, start call, banner states, progress panel (waiting, parsing with unknown total, writing with `remaining`, completed, failed, skipped), edit actions disabled while locked and enabled after, review rendering (verdict, score, checkpoints, numbered problems), PL/RU key parity test.
    - _Requirements: 1.1, 1.4, 15.1, 15.2, 15.3, 15.4, 19.2_
    - _Depends on: 5.2, 5.3, 5.3a_

- [x] 6. Environment
  - [x] 6.1 Docker stack and operations notes
    - `docker-compose.yml` and the docker profile: stub Drive and stub AI clients, Python available in the backend image; a short operations note (in this spec folder) on sharing a Drive folder with the service account and the required Drive API enablement in the GCP project.
    - _Requirements: 18.2, 2.3_
    - _Depends on: 1.2, 4.14_

- [x] 7. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group, MD report template). UI scenarios run through the browser engine; API scenarios run against the Dockerized app. Result artifacts are MD reports with tables.
  - _Requirements: 20_
  - _Depends on: 4.14, 5.4_

- [-] 8. Final checkpoint
  - Run the affected backend test classes, the parser `pytest` directory and the affected Vitest files; confirm that `git status` in both repos shows only the intended changes; update the checkboxes of finished leaves.
  - _Requirements: all_
  - _Depends on: 6.1, 7_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2", "1.3", "3.1", "5.1"] },
    { "id": 1, "tasks": ["2.1", "3.2", "3.3", "3.4", "4.1", "5.2", "5.3", "5.3a"] },
    { "id": 2, "tasks": ["2.2", "3.5", "3.6", "4.1a", "4.12", "5.4"] },
    { "id": 3, "tasks": ["3.7", "4.2", "4.12a"] },
    { "id": 4, "tasks": ["4.3", "4.6", "4.9", "4.11", "4.13"] },
    { "id": 5, "tasks": ["4.4", "4.7"] },
    { "id": 6, "tasks": ["4.5", "4.8", "4.10"] },
    { "id": 7, "tasks": ["4.14"] },
    { "id": 8, "tasks": ["6.1", "7"] },
    { "id": 9, "tasks": ["8"] }
  ]
}
```
