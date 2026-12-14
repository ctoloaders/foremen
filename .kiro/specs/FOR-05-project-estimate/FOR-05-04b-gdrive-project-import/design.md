# Design Document

## FOR-05-04b-gdrive-project-import — Create a project by importing a workbook from Google Drive

## Overview

The import is **one job that owns many section processes**, in the pattern of `RoomsImportJob` (FOR-05-02) and the estimate job (FOR-05-04). The project is created first and synchronously. Each workbook tab (section) then runs as its own asynchronous task with its own stage and counters. The whole project is locked until the last section ends.

1. **Start (synchronous)**: check Drive access to the file, create the project (`DRAFT`), the job and one `gdrive_import_sections` row per section (`WAITING`), lock the project, submit the coordinator.
2. **Acquire (once)**: download or export the workbook into the job's temp directory.
3. **Section tasks (asynchronous, per tab)**: the coordinator submits every section whose dependencies have ended. A section task parses its tab (script, validators, AI re-parse when needed), sets `total`, then writes its records unit by unit and updates `done`, `succeeded`, `warned`, `skipped`, `failed`.
4. **Finish**: when all sections are terminal, the terminator computes the review, stores the report, lifts the lock, emits the notification and deletes the temp directory.

```
UI (ProjectFormSheet) --pick--> DriveFileBrowser --GET /api/gdrive/files--> DriveClient (service account)
        | Start import
        v
POST /api/projects/import/gdrive --sync--> Project(DRAFT, LOCKED) + GdriveImportJob + N section rows(WAITING)
        v async
GdriveImportCoordinator
  download workbook once -> temp dir
  loop: submit every WAITING section whose dependencies are terminal  --> sectionExecutor (pool 4)
        SectionTask(section)
           PARSING : ScriptRunner -> ParseResult -> Validators -> (AiReparseClient -> Validators)
           set total
           WRITING : SectionWriter, unit by unit, counters updated (<= 20 units per update)
           terminal: COMPLETED | COMPLETED_WITH_WARNINGS | FAILED
        on a failed dependency: dependents -> SKIPPED
  all sections terminal -> GdriveImportJobTerminator:
        ReviewBuilder -> report.review, lift lock, notification, temp cleanup
```

Reuse: `RoomsImportJobTerminator` pattern (status-conditional terminal update), `RoomsImportSweepService` pattern, `AiProjectLockGuard`, `GeminiClientFactory`, `AiRuntimeConfig`, `ImageStorage`/GCS, `NotificationService`, `AssignWorkService` (material seeding), `CellAiMeta`, `RoomTypeResolver`.

## Decisions and assumptions

| # | Decision | Reason |
|---|---|---|
| D1 | Python scripts run as child processes of the backend. The runtime image gets `python3` and `openpyxl`. | The client asked for ready Python parsers; no JVM port. A sidecar is not needed for a job that runs a few times a day. |
| D2 | Scripts read cached values (`data_only=True`) and never evaluate formulas. Check cells such as the annex flag are read from the cached boolean. | Workbook formulas include array formulas and cross-sheet links; evaluation is unreliable. |
| D3 | Columns are located by header text with normalization (lower case, no diacritics, trimmed). Header aliases live in one `headers.py` module. | Observed layout variations between the two files. |
| D4 | The estimate price comes from the workbook through the existing labour price adjustment. Catalog prices stay untouched. | The client's totals must match `Suma`. FOR-05-04's "catalog is the only price source" is about AI generation, not import. Task 4.3 verifies the override mechanism first (see Open points). |
| D5 | **Import-mode transitions.** `AmendmentService` requires an `ACTIVE` project and allows one `OPEN` amendment; offers go `DRAFT → SENT → APPROVED`; activation is gated. The importer uses a dedicated `ImportLifecycleService` (new, package `service.gdriveimport`) that calls the same domain services but with an `ImportContext` flag: no client notification, no signing document, no readiness gate, no e-mail. Sequence: create offer from estimate (`DRAFT`) → mark `APPROVED` (project `APPROVED`) → activate (`ACTIVE`) → for each active annex: create `OPEN`, add lines, mark `EFFECTIVE` with `effectiveDate`. | The data describes work already agreed and partly done. Signing flows cannot be replayed. |
| D6 | The task "work report `DRAFT`" maps to `SUBMITTED` (the enum has no `DRAFT`). | Nearest existing state: awaiting approval, produces no payroll. |
| D7 | An annex is imported only if its checkbox is TRUE and it has non-zero lines. Annexes with amounts and no TRUE checkbox are reported, not created. | Matches "active annex has a checkbox and sums". The sample `lok.254` has annex 4 with sum 3788.95 and a FALSE flag; it is reported. |
| D8 | Worker matching is by normalized name. A new imported worker has no credentials and a status that blocks sign-in. | Requirement 8. |
| D9 | No new managed entity and no new ABAC resource. `gdrive_import_jobs` and `gdrive_import_sections` are technical tables behind the existing `PROJECTS` permission. Steps 1 to 5 of `entity-creation-rules.md` do not apply; a test asserts that no resource seed is added and that `DatasetCoverageTest` is unaffected. | Same as FOR-05-04. |
| D10 | Each section is its own async task with persisted state in `gdrive_import_sections`; the project is locked as a whole until the job ends. The lock is checked by the existing guard keyed by the active job, and the import's own writes pass through an `ImportContext` marker. | The client wants progress per tab and no edits while data is still being written. Persisted state lets the sweep and the UI see exactly what ran. |

