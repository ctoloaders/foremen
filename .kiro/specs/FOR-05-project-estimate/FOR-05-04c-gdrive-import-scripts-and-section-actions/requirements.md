# Requirements Document

## FOR-05-04c-gdrive-import-scripts-and-section-actions — Database-managed parser scripts with AI generation, and per-section import actions

## Introduction

This is a child spec of **FOR-05 (Project Estimate)** and extends the finished spec
**FOR-05-04b-gdrive-project-import**, which creates a project from a Google Drive workbook through one
job with one asynchronous **section process** per workbook tab (`PROJECT`, `ROOMS`, `ESTIMATE`, `OFFER`,
`ANNEXES`, `TEAM`, `SCHEDULE`, `WORK_REPORTS`, `MATERIALS`, `PAYMENTS`, `DELIVERIES`). Each section parses
its tab with a Python script (design B1-B4 of FOR-05-04b) and falls back to an AI re-parse when the
script result fails validation.

This spec adds two capabilities on top of that pipeline, without changing the section/validator/report
model of FOR-05-04b:

1. **Parser scripts become a managed, versioned resource.** Today the nine group scripts
   (`wymiary.py`, `suma.py`, `oferta.py`, `dodatkowe.py`, `harmonogram_prac.py`, `workers.py`,
   `materials.py`, `rozliczenie.py`, `dostaw.py`) and the shared modules (`common.py`, `headers.py`,
   `links.py`, `run.py`) ship on the classpath and are extracted to a temp directory by `ScriptRunner`
   (FOR-05-04b design B1, `ScriptRunner.scriptsDir()`). This spec moves the **group scripts** into the
   database as versioned rows, seeds the current classpath scripts as version 1 at startup, tries
   versions of a group in an order driven by their track record, and — only when every active version
   of a group fails for a given workbook — asks Gemini to write a new script version from the failure
   evidence, runs it through a mandatory static security check, and tries it immediately.
2. **Per-section actions in the project.** Once a project has been created (by the Google Drive import
   or otherwise), a user who can edit the project can, per section, delete everything that section's
   import wrote, import only that section, import and add to what exists, or import and replace it —
   reusing the existing job/coordinator/report/review/lock machinery of FOR-05-04b for a single
   targeted run instead of the initial eleven-section run.

### Second increment (Requirements 21-32): quality, project status and work-report rules

After tasks 1-17 were implemented, six further changes were requested for the same import pipeline. They
are added to this spec as Requirements 21-32 (and tasks 18 onward) instead of a new spec, because they
extend the same `SheetParseOrchestrator`, `ReviewBuilder`, writers and report model:

1. **AI room-type detection by name** (Requirements 21-22): rooms whose name the deterministic resolver does
   not know are classified in one batch Gemini call per job, with a rule-based fallback.
2. **Conflict decisions** (Requirements 24-26): when the `Oferta` total and `Suma` disagree beyond the minor
   band (money), or the floor-area total of `Wymiary` and the sum of its rooms disagree beyond the minor band
   (area), the `ESTIMATE` or `ROOMS` section no longer fails and its dependents are no longer skipped. The
   section pauses, the user picks the figure to trust, and the import resumes. The chosen figure is only a
   reference: no line, price or room is adjusted to it.
3. **Minor deviations are warnings** (Requirement 23): small validator and checkpoint differences become
   `SUCCESS_WITH_WARNINGS` instead of failures. This **amends Requirement 9** (see there).
4. **Project status from the workbook** (Requirements 27-28): `DRAFT` or `ACTIVE`, detected from the data,
   with an optional user override. This **amends FOR-05-04b Requirement 6.6** (the project no longer always
   ends `ACTIVE`).
5. **Worker tab to schedule stage matching** (Requirement 29): one shared resolver, explicit match rules,
   confidence and unmatched handling.
6. **Work reports by status and stage dates** (Requirement 30): none for `DRAFT`; for `ACTIVE` only for stages
   that ended before the import date. This **amends FOR-05-04b Requirement 10.3** (period clipping and the
   project-start fallback).

Requirements 21-32 are written against the code as implemented (`service/gdriveimport/**`) and use the real
names of validators, report codes, `ProjectStatus` values and the `room_types` directory.

### Relationship to FOR-05-04b

This spec does not change (except where Requirements 21-32 state an amendment explicitly): the parser contract (envelope, `data` shape per group, design B3), the
validators (design B4), the section dependency graph (design B2, `GdriveImportSectionCode`), the report
and review model (design B13, Requirements 14/22 of FOR-05-04b), the lock guard
(`GdriveImportLockGuard`), the import-mode lifecycle calls (design D5, `ImportLifecycleService`), or the
AI re-parse step itself (`AiReparseClient`, Requirement 4.4-4.6 of FOR-05-04b). It changes **how the
script step of `SheetParseOrchestrator.parse` obtains the script to run** (Requirement 1-9) and **adds
new ways to start a job** that targets one section instead of all eleven (Requirement 10-18).

### Scope decisions

- **Shared library, not self-contained scripts per version.** A script **version** is the source of one
  group module (for example a full replacement of `oferta.py`); it always runs together with the
  current shared library (`common.py`, `headers.py`, `links.py`) from the classpath/scripts directory,
  not a private copy. See Requirement 1 and design A1 for the reasoning.
- **No admin approval gate for a generated script that passes.** A newly generated version that passes
  the structural check and the validators on the workbook that triggered it becomes an **active**
  version immediately and is eligible for future jobs (variant A, as decided by the user). A generated
  version that fails is stored as `FAILED` for diagnosis and is never tried again automatically.
- **At most one new managed entity surface for the script catalog**: a read-only admin list under the
  existing AI settings area, with the ability to deactivate a version. No workbook cell values are
  stored by this spec beyond the bounded prompt context already produced by `SheetDumper`
  (FOR-05-04b design B5).
- **Per-section actions reuse the existing job model.** Each action (delete / import-only / add / replace)
  of one or more sections runs as a `gdrive_import_jobs` row with a **mode** and a **target section
  set**, goes through the same coordinator, section tasks, report and review, and the same whole-project
  lock as the initial import. Deletion is also a job, so it is locked, progressed and reportable like
  any other run.
- **Provenance is mandatory for every import-written row** that a later "delete imported" must find.
  Where FOR-05-04b already tags a row (`rooms.ai_imported`, `offers.imported`,
  `procurement_documents.imported`), this spec adds the job id and section code next to that flag,
  without removing the existing flags (other code already reads them). Where FOR-05-04b did not tag a
  row at all (annex lines, work reports, payment tranches and transactions, purchase positions/materials,
  schedule bars/assignments, project members added by TEAM, the project card fields written by
  `PROJECT`), this spec adds the tag.
- **"Edited after import" rows are kept, not deleted, and are reported.** Requirement 13 defines the
  rule precisely.
- Out of scope: changing the parser contract or the validators; a two-way diff/merge of a re-imported
  section against manual edits; letting the admin edit script source through the UI (only deactivate);
  running generated scripts for a group other than the one they were generated for; supporting an
  action on `PROJECT` itself (the project card has no natural key to re-match and is not deletable
  independently of the project); client notifications for any section action (same rule as
  FOR-05-04b).

## Glossary

- **Script version**: one row of `gdrive_import_script_versions`: the source of one group's parser
  module, its version number, origin, status and track record.
- **Group**: one of the nine `ParseGroup` values that own a script (`WYMIARY`, `SUMA`, `OFERTA`,
  `DODATKOWE`, `HARMONOGRAM_PRAC`, `WORKERS`, `MATERIALS`, `ROZLICZENIE`, `DOSTAW`).
- **Origin**: `SEED` (shipped with the backend, loaded at startup) or `AI` (generated by the AI script
  generator during a job).
- **Active version**: a script version with status `ACTIVE`; eligible to be tried in a job.
- **Generated version**: a script version with origin `AI`.
- **Attempt**: one run of one script version against the workbook of one job, followed by the existing
  structural check and validators (FOR-05-04b design B4).
- **Script generation**: a Gemini call that receives the failing script's source, a bounded sheet dump
  (`SheetDumper`), the validator/structural failure messages and the group's JSON contract, and returns
  a full replacement source for the group's parser module.
- **Static check**: the Python AST allowlist scan that every generated script must pass before it is
  ever executed (Requirement 4).
- **Section action**: one of `IMPORT_ONLY`, `IMPORT_AND_ADD`, `IMPORT_AND_REPLACE`, `DELETE_IMPORTED`,
  requested by the user for one or more sections of a project that already exists.
- **Action job**: a `gdrive_import_jobs` row created by a section action, with a `mode` and the set of
  **target sections**; distinct from the **initial job** that FOR-05-04b's project-creation flow starts
  with all eleven sections as its targets.
- **Natural key**: the per-section field (or field combination) that identifies "the same item" across
  repeated imports of a section, used by `IMPORT_AND_ADD` to decide what already exists (Requirement 12).
- **Edited-after-import row**: an import-tagged row whose content was changed by a user after the import
  that created it (Requirement 13).
- **Source file**: the Drive file (id and name) a project was created from or last (re-)imported from;
  stored on the project so a section action can re-download it without asking again.
- **Room-type catalogue**: the active rows of `room_types` (`RoomTypeEntity`: `code`, `nameRU`, `namePL`,
  `active`), the directory the existing `RoomTypeResolver` (FOR-05-02) matches against. FOR-05-14 does not
  define room types; the directory is the one used by `RoomsSectionWriter`.
- **Neutral room type**: the catalogue entry with code `pokoj` (`RoomsSectionWriter.NEUTRAL_TYPE_CODE`), or the
  first active entry when `pokoj` does not exist. It stands for "type unknown".
- **Room-type detector**: the component that resolves the type of the rooms the deterministic resolver left
  open (`RoomTypeDetector`: Gemini, stub, or disabled implementation).
- **Detection confidence**: a number from 0 to 1 returned by the detector for one room name.
- **Base tolerance**: the existing `Tolerances` of FOR-05-04b (money 1.00, quantity 0.01).
- **Minor band**: the upper limit of a *minor deviation*: money `tolerance-money-minor` (default 10.00),
  quantity `tolerance-quantity-minor` (default 0.10). A difference above the base tolerance and not above the
  minor band is a **minor deviation**.
- **Money-total family**: the validators whose FAIL means the contract total of the workbook is in doubt:
  `ofertaVsSumaTotal` (and `ofertaVsSumaCategories` as supporting detail).
- **Floor-area conflict**: the validator `wymiaryFloorSum` FAILING above the minor band: the floor-area total
  declared on `Wymiary` differs from the sum of the floor areas of its rooms.
- **Decision**: a row of `gdrive_import_decisions`: a question the importer cannot answer from the workbook,
  with its candidates, the recommended candidate and, once answered, the chosen one.
- **Decision candidate**: one figure the user may trust (code, value with its unit, source sheet and row). The
  unit is `MONEY` (project currency) or `AREA` (m²).
