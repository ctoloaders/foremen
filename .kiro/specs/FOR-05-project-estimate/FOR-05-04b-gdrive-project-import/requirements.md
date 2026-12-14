# Requirements Document

## FOR-05-04b-gdrive-project-import — Create a project by importing a Foremen workbook from Google Drive

## Introduction

This is a child spec of **FOR-05 (Project Estimate)**, a sibling of **FOR-05-04-estimate-AI** (AI estimate from a design project). Where FOR-05-04 builds an estimate from drawings, this spec builds a whole **live project** from the client's operational workbook, the Excel/Google Sheet that the team keeps today for every renovation object (examples: `docs/lok.254, Karola Taylora 15, 02-495 Warszawa DOP (Pakiet Comfort).xlsx` and `docs/_Noakowskiego 16, 00-664 Warszawa.xlsx`).

A new option **"Import from Google Drive"** is added to the **new project** flow. The user picks a workbook in a Drive file browser. The project is created at once; then one asynchronous process per workbook tab fills it with everything the workbook knows: rooms, the estimate, the offer, annexes (amendments), workers and the project team, the work schedule, work distribution and reports of completed work, purchases of materials with their source documents, the client payment schedule with paid marks, and the planned deliveries agreed with the client.

### Source workbook structure (verified on the two sample files)

| Sheet | Content | Used for |
|---|---|---|
| `Wymiary` | Rooms in columns (`AUTO` is a label column, `sum` is a total column); rows: floor area, wall area, perimeter, door count/height/width/area, missing wall, missing finish, window height/width/area, inner corners, ceiling height | Rooms (dimensions only) |
| `Oferta` | Work lines keyed by `LP` (`1.01`, `2.14` ...) with Polish and Russian names, unit, quantity (`ILOŚĆ`), price (`CENA`), value; change columns (`ZMIANA +/-`, `CENA DOP`); final columns (`FINAŁ`); progress columns (`Progres`, `%`); per-room quantities (columns from `X`, headers repeat the room names) | Estimate, per-room quantities, progress |
| `Suma` | Totals per work category (13 categories), netto, VAT (8% or 23%), brutto; header with `Inwestycja` (project name, may be empty) | Reconciliation |
| `Dodatkowe` | Annexes `ANEKS 1..5 z dnia`: one block of columns per annex (`ILOŚĆ`, `JM`, `CENA`, `WARTOŚĆ`); a checkbox cell above `WARTOŚĆ` marks an **active** annex; row 3 holds the annex sum | Annexes |
| `Harmonogram prac` | Per category: contract, changes, total, progress, days, `Start`, `End`; daily Gantt grid; header with project start and deadline | Work schedule, dates |
| `Lista pracowników` | One column of worker names; one sheet per name with the lines `service name, unit, price, quantity, sum` and a total | Workers, work distribution, reports |
| `Mat. budowlane`, `Mat. wykończeniowe` | Purchases: date, shop, description, gross purchase, VAT, net, sale VAT, sale gross, comment = link to a scan or photo on Drive | Purchases and source documents |
| `Rozliczenie` | Summary (contract, changes, materials) and a payment list (`PŁATNOŚCI`) with paid flag and issue date | Payment schedule |
| `Harmonogram dostaw` | Deliveries agreed with the client: order, status, product, model, quantity, prices, shop link, comment | Planned purchases |

Other sheets (`Oferta pakiety`, `Pracownicy price`, `ZLECENIE SZCZEGÓŁOWE`, `Былостало`, hidden sheets, and so on) are ignored.

Known variations that the importer must tolerate (both observed):
- `Harmonogram dostaw` has two different column layouts and two header rows (Polish, then Russian/Ukrainian). Columns are found by header text, never by position.
- `Wymiary` has a duplicated room name (`salon` twice) and a header cell with a number (`0.0`). Room columns that contain only zeros or nothing are not rooms.
- Worker sheet names carry trailing spaces in `Lista pracowników` (`Дима ` vs sheet `Дима`). A work can appear in several rows of one worker sheet.
- `Rozliczenie` is a plan in percent in one file and a list of invoices that mix works, materials and furniture in the other. Some rows are text, some are in EUR.
- Cells may hold `#N/A`, `#VALUE!`, text such as `хз`, or quantities such as `4.5m2 +zapas`.
- Dates are not consistent between sheets (a schedule in 2025 and payments in 2026 in the same file).

### Scope decisions