## B. Backend

### B1. Package `com.foremen.service.gdriveimport`

| Class | Role |
|---|---|
| `GdriveImportProperties` | `foremen.gdrive-import.*` (see B8) |
| `DriveClient` (interface), `GoogleDriveClient`, `DisabledDriveClient`, `StubDriveClient` | `list(folderId, query, pageToken)`, `download(fileId)`, `exportXlsx(fileId)`, `copyForPurchase(fileId)`; Disabled throws `error.gdrive.notConfigured`; Stub serves fixtures in the docker profile |
| `GdriveImportService` | start (create project + job), current, report, cancel; start guard |
| `GdriveImportCoordinator` | runs on `gdriveImportTaskExecutor` (2 threads, queue 10): downloads the workbook, then dispatches section tasks by the dependency graph (B2) and detects the end of the job |
| `SectionTask` | one section on `gdriveImportSectionExecutor` (`section-pool-size`, default 4): parse, set total, write, update counters, store the section part of the report |
| `SectionProgress` | thread-safe counters writer (`total`, `done`, `succeeded`, `warned`, `skipped`, `failed`), batches updates (<= 20 units) into `gdrive_import_sections` |
| `review/ReviewBuilder`, `review/Checkpoint`, `review/ProblemGrouper` | compute checkpoints, score, verdict and the numbered problems (B13) |
| `GdriveImportJobTerminator` | status-conditional terminal update (job `RUNNING` to terminal, only when every section is terminal), review, lock release in the same transaction, then notification and temp cleanup |
| `GdriveImportSweepService` | fails stale jobs |
| `GdriveImportNotificationEmitter` | the two notifications |
| `script/ScriptRunner` | `ProcessBuilder`, timeout, stdout cap, env without network proxies, `--workbook path` |
| `parse/` | records of the parser contract, `SheetParseOrchestrator`, `ParseGroup` enum |
| `validate/` | `Validator` interface, one class per check of Requirement 7, `ValidationResult` |
| `ai/` | `AiReparseClient`, `GeminiAiReparseClient`, `DisabledAiReparseClient`, `StubAiReparseClient`, `SheetDumper` |
| `write/` | one `SectionWriter` per section, `ImportContext`, `ImportLifecycleService`, `WorkerResolver`, `WorkMatcher`, `DriveFileCopier` |
| `report/` | `ImportReport`, `ImportReportBuilder`, `ReportCodes` |
| `GdriveImportController` | endpoints of B6; `DriveBrowseController` for the file list |

### B2. Section processes, dependency graph and progress

```
PROJECT -> ROOMS -> ESTIMATE -> OFFER -> ANNEXES
                              \-> PAYMENTS (after OFFER)
PROJECT -> TEAM
ESTIMATE + TEAM -> SCHEDULE -> WORK_REPORTS
PROJECT -> MATERIALS
PROJECT -> DELIVERIES
```

`PROJECT` is the section that fills the project card (name, address, dates). The project row itself already exists after the synchronous start, so `PROJECT` is short and runs first. `TEAM`, `MATERIALS` and `DELIVERIES` start right after it and run in parallel with the chain `ROOMS → ESTIMATE → OFFER`.

| Section | Tab(s) | Unit of progress | Stage detail |
|---|---|---|---|
| PROJECT | `Suma`, `Harmonogram prac` header | 1 | card fields |
| ROOMS | `Wymiary` | a room column | |
| ESTIMATE | `Oferta` | a work row with quantity > 0 | |
| OFFER | (from the estimate) | 2 units: offer created and approved (project `APPROVED`), project `ACTIVE` | |
| ANNEXES | `Dodatkowe` | an annex block | |
| TEAM | `Lista pracowników` | a worker | |
| SCHEDULE | `Harmonogram prac` | a category bar, then an assignment | |
| WORK_REPORTS | worker sheets | a worker line | |
| MATERIALS | `Mat. budowlane`, `Mat. wykończeniowe` | a purchase row; second counter: files copied of files to copy | two sub-steps, one per sheet |
| PAYMENTS | `Rozliczenie` | a payment row | |
| DELIVERIES | `Harmonogram dostaw` | a delivery row | |