- **Reference total**: the money figure chosen in an `ESTIMATE_TOTAL` decision; the value the estimate total is
  compared with. It is never used to change a line or a price.
- **Reference floor area**: the area figure chosen in a `FLOOR_AREA` decision; the value the floor-area checkpoint
  is compared with. It is never used to change a room.
- **Awaiting decision**: the status `AWAITING_DECISION` of a section and of a job whose section waits for a
  decision. It is non-terminal and active (it keeps the project lock and the one-active-job rule).
- **Import project status**: `DRAFT` or `ACTIVE` (values of `ProjectStatus`) that an import assigns to the
  project, detected from the workbook or set by the user.
- **Strong signal / weak signal**: workbook facts that indicate an executed project (Requirement 27.4).
- **Reference date**: the date of the import (`today` of the job) in the configured zone, fixed when the job
  is created and reused on resume; the date that decides which stages are in the past.
- **Stage**: one category bar of `Harmonogram prac` (`ScheduleCategory` with `start`/`end`), the unit that the
  schedule writer turns into a schedule bar.
- **Past stage**: a stage with both dates whose `end` is strictly before the reference date.
- **Stage resolver**: `WorkerLineStageResolver`, the shared component that places a worker sheet line on a
  catalogue work, a stage and a project member (Requirement 29).
- **Match confidence**: `HIGH` or `MEDIUM` of a placed worker line (Requirement 29.6).
- **Rooms_Writer**, **Estimate_Writer**, **Offer_Writer**, **Annex_Writer**, **Payments_Writer**,
  **Work_Reports_Writer**: the `SectionWriter` implementations `RoomsSectionWriter`, `EstimateSectionWriter`,
  `OfferSectionWriter`, `AnnexSectionWriter`, `PaymentsSectionWriter`, `WorkReportsSectionWriter`.
- **Sheet_Parse_Orchestrator**: `SheetParseOrchestrator` (FOR-05-04b design B4).
- **Coordinator**: `GdriveImportCoordinator`. **Job**: a `gdrive_import_jobs` row. **Section**: a
  `gdrive_import_sections` row. **System**: the Foremen backend and frontend together.
- **Room_Type_Detector**, **Room_Type_Catalogue**, **Neutral_Room_Type**, **Detection_Confidence**,
  **Minor_Deviation**, **Reference_Total**, **Reference_Floor_Area**, **Past_Stage**, **Stage_Resolver**: the terms defined above, written
  with underscores in the acceptance criteria.

## Requirements

### Requirement 1: Script versions stored in the database

**User Story:** As a developer of the import pipeline, I want every parser script kept as a versioned
database row instead of a fixed classpath file, so that a failing script can be replaced without a
backend deployment and every version's track record is visible.

#### Acceptance Criteria