- **A new project is always created.** The import never writes into an existing project.
- **No separate preview step. Everything is created as the import goes.** The project is created first and is visible at once. Then every workbook tab (section) runs as its **own asynchronous process**: it parses its tab, writes its records, and shows its own stage and how much is left. The user watches the project fill in. The author of every created record is the **current (active) user**.
- **The project is locked until everything is ready.** All edits of the project are blocked from the moment it is created until every section process has finished (or the job is cancelled or has failed). Reads stay available.
- **A review closes the import.** The report ends with a review: every checkpoint listed, an assessment of how the import went in the form "X of Y items passed", and a numbered list of problems.
- **Scripts first, AI second.** Each sheet is parsed by a deterministic Python script. A parse result is accepted only when its validators pass. When a validator fails, the sheet is re-parsed by the AI model and validated again. The report states which method produced each section.
- **Same AI annotations as the estimate import.** Imported rooms carry the AI-imported marker, and every imported estimate cell carries the per-cell AI marker and explanation (FOR-05-02 and FOR-05-04 behaviour), here with the source sheet and row as the explanation.
- **Rooms have dimensions only.** No wall geometry, no plan and no media are created.
- **Estimate, then offer, then annexes.** The estimate comes from `Oferta`. The offer is created from the estimate. Annexes come from `Dodatkowe` afterwards, in order.
- **The Drive account is the GCP service account** of the Foremen project. Files and folders must be shared with it. The browser UI is Foremen's own (backend lists Drive), not Google Picker.
- **Import-mode state transitions.** The imported project describes work that already happened. The offer and the annexes are therefore written in their final states by a dedicated import path that does not send anything to the client and does not start signing (design D5).
- Out of scope: export to Excel, re-import into an existing project, two-way sync with Drive, generation of room geometry, AI estimate from drawings (FOR-05-04), OCR of the copied receipts (the rows already carry totals), and importing sheets other than those listed above.

## Glossary

- **Workbook**: the source `.xlsx` file or Google Sheet.
- **Section**: one part of the import with its own result: `PROJECT`, `ROOMS`, `ESTIMATE`, `OFFER`, `ANNEXES`, `TEAM`, `SCHEDULE`, `WORK_REPORTS`, `MATERIALS`, `PAYMENTS`, `DELIVERIES`.
- **Parser script**: a Python script that reads one sheet (or a group of sheets) and prints a JSON document in the parser contract (design B3).
- **Validator**: a Java check that compares a parsed result to another sheet or to its own totals (Requirement 7).
- **AI re-parse**: a Gemini call that receives a text dump of one sheet and returns JSON in the same contract.
- **Active annex**: an annex block in `Dodatkowe` whose checkbox cell is TRUE.
- **Import job**: a `gdrive_import_jobs` row. One active job per project.
- **Import report**: the stored result of a job: per section counts, parse method, warnings, unmatched items, reconciliation figures.
- **Matrix code**: the `LP` code of a work line, equal to `work_items.code` in the catalog.
- **Section process**: the asynchronous task of one section (one workbook tab or tab group). It has its own stage, counters and result (Requirement 21).
- **Item**: one unit of a section that can succeed or not (a room, an estimate line, an annex, a worker, a work report, a purchase, a payment row, a delivery position, a schedule bar).
- **Checkpoint**: a named check of a section result, with its own passed/total figure (Requirement 22).
- **Review**: the closing part of the import report: checkpoints, score, verdict and numbered problems.
- **Imported worker**: a user created by the import with no login and the role `WORKER`.

## Requirements

### Requirement 1: Entry point in the new project flow

**User Story:** As a manager, I want to start a project from a workbook on Google Drive, so that I do not re-enter a project that already exists in Excel.

#### Acceptance Criteria

1. THE "new project" sheet (`ProjectFormSheet`, create mode) SHALL offer two ways to start: the existing manual form and a new option **"Import from Google Drive"**. The option SHALL be shown only to users allowed to create projects.
2. WHEN the user chooses the option, THE UI SHALL open the Drive file browser (Requirement 2). After a file is chosen, THE UI SHALL show the file name, an optional project name and address override, and a **Start import** button.
3. WHEN **Start import** is pressed, THE UI SHALL call the start endpoint (Requirement 3), close the form and navigate to the new project, where the progress banner (Requirement 15) is visible.
4. WHEN Drive access is not configured (Requirement 18.2), THE option SHALL be shown disabled with an explanation.

### Requirement 2: Google Drive access and file browser

1. THE backend SHALL access Drive with the service account of the Foremen GCP project, with the read-only Drive scope. No user OAuth token SHALL be requested or stored.
2. THE backend SHALL expose `GET /api/gdrive/files` with parameters `folderId` (optional, default the shared root), `query` (optional name search) and `pageToken`. It SHALL return folders, `.xlsx` files and Google Sheets that the service account can see: `id`, `name`, `mimeType`, `modifiedTime`, `parents`, plus a page token. Other file types SHALL be hidden.
3. THE UI SHALL render a file browser dialog: breadcrumb, folder navigation, name search, file rows with type icon and modified date, a selected file highlight, and an empty state that explains that the folder must be shared with the service account (the service account e-mail is returned by the API and shown).
4. WHEN the chosen file is a Google Sheet, THE backend SHALL export it to `.xlsx` before parsing. WHEN it is an `.xlsx`, THE backend SHALL download it.
5. THE download SHALL fail with a coded error when the file is larger than the configured limit (default 50 MB), is not readable by the service account, or is not a valid workbook (not a zip, no `Oferta` or `Wymiary` sheet).
6. THE backend SHALL never log Drive tokens or file content. Drive errors SHALL be mapped to coded errors (`error.gdrive.notConfigured`, `error.gdrive.forbidden`, `error.gdrive.notFound`, `error.gdrive.tooLarge`, `error.gdrive.notWorkbook`).