Rules:
- The coordinator keeps the state of the graph in `gdrive_import_sections` (not in memory), so the sweep and a restart see it. After each section ends, it re-evaluates the `WAITING` sections: all dependencies terminal and none `FAILED`/`SKIPPED` → submit; a dependency `FAILED`/`SKIPPED`/`CANCELLED` → mark `SKIPPED` with the code `dependencyFailed:<section>`.
- A section parses its own group at the start of its task. A reference group (for example `SUMA` for the reconciliation of `ESTIMATE`) is parsed once per job and cached in memory (`ParseCache`) with a lock per group, so two tasks never run the same script twice. The validators that compare two groups run in the task that owns the figure (B4).
- `total` is set after the parse and before the first write. Writers commit per unit in short transactions; `SectionProgress` flushes counters at most every 20 units or 1 second, and always at the end.
- The cancel flag is checked between units by every section task. A cancelled job: running sections end `CANCELLED`, waiting sections `SKIPPED`.
- Parallel sections do not write to the same aggregate (guaranteed by the graph). Every task opens its own transaction and runs as the job's user (security context copied into the task).
- The whole project is locked from the start (`AiProjectLockGuard` pattern, keyed by the active job row). The guard allows the import's own writes through an `ImportContext` marker in the security context of the task.

### B3. Parser contract

Each script prints one JSON object. Common envelope:

```json
{ "group": "WYMIARY", "version": 1,
  "ok": true,
  "data": { },
  "diagnostics": [ { "code": "headerFallback", "sheet": "Wymiary", "cell": "F1", "detail": "numeric header" } ] }
```

`ok=false` means the script could not find the mandatory anchors (for example no `LP` header) and prints `diagnostics` only. Groups and `data`:

| Group | Sheets | `data` |
|---|---|---|
| `WYMIARY` | `Wymiary` | `{ rooms: [ { name, column, metrics: { floorArea, wallArea, perimeter, doorCount, doorHeight, doorWidth, doorArea, missingWall, missingFinish, windowHeight, windowWidth, windowArea, innerCorners, ceilingHeight } } ], totals: { floorArea, wallArea, ... } }` |
| `SUMA` | `Suma` | `{ projectName?, version, date, validUntil, vatRate, netto, brutto, categories: [ { no, name, netto, vat, brutto } ] }` |
| `OFERTA` | `Oferta` | `{ projectName?, contractTotal, finalTotal, progressTotal, categories: [ { no, name, contractValue, changeValue, finalValue } ], lines: [ { lp, category, namePl, nameRu, unit, qty, price, value, comment, changeQty, changePrice, finalQty, progressQty, progressValue, roomQty: { "<roomName>": qty } , row } ], roomColumns: [ { name, column } ] }` |
| `DODATKOWE` | `Dodatkowe` | `{ annexes: [ { no, date, active, declaredSum, lines: [ { lp, namePl, nameRu, unit, qty, price, value, comment, row } ] } ] }` |
| `HARMONOGRAM_PRAC` | `Harmonogram prac` | `{ projectName?, start, deadline, capacityPerDay, categories: [ { no, name, contract, changes, total, progressPct, progressValue, days, start, end } ], ganttDays?: [ { categoryNo, from, to } ] }` |
| `WORKERS` | `Lista pracowników` + worker sheets | `{ workers: [ { name, sheet, total, lines: [ { nameRu, unit, price, qty, sum, row } ] } ], namesWithoutSheet: [ ] }` |
| `MATERIALS` | `Mat. budowlane`, `Mat. wykończeniowe` | `{ kind: "CONSTRUCTION"|"FINISHING", total, rows: [ { date, shop, description, purchaseGross, purchaseVat, net, saleVat, saleGross, link, comment, row } ] }` (two results) |
| `ROZLICZENIE` | `Rozliczenie` | `{ summary: { contract, changes, materialsBuild, materialsFinish, total, settled, remaining }, payments: [ { label, amounts: { contract, changes, build, finish, total }, paid, issueDate, planPct, comment, row } ] }` |
| `DOSTAW` | `Harmonogram dostaw` | `{ layout: "A"|"B", rows: [ { orderRef, orderDate, deliveryTerm, status, category, location, product, productRu, model, qtyRaw, qty, grossPrice23, netPrice, grossPrice8, value, shop, link, comment, proFormaStatus, row } ] }` |

Rules shared by all scripts (`parsers/common.py`):
- Numbers: accept numeric cells, strings with a comma decimal, thousands spaces and NBSP; `#N/A`, `#VALUE!`, `хз`, empty → `null` plus a diagnostic.
- Dates: datetime cells only; strings in `dd.mm.yyyy` and ISO are accepted.
- Text: trimmed, NBSP and double spaces collapsed; never longer than 2000 chars.
- Header search looks in the first 5 rows for a row that contains at least N known aliases.
- Every record keeps `row` (1-based) for the report.