1. THE System SHALL store one row per script version in `gdrive_import_script_versions`: group code,
   version number (unique per group, starting at 1), origin (`SEED` or `AI`), status
   (`ACTIVE`, `INACTIVE`, `FAILED`), source code (the full text of the group's parser module), success
   count, failure count, last-success timestamp, last-failure timestamp, the id of the job that created
   the version (null for `SEED`), and a bounded prompt-context summary (Requirement 1.5).
2. THE source code of a script version SHALL be the self-contained content of **one group module** (for
   example the body that today lives in `oferta.py`); it SHALL depend only on the shared parser library
   (`common.py`, `headers.py`, `links.py`) and the group's own `parse(wb, ctx)` entry point, exactly as
   the current classpath scripts are structured. THE shared library SHALL NOT be versioned by this
   requirement and SHALL be supplied from the classpath/scripts directory at run time (design A1), the
   same way `run.py` already loads it.
3. WHEN the backend starts and a group has no `SEED` version row, THE System SHALL insert the current
   classpath script of that group as version 1, origin `SEED`, status `ACTIVE`. THE seeding SHALL be
   idempotent: a startup with existing rows for a group SHALL insert nothing more for that group and
   SHALL NOT overwrite an existing version's source, even when the classpath file has since changed.
4. THE System SHALL seed exactly one `SEED` version for each of the nine groups listed in the Glossary.
   A group without a classpath script at startup SHALL be logged as a configuration error and SHALL NOT
   stop the application from starting.
5. THE prompt-context summary stored with a version SHALL record only the inputs that produced it (the
   failing version's id, the validator/structural failure codes, the group, the job id) and SHALL NOT
   contain workbook cell values or text beyond what the structural/validator failure codes already
   carry.

### Requirement 2: Order of attempts within a job

**User Story:** As a user running an import, I want the parser to try the script versions most likely
to work first, so that a routine import finishes without needless AI calls.

#### Acceptance Criteria

1. WHEN a section's `SheetParseOrchestrator` step for a group needs to run the group's script, THE
   System SHALL build the attempt order as: first, the version that succeeded the last time this group
   ran in **this project** (Requirement 2.2), when it is still `ACTIVE`; then every other `ACTIVE`
   version of the group ordered by descending success count, ties broken by ascending version number.
2. THE System SHALL record, per project and group, which version last succeeded (Requirement 7.4 report
   field), so Requirement 2.1's first step can be resolved; a project with no prior successful run of
   the group SHALL skip that step and start from the ordered list of all `ACTIVE` versions.
3. THE System SHALL try versions in that order; an attempt **passes** when the resulting parse is
   structurally `ok` and every validator the orchestrator runs for that group (FOR-05-04b design B4)
   returns no `FAIL` (`WARN` and `PASS` both count as passing the version, matching the existing
   acceptance rule of FOR-05-04b Requirement 4.3). THE System SHALL stop trying further versions of the
   group as soon as one version passes.
4. EACH attempt, whether it passes or fails, SHALL update the tried version's success count or failure
   count and its last-success or last-failure timestamp (Requirement 1.1) in the same transaction as the
   attempt's outcome is recorded.
5. WHEN every `ACTIVE` version of the group fails its attempt, THE System SHALL proceed to script
   generation (Requirement 3) before falling back to the existing AI re-parse of FOR-05-04b
   (Requirement 4.4-4.6 of that spec).
6. THE order of attempts SHALL NOT change the parser contract, the envelope, or the validators; a
   passing attempt of any version SHALL be handed to the rest of `SheetParseOrchestrator.parse` exactly
   as a single script result is today.

### Requirement 3: AI script generation when every version fails

**User Story:** As a user whose workbook does not match any known script version, I want the system to
try writing a new parser script before giving up on the group, so that a workbook layout the catalog has
not seen yet still has a chance to import without a manual fix.

#### Acceptance Criteria

1. WHEN every `ACTIVE` version of a group has failed its attempt for the current job's workbook, THE
   System SHALL call the AI script generator for that group, giving it: the source of the version that
   was tried last, the structural/validator failure messages of that attempt, a bounded sheet dump
   (`SheetDumper`, FOR-05-04b design B5) of the group's sheets, and the group's JSON contract (the
   `data` schema of FOR-05-04b design B3).
2. THE System SHALL limit script generation to a configured maximum **per group per job** (default 2);
   a group that has already reached the limit in this job SHALL skip generation and proceed directly to
   the existing AI re-parse fallback (Requirement 3.5).
3. THE generated source SHALL be stored as a new script version of the group (origin `AI`, next version
   number) before it is ever executed, with status `INACTIVE` until Requirement 4's static check and a
   trial run decide its fate.
4. WHEN the generated version passes the static check (Requirement 4) and its trial attempt against the
   current workbook passes (Requirement 2.3's passing rule), THE System SHALL set its status to
   `ACTIVE` immediately, so it is tried by future jobs of the same group (Requirement 2) without any
   administrator action, and SHALL use its result as the group's accepted parse for the current section.
5. WHEN the generated version fails the static check, or its trial attempt fails, or the generation call
   itself fails (model error, malformed response, timeout), THE System SHALL record the version with
   status `FAILED` (the static check failure or the trial failure reason stored in the version's
   prompt-context summary; Requirement 1.5) and SHALL NOT try it again automatically. THE System SHALL
   then proceed exactly as FOR-05-04b Requirement 4.4-4.6 already define: run the existing AI re-parse
   (data-JSON) fallback for the group, and, if that also fails, apply the existing essential/non-essential
   group rule (FOR-05-04b Requirement 4.5, Requirement 7.3).
6. THE report of the section that owns the group SHALL record, in addition to the existing `parseMethod`
   field (FOR-05-04b Requirement 4.4): which script version id was used for the accepted parse, how many
   versions were attempted, and whether a new version was generated during the attempt (Requirement 9).
7. THE AI script generator SHALL be registered as an AI feature per the workspace rule
   `ai-feature-config` (Requirement 6) and SHALL be skipped, with generation treated as unavailable
   (proceed to Requirement 3.5's fallback), when that AI feature is disabled.

### Requirement 4: Static security check of a generated script

**User Story:** As the operator of the Foremen backend, I want every AI-generated parser script checked
for unsafe code before it ever runs, so that a workbook crafted to manipulate the AI cannot make a
generated script reach the filesystem, network, or process beyond the sandbox.

#### Acceptance Criteria

1. BEFORE a generated script version is executed for the first time (Requirement 3.4), THE System SHALL
   parse its source with the Python `ast` module and apply an allowlist check; a source that fails to
   parse as valid Python SHALL fail the check.
2. THE allowlist check SHALL accept only `import`/`from import` statements naming `openpyxl`, `re`,
   `datetime`, `decimal`, `json`, `math`, and the shared parser library modules (`common`, `headers`,
   `links`); any other imported module name SHALL fail the check, including but not limited to `os`,
   `sys`, `subprocess`, `socket`, `importlib`, `shutil`, `pathlib`, `ctypes`, and `requests`.
3. THE allowlist check SHALL reject, anywhere in the source: a call to `eval`, `exec`, `compile`,
   `__import__`, or `open`; attribute access to a dunder name (for example `__class__`, `__globals__`,
   `__subclasses__`, `__builtins__`); and a reference to the names `os`, `sys`, or `subprocess` even
   without a matching `import` (defence against access through an already-imported module's attributes
   or through builtins).
4. THE allowlist check SHALL reject a source larger than a configured size limit (default 200 KB).
5. WHEN the check rejects a source, THE System SHALL record the version as `FAILED` with the specific
   rejection reason (forbidden import, forbidden call, forbidden attribute, or size) in its prompt
   context summary and SHALL NOT attempt to execute it (Requirement 3.5).
6. THE check SHALL run again whenever a generated version is about to be executed (not only once at
   generation time), so a version cannot be executed through any path that skips the check.
7. THE System SHALL treat the content of the workbook as untrusted input that can influence the text
   sent to the AI model (prompt injection): the static check of this requirement SHALL be the control
   that makes a successful injection unable to produce a script that escapes the sandbox, independently
   of anything the model was told or shown.

### Requirement 5: Execution sandbox of a generated script

**User Story:** As the operator of the Foremen backend, I want a generated script executed with the same
or stronger isolation as a seed script, so that passing the static check is not the only protection
against a malicious or buggy generated script.

#### Acceptance Criteria

1. THE System SHALL run every script version, seed or generated, through the existing `ScriptRunner`
   sandbox unchanged (FOR-05-04b design B1): a timeout, a stdout size cap, no network-related
   environment variables, and a clean, empty temporary working directory per run.
2. THE System SHALL NOT grant a generated script a longer timeout, a larger stdout cap, or any
   environment variable that a seed script does not already receive.
3. THE System SHALL resolve which version's source `ScriptRunner` executes for a given attempt (the
   selected script version of Requirement 2 or 3) by writing that version's source into the group's
   module file inside the per-run working directory before the run, so the shared library import
   (`import oferta`, etc.) resolves to the selected version without touching any other job's attempt.

### Requirement 6: AI feature registration for script generation

**User Story:** As an administrator, I want the script-generation AI call configurable like every other
AI feature of the backend, so that its model and instruction can be tuned without a deployment.

#### Acceptance Criteria

1. THE System SHALL add an `AiFeatureCode` for script generation and register it in `AiFeatureCatalog`
   with names in Russian and Polish, `testable=false` (generation needs a failing script and a workbook,
   so a text-only dry run does not apply), a yaml model supplier, a default instruction supplier, and
   the credential endpoint of the existing Gemini configuration used by the Google Drive import feature.
2. THE call site SHALL read the model with `AiRuntimeConfig.model(code, yamlDefault)` and the
   instruction with `AiRuntimeConfig.instruction(code, codeDefault)`.
3. NO liquibase seed SHALL be added for the AI settings row of this feature; the existing startup
   seeder SHALL insert it, exactly as every other AI feature.

### Requirement 7: Admin visibility of script versions

**User Story:** As an administrator, I want to see every script version of every group with its track
record and source, and to retire a version that keeps failing, so that I can understand what the import
pipeline is running and stop a bad generated version from being tried again.

#### Acceptance Criteria

1. THE System SHALL expose a read-only list of script versions, grouped by group, with version number,
   origin, status, success count, failure count, last-success and last-failure timestamps, the job id
   that created a generated version (when any), and the full source code.
2. THE System SHALL let an administrator **deactivate** an `ACTIVE` version (set it to `INACTIVE`); an
   `INACTIVE` version SHALL NOT be tried by Requirement 2's attempt order. THE System SHALL NOT let an
   administrator edit a version's source or reactivate a `FAILED` version through this UI (Requirement
   "Out of scope").
3. THE System SHALL refuse deactivating the last remaining `ACTIVE` version of a group, so a group is
   never left with zero versions to try, with a coded error explaining why.
4. THE list and the deactivate action SHALL require the same permission as the AI settings screen
   (`AI_SETTINGS`); THE System SHALL NOT introduce a new ABAC resource for the script catalog, since it
   is a read-only operational view of an AI feature's behaviour, not a managed business entity (design
   decision, confirmed against the `entity-creation-rules` checklist).

### Requirement 8: Report of script version usage

**User Story:** As a user reviewing an import report, I want to see which parser version was used for
each section and whether a new one had to be generated, so that I understand why an import behaved
differently from a previous run of the same project.

#### Acceptance Criteria

1. THE report of a section that owns a parsed group SHALL record: the id and version number of the
   script version whose attempt was accepted, how many versions were attempted before acceptance (or
   that none passed), and whether script generation ran and with what outcome (generated version id and
   whether it passed or was rejected).
2. WHEN a new script version was generated and activated during the job, THE report SHALL list this as
   a reviewable entry (Requirement 22 of FOR-05-04b: checkpoints/problems), so the review surfaces that
   the pipeline changed itself during this run, with a coded message rather than free text.
3. THE report fields of this requirement SHALL follow the same i18n rule as the rest of the report
   (Requirement 19 of FOR-05-04b): codes and parameters, translated by the frontend in PL and RU.

### Requirement 9: No change to validator or essential-group rules (amended by Requirements 23 and 24)

**User Story:** As a maintainer of the import pipeline, I want the scripts-in-the-database feature to be
a drop-in replacement for the script step only, so that the rest of the parsing/validation/report
pipeline keeps behaving exactly as specified by FOR-05-04b.

#### Acceptance Criteria

1. THE validators, the essential-group list (`WYMIARY`, `OFERTA`), the reference-group cache
   (`ParseCache`), and the AI re-parse fallback of FOR-05-04b SHALL be unchanged **by the script catalog
   (Requirements 1-8)**; they SHALL operate on whichever script version's result Requirement 2 or 3 produced,
   exactly as they operate on the single script result today.
2. A workbook that already imports successfully with the current seed scripts SHALL continue to import
   with the same accepted result after this spec is implemented (the seed version is attempt 1 of
   Requirement 2.1 and passes on the first try, so generation is never reached).
3. **Amendment (Requirements 23, 24).** THE essential-group list (`WYMIARY`, `OFERTA`) SHALL stay as it is.
   THE rule that an essential group failing validation fails its section SHALL change in exactly three
   cases: a difference inside the minor band is a warning and does not fail the group (Requirement 23), and a
   money-total conflict of `OFERTA` pauses the `ESTIMATE` section for a user decision instead of failing it
   (Requirement 24.1), and a floor-area conflict of `WYMIARY` pauses the `ROOMS` section the same way
   (Requirement 24.12). Every other validator failure of an essential group SHALL keep failing the group
   (Requirement 23.5). THE order of attempts (script versions, script generation, AI re-parse) SHALL be
   unchanged: the new outcomes apply only **after** the AI re-parse has been tried.

### Requirement 10: Per-section action entry points

**User Story:** As a manager, I want to act on a single workbook tab of an already-created project
instead of re-running the whole import, so that I can fix one section (add newly finished rooms, replace
a corrected estimate, or remove a section that was skipped) without disturbing the rest of the project.

#### Acceptance Criteria

1. FOR each section listed in the Glossary of FOR-05-04b except `PROJECT` — `ROOMS`, `ESTIMATE`,
   `OFFER`, `ANNEXES`, `TEAM`, `SCHEDULE`, `WORK_REPORTS`, `MATERIALS`, `PAYMENTS`, `DELIVERIES` — THE
   project workspace SHALL offer the actions **Delete all imported**, **Import only this section**,
   **Import and add**, and **Import and replace**, to a user who may edit the project (`PROJECTS`
   `UPDATE`).
2. THE System SHALL expose `POST /api/projects/{id}/import/gdrive/sections` with
   `{ action, sections: [code, ...], fileId? }`, where `action` is one of `IMPORT_ONLY`,
   `IMPORT_AND_ADD`, `IMPORT_AND_REPLACE`, `DELETE_IMPORTED`, and `sections` names one or more section
   codes of Requirement 10.1. `fileId` SHALL be optional; when omitted, THE System SHALL use the
   project's stored source file (Requirement 11); when a project has no stored source file and none is
   given, THE request SHALL be refused with a coded error.
3. A request naming more than one section SHALL be accepted only when every named section would be
   accepted individually (Requirement 14's dependency rule, Requirement 15's approved-offer rule); the
   System SHALL create a single action job whose target sections are exactly the named set, run through
   the same dependency-respecting coordinator as the initial import (FOR-05-04b design B2), restricted
   to the target sections and the sections already present from a previous run that the target sections
   still depend on for validation context (reference groups, FOR-05-04b design B2).
4. THE action job SHALL use the existing `GdriveImportJobDao` partial-unique-active-job-per-project index
   (FOR-05-04b design B7): a project with a non-terminal job of any kind (initial or action) SHALL
   refuse a new action job with the same `error.gdriveImport.alreadyRunning` behaviour as starting a
   second initial import.
5. WHILE an action job is not terminal, THE whole project SHALL be locked exactly as during the initial
   import (FOR-05-04b Requirement 3.3): manual edits of any part of the project are refused, reads stay
   available, and the lock is lifted in the job's terminal update.
6. THE action job's progress, report and review SHALL use the same UI and API shape as the initial job
   (FOR-05-04b Requirements 14, 15, 21, 22), scoped to the sections it targets; a section not targeted by
   the action job SHALL not appear as a running section of that job.
7. Permissions for section actions SHALL be the same as editing the project (`PROJECTS` `UPDATE`); no
   client notification or client-facing side effect SHALL be produced by any section action, matching
   FOR-05-04b's rule for the initial import.

### Requirement 11: Source file on the project

**User Story:** As a manager repeating an import after the client sent a corrected workbook, I want the
system to remember which Drive file the project came from, so that I do not have to re-browse Drive for
routine re-imports, while still being able to pick a different file when the source changed.

#### Acceptance Criteria

1. THE System SHALL store the Drive file id and file name used by the most recent import or section
   action job of a project (the "source file"), updated whenever a job of either kind starts with an
   explicit `fileId` (Requirement 10.2).
2. WHEN a section action request omits `fileId` (Requirement 10.2), THE System SHALL download the
   project's stored source file again (through the existing `DriveClient`, FOR-05-04b Requirement 2) for
   the action job's parsing step.
3. THE project workspace SHALL offer picking a different file through the existing Drive file browser
   (FOR-05-04b Requirement 2.3) before starting a section action, in which case the chosen file's id and
   name SHALL be sent as `fileId` and SHALL become the new stored source file on that job's successful
   start.
4. A `DELETE_IMPORTED` action SHALL NOT require a source file (it does not parse a workbook) and SHALL
   be refused neither by a missing stored source file nor by a Drive read failure.

### Requirement 12: Provenance tagging of every import-written row

**User Story:** As a manager running "delete all imported" on a section, I want only the records that
import created to be removed, so that work I entered or edited by hand afterwards is never deleted by a
re-import.

#### Acceptance Criteria

1. EVERY record created by any section writer of FOR-05-04b or by this spec's section actions SHALL
   carry, in addition to any existing flag such as `rooms.ai_imported`, `offers.imported`, or
   `procurement_documents.imported`: the id of the `gdrive_import_jobs` row that created it and the
   section code that wrote it. Records of a section that previously had no tag at all (annex lines,
   work reports, schedule bars and their assignments, project members added by `TEAM`, payment tranches
   and client-payment transactions created by `PAYMENTS`, purchase requests/positions/materials created
   by `DELIVERIES`) SHALL receive the same two-field tag.
2. THE tag SHALL be set once, at creation, by the writer that creates the record (the initial job's
   writer or a section action's writer, which are the same `SectionWriter` implementations per
   Requirement 14); THE tag SHALL NOT be overwritten by a later manual edit of the record (Requirement
   13 distinguishes a tagged-and-edited record from a tagged-untouched one without clearing the tag).
3. `DELETE_IMPORTED` and the delete step of `IMPORT_AND_REPLACE` (Requirement 16) SHALL use only this
   tag (job id + section code, scoped to the project and the section named by the action) to select
   candidate rows; a record without the tag SHALL never be a candidate, regardless of how closely it
   resembles an imported one.

### Requirement 13: Detecting and reporting rows edited after import

**User Story:** As a manager, I want to know when "delete imported" or "import and replace" would remove
something I changed by hand, so that I do not lose manual corrections silently.

#### Acceptance Criteria

1. THE System SHALL treat a tagged record as **edited after import** when its last-modified timestamp
   (the entity's existing `updatedDate`/equivalent audit column) is later than the finishing timestamp
   of the import job named by its tag (Requirement 12.1).
2. WHEN `DELETE_IMPORTED` or the delete step of `IMPORT_AND_REPLACE` runs, THE System SHALL **keep**
   every edited-after-import record of the targeted section instead of deleting it, and SHALL list each
   one in the action job's report as a distinct entry (coded, with the record's identifying fields and
   the edited field set when the writer can determine it) rather than silently keeping or silently
   deleting it.
3. THE count of kept edited-after-import records SHALL be visible in the confirmation dialog of
   Requirement 18.3 before the user confirms the delete or replace, so the user can decide whether to
   proceed, and SHALL be visible again in the finished job's report.
4. A record that is both tagged and unedited SHALL be deleted normally by `DELETE_IMPORTED` and by the
   delete step of `IMPORT_AND_REPLACE`.

### Requirement 14: Section writers reused for actions; dependency refusal

**User Story:** As a maintainer, I want the per-section actions to run the exact same writing code the
initial import uses, so that the two paths cannot drift apart and a section imported by an action looks
identical to one imported by the initial run.

#### Acceptance Criteria

1. THE `SectionWriter` implementation of a given section code (FOR-05-04b design B9) SHALL be the same
   code used by an action job's targeted run of that section; the parse step, validators, checkpoints
   and unit-level counters (FOR-05-04b Requirement 21.3-21.6) SHALL behave identically whether the
   section runs as part of the initial eleven-section job or as the single (or few) section(s) of an
   action job.
2. WHEN an action targets a section that other sections depend on (FOR-05-04b design B2 dependency
   graph, for example `ROOMS` is depended on by `ESTIMATE`, `ESTIMATE` by `OFFER`, `OFFER` by `ANNEXES`
   and `PAYMENTS`), THE System SHALL refuse `DELETE_IMPORTED` and `IMPORT_AND_REPLACE` on that section
   while any dependent section still holds imported data (at least one tagged, non-edited-after-import
   record exists for that dependent section, Requirement 12), with a coded error naming the blocking
   dependent sections.
3. `IMPORT_ONLY` and `IMPORT_AND_ADD` SHALL NOT be subject to Requirement 14.2's refusal (they do not
   remove existing data), but SHALL still refuse to run when the section's upstream dependency
   (FOR-05-04b design B2) has never successfully completed for this project (there is nothing to attach
   to), with a coded error naming the missing upstream section.