### Requirement 3: Import job (start, lock, cancel)
1. THE backend SHALL expose `POST /api/projects/import/gdrive` with `{ fileId, projectName?, address? }`. It SHALL create the project in status `DRAFT` and an import job **synchronously**, return both ids at once, and start the import asynchronously. Starting SHALL be refused when the user may not create projects.
2. THE job SHALL have the statuses `QUEUED`, `RUNNING`, then the terminals `COMPLETED`, `COMPLETED_WITH_WARNINGS`, `FAILED`, `CANCELLED`. The job SHALL be terminal only when **every** section process is terminal. The per-section stages and counters are defined in Requirement 21.
3. FROM the moment the project is created and WHILE the job is not terminal, THE **whole project SHALL be locked** against manual changes: rooms, estimate, offer, amendments, team, schedule, work reports, purchases, payments, deliveries and the project card, using the same guard that FOR-05-04 uses for the AI job (`AiProjectLockGuard` pattern). Reads SHALL stay available. The lock SHALL be lifted in the terminal update of the job, in the same transaction.
4. THE API SHALL expose `GET /api/projects/{id}/import/gdrive/current` (job state with all sections and their progress), `GET /api/projects/{id}/import/gdrive/report` (the stored report with the review), and `POST /api/projects/{id}/import/gdrive/cancel`.
5. WHEN a job is cancelled or fails, THE project and everything already written SHALL be kept, running section processes SHALL stop at the next unit, sections not yet started SHALL become `SKIPPED`, and the lock SHALL be lifted. The report SHALL state which sections completed. The user MAY delete the project with the existing delete action.
6. A job SHALL be per project and one per project. A job that stays non-terminal longer than the configured time (default 2 hours) or whose process died SHALL be failed by a sweep, as in FOR-05-02; the sweep SHALL also fail the section processes that were running and lift the lock.
7. Sections SHALL be isolated: a failure in one section SHALL mark that section `FAILED` in the report and the other sections that do not depend on it SHALL continue. The job SHALL stop the remaining sections and end `FAILED` only when `Wymiary` or `Oferta` cannot be parsed even after the AI re-parse.
8. All created records SHALL have the current user as author (`createdBy`/`author`/`uploadedBy` as the entity defines). Every section process SHALL run with that user's identity and permissions context.

### Requirement 4: Parsing by scripts, then AI (the mix)

1. EACH section process SHALL parse its own sheet group (plus the reference groups it needs, which are parsed once per job and cached) with a Python parser script run in a child process: input is the workbook path, output is JSON on stdout in the parser contract (design B3). Scripts SHALL read cached values (not evaluate formulas) and SHALL locate columns by header text (Polish, Russian), not by fixed position.
2. THE script runner SHALL enforce a timeout (default 60 s per script), a stdout size limit, no network access, and a clean temporary working directory. A script crash, timeout or invalid JSON SHALL count as a parse failure for that sheet group.
3. A parse result SHALL be **accepted** only when the structural checks of the script and the validators of Requirement 7 pass.
4. WHEN a sheet group is not accepted, THE backend SHALL run the **AI re-parse** for that group: a text dump of the sheet (bounded size) goes to the model with the JSON schema of the contract, and the answer is validated again with the same checks. THE report SHALL record `parseMethod` = `SCRIPT` or `AI` per group, and the validator messages that triggered the fallback.
5. WHEN the AI result is also rejected, THE group SHALL be marked failed; the dependent sections SHALL be skipped with a coded reason (Requirement 3.7).
6. THE AI re-parse SHALL be registered as an AI feature (Requirement 17) and SHALL be skipped, with the group marked failed, when AI is disabled.
7. THE parsers SHALL ignore the sheets that are not listed in the introduction, including hidden sheets.

### Requirement 5: Project, rooms and project data