### B4. Validators (Requirement 7)

| Validator | Compares | On FAIL re-parses group |
|---|---|---|
| `OfertaVsSumaTotal` | `OFERTA.contractTotal` and `sum(lines.value)` vs `SUMA.netto` minus active annex sums | `OFERTA` |
| `OfertaVsSumaCategories` | per category | `OFERTA` |
| `WymiaryFloorSum` | sum of room floor areas vs `totals.floorArea` | `WYMIARY` |
| `WorkerSheetTotals` | lines sum vs sheet total | `WORKERS` |
| `WorkerQtyVsProgress` | sum of worker qty per work vs `progressQty` | WARN only |
| `HarmonogramVsSuma` | category totals | `HARMONOGRAM_PRAC` |
| `AnnexSums` | block sum vs lines sum, per active annex | `DODATKOWE` |
| `RozliczenieTotals` | payments total vs summary | `ROZLICZENIE` |
| `MaterialsTotal` | rows gross vs sheet total | `MATERIALS` |

Structural checks (`ok`, mandatory anchors) fail the group directly. A `FAIL` from a cross-sheet validator triggers the re-parse of the group named in the table, not of both sheets. The AI re-parse is one shot per group; the accepted AI result is validated by the same validators. A validator that still fails after the AI is `FAIL` in the report and the group is marked failed only if it is `WYMIARY` or `OFERTA` (the job fails then), otherwise the group is accepted with the validator marked `FAIL` and a warning so that data is not lost for non-essential sheets. This last rule applies to `WORKERS`, `HARMONOGRAM_PRAC`, `ROZLICZENIE`, `MATERIALS`, `DOSTAW` and `DODATKOWE`: the written data carries the warning, and the report shows the difference.

### B5. AI re-parse

- Feature code `GDRIVE_IMPORT_REPARSE`; `testable=false`.
- `SheetDumper` turns the sheet into compact text: `R<row>: C<col>=<value> | ...` for non-empty cells, limited by `max-ai-dump-chars` (a long sheet is cut by rows, header rows always kept). Hyperlink targets are included.
- The prompt (English, default instruction in `gdrive-import/reparse-system-prompt.md`) contains the contract of the group (JSON schema) and the validator messages that failed, and asks for JSON only. Structured output with the Gemini response schema is used when `GeminiClientFactory` supports it.
- The answer is parsed into the same records as the script output; a schema violation is a failed group.
- Stub client (docker profile) returns the script result untouched so that the pipeline can be tested without the model.

### B6. API

| Method | Path | Body / response |
|---|---|---|
| GET | `/api/gdrive/files` | `folderId?`, `query?`, `pageToken?` → `{ items:[{id,name,mimeType,modifiedTime,isFolder}], nextPageToken, serviceAccountEmail }` |
| POST | `/api/projects/import/gdrive` | `{ fileId, projectName?, address? }` → `{ projectId, jobId }` |
| GET | `/api/projects/{id}/import/gdrive/current` | `GdriveImportJobDto` or `404` when none |
| POST | `/api/projects/{id}/import/gdrive/cancel` | `204`; `404` when no job, `409` when terminal |
| GET | `/api/projects/{id}/import/gdrive/report` | `ImportReportDto` |

`GdriveImportJobDto`: `id, projectId, status, fileName, startedAt, finishedAt, failureCode?, overall: { sectionsDone, sectionsTotal }, sections: [ GdriveImportSectionDto ]`.

`GdriveImportSectionDto`: `code, tabs: [string], status, stage, total (nullable), done, remaining (nullable), succeeded, warned, skipped, failed, secondary? { code, done, total } (for example files copied), parseMethod?, startedAt, finishedAt, dependsOn: [code]`.

`ImportReportDto`: `jobId, projectId, fileName, sections: [ { ...GdriveImportSectionDto, validators: [...], checkpoints: [...], lists: { <code>: [ { sheet, row, params } ] } } ], review: ReviewDto`.

`ReviewDto`: `verdict` (`SUCCESS | SUCCESS_WITH_WARNINGS | PARTIAL | FAILED | CANCELLED`), `score: { itemsTotal, itemsSucceeded, itemsWarned, itemsSkipped, itemsFailed, checkpointsTotal, checkpointsPassed, checkpointsWarned, checkpointsFailed }`, `checkpoints: [ { code, section, result, passed, total, params } ]`, `problems: [ { no, severity, section, code, params, impact: { amount?, currency?, items? }, rows: [ { sheet, row } ], actionCode } ]`, `moneyChecks: [ { code, expected, actual, difference } ]`.

Errors are coded (`error.gdrive.*`, `error.gdriveImport.alreadyRunning`, `error.gdriveImport.parseFailed`, `error.gdriveImport.cancelled`).

### B7. Data model

One Liquibase changeset (two tables), registered last in `changelog.xml`, guarded with `tableExists`/`onFail=MARK_RAN`:

```
gdrive_import_jobs(
  id bigserial PK, project_id bigint NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
  created_by bigint NOT NULL REFERENCES users(id),
  file_id varchar(128) NOT NULL, file_name varchar(512),
  status varchar(40) NOT NULL,
  cancel_requested boolean NOT NULL DEFAULT false,
  report jsonb,                    -- job-level part and the review, written at the end
  failure_code varchar(120),
  created_at, started_at, finished_at timestamptz )
unique partial index on (project_id) WHERE status in non-terminal
)

gdrive_import_sections(
  id bigserial PK, job_id bigint NOT NULL REFERENCES gdrive_import_jobs(id) ON DELETE CASCADE,
  code varchar(40) NOT NULL, status varchar(40) NOT NULL, stage varchar(40) NOT NULL,
  total integer NULL, done integer NOT NULL DEFAULT 0,
  succeeded integer NOT NULL DEFAULT 0, warned integer NOT NULL DEFAULT 0,
  skipped integer NOT NULL DEFAULT 0, failed integer NOT NULL DEFAULT 0,
  secondary_code varchar(40), secondary_done integer, secondary_total integer,
  parse_method varchar(10), failure_code varchar(120),
  part jsonb,                      -- the section part of the report (validators, checkpoints, lists)
  started_at, finished_at timestamptz,
  UNIQUE (job_id, code) )
```

Additions to existing tables, each `columnExists`-guarded:
- `users.imported boolean NOT NULL DEFAULT false` (imported worker marker; sign-in blocked by the existing disabled status, no new status value).
- `procurement_documents.imported boolean NOT NULL DEFAULT false` (skips OCR, shows the badge).

The room AI marker and the cell `ai_meta` already exist (FOR-05-02, FOR-05-04).

### B8. Configuration

```yaml
foremen:
  gdrive-import:
    enabled: false
    credentials: { path: , location: }     # service account key path or ADC, same shape as image storage
    section-pool-size: 4
    counter-flush-units: 20
    max-file-size: 50MB
    script-timeout: 60s
    job-timeout: 2h
    tolerance-money: 1.00
    tolerance-quantity: 0.01
    ai-reparse-enabled: true
    max-ai-dump-chars: 120000
    python: python3
    scripts-dir: classpath:gdrive-import/parsers   # extracted to a temp dir at startup
```

Docker: the runtime image of `foremen-backend/Dockerfile` gets `python3` and `openpyxl` (`apt-get install python3 python3-openpyxl`). The docker profile sets the stub Drive client and the stub AI client. Dependency: `com.google.apis:google-api-services-drive` (version pinned in `gradle.properties`).

### B9. Section writers: mapping

| Section | Source | Existing seam | Notes |
|---|---|---|---|
| PROJECT | name, address, dates | `ProjectService.create` | status `DRAFT`; `workExecutor` and bank account left to defaults |
| ROOMS | `WYMIARY.rooms` | `RoomService` bulk create used by FOR-05-02 with `aiImported=true` | metrics map to the room dimension fields; no geometry |
| ESTIMATE | `OFERTA.lines` | `EstimateAssignmentService` / `AssignWorkService` with per-room quantities and `CellMetaInput` | `WorkMatcher`: code, PL name, RU name. `LabourPriceAdjustmentScope` for price differences. AI meta code `import.sheetRow` with `sheet`, `row`, `matchBy` |
| OFFER | estimate | `OfferService` create from priced estimate, then `ImportLifecycleService` | D5 |
| ANNEXES | `DODATKOWE` active annexes | `AmendmentService` via `ImportLifecycleService` | one by one: create, `addLines`, mark `EFFECTIVE` |
| TEAM | `WORKERS` | `WorkerResolver`, user service, `ProjectMemberService` | imported worker: no password, no invite; project role `WORKER`; member categories from lines |
| SCHEDULE | `HARMONOGRAM_PRAC` | `ProjectScheduleService` | bars per category, half-day conversion `(date - projectStart) * 2`; assignments to members of the category |
| WORK_REPORTS | worker lines | work report service in `execution` | status `SUBMITTED`; period = category window clipped to today; room split proportional |
| MATERIALS | `MATERIALS` | `ProcurementDocumentService` import path | one document, one line, `imported=true`, `processedObjectKey` = copied file key; expense category by kind |
| PAYMENTS | `ROZLICZENIE` | payment schedule service and client payment service | tranches, paid transactions, status via the existing service |
| DELIVERIES | `DOSTAW` | `PurchaseRequestService`, `PurchasePositionService` | status map in R13.4 |

`WorkMatcher.matchByName` normalizes: lower case, no diacritics, punctuation removed, spaces collapsed. It requires an exact normalized equality; there is no fuzzy matching by design (an unmatched line is visible in the report, a wrong match is not).