4. THE UI SHALL show, before a user chooses a blocking action, which sections would block it (Requirement
   18.3), resolved from the same dependency graph the backend enforces, so the refusal is never a
   surprise after submission.

### Requirement 15: Approved-offer and active-project restrictions

**User Story:** As a manager of a project whose offer the client has already approved, I want the system
to prevent an import action from silently rewriting figures the client agreed to, so that the signed
offer stays a reliable record.

#### Acceptance Criteria

1. WHILE the project's offer is `APPROVED` or the project is `ACTIVE` (FOR-05-04b design D5 import-mode
   lifecycle, or a manually progressed project), THE System SHALL refuse `IMPORT_AND_REPLACE` and
   `DELETE_IMPORTED` for `ESTIMATE` and for `OFFER`, with a coded error
   `error.gdriveImportAction.offerApproved` explaining that the offer must first be rolled back through
   the normal flow.
2. WHILE that condition holds, THE System SHALL allow `IMPORT_AND_ADD` for `ESTIMATE` (adding lines that
   do not yet exist, Requirement 17.3, without touching existing lines) and SHALL refuse every action for
   `OFFER` (an approved offer has nothing left to "add": it is a single snapshot, not a growable list).
3. `IMPORT_ONLY` for `ESTIMATE` SHALL follow the same rule as `IMPORT_AND_ADD` while the project is in
   the state of Requirement 15.1 (there is already a non-empty estimate, so "import only" and "import and
   add" coincide: both add what is missing, Requirement 17.1's precondition already requires the section
   to be unimported or failed, which cannot be true once an approved offer exists — the System SHALL
   therefore treat `IMPORT_ONLY` on an already-imported `ESTIMATE` under Requirement 15.1 as
   `IMPORT_AND_ADD` would behave, rather than refusing it outright, since no destructive step is
   involved).
4. Once the offer has been rolled back to a non-`APPROVED` status through the existing normal flow (not
   part of this spec), THE restrictions of Requirement 15.1-15.3 SHALL no longer apply, and `ESTIMATE`/
   `OFFER` actions SHALL follow the ordinary rules of Requirements 14, 16 and 17.

### Requirement 16: Semantics of delete and replace

**User Story:** As a manager, I want "delete" and "replace" to behave predictably, so that I know exactly
what will be removed before I confirm.

#### Acceptance Criteria

1. `DELETE_IMPORTED` for a section SHALL delete every tagged, non-edited-after-import record of that
   section for the project (Requirements 12, 13), using the existing domain services' delete paths
   (not a raw bulk SQL delete), so that referential and audit side effects of a normal delete still
   apply, and SHALL run as a job with one unit of progress per deleted record (or per natural group of
   records where the section's unit is already a group, for example one annex block).
2. `IMPORT_AND_REPLACE` for a section SHALL run `DELETE_IMPORTED`'s delete step for that section first
   (within the same action job), then run that section's writer against the (possibly newly downloaded)
   source workbook exactly as `IMPORT_ONLY` would (Requirement 17.1), inside the same job.
3. WHEN the delete step of `IMPORT_AND_REPLACE` finds edited-after-import records (Requirement 13), THE
   subsequent write step SHALL still run, and the section's natural-key matching (Requirement 12 of
   this spec's `IMPORT_AND_ADD` rule, Requirement 17) SHALL apply to avoid creating a duplicate of a kept
   edited record when the workbook still contains a matching item; the kept record SHALL be left as is
   (not merged, not overwritten) and both the keep and the (skipped or separate) new item SHALL be
   listed in the report.
4. A section action job that fails partway through its delete step SHALL leave the project exactly as it
   was for every record not yet deleted (each deletion commits in its own unit transaction, as
   FOR-05-04b Requirement 21.6 already defines for writers), and the report SHALL state how many records
   were deleted before the failure.

### Requirement 17: Semantics of import-only and import-and-add

**User Story:** As a manager, I want to add newly available data to a section without disturbing the
records I already have, so that importing a section that was skipped the first time, or catching up a
section that only partly imported, never risks the data I already trust.

#### Acceptance Criteria

1. `IMPORT_ONLY` SHALL be accepted only for a section that has no tagged, non-edited-after-import record
   yet for the project (the section was never imported, or every prior import of it was `SKIPPED` or
   `FAILED`, or every record it created has since been deleted); when the section already holds imported
   data, THE request SHALL be refused with a coded error suggesting `IMPORT_AND_ADD` or
   `IMPORT_AND_REPLACE` instead (except the `ESTIMATE` carve-out of Requirement 15.3).
2. `IMPORT_AND_ADD` SHALL be accepted regardless of whether the section already holds imported data; it
   SHALL create only the items of the section's parsed data that do not already match an existing
   record (imported or not) by the section's **natural key** (Requirement 17's table below); an item
   that matches an existing record SHALL be skipped and listed in the report as already present, without
   modifying the existing record.
3. THE natural key per section SHALL be: `ROOMS` — room name (normalized, FOR-05-04b Requirement 5.3);
   `ESTIMATE` — work item id (matrix code / name match, FOR-05-04b Requirement 6.1) within the project's
   estimate; `ANNEXES` — annex number (`ANEKS N`) within the project; `TEAM` — the resolved user id
   (FOR-05-04b Requirement 8.2); `SCHEDULE` — work category id for a bar, and (bar, project member) for
   an assignment; `WORK_REPORTS` — (worker, work item, report period) as already uniquely identified by
   FOR-05-04b Requirement 10.1; `MATERIALS` — (supplier name, document date, gross total, raw
   description) of the source row, since purchase documents have no business key of their own;
   `PAYMENTS` — tranche label/order within the project's payment schedule; `DELIVERIES` — (order
   reference, product/model) within the project's purchase requests.
4. `IMPORT_ONLY` SHALL otherwise behave exactly like a fresh run of that section's writer in the initial
   job (FOR-05-04b design B9), including its validators, checkpoints and report fields; running it on a
   section with zero existing records SHALL therefore produce the same result as if that section had
   run as part of the initial import.
5. `OFFER` has no natural key of its own to re-match against (Requirement 15.2); `IMPORT_AND_ADD` for
   `OFFER` SHALL therefore be refused unconditionally with a coded error, independent of the project's
   offer status (there is nothing to "add" to a single offer snapshot; use `IMPORT_AND_REPLACE` when the
   offer is not yet `APPROVED`, or roll back first when it is).

### Requirement 18: UI for per-section actions

**User Story:** As a manager, I want a clear place in the project to trigger these actions and to see
what will happen before I confirm, so that I do not accidentally remove data.

#### Acceptance Criteria

1. THE project workspace SHALL show a per-section actions menu reachable from the existing Google Drive
   import progress/report surface (FOR-05-04b `GdriveImportProgressPanel`/`GdriveImportReportDialog`)
   and/or a project "Import" tab; the menu SHALL list the four actions of Requirement 10.1 for the
   section it is opened from, each disabled with an explanation when Requirement 14 or 15 would refuse
   it for that project's current state.
2. WHEN the user picks `DELETE_IMPORTED` or `IMPORT_AND_REPLACE`, THE UI SHALL show a confirmation
   dialog stating the counts of records that will be deleted, per entity type, and the count of
   edited-after-import records that will be **kept** instead (Requirement 13.3), before the action job
   is started.
3. THE confirmation dialog SHALL also name any dependent section that blocks the action (Requirement
   14.2) instead of letting the user submit a request the backend will refuse.
4. THE progress and report views of an action job SHALL reuse the existing per-section progress panel
   and report dialog of FOR-05-04b (Requirement 10.6), scoped to the job's target sections.
5. EVERY new UI text of this requirement (menu labels, confirmation dialog text, blocked-action
   explanations, kept-record counts) SHALL have keys in both `pl.json` and `ru.json` with the same key
   set, per the i18n rule of FOR-05-04b Requirement 19.

### Requirement 19: i18n of script catalog and section actions

**User Story:** As a Polish- or Russian-speaking administrator or manager, I want every new text of this
spec translated, so that the feature is usable in both languages like the rest of the product.