1. THE project name SHALL be taken in this order: the name entered by the user, `Suma!Inwestycja` / `Harmonogram prac!Inwestycja`, the workbook file name without the extension. THE address SHALL be taken in this order: entered by the user, the part of the file name that looks like a street address with a postal code, otherwise empty (the user can edit it later). THE importer SHALL not invent a Google place id; it SHALL try the existing address resolution only when an address is present.
2. THE project start date and end date SHALL come from `Harmonogram prac` (`Start` and `Deadline` cells) when present.
3. WHEN `Wymiary` is parsed, THE importer SHALL create one room per room column that has at least one non-zero metric. Room name = header text; a repeated name SHALL get a numeric suffix. A column named only with a number or empty SHALL get a generated name and a warning. The `AUTO` and `sum` columns SHALL not be rooms.
4. EACH room SHALL receive the dimensions that the existing room model stores: floor area, wall area, perimeter, ceiling height, door and window counts and sizes, inner corners, missing wall and missing finish lengths, as far as the room model has a field for the metric. A metric with no field SHALL be listed in the report as `unmappedMetric` once per workbook, not per room.
5. THE room type SHALL be resolved from the room name by the existing resolver used by FOR-05-02 (`RoomTypeResolver`). An unresolved name SHALL get the neutral type and a warning.
6. THE importer SHALL NOT create wall geometry, plans or media. Each room SHALL be marked AI-imported (as in FOR-05-02), with the source column in the AI explanation.
7. THE sum of floor areas SHALL be compared with the `sum` column; a difference over the tolerance SHALL be a validator failure (Requirement 7).

### Requirement 6: Estimate, offer and annexes

1. WHEN `Oferta` is parsed, THE importer SHALL create the estimate lines from the rows that have a quantity greater than zero in the **contract** columns (`ILOŚĆ`, `CENA`, `WARTOŚĆ`). Each row is matched to a catalog work by Matrix code (`LP` = `work_items.code`). When the code is not found, THE importer SHALL try the Polish name, then the Russian name, as an exact normalized match. When the match fails, the row SHALL go to `unmatchedWorks` in the report, SHALL not be created, and its value SHALL be shown in the reconciliation difference.
2. THE per-room quantities (columns right of the `Progres` block, headers equal to room names) SHALL be written as the per-room quantities of the line. WHEN a line has a total quantity but no per-room quantities, THE total SHALL be applied to the rooms in proportion to their floor area when the unit is area-based, and otherwise to the first room, with a warning.
3. THE line price SHALL be the price in the workbook. WHEN it differs from the catalog price of the work, THE importer SHALL apply the workbook price as the price of the imported line through the existing labour price adjustment, and SHALL list the difference in the report as `priceDifference` with both prices. Catalog prices SHALL not be modified.
4. EVERY created estimate cell SHALL carry the per-cell AI marker and an explanation with the sheet, the row and the match method (code, Polish name or Russian name). The explanation texts are codes with parameters, translated by the UI.
5. THE materials of each line SHALL be seeded from the consumption norms by the same code path as "assign work" (as in FOR-05-04 Requirement 23). The importer SHALL not read materials from the workbook into the estimate.
6. THE importer SHALL create the **offer** from the priced estimate through the existing offer service, flagged as imported. The offer SHALL end in `APPROVED` and the project SHALL end in `ACTIVE` through the import-mode path (design D5). No client notification, e-mail, signing request or client portal exposure SHALL be produced by this path.
7. WHEN `Dodatkowe` is parsed, THE importer SHALL import an annex only when its checkbox is TRUE **and** it has at least one line with a non-zero quantity. An annex with amounts but no TRUE checkbox SHALL NOT be created and SHALL be reported as `annexSkippedNotActive` with its sum. An annex with a TRUE checkbox and no lines SHALL be reported as `annexEmpty`.
8. ANNEXES SHALL be created in the order 1 to 5, each with its lines (work, quantity, price) as amendment lines of type "add/change volume" per the existing amendment model, and an `effectiveDate` taken from the `ANEKS N z dnia` date when present, otherwise empty with a warning. Negative quantities SHALL be imported as reductions.
9. THE annex lines SHALL be matched to works like estimate rows (Requirement 6.1). THE annex sum (row 3 of the block) SHALL be compared with the sum of the imported lines (Requirement 7).
10. THE total of the estimate plus the active annexes SHALL be compared with `Suma` (Requirement 7).

### Requirement 7: Reconciliation and validators

1. THE importer SHALL run these validators on parsed data, with a money tolerance of 1.00 (configurable) and a quantity tolerance of 0.01 (configurable):
   - `Oferta` contract total equals the contract total on `Oferta` row 3 and the sum of the category totals on `Suma`;
   - each category sum from `Oferta` equals the category line on `Suma`;
   - contract plus active annex totals equal the `Suma` total (netto);
   - sum of room floor areas equals the `sum` column of `Wymiary`;
   - for each worker sheet, the total equals the sum of its lines;
   - for each work, the sum of worker quantities does not exceed the `Progres` quantity by more than the tolerance;
   - `Harmonogram prac` category totals equal the `Suma` categories;
   - `Rozliczenie` total equals the sum of the payment rows when the rows are numeric.
2. A validator result SHALL be `PASS`, `WARN` (non-blocking, shown in the report) or `FAIL` (blocks acceptance and triggers the AI re-parse for the sheet group that owns the figure).
3. THE AI re-parse SHALL run at most once per sheet group per job.
4. THE report SHALL list every validator with its inputs and result, so that a user can see why a figure differs.
5. THE estimate total after writing SHALL be compared with the parsed contract total; a difference larger than the tolerance (for example because of unmatched works) SHALL produce the report entry `reconciliation.estimateTotalMismatch` with both numbers and the unmatched value.