### B10. Drive file copy for purchases

`DriveFileCopier` extracts the file id from `drive.google.com/file/d/<id>/...`, `drive.google.com/open?id=<id>` and `docs.google.com/...`; rejects other hosts. It caches ids per job, downloads through `DriveClient`, validates MIME (`image/*`, `application/pdf`) and size, stores the object under `procurement/imported/<jobId>/<uuid>.<ext>` with `ImageStorage`/GCS storage used by procurement documents, and returns the object key. The CDN URL is built at read time as for other documents.

### B11. Worker resolution

`WorkerResolver.normalize(name)`: trim, lower case, collapse spaces, strip a trailing counter such as ` 2` / ` 3` only for the lookup (the sheet `Володя 2` is a separate person in the data, so the **sheet** stays a separate imported worker unless the normalized names match an existing user), transliteration table RU↔Latin. Lookup order: exact normalized display name, then first+last in either order. Result: `MATCHED(user)`, `AMBIGUOUS`, `NONE`. Names such as `Разнорабочие`, `Выцена` produce imported workers like any other sheet; the report flags the ones that look generic (contains `разнорабоч`, `выцена`) so the manager can review them.

### B12. Notifications

`GdriveImportNotificationEmitter` mirrors `RoomsImportNotificationEmitter`: `notificationService.create(recipientId, type, body, "/projects/" + projectId)`. Types `notification.gdriveImport.completed` and `notification.gdriveImport.failed`.

### B13. Checkpoints, score, verdict and problems

`ReviewBuilder` reads the finished section rows and their `part`. Items come from the counters. Checkpoints are fixed per section; each has a `passed`/`total` figure.

| Section | Checkpoints (code: passed of total) |
|---|---|
| PROJECT | `projectCardFilled` (name, address, dates found of 4) |
| ROOMS | `roomsCreated` (rooms created of room columns with data); `floorAreaMatches` (1 of 1); `unmappedMetrics` (0 expected) |
| ESTIMATE | `linesCreated` (lines created of rows with quantity); `linesMatchedByCode` (matched by code of created); `totalMatchesSuma` (money check); `pricesMatchCatalog` (lines at catalog price of created); `aiMetaWritten` (cells with marker of cells) |
| OFFER | `offerCreated`, `offerApproved`, `projectActive` (each 1 of 1) |
| ANNEXES | `annexesCreated` (created of active annexes); `annexSumsMatch` (annex sums equal of created); `inactiveAnnexesWithAmounts` (reported count, 0 expected); `estimatePlusAnnexesMatchesSuma` (money check) |
| TEAM | `workersResolved` (matched + created of worker sheets); `ambiguousWorkers` (0 expected); `workersInTeam` (members added of resolved) |
| SCHEDULE | `barsCreated` (bars of categories with days or value); `assignmentsCreated` (of members x categories); `ganttDatesAgree` (agreeing categories of categories with a grid) |
| WORK_REPORTS | `reportsCreated` (reports of worker lines); `linesMatchedToEstimate` (matched of lines); `quantitiesVsProgress` (works within the progress of works with progress); `noApprovedReports` (0 approved expected) |
| MATERIALS | `purchasesCreated` (of rows with an amount); `filesCopied` (copied of rows with a Drive link); `linksRejected` (0 expected); `totalMatchesSheet` (money check for each sheet); `datesPresent` (rows with a date of rows) |
| PAYMENTS | `tranchesCreated` (of payment rows); `paidMarked` (transactions of rows flagged paid); `rowsUnderstood` (understood of rows); `totalsMatchSummary` (money check) |
| DELIVERIES | `positionsCreated` (of rows with a product or model); `requestsCreated` (of orders); `statusesRecognized` (recognized of rows with status); `quantitiesParsed` (parsed of rows) |

Result of a checkpoint: `PASSED` when `passed == total`; `WARNED` when it is a warning-class checkpoint (for example `datesPresent`) or `passed/total >= 0.9` on a non-money checkpoint; `FAILED` otherwise; `SKIPPED` when the section was skipped. Money checks are `PASSED` within the tolerance, `FAILED` outside it.

Score: `itemsTotal = sum(total)`, `itemsSucceeded = sum(succeeded)`, with `warned`, `skipped`, `failed` shown beside. `checkpointsPassed / checkpointsTotal` counts `PASSED`.

Verdict by the rules of Requirement 22.4. `PARTIAL` is the default for a project that exists with a finished `ESTIMATE` but with failed or skipped sections or checkpoints.

Problems: every entry of `lists`, every `WARNED`/`FAILED` checkpoint and every failed section yields a raw problem (code, section, rows, impact). `ProblemGrouper` merges raw problems with the same code and section into one numbered problem with the list of rows, sums the impact (for `unmatchedWorks` the sum of the lost values), and orders by severity, section order, impact. Impact is a number in the project currency or an item count. Each code maps to one suggested action code. The list is capped at 50 problems; the rest is summarized as one problem `moreProblems` with the count.