#### Acceptance Criteria

1. EVERY new report code of Requirements 8, 13, 16 and 17 (version used, versions attempted, generation
   outcome, kept-edited-record entries, already-present entries, blocked-dependency entries) SHALL have
   a message in both `pl.json` and `ru.json`, resolved the same way as the existing `gdriveImport.*`
   report codes of FOR-05-04b.
2. THE admin script catalog view of Requirement 7 SHALL have its labels (group names, origin, status,
   success/failure counts, deactivate action and its confirmation) translated in both locales.
3. BACKEND messages SHALL stay codes with parameters (no new hardcoded UI text server-side), consistent
   with FOR-05-04b Requirement 19.1.

### Requirement 20: Test-cases artifact

**User Story:** As a QA engineer, I want a Russian-language test-cases document for this spec, so that
the script catalog and section-action behaviour can be verified against the running Dockerized stack the
same way FOR-05-04b was.

#### Acceptance Criteria

1. THE spec folder SHALL contain `test-cases.md` in Russian, per the workspace standard: API scenarios
   for the script-catalog endpoints and the section-action job endpoints against the Dockerized stack
   (stub Drive and stub AI, as FOR-05-04b's operations notes describe), and UI scenarios for the
   per-section actions menu and confirmation dialogs run by the browser engine.
2. THE scenarios SHALL be repeatable by a run id and teardown (delete the created project), SHALL
   include a regression group covering the FOR-05-04b initial-import scenarios that must keep passing
   unchanged, and SHALL end with a report template with tables.

### Requirement 21: Room-type detection by name

**User Story:** As a manager importing a workbook, I want rooms with unusual names (for example "Sypialnia
główna" or "Łazienka przy wejściu") to get the right room type from the directory, so that type-dependent
works and norms are applied without me fixing every room by hand.

#### Acceptance Criteria

1. WHEN the `ROOMS` section parses `Wymiary`, THE Rooms_Writer SHALL first resolve the type of every room to
   be created with the existing deterministic `RoomTypeResolver` (exact match of the header text, then of the
   header without its counter, against `code`, `nameRU`, `namePL` of the Room_Type_Catalogue); a name it
   resolves SHALL keep that type and SHALL NOT be sent to the Room_Type_Detector.
2. WHEN at least one room name remains unresolved, THE Rooms_Writer SHALL call the Room_Type_Detector **once
   for the whole `ROOMS` run** with the distinct unresolved names (a batch call, not one call per room), at
   most 200 names per call; names beyond 200 SHALL go to the rule-based fallback of Requirement 21.5.
3. THE call SHALL carry only the unresolved room names (each truncated to 120 characters) and the active
   entries of the Room_Type_Catalogue (id, code, `nameRU`, `namePL`); it SHALL NOT carry other workbook
   content, project data or cell values.
4. THE Rooms_Writer SHALL accept the answer for one name only WHEN the answer names a `code` that exists in the
   Room_Type_Catalogue as an active entry **and** its Detection_Confidence is at least the configured
   threshold (`foremen.gdrive-import.room-type-min-confidence`, default 0.7); otherwise the name SHALL be
   treated as unknown by the detector. THE Rooms_Writer SHALL NOT use an id supplied by the model.
5. WHEN the Room_Type_Detector is disabled, fails (model error, timeout, malformed answer) or returns unknown
   for a name, THE Rooms_Writer SHALL apply the rule-based fallback (`RoomTypeNameMatcher`): the catalogue entry
   whose normalized `nameRU`, `namePL` or `code` has a similarity of at least 0.8 to the normalized name, when
   that entry is the unique best and exceeds the second best by at least 0.15.
6. WHEN neither the Room_Type_Detector nor the fallback resolves a name, THE Rooms_Writer SHALL assign the
   Neutral_Room_Type and keep the existing `roomTypeUnresolved` warning of FOR-05-04b Requirement 5.5.
7. THE Rooms_Writer SHALL list every room whose type came from the detector or the fallback as a report entry
   `roomTypeDetected` with the name, the catalogue `code`, the method (`AI` or `RULE`) and, for `AI`, the
   confidence. A `roomTypeDetected` entry SHALL have the severity `INFO` and SHALL NOT affect the verdict.
8. THE Rooms_Writer SHALL add a checkpoint `roomTypesResolved` (`passed` = rooms with a catalogue type other
   than the Neutral_Room_Type, `total` = rooms created); the result SHALL be `PASSED` when all are resolved
   and `WARNED` otherwise.
9. IF the detector call fails, THEN THE Rooms_Writer SHALL continue with Requirement 21.5-21.6 and SHALL NOT
   fail the section or the job because of it.
10. WHEN the mode is `IMPORT_AND_ADD` or the carve-out `IMPORT_ONLY` and a room is skipped as `alreadyPresent`,
    THE Rooms_Writer SHALL NOT send that room's name to the Room_Type_Detector.
11. THE room names SHALL be treated as untrusted input (prompt injection): the instruction SHALL be fixed in the
    feature configuration, and the validation of Requirement 21.4 (an answer may only name an existing active
    catalogue code) SHALL be the control that makes an injected answer unable to assign anything outside the
    catalogue.
12. THE Room_Type_Detector SHALL NOT create, change or delete Room_Type_Catalogue entries.

### Requirement 22: AI feature registration and profiles of room-type detection

**User Story:** As an administrator, I want the room-type detection call configurable like every other AI
feature, and a deterministic stand-in in the Docker profile, so that the model and instruction can be tuned
without a deployment and tests do not need a network.

#### Acceptance Criteria

1. THE System SHALL add `AiFeatureCode.GDRIVE_IMPORT_ROOM_TYPE` and register it in `AiFeatureCatalog` with
   names and descriptions in Russian and Polish, `testable=false` (the call needs the Room_Type_Catalogue, so a
   text-only dry run does not apply), a yaml model supplier (the estimate model, as the other Google Drive
   import features), a default instruction supplier (a new classpath prompt
   `gdrive-import/room-type-system-prompt.md`, English) and the credential endpoint of the existing Gemini
   configuration used by the Google Drive import.
2. THE call site SHALL read the model with `AiRuntimeConfig.model(code, yamlDefault)` and the instruction with
   `AiRuntimeConfig.instruction(code, codeDefault)`.
3. NO liquibase seed SHALL be added for the AI settings row of this feature; the startup seeder SHALL insert it.
4. WHEN `foremen.gdrive-import.ai-stub` is true (Docker profile), THE System SHALL use a stub detector that
   resolves a name to the result of `RoomTypeNameMatcher` with confidence 0.9, or to unknown, without any
   network call.
5. WHEN `foremen.gdrive-import.enabled` is false or `foremen.gdrive-import.room-type-ai-enabled` is false
   (default true), THE System SHALL use a disabled detector, and Requirement 21.5 SHALL apply to every unresolved
   name.
6. THE call SHALL log neither room names nor model answers.

### Requirement 23: Minor deviations are warnings, not failures

**User Story:** As a manager, I want small rounding-level differences between workbook figures to be reported
as warnings, so that a difference of a few zloty does not fail a section or block the sections after it.

#### Acceptance Criteria

1. THE System SHALL classify the difference `d` of a numeric validator against the base tolerance `T` and the
   minor band `M` (Glossary) as: `d <= T` → `PASS`; `T < d <= M` → `WARN` with `messageCode` `minorDeviation`
   (Minor_Deviation); `d > M` → `FAIL`, except where Requirement 24 applies. THE bands SHALL be
   `foremen.gdrive-import.tolerance-money-minor` (default 10.00) and `tolerance-quantity-minor` (default 0.10);
   THE configuration SHALL be rejected at startup when a minor band is smaller than its base tolerance.
2. THE classification SHALL apply to these validators of FOR-05-04b, using the band of the unit named:
   `ofertaVsSumaTotal` (money), `ofertaVsSumaCategories` (money), `wymiaryFloorSum` (quantity),
   `workerSheetTotals` (money), `harmonogramVsSuma` (money), `annexSums` (money), `rozliczenieTotals` (money),
   `materialsTotal` (money). `workerQtyVsProgress` is already `WARN`-only and SHALL stay unchanged.
3. EACH Minor_Deviation SHALL be recorded as a report entry `validatorMinorDeviation` (sheet, row of the first
   mismatch; parameters: validator code, subject, expected, actual, difference). A `validatorMinorDeviation`
   entry SHALL have the severity `WARNING` and an amount equal to the absolute difference, so that the review
   verdict becomes `SUCCESS_WITH_WARNINGS` when nothing else is wrong. A Minor_Deviation SHALL NOT trigger the
   AI re-parse, SHALL NOT fail the group and SHALL NOT change the section's accepted parse.
4. THE money checkpoints of the writers (`totalMatchesSuma` of `ESTIMATE`, the total checkpoints of `ANNEXES`,
   `MATERIALS` and `PAYMENTS`, `floorAreaMatches` of `ROOMS`) SHALL use the same classification: `PASSED` up to
   `T`, `WARNED` up to `M`, `FAILED` above `M`. WHEN the `ESTIMATE` total differs within the minor band, THE
   writer SHALL add `validatorMinorDeviation` (subject `estimateTotal`) instead of
   `reconciliation.estimateTotalMismatch`.
5. THE following SHALL stay blocking and SHALL keep their FOR-05-04b behaviour: a structural failure of a parse
   (`ok=false`, script crash, invalid JSON, missing mandatory field); a difference above the minor band in any
   validator of Requirement 23.2 after the AI re-parse (an essential group fails; a non-essential group is
   accepted with the failing validator, as today); a section whose units all fail; a dependency that failed or
   was skipped. THE only exceptions are the money-total conflict and the floor-area conflict of Requirement 24.
6. THE `ofertaVsSumaCategories` validator FAILING above the minor band SHALL NOT fail `OFERTA` WHEN
   `ofertaVsSumaTotal` is `PASS` or a Minor_Deviation (the total ties out, only the category split differs):
   THE group SHALL be accepted, and each differing category SHALL be reported as `validatorMinorDeviation`
   with `params.categoryOnly=true`. WHEN `ofertaVsSumaTotal` also fails above the minor band, THE category
   differences SHALL be added to the decision details of Requirement 24.3.
7. THE validator results shown in the report SHALL include the classification (`PASS`, `WARN`, `FAIL`) and the
   difference, so a user can see which band applied.

### Requirement 24: Money-total and floor-area conflicts pause for a decision

**User Story:** As a manager, I want an import whose `Oferta` and `Suma` totals, or whose floor-area figures, disagree to stop
at the estimate or the rooms and ask me which figure to trust, instead of failing and skipping everything
after it, so that I do not have to re-run the whole import for a disagreement that only I can resolve.

#### Acceptance Criteria

1. WHEN the group `OFERTA` is structurally `ok` and, after the script attempts, script generation and the AI
   re-parse of FOR-05-04b, the validator `ofertaVsSumaTotal` still returns `FAIL` above the minor band (and
   no other validator of the group fails above the minor band), THE Sheet_Parse_Orchestrator SHALL return the
   best accepted parse together with a decision request instead of raising `GroupParseFailedException`.
2. WHEN `ESTIMATE` receives a decision request and the job has no resolved decision for it, THE Estimate_Writer
   SHALL write nothing, SHALL store a Decision with status `PENDING`, and SHALL end its run with the section
   status `AWAITING_DECISION` and the stage `AWAITING_DECISION`. THE section SHALL NOT be `FAILED`, and its
   dependents SHALL NOT be `SKIPPED`.
3. FOR the code `ESTIMATE_TOTAL`, THE Decision SHALL list the candidates, each with a code, a value (unit `MONEY`),
   the label parameters and the source
   sheet and row: `SUMA_NET_LESS_ANNEXES` (`Suma.netto` minus the sums of the active annexes, as
   `ofertaVsSumaTotal` computes it), `OFERTA_DECLARED_TOTAL` (the contract total of `Oferta` row 3),
   `OFERTA_LINES_SUM` (the sum of the `value` column of the `Oferta` lines) and `OFERTA_PRICED_SUM` (the sum of
   quantity times price of the lines with a contract quantity above zero). Candidates whose amounts differ by
   no more than the base tolerance SHALL be merged into one candidate that carries all their codes. THE
   Decision SHALL also carry the category differences of Requirement 23.6. THE candidates SHALL be parsed
   figures only; the catalogue match happens at the write, so the Decision SHALL NOT state how many rows will
   be unmatched.
4. FOR the code `ESTIMATE_TOTAL`, THE Decision SHALL name a **recommended** candidate: the amount that the largest
   number of candidates agree on within the base tolerance; on a tie, `OFERTA_PRICED_SUM`.
5. WHILE a section is `AWAITING_DECISION`, THE Coordinator SHALL keep the sections that depend on it
   `WAITING` (neither `FAILED` nor `SKIPPED`) until the Decision is resolved, SHALL run them after the section
   has resumed and ended, and SHALL continue to run every section that does not depend on it (for example
   `TEAM`, `MATERIALS`, `DELIVERIES`).
6. WHEN every section that can still run has ended and at least one section is `AWAITING_DECISION`, THE Job
   SHALL change its status to `AWAITING_DECISION`. THE status SHALL be non-terminal and active: the whole
   project stays locked (FOR-05-04b Requirement 3.3), a second job is refused with
   `error.gdriveImport.alreadyRunning`, and the job can be cancelled.
7. THE job timeout (`job-timeout`) SHALL NOT apply to the time a job spends in `AWAITING_DECISION`. A job in
   `AWAITING_DECISION` for longer than `foremen.gdrive-import.decision-timeout` (default 7 days) SHALL be
   failed with `error.gdriveImport.decisionTimeout`, its `PENDING` Decision SHALL become `EXPIRED`, and the lock
   SHALL be lifted. A restart of the backend SHALL NOT fail a job in `AWAITING_DECISION`.
8. THE Decision SHALL be generic (a code, a section, candidates) so that a later spec can add another decision
   code; this spec SHALL define the codes `ESTIMATE_TOTAL` (section `ESTIMATE`) and `FLOOR_AREA` (section
   `ROOMS`). At most one Decision per job and code SHALL be
   `PENDING`.
9. THE money-total conflict SHALL arise in action jobs the same way (`IMPORT_ONLY`, `IMPORT_AND_ADD`,
   `IMPORT_AND_REPLACE` of `ESTIMATE`), and the floor-area conflict the same way for `ROOMS`. `DELETE_IMPORTED` parses nothing and SHALL NOT raise a Decision.
10. FOR `IMPORT_AND_REPLACE`, THE Estimate_Writer and THE Rooms_Writer SHALL parse (and so detect the conflict) **before** its delete
    step, so that an unresolved Decision leaves the existing data untouched. WHEN the job resumes after the
    Decision, THE delete step SHALL run first and the write step after it.
11. THIS spec SHALL NOT add a new notification type for `AWAITING_DECISION`; the pause SHALL be shown in the
    project's import banner and progress panel (Requirement 26). `GdriveImportNotificationHook` SHALL still run
    only for the terminal states of FOR-05-04b Requirement 16.
12. WHEN the group `WYMIARY` is structurally `ok` and, after the script attempts, script generation and the AI
    re-parse, the validator `wymiaryFloorSum` still returns `FAIL` above the minor band (and no other validator
    of the group fails above the minor band), THE Sheet_Parse_Orchestrator SHALL return the best accepted parse
    together with a decision request with the code `FLOOR_AREA` instead of raising `GroupParseFailedException`.
    A difference inside the minor band SHALL stay a Minor_Deviation (Requirement 23.1) and SHALL NOT raise a
    Decision.
13. WHEN `ROOMS` receives a `FLOOR_AREA` decision request and the job has no resolved decision for it, THE
    Rooms_Writer SHALL write nothing, SHALL store a Decision with status `PENDING` and SHALL end its run with
    the section status and the stage `AWAITING_DECISION`, as Requirement 24.2 defines for `ESTIMATE`. THE
    sections that depend on `ROOMS` SHALL stay `WAITING` (Requirement 24.5) and SHALL NOT be `SKIPPED`.
14. THE `FLOOR_AREA` Decision SHALL list as candidates, each with a code, a value in m² (unit `AREA`), the label
    parameters and the source sheet and row: `WYMIARY_SHEET_TOTAL` (the floor-area total declared on `Wymiary`,
    `totals.floorArea`) and `WYMIARY_ROOMS_SUM` (the sum of the floor areas of the parsed rooms). Candidates
    whose values differ by no more than the base quantity tolerance SHALL be merged into one candidate. THE
    recommended candidate SHALL be `WYMIARY_ROOMS_SUM`, the figure the `ROOMS` section writes. THE Decision SHALL
    state the difference between the candidates in m².
15. WHEN the job has both an `ESTIMATE_TOTAL` and a `FLOOR_AREA` Decision, each SHALL be answered separately,
    and answering one SHALL resume only the section that raised it. WHEN a section that depends on `ROOMS` needs
    a Decision of its own, THAT Decision SHALL be raised after `ROOMS` has resumed and ended, so the job MAY pause
    more than once. THE job SHALL return to `AWAITING_DECISION` whenever a pending Decision remains and no section
    can run.

### Requirement 25: Submitting the decision and applying the chosen sum

**User Story:** As a manager, I want my choice of the trusted total to be applied to the rest of the import,
so that the dependent sections proceed and the report states which figure I accepted.

#### Acceptance Criteria

1. THE job endpoints `GET /api/projects/{id}/import/gdrive/current` and `.../report` SHALL return
   `pendingDecisions[]` (id, code, section, `unit`, candidates with codes and values, `recommendedCode`,
   `createdAt`) and, for a resolved decision, `resolvedDecisions[]` (the same plus `chosenCode`,
   `chosenValue`, `resolvedBy`, `resolvedAt`).
2. THE System SHALL expose `POST /api/projects/{id}/import/gdrive/decisions/{decisionId}` with
   `{ choice: <candidate code> }`, permission `PROJECTS` `UPDATE`. A `choice` that is not a candidate code of
   the Decision SHALL be refused with 400 `error.gdriveImport.decisionChoiceInvalid`; a Decision that is not
   `PENDING` or does not belong to the project's active job with 409 `error.gdriveImport.decisionNotPending`;
   an unknown id with 404 `error.gdriveImport.decisionNotFound`.
3. THE submission SHALL be applied exactly once: it SHALL change the Decision from `PENDING` to `RESOLVED` with
   a status-conditional update, store the chosen code and amount, the user and the time, and a concurrent
   second submission SHALL receive 409 `error.gdriveImport.decisionNotPending`.
4. WHEN a Decision is resolved, THE System SHALL set the section that raised it (`ESTIMATE` or `ROOMS`) back to
   `WAITING`, set the job to
   `RUNNING` and dispatch the Coordinator for the job again. THE resumed run SHALL re-download the workbook and
   rebuild the parse cache, SHALL skip every section that is already terminal, and SHALL start `ESTIMATE` with
   the resolved Decision available (so the resume does not depend on any in-memory state, also after a
   restart).
5. FOR an `ESTIMATE_TOTAL` Decision, THE chosen figure SHALL become the Reference_Total of the job and SHALL be
   applied as follows. (a) THE
   Estimate_Writer SHALL write the lines exactly as FOR-05-04b Requirement 6.1-6.5 define; the decision SHALL
   NOT change any quantity, price or line. (b) THE checkpoint `totalMatchesSuma` and the review `moneyChecks`
   of the estimate SHALL use the Reference_Total as the expected value. (c) WHEN the written estimate total
   differs from the Reference_Total by more than the base tolerance, THE writer SHALL report
   `estimateTotalDecided` (severity `WARNING`; parameters: chosen, written, difference, unmatched value, chosen
   code) instead of `reconciliation.estimateTotalMismatch`, and `totalMatchesSuma` SHALL be `WARNED`, not
   `FAILED`, for a difference above the minor band. (d) THE results of `ofertaVsSumaTotal` and
   `ofertaVsSumaCategories` SHALL be recorded as `WARN` with `messageCode` `decidedByUser` and the chosen code.
   (e) THE `ANNEXES`, `PAYMENTS` and `MATERIALS` checkpoints that compare with the `Suma` figure SHALL use the
   Reference_Total when the job has one, and SHALL be unchanged otherwise.
6. THE report SHALL list an `ESTIMATE_TOTAL` decision as an informational problem `moneyDecisionApplied` (severity
   `INFO`; parameters: chosen code, chosen amount, recommended code, whether the choice was the recommendation) so a
   later reader sees what was accepted. An `INFO` problem SHALL NOT affect the verdict.
7. WHEN the user cancels the job while a Decision is `PENDING`, THE Decision SHALL become `EXPIRED` and the job
   SHALL end `CANCELLED`, as FOR-05-04b Requirement 3.5 already defines for cancel.
8. THE Decision SHALL store the candidate values and the sheet and row of each, and SHALL NOT store other
   workbook cell values.
9. WHERE `foremen.gdrive-import.decision-auto` is true (default false), THE System SHALL resolve a new Decision
   at once with the recommended candidate and SHALL record `resolvedBy` as the job's user and the method
   `AUTO`. THE value SHALL be false in every profile except a test profile.
10. FOR a `FLOOR_AREA` Decision, THE chosen figure SHALL become the Reference_Floor_Area of the job and SHALL be
    applied as follows. (a) THE Rooms_Writer SHALL write the rooms exactly as the parse gives them; the decision
    SHALL NOT change any room, dimension or area. (b) THE checkpoint `floorAreaMatches` SHALL use the
    Reference_Floor_Area as the expected value and SHALL be `WARNED`, not `FAILED`, for a difference above the
    minor band; WHEN the written sum of room areas differs from it by more than the base quantity tolerance, THE
    writer SHALL report `floorAreaDecided` (severity `WARNING`; parameters: chosen, written, difference, chosen
    code). (c) THE result of `wymiaryFloorSum` SHALL be recorded as `WARN` with `messageCode` `decidedByUser` and
    the chosen code. (d) THE report SHALL list the decision as an informational problem `areaDecisionApplied`
    (severity `INFO`; parameters: chosen code, chosen value, recommended code, whether the choice was the
    recommendation).
11. THE System SHALL NOT adjust, rescale, round or fill any quantity, price, estimate line, room or area to make
    the written figures equal a Reference_Total or a Reference_Floor_Area. THE remaining discrepancy SHALL be
    shown to the user: in the report entries `estimateTotalDecided` and `floorAreaDecided` (chosen figure,
    written figure, difference), in the review's money check and floor-area check (expected, actual, difference),
    and in the report dialog (Requirement 26.6).

### Requirement 26: UI of the pause and the decision

**User Story:** As a manager, I want to see that the import is waiting for me, understand the disagreement and
choose a figure in one dialog, so that I can finish the import without leaving the project.

#### Acceptance Criteria

1. WHILE the job is `AWAITING_DECISION`, THE import banner (`GdriveImportBanner`) and the progress panel
   (`GdriveImportProgressPanel`) SHALL show the state "waiting for your decision" with a button that opens the
   decision dialog; THE section row of the paused section (`ESTIMATE` or `ROOMS`) SHALL show the status
   `AWAITING_DECISION` and the dependent rows `WAITING`. WHEN the job has two pending Decisions, THE banner SHALL
   offer the dialog for each of them.
2. THE decision dialog SHALL list the candidates as radio options, each with its label, value in its unit (project currency for `MONEY`, m² for `AREA`), source sheet and row, the difference to every other candidate, and a badge on the recommended one;
   it SHALL show the category differences of Requirement 24.3 when present.
3. THE dialog SHALL require a selection (none preselected except the recommended one, which SHALL be preselected
   but changeable) and a confirmation; WHEN confirmed, THE UI SHALL call the endpoint of Requirement 25.2, close
   the dialog and resume polling the job.
4. THE dialog SHALL be available to a user with `PROJECTS` `UPDATE` and read-only (candidates visible, no
   confirmation) to a user with only read access.
5. WHEN the submission is refused (409 or 400), THE UI SHALL show the coded error and refresh the job.
6. THE report dialog SHALL show a resolved decision (chosen candidate, who and when) and the `INFO` problem of
   Requirement 25.6.
7. EVERY new UI text SHALL have keys in `pl.json` and `ru.json` with the same key set.
8. THE dialog SHALL state, for every decision code, that the choice changes no line, price or room and that the
   remaining difference stays visible in the report (Requirement 25.11). FOR `FLOOR_AREA`, THE dialog SHALL show
   the two area figures and their difference in m².

### Requirement 27: Project status detected from the workbook

**User Story:** As a manager, I want the imported project to be `DRAFT` when the workbook is still an offer and
`ACTIVE` when work has already started, so that an imported offer does not appear as a running project and a
running project does not need to be activated by hand.

#### Acceptance Criteria

1. THE import SHALL assign to the project one of two `ProjectStatus` values: `DRAFT` or `ACTIVE`. THE project
   SHALL still be created `DRAFT` by `GdriveImportService.start`; `ACTIVE` SHALL be reached only through the
   `OFFER` section (Requirement 28.1).
2. THE `POST /api/projects/import/gdrive` request SHALL accept an optional `projectStatus` with the values
   `AUTO` (default), `DRAFT`, `ACTIVE`. WHEN the value is `DRAFT` or `ACTIVE`, THE importer SHALL use it and
   SHALL NOT run the detection (source `USER`); WHEN it is `AUTO`, THE detection SHALL decide (source `AUTO`).
   THE wizard of FOR-05-04b SHALL offer the three values.
3. THE `PROJECT` section SHALL run the detection: a pure function `ProjectStatusDetector.detect(signals,
   referenceDate)` over the parsed groups. A group that cannot be parsed SHALL contribute no signal; reading
   the groups SHALL NOT fail the section.
4. THE detection SHALL be a deterministic heuristic over the parsed workbook; it SHALL NOT call an AI model
   (Requirement 27.8). THE signals SHALL be, **strong** (each alone shows a project that is already running):
   (S1) progress: some worker line has a quantity above zero, or `Oferta` has a `Progres` quantity above zero or
   `progressTotal` above zero; (S2) money received: `Rozliczenie` has a settled (paid) total above zero or a
   payment with a paid amount above zero; (S3) an active annex: a `Dodatkowe` annex with a TRUE checkbox and at
   least one non-zero line; (S4) purchases made: a `Mat. budowlane` or `Mat. wykończeniowe` row with a gross
   amount above zero and a date on or before the reference date; (S5) deliveries received: a
   `Harmonogram dostaw` row with a delivered status. **Weak** (each alone is not enough; they count only in
   combination): (W1) a schedule exists: `Harmonogram prac` has at least one stage with dates and its earliest
   `Start` is on or before the reference date; (W2) workers are assigned: at least one worker tab (`WORKERS`)
   names a worker and holds at least one line; (W3) the estimate is approved: `Rozliczenie` carries a contract amount
   above zero (the settlement sheet exists only for an agreed contract), `Oferta` carries a contract total above
   zero, and `ofertaVsSumaTotal` is not `FAIL` (the contract figures agree); (W4) a `Rozliczenie` payment row is dated on or before the reference date.
5. THE result SHALL be `ACTIVE` WHEN at least one strong signal is present, or at least two weak signals are
   present (for example W1 and W2, or W3 and W2, or W3 and W1). WHEN no strong signal and exactly one weak signal
   are present, THE result SHALL be `DRAFT` and THE report SHALL list `projectStatusAmbiguous` (severity
   `WARNING`) with the signal. WHEN at least one signal group was read and no signal is present, THE result SHALL
   be `DRAFT` without a warning (a plain offer). WHEN no signal can be read because every signal group failed to
   parse or is unreadable, THE result SHALL be `DRAFT` and THE report SHALL list `projectStatusUndetected`
   (severity `WARNING`). A group that failed to parse SHALL contribute no signal; it SHALL NOT count as a signal
   that is absent when the other groups are readable, and the signals found SHALL be stored with the groups that
   were read.
6. THE job SHALL store `import_project_status` (`DRAFT`/`ACTIVE`), `project_status_source`
   (`AUTO`/`USER`) and the signals found; THE `PROJECT` section SHALL add a checkpoint `projectStatusDetected`
   (`PASSED` for a `USER` choice or an unambiguous `AUTO` result, `WARNED` for the ambiguous and undetected
   cases) with the status and the signal codes as parameters.
7. THE reference date SHALL be the date of the job creation in the zone `foremen.gdrive-import.zone` (default
   `Europe/Warsaw`), stored on the job (`import_reference_date`) when the job is created, and SHALL be used by
   the detection (Requirement 27.4), the stage rule (Requirement 30) and every resume of the job.
8. THE detection SHALL NOT use an AI model. THE System SHALL NOT assign any status other than `DRAFT` or
   `ACTIVE`; a project that should be `COMPLETED`, `ON_HOLD` or `CANCELLED` is handled by the normal flow after
   the import.
9. FOR an action job (Requirement 10), THE import project status SHALL NOT be detected again: it SHALL be
   derived from the current `ProjectStatus` of the project (`ACTIVE`, `ON_HOLD`, `COMPLETED` → `ACTIVE`; every
   other value → `DRAFT`), and an action job SHALL NOT change the status of the project.

### Requirement 28: Behaviour of the sections by project status; interplay with Requirement 15

**User Story:** As a manager, I want an imported draft to stay a draft with its estimate editable, and an
imported running project to carry its approved offer, annexes and payments, so that each state matches the
real state of the work.

#### Acceptance Criteria

1. WHEN the import project status is `ACTIVE`, THE Offer_Writer SHALL behave as FOR-05-04b Requirement 6.6
   defines: an imported `APPROVED` offer, the project `APPROVED`, then `ACTIVE` through `ImportLifecycleService`.
2. WHEN the import project status is `DRAFT`, THE Offer_Writer SHALL create no offer, SHALL NOT approve and SHALL
   NOT activate: the project SHALL stay `DRAFT`, the estimate SHALL stay editable, and the normal offer flow
   (`READY_TO_OFFER`, `OFFERED`, `APPROVED`) SHALL stay available to the user. THE section SHALL report zero
   units (`total` 0) and end `COMPLETED`.
3. WHEN the import project status is `DRAFT`, THE Annex_Writer SHALL create no annex (an annex needs an `ACTIVE`
   project with a `SIGNED` baseline) and SHALL list each active annex block as `annexSkippedDraftProject` with
   its sum (severity `WARNING`, so the data left behind is visible). THE section SHALL report zero units.
4. WHEN the import project status is `DRAFT`, THE Payments_Writer SHALL import the section (add the client
   payment tranches and the client payments of the source document) WHEN the source document actually contains
   planned payments (a `Rozliczenie` payment row with a total amount above zero or a plan percentage above zero)
   or payments marked as paid (a row whose `paid` value is a set flag or an amount above zero). WHEN the source contains neither a planned nor a paid payment, THE Payments_Writer SHALL skip the
   section with zero units and list `paymentSkippedDraftProject` (severity `WARNING`; parameter `reason` =
   `noPlannedOrPaid`). THE rule SHALL NOT depend on the project being `DRAFT` beyond this check: a payment row
   that is planned or paid SHALL be imported for a `DRAFT` import as for an `ACTIVE` one.
5. THE sections `ROOMS`, `ESTIMATE`, `TEAM`, `SCHEDULE`, `MATERIALS` and `DELIVERIES` SHALL behave the same for
   `DRAFT` and `ACTIVE` imports (`WORK_REPORTS`: Requirement 30).
6. THE checkpoints `offerCreated`, `offerApproved` and `projectActive` of the `OFFER` section, and the
   checkpoints of `ANNEXES` and `WORK_REPORTS` that the status makes impossible, SHALL have the result
   `NOT_APPLICABLE` for a `DRAFT` import. THE review SHALL exclude `NOT_APPLICABLE` checkpoints from the score
   totals and from the verdict (they SHALL NOT make the verdict `PARTIAL`).
7. **Requirement 15.** THE restriction of Requirement 15.1 (offer `APPROVED` or project `ACTIVE`) SHALL apply
   exactly as written; a project left `DRAFT` by the import has neither, so `DELETE_IMPORTED` and
   `IMPORT_AND_REPLACE` of `ESTIMATE` SHALL be allowed for it. `SectionActionGuard` SHALL read the current
   project and offer state for each request, so a project that was activated later is restricted.
8. WHEN an action job targets `OFFER` or `ANNEXES` and the import project status of Requirement 27.9 is
   `DRAFT`, THE System SHALL refuse every action except `DELETE_IMPORTED` with 409
   `error.gdriveImportAction.projectDraft`: an action SHALL NOT approve an offer or activate a project (the
   normal flow does that).
9. THE statement of FOR-05-04b Requirement 6.6 that the project SHALL end `ACTIVE` SHALL read: the project ends
   `ACTIVE` when the import project status is `ACTIVE` and stays `DRAFT` otherwise.

### Requirement 29: Matching worker tab lines to schedule stages

**User Story:** As a manager, I want the lines of each worker's tab placed on the right work, stage and member,
with the dates of the stage, so that the schedule shows who does which work when, and anything uncertain is
listed for review.

#### Acceptance Criteria

1. THE System SHALL provide one Stage_Resolver used by `TEAM` (member work categories, FOR-05-04b Requirement
   8.5), `SCHEDULE` (assignments, Requirement 9.2-9.3) and `WORK_REPORTS`, so the three sections agree on which
   category and stage a line belongs to.
2. **Work.** THE Stage_Resolver SHALL place a worker line on a catalogue work in this order: (a) the `Oferta`
   row with the same normalized Russian name, giving its code and Polish name to the catalogue matcher
   (`WorkMatcher`); (b) the catalogue by normalized Russian name; (c) a unique approximate match: the
   token-set similarity of the normalized names to the `Oferta` Russian names and the catalogue names is at
   least 0.85 and exceeds the second best by at least 0.10. A match by (c) SHALL be reported as
   `workerLineFuzzyMatched` (severity `WARNING`; parameters: the line name, the matched name, similarity).
   WHEN two candidates are within 0.10 of each other, THE line SHALL be unmatched with the reason
   `ambiguousWork`.
3. **Stage.** THE Stage_Resolver SHALL place a matched line on a stage in this order: (a) the category number of
   its `Oferta` row, to the `Harmonogram prac` category with the same number; (b) the catalogue work category of
   the matched work, to the stage of that category. WHEN (a) and (b) resolve to different stages, THE stage of
   (a) SHALL be used and the line SHALL be reported as `workerLineStageConflict` (severity `WARNING`).
4. **Dates.** THE dates of an assignment and of a report SHALL be the `start` and `end` of the resolved stage.
   A stage without both dates SHALL have no bar; a line placed on it SHALL be unmatched with the reason
   `noStageDates`. THE Gantt grid SHALL stay a cross-check only (`ganttDateMismatch`), as in FOR-05-04b.
5. **Member.** THE Stage_Resolver SHALL resolve the worker with the existing `WorkerResolver` (normalized
   name) among the project members. THE member's work categories SHALL be derived by the same stage rule
   (Requirement 29.3) in `TEAM`, so a line cannot fail with `categoryNotCovered` because two sections derived
   the category differently; a remaining `categoryNotCovered` SHALL still be reported as an unmatched line.
6. **Confidence.** EVERY placed line SHALL have a confidence: `HIGH` when the work came from (a) of Requirement
   29.2, the stage from (a) of Requirement 29.3, and the member covers the category; `MEDIUM` when the work came
   from (b) or (c), or the stage had a conflict; `LOW` is not a placement (it is the unmatched case). THE
   `SCHEDULE` section SHALL add a checkpoint `workerLinesMatchConfidence` (`passed` = `HIGH` lines, `total` =
   placed lines, parameters `high`, `medium`, `unmatched`), `WARNED` when any line is `MEDIUM`.
7. **Unmatched.** A line that cannot be placed SHALL be listed as `workerLineUnmatched` with the existing
   reasons (`notInEstimate`, `noWorker`, `categoryNotCovered`, `noSchedule`, `assignRefused`) and the new ones
   `ambiguousWork` and `noStageDates`; it SHALL create no assignment and no report, and SHALL NOT fail the
   section.
8. THE sum of the quantities of the placed lines of one estimate line over all workers SHALL be compared with
   the estimate quantity; an excess above the quantity tolerance SHALL be reported as
   `workerLineOverAssigned` (severity `WARNING`; report only, no clipping).
9. THE rules SHALL be pure and deterministic: the same parsed data, catalogue and members SHALL always give
   the same placements.

### Requirement 30: Work reports by project status and stage dates

**User Story:** As a manager, I want work reports created only for work that has really been done, so that a
draft carries no reports and a running project carries reports for finished stages only.

#### Acceptance Criteria

1. WHEN the import project status is `DRAFT`, THE Work_Reports_Writer SHALL create no work report. THE works
   SHALL be only assigned to the schedule bars by the `SCHEDULE` section. THE section SHALL report zero units,
   end `COMPLETED`, and list one `workReportsNotCreatedDraft` entry (severity `INFO`) with the number of
   worker lines.
2. WHEN the import project status is `ACTIVE`, THE Work_Reports_Writer SHALL create a work report for a placed
   worker line (Requirement 29) with a quantity above zero **only when** its stage is a Past_Stage, that is the
   stage `end` is strictly before the reference date.
3. THE report period SHALL be the `start` and `end` of the stage, without clipping. THE report SHALL stay
   `SUBMITTED`, authored by the importing user, with `clientUnitPrice` = the estimate line price,
   `payrollBasePrice` = the price of the worker's sheet and the room rows split as FOR-05-04b Requirement 10.4
   defines; it SHALL never be `APPROVED`, so no payroll entry is produced.
4. WHEN the import project status is `ACTIVE` and the stage of a line has `end` on or after the reference date
   (the stage is in progress or in the future), THE Work_Reports_Writer SHALL create no report for it, SHALL
   keep the assignment made by `SCHEDULE`, and SHALL list one `workReportDeferredStage` entry (severity `INFO`)
   with the worker, the work and the stage dates. A stage that is running on the reference date (its `start` is
   on or before the reference date and its `end` is on or after it) SHALL be treated the same way: assignment
   only, no report, even when the worker line carries a `Progres` quantity.
5. WHEN a placed line's stage has no dates, THE Work_Reports_Writer SHALL create no report and SHALL list
   `scheduleWithoutDates` (existing code, severity `WARNING`). THIS replaces FOR-05-04b Requirement 10.3's rule
   that a category without dates uses the project start date and that `performedTo` is clipped to today.
6. THE checkpoint `quantitiesVsProgress` and the entry `progressWithoutWorker` SHALL consider only the works
   whose stage is a Past_Stage; for the other works, and for every work in a `DRAFT` import, the checkpoint
   result SHALL be `NOT_APPLICABLE` (Requirement 28.6).
7. THE natural key of a work report SHALL stay (worker, work item, `performedFrom`, `performedTo`) (Requirement
   17.3). A report SHALL carry the tag of Requirement 12 (job id and `WORK_REPORTS`). A deferred line SHALL
   create no row and no tag.
8. WHEN `IMPORT_AND_ADD` runs after more stages have become past, THE writer SHALL create only the reports whose
   key does not exist yet and SHALL list the others as `alreadyPresent`; this is the supported way to catch up.
   `IMPORT_AND_REPLACE` SHALL delete the tagged, not edited reports (Requirements 13, 16) and write again with
   the new job's reference date; a kept edited report with the same key SHALL prevent a duplicate
   (Requirement 16.3).
9. FOR an action job, THE reference date SHALL be the date the action job was created (Requirement 27.7), and
   the import project status SHALL be that of Requirement 27.9. An `IMPORT_ONLY` or `IMPORT_AND_ADD` of
   `WORK_REPORTS` on a project whose derived status is `DRAFT` SHALL be accepted and end as Requirement 30.1
   describes.

### Requirement 31: Report codes, statuses and i18n of Requirements 21-30

**User Story:** As a Polish- or Russian-speaking manager, I want every new report entry, status and dialog text
translated, so that the new behaviour is readable in both languages.

#### Acceptance Criteria

1. THE System SHALL add these report list codes to `ReportCodes` (and to `GDRIVE_IMPORT_REPORT_CODES` of the
   frontend): `roomTypeDetected` (INFO), `validatorMinorDeviation` (WARNING), `estimateTotalDecided`
   (WARNING), `floorAreaDecided` (WARNING), `projectStatusAmbiguous`, `projectStatusUndetected`, `annexSkippedDraftProject`,
   `paymentSkippedDraftProject`, `workerLineFuzzyMatched`, `workerLineStageConflict`,
   `workerLineOverAssigned` (all WARNING), `workReportsNotCreatedDraft` and `workReportDeferredStage` (INFO).
2. THE System SHALL add the problem codes `moneyDecisionApplied` and `areaDecisionApplied` (INFO) to
   `ProblemCatalog` with the suggested action `reviewTotals`, the checkpoint codes `roomTypesResolved`, `projectStatusDetected` and
   `workerLinesMatchConfidence` to `CheckpointCatalog`, the checkpoint result `NOT_APPLICABLE`, the job and
   section status `AWAITING_DECISION`, the stage `AWAITING_DECISION`, and the unmatched-line reasons
   `ambiguousWork` and `noStageDates`.
3. THE System SHALL add the error codes `error.gdriveImport.decisionChoiceInvalid`,
   `error.gdriveImport.decisionNotPending`, `error.gdriveImport.decisionNotFound`,
   `error.gdriveImport.decisionTimeout` and `error.gdriveImportAction.projectDraft`.
4. EVERY code of Requirements 31.1-31.3, the decision dialog (Requirement 26), the status selector of the
   wizard (Requirement 27.2) and the new status labels SHALL have a message in both `pl.json` and `ru.json`
   with the same key set, resolved the same way as the existing `gdriveImport.*` keys.
5. BACKEND messages SHALL stay codes with parameters (FOR-05-04b Requirement 19.1).

### Requirement 32: Test-cases artifact for Requirements 21-31

**User Story:** As a QA engineer, I want the Russian-language test-cases document extended for the second
increment, so that the new behaviour can be verified against the Dockerized stack.

#### Acceptance Criteria

1. THE existing `test-cases.md` SHALL be extended in Russian, per the workspace standard: API scenarios for the
   decision endpoint (money total and floor area), the status override and the detected status with its signal
   combinations, the minor-deviation downgrade, the room-type detection with the stub detector, the payments
   import rule for a `DRAFT` project, the no-rescale display of the remaining discrepancy, and the work-report
   rules for `DRAFT` and `ACTIVE`; UI scenarios for the decision dialog (both codes), the paused banner and the
   wizard status selector.
2. THE scenarios SHALL be repeatable by a run id and teardown, SHALL name the extra workbook fixtures they need
   (a workbook with a money-total conflict, a workbook with a floor-area conflict, a draft workbook without
   progress, a draft workbook with planned payments, a draft workbook without any payment, workbooks for each
   status signal combination, a workbook with future and running stages),
   SHALL extend the regression group with the amended FOR-05-04b behaviours (the project status, the offer,
   the work reports), and SHALL keep the report template with tables.