### Requirement 8: Workers and the project team

1. THE importer SHALL read the worker names from `Lista pracowników`, trimming spaces and ignoring empty cells. Only names that have a sheet are workers; a name without a sheet is reported as `workerWithoutSheet`.
2. FOR each worker, THE importer SHALL look for an existing user by normalized name (trim, case-insensitive, collapsed spaces, Cyrillic/Latin transliteration, first and last name in either order). One match SHALL be used. More than one match SHALL be a warning `workerAmbiguous` and a new imported worker is NOT created; the worker is skipped for reports and listed. No match SHALL create an **imported worker**.
3. AN imported worker SHALL be created **without login**: no password, no invitation e-mail, no OTP, status that blocks authentication, role `WORKER`. It SHALL be flagged so that an administrator can find, merge or complete it later. The user's display name SHALL be the sheet name.
4. EVERY matched or created worker SHALL be added to the **project team** with the project role `WORKER`. Workers already in the team SHALL not be duplicated.
5. WORK categories of each member SHALL be derived from the categories of the works in the worker's sheet.
6. THE importer SHALL NOT send invitations or notifications to workers.

### Requirement 9: Work schedule and distribution of works

1. THE importer SHALL create the project schedule from `Harmonogram prac`: one bar per work category with the `Start` and `End` dates, converted to the schedule's half-day grid. A category with zero days and zero value SHALL not get a bar. A Gantt grid, when present, is used only to cross-check the dates (a mismatch is a warning).
2. THE importer SHALL assign to each bar the project members (workers) that have lines of that category in their sheets.
3. THE importer SHALL create the works distribution: for each worker sheet line matched to an estimate line (by Russian name equal to the `Oferta` Russian name, then by catalog name), the worker is assigned to that work with the quantity of the line. A line that cannot be matched SHALL be reported as `workerLineUnmatched` with worker, name and sum.
4. THE schedule and the assignments SHALL follow the existing schedule and assignment rules (room assignments of FOR-05-10c apply: the quantity is split over the rooms of the line).

### Requirement 10: Reports of completed work

1. FOR each matched worker line with quantity greater than zero, THE importer SHALL create a **work report** for that worker, project and work.
2. THE report SHALL have the status `SUBMITTED` (the existing "awaiting approval" state; the workbook data is not yet approved) and the author SHALL be the current user. It SHALL never be created as `APPROVED`, so no payroll entry is produced.
3. THE report period SHALL be the `Start` and `End` of the work category from `Harmonogram prac`, clipped so that `performedTo` is not later than today. WHEN the category has no dates, THE period SHALL be the project start date and a warning SHALL be added.
4. THE report SHALL hold the room rows: the worker's quantity is split over the rooms of the estimate line in proportion to the line's per-room quantities; the rounding remainder goes to the last room. `clientUnitPrice` SHALL be the estimate line price and `payrollBasePrice` SHALL be the price in the worker's sheet.
5. WHEN a work has `Progres` greater than the sum of worker quantities, THE difference SHALL be reported as `progressWithoutWorker`. THE importer SHALL not create a report for it.
6. THE total of all created report quantities per work SHALL be compared with `Progres` (Requirement 7).

### Requirement 11: Purchased materials with source documents

1. EACH data row of `Mat. budowlane` and `Mat. wykończeniowe` with a gross amount greater than zero SHALL become one real **purchase**: a procurement document with one line. Rows that are headers, sums, empty or only have a VAT template SHALL be skipped silently.
2. THE document SHALL hold: supplier name = the `Sklep / Magazyn` cell, document date = the `Data` cell, total = gross purchase, one line with the description as the raw name, quantity 1, unit price and line total = gross purchase, purchase VAT = the `Zakup VAT` cell, client sale gross = `Sprzedaż Brutto`, and the expense category = construction or finishing materials by the sheet. A row with no date SHALL use the project start date and a warning `purchaseWithoutDate`.
3. WHEN the `Komentarz` cell holds a Google Drive link, THE backend SHALL download the file with the service account and store it in the object storage as the document's source (scan or photo), so that the Foremen CDN holds the original and no Drive link is needed later. The same Drive file used by several rows SHALL be downloaded once and referenced by all of them.
4. THE link SHALL be accepted only for `drive.google.com` and `docs.google.com` hosts and a recognizable file id. Any other URL SHALL be ignored with a warning `purchaseLinkRejected`; the importer SHALL never fetch arbitrary URLs.
5. WHEN the copy fails (no access, not found, too large, unsupported type), THE purchase SHALL still be created without the file, with the original link kept in the document note, and a warning `purchaseFileCopyFailed` SHALL be added.
6. THE imported documents SHALL be stored in the final processed state, SHALL NOT go through OCR, and SHALL be flagged as imported. Their sum SHALL be compared with the sheet total (`Suma Brutto` / first sum row).
7. Recurring rows without a link (for example container rental) SHALL be imported as separate purchases.