## C. Frontend (`foremen-frontend`)

| Component / file | Role |
|---|---|
| `features/gdrive-import/api` | `useDriveFiles`, `useStartGdriveImport`, `useCurrentGdriveImport`, `useCancelGdriveImport`, `useGdriveImportReport` |
| `features/gdrive-import/components/DriveFileBrowser.tsx` | dialog: breadcrumb, search, list, selection, empty state with the service account e-mail |
| `features/gdrive-import/components/GdriveImportStep.tsx` | the file summary and the Start button, used in `ProjectFormSheet` create mode |
| `features/gdrive-import/components/GdriveImportBanner.tsx` | banner in the project workspace shell: overall progress, verdict at the end, Cancel, link to the report; polls the current job (like FOR-05-02) |
| `features/gdrive-import/components/GdriveImportProgressPanel.tsx` | one row per section: tab names, stage, progress bar, "`done` of `total` done, `remaining` left", indeterminate bar while `total` is unknown, secondary counter (files copied), status chip, waiting-for chips |
| `features/gdrive-import/lib/useImportLock.ts` | derives "project is locked by import" from the current job; disables edit actions and shows the "Import in progress" tooltip; maps the backend lock error to a clear message |
| `features/gdrive-import/components/GdriveImportReportDialog.tsx` | review first (verdict, score "X of Y items", checkpoints passed, numbered problems with impact and action), then sections, parse method badges, validator table, lists with sheet/row |
| `features/gdrive-import/components/ReviewSummary.tsx`, `CheckpointList.tsx`, `ProblemList.tsx` | the three blocks of the review |
| `features/projects/components/ProjectFormSheet.tsx` | create mode gets a mode switch: **Manual** / **Import from Google Drive** |
| `locales/pl.json`, `locales/ru.json` | keys `gdriveImport.*` and `notifications.gdriveImport.*` (same key set) |

i18n key groups (both locales): `gdriveImport.option.*`, `gdriveImport.browser.*`, `gdriveImport.start.*`, `gdriveImport.banner.*`, `gdriveImport.section.<CODE>`, `gdriveImport.status.*`, `gdriveImport.parseMethod.*`, `gdriveImport.validator.<code>`, `gdriveImport.checkpoint.<code>`, `gdriveImport.problem.<code>` (message), `gdriveImport.action.<code>` (suggested action), `gdriveImport.verdict.<code>`, `gdriveImport.stage.<code>`, `gdriveImport.progress.*` ("done of total", "remaining"), `gdriveImport.locked.*`, `gdriveImport.report.<code>` (one per report code), `gdriveImport.error.*`, `notification.gdriveImport.completed|failed`.

## D. Error handling

| Case | Behaviour |
|---|---|
| Drive not configured | `error.gdrive.notConfigured`; option disabled in the UI |
| File not shared with the service account | `error.gdrive.forbidden` at start; no project is created (checked before creating the project) |
| Script crash/timeout/invalid JSON | group goes to the AI re-parse, inside the section task |
| AI disabled or fails | group failed; `WYMIARY` or `OFERTA` failed → job `FAILED` |
| One unit fails (one row) | the unit is counted `failed`/`skipped` with a code, the section continues |
| A section task throws or its parse fails | section `FAILED` with a code; dependents `SKIPPED`; independent sections continue |
| Cancel | every section task stops between units; running sections `CANCELLED`, waiting ones `SKIPPED`; job `CANCELLED`; nothing is rolled back; lock lifted |
| Process restart | sweep marks the stale job `FAILED` with `error.gdriveImport.interrupted`, running sections `FAILED`, waiting sections `SKIPPED`, lifts the lock |

## E. Testing strategy

- **Python**: `pytest` per parser against trimmed fixture workbooks generated from the two sample files by a fixture script (business data replaced where it is personal). Tests assert the contract and the quirks of the Requirements (duplicate room name, numeric header, worker sheet name with trailing space, two layouts of `Harmonogram dostaw`, annex flags, `#N/A` cells).
- **Java unit**: validators, `WorkMatcher`, `WorkerResolver`, `DriveFileCopier` URL parsing, status maps, half-day conversion, room split rounding.
- **Property tests**: room split sums to the line quantity; report codes all have PL and RU messages.
- **Integration**: pipeline with `StubDriveClient` over the sample workbooks: counts per section, estimate total equals `Suma` minus unmatched, annex states, no `APPROVED` work reports, no outgoing client notification, imported workers have no credentials.
- **Frontend**: Vitest for the browser dialog, the create flow mode switch, banner states, report dialog, and PL/RU key parity.
- Run only affected test classes (workspace rule `test-execution-rules.md`).

## F. Open points to verify during implementation