### Requirement 12: Client payment schedule

1. THE importer SHALL read `PŁATNOŚCI` of `Rozliczenie` and create the project payment schedule: one tranche per payment row with a gross amount.
2. A row SHALL be **paid** when its `Zapłacone` cell is TRUE. For a paid row THE importer SHALL create the payment transaction (client payment) for the tranche amount with the date from `Data wystawienia` (when empty, the date of the nearest earlier dated row, otherwise the project start date with a warning), and SHALL allocate it to the tranche.
3. A row that cannot be understood as an amount (text in an amount cell, EUR rows, furniture or other non-project rows, split rows without an amount) SHALL be skipped and listed in the report as `paymentRowSkipped` with the sheet row and the reason.
4. WHEN the plan percent column is present, THE tranche SHALL keep the percent. THE basis SHALL be the total gross of `Rozliczenie` (contract plus changes). THE schedule status SHALL be set through the existing schedule service.
5. THE sums of created tranches and of paid transactions SHALL be compared with the `Rozliczenie` summary (`Wartości`, `Rozliczone`).

### Requirement 13: Planned deliveries agreed with the client

1. THE importer SHALL read `Harmonogram dostaw`. Columns SHALL be found by header text in the first header rows (Polish and Russian/Ukrainian), supporting both observed layouts. Rows without a product and without a model SHALL be skipped.
2. ROWS with the same order name (`Zamówienie N`, or the numeric order number) SHALL form one **purchase request**; the order date or the delivery date SHALL be the expected delivery date when present; the first shop link of the order SHALL be the reference link.
3. EACH row SHALL become a purchase position with the product and model as the name, the quantity parsed from the cell (the number is taken, the rest such as `+zapas` goes to the position note; non-numeric values such as `хз` leave the quantity at 1 with a warning), the gross price with 23% and the VAT-adjusted prices when valid, and the shop link as the position link.
4. THE position status SHALL be mapped from the status text: `Dostarczone` = accepted/delivered, `Zamowione` = ordered, `Rezygnacja` = cancelled, `Oczekuje akceptacji`, `Nowe`, `Weryfikacja` and an empty status = planned. An unknown status SHALL map to planned with a warning.
5. THE original links SHALL be kept as given (they are product pages, not documents; nothing is copied).
6. THE importer SHALL not create the stock movements or the goods receipt documents; delivered positions only get the status.

### Requirement 14: Import report

1. EACH job SHALL store one report **in the same place as the job state** (the job's `report` and the endpoint of Requirement 3.4). It SHALL contain: for each section its status, stage history, item counters (total, succeeded, with warnings, skipped, failed), the parse method of each parsed group, the validators with results, the checkpoints (Requirement 22), the lists named in the requirements (`unmatchedWorks`, `priceDifference`, `workerLineUnmatched`, `paymentRowSkipped`, `purchaseFileCopyFailed`, `annexSkippedNotActive`, and others) with the sheet and row of each entry, and the review (Requirement 22).
2. THE report SHALL be readable by every user who can read the project and SHALL be in the form of codes and parameters; the UI SHALL translate them (PL and RU).
3. THE report SHALL not contain cell text longer than a configured limit, personal data beyond the worker display names, or Drive tokens.
4. THE project SHALL keep a link to the report as long as the project exists.
5. THE report SHALL be written progressively: each section process stores its part when it ends, so that the report of a running or failed job already holds the finished sections. The review SHALL be computed when the job becomes terminal.

### Requirement 15: UI — per-section progress, result and report

1. WHILE a job is not terminal, THE project pages SHALL show a banner and a **progress panel with one row per section (per workbook tab)**: the tab name, the stage, a progress bar, the text "`done` of `total` done, `remaining` left" and the status chip. THE panel SHALL show the overall progress (sections finished of all sections) and a **Cancel** button (with confirmation). All edit actions of the project SHALL be disabled with the explanation "Import in progress", and the same refusal from the backend (Requirement 3.3) SHALL be shown as a clear message, not as a generic error.
2. WHEN the total of a section is not known yet (waiting or parsing), THE row SHALL show an indeterminate indicator and the stage name.
3. WHEN the job is terminal, THE banner SHALL show the verdict of the review (success, partial, failed, cancelled) and the score, with a **View report** action, and the edit actions SHALL become available.
4. THE report view SHALL show the review first (verdict, score "X of Y items", checkpoints passed, numbered problems), then the sections with status chips, counters, the parse method badge (`Script` / `AI`), the validator table with the compared figures, and the lists of skipped and unmatched items. A row from the lists SHALL carry the workbook sheet and row number.
5. THE UI SHALL poll the current job state, as the FOR-05-02 progress does, and SHALL refresh the data of the project pages when a section completes.

### Requirement 16: Notifications

THE feature emits two notifications through the existing generic `NotificationService` (in-app only; email, SMS and Telegram are future work). It does not implement delivery.

| Type (i18n key) | Recipient | Trigger | Message (RU / PL) | Deep link |
|---|---|---|---|---|
| `notification.gdriveImport.completed` | the user who started the import | Job reached `COMPLETED` or `COMPLETED_WITH_WARNINGS` | «Проект импортирован из Google Drive» / „Projekt zaimportowany z Google Drive” | `/projects/{projectId}` |
| `notification.gdriveImport.failed` | the user who started the import | Job reached `FAILED` | «Не удалось импортировать проект из Google Drive» / „Nie udało się zaimportować projektu z Google Drive” | `/projects/{projectId}` |

1. A cancelled job SHALL NOT emit a notification.
2. THE emitter SHALL be best effort: a failure to emit SHALL be logged and SHALL NOT change the job state.
3. THE emitter SHALL be called only after the terminal status update was won (as in `RoomsImportJobTerminator`).
4. THE failed notification SHALL carry the failure reason code as its body.

### Requirement 17: AI feature configuration

1. THE AI re-parse SHALL be registered per the workspace rule `ai-feature-config`: a new `AiFeatureCode` `GDRIVE_IMPORT_REPARSE` with a definition in `AiFeatureCatalog` (names in Russian and Polish, not testable because it needs a file, the yaml model supplier, the default instruction supplier, the credential endpoint).
2. THE call site SHALL read the model with `AiRuntimeConfig.model(code, yamlDefault)` and the instruction with `AiRuntimeConfig.instruction(code, codeDefault)`.
3. NO new liquibase seed for the AI settings row; the startup seeder inserts it. THE instruction text SHALL stay on the AI settings screen and SHALL NOT be put on a dashboard dataset.

### Requirement 18: Security, configuration and failure handling

1. Only users who may create projects MAY start an import; reading state and report requires access to the project. No new ABAC resource is introduced (the import is an action on the existing `PROJECTS` resource). `GET /api/gdrive/files` SHALL require the same permission as starting an import.
2. CONFIGURATION (`foremen.gdrive-import.*`): `enabled`, service account credentials (key path or ADC, like the GCS storage), `max-file-size`, `script-timeout`, `job-timeout`, `tolerance-money`, `tolerance-quantity`, `ai-reparse-enabled`, `max-ai-dump-chars`. WHEN not configured, THE Drive endpoints SHALL answer `error.gdrive.notConfigured` and the app SHALL start normally.
3. THE parser scripts SHALL run without network, read only the downloaded workbook, and write nothing outside their temporary directory. THE workbook SHALL be opened read-only; macros and external links SHALL be ignored; XML bomb and zip size limits SHALL apply.
4. THE temporary workbook and script directory SHALL be deleted when the job reaches a terminal state, including failure and cancel.
5. THE importer SHALL not follow redirects to hosts other than Google hosts when copying Drive files.
6. Logs SHALL contain ids, counts and codes, not cell text or file content.

### Requirement 19: i18n

1. BACKEND: no new entity field needs a RU/PL pair. User-facing messages are returned as codes with parameters. The only text stored per job is the report (codes and parameters) and an optional failure code.
2. FRONTEND: every new UI text (option label, browser dialog, empty and error states, Start button, banner, report view, section names, statuses, validator names, list headers, notification messages) SHALL have keys in `pl.json` and `ru.json` with the same key set. The report codes of Requirement 14 and the stage, checkpoint, problem, suggested action and verdict codes of Requirements 21 and 22 SHALL each have a message in both languages.
3. NAMES of sections, statuses and validators SHALL be resolved by the frontend through the keys `gdriveImport.*`.

### Requirement 20: Test-cases artifact

THE spec folder SHALL contain `test-cases.md` in Russian, per the workspace standard: UI scenarios run by the browser engine against the Docker stack, API scenarios for the job endpoints, repeatability by a run id and teardown (delete the created project), a regression group, and a report template with tables. The scenarios SHALL use the two sample workbooks placed in a Drive folder shared with the service account.

### Requirement 21: Section processes — every tab runs on its own, with stage and remaining work

1. THE import SHALL consist of the following **section processes**, one per workbook tab or tab group: `PROJECT` (card data from `Suma` and `Harmonogram prac`), `ROOMS` (`Wymiary`), `ESTIMATE` (`Oferta`), `OFFER` (offer from the estimate), `ANNEXES` (`Dodatkowe`), `TEAM` (`Lista pracowników` and worker sheets: users and project members), `SCHEDULE` (`Harmonogram prac`), `WORK_REPORTS` (worker sheets), `MATERIALS` (`Mat. budowlane` and `Mat. wykończeniowe`, two sub-steps), `PAYMENTS` (`Rozliczenie`), `DELIVERIES` (`Harmonogram dostaw`).
2. THE project SHALL be created first, synchronously (Requirement 3.1). After the file is downloaded once into the job's temporary directory, each section process SHALL be submitted as a **separate asynchronous task**. A section task SHALL start as soon as the sections it depends on have ended (design B2); sections with no unfinished dependencies MAY run at the same time. The dependency graph SHALL be: `ROOMS` after `PROJECT`; `ESTIMATE` after `ROOMS`; `OFFER` after `ESTIMATE`; `ANNEXES` after `OFFER`; `TEAM` after `PROJECT`; `SCHEDULE` after `ESTIMATE` and `TEAM`; `WORK_REPORTS` after `SCHEDULE`; `MATERIALS` after `PROJECT`; `PAYMENTS` after `OFFER`; `DELIVERIES` after `PROJECT`.
3. EACH section process SHALL go through these stages, and the current stage SHALL be stored and returned by the API: `WAITING` (dependencies not ended), `PARSING` (script, then validators, then the AI re-parse when needed), `WRITING` (creating records), then a terminal `COMPLETED`, `COMPLETED_WITH_WARNINGS`, `FAILED`, `SKIPPED` (a dependency failed or the job was cancelled) or `CANCELLED`.
4. EACH section SHALL expose **progress counters**: `total` (the number of items found by the parse; `null` while unknown), `done` (items processed so far, whatever the result), `succeeded`, `warned`, `skipped`, `failed`, and `remaining = total − done`. The counters SHALL be updated after every committed unit (or batch of at most 20 units) so that the UI shows live progress. `MATERIALS` SHALL also show the file copy progress (files copied of files to copy) as a second counter.
5. A section SHALL set `total` before the first record is written, so the "remaining" figure is correct from the first write.
6. A section process SHALL check the cancel flag between units. A failure of one unit (for example one purchase row) SHALL not stop the section: the unit is counted `failed` or `skipped` with a code and the section continues. A section ends `FAILED` only when its parse fails or when an unexpected error stops it.
7. THE number of concurrently running section tasks SHALL be limited by a configured pool (default 4). Sections that write to the same aggregate SHALL not run at the same time (this is guaranteed by the dependency graph of 21.2).
8. THE state of every section SHALL be persisted (one row per section and job), so that the progress survives a restart and the sweep (Requirement 3.6) can see what was running.

### Requirement 22: Import review — checkpoints, score and problems

1. WHEN the job becomes terminal, THE backend SHALL compute the **review** and store it in the report. The review SHALL contain: the **verdict**, the **score**, the list of **checkpoints** with their results, and the numbered list of **problems**.
2. EVERY section SHALL define its **checkpoints** (design B13). A checkpoint has a code, the section, a result (`PASSED`, `WARNED`, `FAILED`, `SKIPPED`) and a figure `passed` of `total` (for example `rooms created 7 of 8`, `estimate lines created 91 of 94`, `annexes created 3 of 3`, `purchase files copied 61 of 64`, `totals match: yes`). A checkpoint SHALL be listed even when it passed, so the review is a complete list.
3. THE **score** SHALL be given in two forms: **items** = `succeeded` of `total` over all sections (for example "412 of 437 items imported without problems"), and **checkpoints** = `passed` of `total` (for example "27 of 31 checkpoints passed"). An item with a warning counts as imported but not as "without problems"; the score SHALL show the number with warnings separately.
4. THE **verdict** SHALL be: `SUCCESS` (all checkpoints passed, no failed section, no failed item), `SUCCESS_WITH_WARNINGS` (no failed section, no failed checkpoint, but warnings exist), `PARTIAL` (at least one failed or skipped section or checkpoint, but the project was created and `ESTIMATE` finished), `FAILED` (the job failed or `ESTIMATE` did not finish), `CANCELLED`.
5. THE **problems** SHALL be a numbered list (`1, 2, 3, ...`) ordered by severity (`ERROR` before `WARNING`, then by section order, then by the amount at stake). Each problem SHALL have: the number, the severity, the section, a code, parameters (sheet, row, name, amounts), the **impact** (for example the value in PLN that is missing from the estimate, the number of items affected) and a **suggested action code** (for example `reviewUnmatchedWork`, `addWorkerManually`, `shareFileWithServiceAccount`). Identical problems with different rows SHALL be grouped into one numbered problem with the list of rows, so that the list stays short.
6. THE review SHALL state, for the money checks, the compared figures and the difference (estimate total, annex total, payments total, purchases total).
7. THE review SHALL be built only from the data of the job (counters, validators, lists). It SHALL NOT call the AI model.
8. THE review SHALL be shown first in the report view (Requirement 15.4) and the verdict SHALL be shown in the terminal banner. THE completed notification (Requirement 16) SHALL stay the same, the failed notification SHALL carry the failure code.
9. THE review codes SHALL have messages in PL and RU (Requirement 19).