1. **Price override** (D4): *verified in task 4.3.* The labour price adjustment (`ADJUST_LABOUR_PRICE`, `EstimateAssignmentService.adjustLinesInScope`) takes only a percentage and writes `unitPriceOverride = round2(unitPrice x (1 + pct/100))` per work item (scope `WORK_ITEM`); it cannot set an absolute price. `EstimateSectionWriter` therefore reads the frozen catalog price of the created line, derives `pct = (workbookPrice / catalogPrice - 1) x 100` (10 decimals) and applies it for that work item. The absolute prices are kept in the cell's `price` block (`basePrice`, `effectivePrice`) and in the `priceDifference` entry. Limits: the effective price is rounded to 2 decimals; a catalog price of 0 cannot be adjusted by a percentage (the entry is reported with `applied=false`). `estimates.total_net` and `estimate_lines.value_net` stay derived from the catalog price (the override drives the offer and the matrix), so the reconciliation uses the sum of `effectiveValueNet()`.
2. **Import-mode services** (D5): *resolved in task 4.4.* Guards that cannot be bypassed in place and the new import-only entry points (each refuses to run unless `ImportContext.active(projectId)`, so normal flows are unchanged):
   - `OfferStatusMachine`: `SEND` needs an executor and `APPROVE` needs the `CLIENT` role, so the import cannot replay `DRAFT → SENT → APPROVED`. New `OfferService.prepareApprovedForImport(projectId, name)`: `prepareOffer` (snapshot from the finished estimate), then `imported = true`, status `APPROVED`, `approvedRevision`, project `DRAFT → APPROVED` directly, and the `OfferStateChangeEvent`. No offer send, no negotiation, no `OfferNotificationEmitter` event (it only reacts to re-prepare), no signable document (documents are created by the signing flow, which the import never starts).
   - New column `offers.imported` (changeset 414, `BOOLEAN NOT NULL DEFAULT false`) marks the offer. No existing field fits (`ai_generated` means the AI job).
   - `ProjectActivationService.activate` runs the access, permission and readiness gates for a caller. New `activateForImport(projectId)`: the same status rule and the `ProjectActivatedEvent` (estimate lock), without the three gates; the contract signal (`ProjectActivationSignal`) is not involved.
   - `EstimateSyncOnActivation` would create purchase positions from the estimate after activation and duplicate the ones the `MATERIALS`/`DELIVERIES` sections write: it returns early in the import scope.
   - `AmendmentService` (task 4.5): `create` and `addLines` run unchanged (they need an `ACTIVE` project with a `SIGNED` estimate, which `OFFER` guarantees; the lines are validated as for a user). The `OPEN → EFFECTIVE` step is not reachable without the signing ceremony (`sendForSigning` creates a signable document, asks the client and manager to sign, and notifies; `EFFECTIVE` is set only by the signed-document reaction). New `AmendmentSigningService.markEffectiveForImport(amendmentId, effectiveDate)`: sets the effective date and `EFFECTIVE`, applies the (empty) schedule delta, creates no document and publishes no amendment event; it refuses with `409 error.amendment.notOpen` unless `GdriveImportLockGuard.inImportScope(projectId)`. `ImportLifecycleService.markAnnexEffective` is its entry point. `AmendmentService` create/addLine/addLines/deleteLine/deleteAmendment and `AmendmentSigningService.sendForSigning` now call `GdriveImportLockGuard.assertUnlocked(projectId)` (`/api/amendments/{id}/...` has no project in the path, so the HTTP interceptor did not cover them).
   - Annex lines have no room in the workbook. `AnnexSectionWriter` places them against the estimate: positive quantity as `VOLUME_CHANGE` in the room with the largest estimate quantity of the work, or `ADDITIONAL_WORK` in the first room (`quantityToFirstRoom`) when the work is not on the estimate; negative quantity as negative `VOLUME_CHANGE` spread over the rooms that hold the work (never below zero in a room), the rest listed as `unmatchedWorks` (`exceedsEstimate` or `notInEstimate`). The unit price is the sheet price, so the amount of the annex equals the amount of the sheet; the `annexTotal` money check compares `Suma.netto` with the estimate total plus the sheet values of the created annex lines. A block without a date takes the project start date, else today, and is listed as `annexWithoutDate`.
   `ImportLifecycleService` (`createApprovedOffer`, `activateProject`, `approveAndActivate`) is not transactional on purpose: each domain call commits inside the scope, so the after-commit listener sees the scope.
3. **Room metrics fields**: map `Wymiary` metrics to the actual room columns; unmapped metrics go to the report.
4. **Worker status that blocks sign-in**: reuse the existing disabled/inactive status; if the invite flow treats it as "not yet invited", add a guard so that no invitation is produced for `imported` users.
5. **Procurement document processing status** for imported documents: reuse the final state of the OCR pipeline; if none fits, add `IMPORTED` to `ProcessingStatus`.
