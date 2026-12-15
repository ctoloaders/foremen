# Design Document

## FOR-05-04c-gdrive-import-scripts-and-section-actions — Database-managed parser scripts with AI generation, and per-section import actions

## Overview

This spec adds two independent capabilities on top of the finished FOR-05-04b pipeline, each reusing as
much of that pipeline as possible:

1. **Script catalog** (Requirements 1-9): `SheetParseOrchestrator`'s script step stops calling a fixed
   classpath script and instead asks a new `ScriptCatalogService` for an ordered list of
   `gdrive_import_script_versions` to try. When all fail, a new `ScriptGenerator` calls Gemini, a
   `ScriptStaticCheck` vets the result, and — if it passes its own trial — the version is activated
   in place. Everything downstream of "the script step produced a `ParseResult`" (validators, AI
   re-parse fallback, essential-group rule, report) is untouched.
2. **Section actions** (Requirements 10-19): a new `GdriveImportActionService` creates the same
   `gdrive_import_jobs`/`gdrive_import_sections` rows FOR-05-04b already uses, but with a **mode** and a
   **target section set** instead of always targeting all eleven sections. The existing
   `GdriveImportCoordinator` is extended to read the target set and the mode from the job, and to run,
   for `DELETE_IMPORTED`/`IMPORT_AND_REPLACE`, a delete step before the section's normal `parse`/`write`
   steps. Every `SectionWriter` gains a `delete` capability and an `add`-aware write path; the writer
   classes themselves (`RoomsSectionWriter`, `EstimateSectionWriter`, etc.) are extended, not replaced.

A **second increment** (Requirements 21-32, sections E-J and Properties 8-15 below) adds six changes to the same
pipeline: AI room-type detection (E), validator bands and the decision outcomes for the money total and the floor area (F), the
`AWAITING_DECISION` pause and resume (G), project status detection and its effect on the sections (H), one
stage resolver for worker lines (I) and status-aware work reports (I). It amends FOR-05-04b where
Requirements 9, 6.6 and 10.3 said otherwise; each amendment is stated in the requirement and in decisions
A14-A30.

Both capabilities are additive to `gdrive_import_jobs`/`gdrive_import_sections`: one new nullable column
each (`mode`, `target_sections`) lets the existing terminator, sweep, lock guard, DTOs and report
structure keep working for the original "initial, all-sections, mode=IMPORT_ONLY-equivalent" job without
any branch, since that job's `mode` defaults to the behaviour it already has.

```
SheetParseOrchestrator.parse(group, workbook, references)
    script.apply(group, workbook)                                         [FOR-05-04b, unchanged call site]
        -> ScriptCatalogRunner.run(group, workbook, projectId, jobId)      [NEW, replaces ScriptRunner::run binding]
             order = ScriptCatalogService.attemptOrder(group, projectId)
             for version in order:
                 ScriptStaticCheck.verify(version)        [only for ORIGIN=AI, re-checked every run, Req 4.6]
                 result = ScriptRunner.run(group, workbook, version.source)
                 record attempt (success/failure counters)
                 if passes structural+validators -> return result, version
             if none passed and generation budget left:
                 ScriptGenerator.generate(group, lastAttempt, dump, contract)  [Gemini, AiFeatureCode.GDRIVE_IMPORT_SCRIPT_GEN]
                 ScriptStaticCheck.verify(newVersion) -> FAILED if rejected
                 trial run -> ACTIVE if passes, else FAILED
             fall through to existing AI re-parse (FOR-05-04b Req 4.4) exactly as today
```

```
POST /api/projects/{id}/import/gdrive/sections  { action, sections, fileId? }
    GdriveImportActionService.start
        validate: no active job (existing partial unique index), dependency rules (Req 14),
                  approved-offer rules (Req 15), natural-key preconditions for IMPORT_ONLY (Req 17.1)
        create gdrive_import_jobs(mode=action, ...) + gdrive_import_sections rows ONLY for target sections
        reuse project's stored source file when fileId is omitted (Req 11)
    -> GdriveImportDispatcher.dispatch(jobId)                              [same dispatcher as FOR-05-04b]
        GdriveImportCoordinator.run
            downloads workbook (skipped entirely for DELETE_IMPORTED, Req 11.4)
            schedule(): same dependency-graph loop, restricted to the job's target sections
            SectionTask per target section:
                if mode in {DELETE_IMPORTED, IMPORT_AND_REPLACE}: deleteStep(writer, ctx) first
                if mode in {IMPORT_ONLY, IMPORT_AND_ADD, IMPORT_AND_REPLACE}: parse+write as today,
                    writer consults NaturalKeyIndex when mode==IMPORT_AND_ADD or after replace's delete
        GdriveImportJobTerminator.finish                                   [unchanged]
```

## Decisions and assumptions

| # | Decision | Reason |
|---|---|---|
| A1 | A script **version** is the source of one group's module only; the shared library (`common.py`, `headers.py`, `links.py`) stays on the classpath/scripts directory and is not versioned. `ScriptCatalogRunner` writes the selected version's source into `<group>.py` inside the per-run working directory (which already contains the shared library copied by `ScriptRunner.scriptsDir()`) before invoking `run.py`. | The user's instruction prefers "group module + shared library" over fully self-contained scripts. Versioning the shared library too would multiply versions for no benefit (a header alias fix would need a new version of nine groups) and would make the AI generator responsible for code it does not need to touch. |
| A2 | `run.py`'s `GROUPS` dispatch and per-group `import oferta` etc. keep working unchanged because `ScriptCatalogRunner` overwrites the file `oferta.py` (etc.) in the run directory with the selected version's source **before** copying/reusing the shared library files, in the same run directory `ScriptRunner` already creates fresh per run. No change to `run.py` itself. | Zero change to the Python entry point and its import graph; the version swap is a file write, not a code change. |
| A3 | The attempt loop, the static check, and script generation live in a new Java layer (`service/gdriveimport/script/catalog/`) that sits **between** `SheetParseOrchestrator` and `ScriptRunner`, exposed to the orchestrator as the same `BiFunction<ParseGroup, Path, ParseResult>` shape the orchestrator's constructor already accepts (see `SheetParseOrchestrator(BiFunction<...> script, ...)`, the existing test seam). | `SheetParseOrchestrator` already separates "how is the script result obtained" from "what do we do with it" through that constructor parameter (`ScriptRunner::run` today). Swapping the bound function is a non-invasive change: the production `@Autowired` constructor binds `ScriptCatalogRunner::run` instead of `scriptRunner::run`, and every validator/AI-re-parse/essential-group code path in `SheetParseOrchestrator` is untouched. |
| A4 | Per-project "last successful version" (Requirement 2.2) is read from the most recent **terminal** section row of that group across all of the project's import jobs (initial or action), not a separate table. | `gdrive_import_sections` already has `code`, `parse_method`, and (after task work) will carry the version id used; querying the latest row per (`project_id` via job, `code`) for a `COMPLETED`/`COMPLETED_WITH_WARNINGS` status gives the answer without a new table, and it naturally forgets a version if the project later used a different one. |
| A5 | Generation budget (Requirement 3.2) is counted **in memory per job run**, inside the same `ScriptCatalogRunner` instance that handles one group's attempt loop for one `SectionTask`; it is not persisted, because a job attempts each group's script step at most once per job (the `ParseCache` already runs a group's full `SheetParseOrchestrator.parse` once per job, FOR-05-04b design B2), so "per group per job" is naturally bounded by one `ScriptCatalogRunner.run` call. | No new counter column or table needed; reuses the existing one-parse-per-group-per-job guarantee. |
| A6 | The static check (Requirement 4) is implemented as a Python `ast`-based linter **written in Python**, shipped as a new classpath script `security_check.py` next to the shared library, invoked by a tiny dedicated entry point (`check.py --source <path>`) run through the existing `ScriptRunner` sandbox (own timeout, own temp dir), rather than re-implemented in Java against a Python grammar. | Parsing Python source correctly (f-strings, walrus, pattern matching) from Java would mean embedding or hand-rolling a Python-syntax parser; Python's own `ast` module is exact and already available in the sandboxed interpreter the backend already ships. Running it through `ScriptRunner` means the checker itself inherits the no-network/clean-dir/timeout guarantees, so a crafted "check bypass" source cannot do anything the sandbox does not already prevent even if the check logic had a bug. |
| A7 | The checker's allowlist is enforced **twice**: once by the Python `ast` walk (Requirement 4.1-4.4), and once more structurally by `ScriptCatalogRunner` refusing to persist or run any generated version whose check call did not return a clean "ok" verdict with no diagnostics — the Java side never trusts a partial/garbled checker response as "pass". | Defence in depth: a checker that crashes, times out, or returns malformed JSON is treated as FAILED, never as an ambiguous pass. |
| A8 | `gdrive_import_jobs` gets two new nullable columns: `mode varchar(40)` (`INITIAL_IMPORT`, `IMPORT_ONLY`, `IMPORT_AND_ADD`, `IMPORT_AND_REPLACE`, `DELETE_IMPORTED`) and `target_sections varchar(40)[]` (Postgres text array); `gdrive_import_sections` gets `script_version_id bigint NULL` and `attempts_tried integer NULL` for Requirement 8. A `NULL` `mode` on pre-existing rows (from before this migration) is read as `INITIAL_IMPORT`. | Keeps the one-job-one-project-at-a-time invariant and the terminator/sweep/lock-guard code of FOR-05-04b working unchanged: they only ever look at job status, never at mode, so the existing paths do not need an `if`. |
| A9 | Provenance tagging (Requirement 12) adds `import_job_id bigint NULL REFERENCES gdrive_import_jobs(id) ON DELETE SET NULL` and `import_section_code varchar(40) NULL` to every target table, alongside each table's existing flag column where one exists. A record not created by an import keeps both columns `NULL`, which is never a candidate for `DELETE_IMPORTED`/replace (Requirement 12.3). | `ON DELETE SET NULL` (not CASCADE) because deleting a job row (which never happens — jobs are never hard-deleted) must not be the mechanism that deletes business data; the FK exists for traceability and referential integrity of the id, not as a cascade trigger. |
| A10 | "Edited after import" (Requirement 13) compares `updatedDate` (the entity's existing `@LastModifiedDate` from `BaseEntity`) with the owning job's `finished_at`. For a record written by `IMPORT_AND_ADD`/`IMPORT_AND_REPLACE` after the initial job, its own job's `finished_at` is the baseline, not the initial job's — each record is compared against **its own** tagged job, never a different job's timestamp. | `BaseEntity.updatedDate` already exists on every entity in the codebase (see `BaseEntity`), so no new audit column is needed; comparing against the record's own job avoids false positives from later unrelated jobs on other sections. |
| A11 | The dependency-blocking check of Requirement 14.2 ("a dependent section still holds imported data") queries, per candidate dependent section, whether any row tagged with that section code and *any* job of the project is both present and not edited-after-import; it does not require the dependent section's own last job to be `COMPLETED`. | A dependent section can hold data from an old job even if a later job on it failed or was skipped; what matters for the refusal is "does deleting the upstream section leave orphaned/inconsistent dependent data", which is a data question, not a job-status question. |
| A12 | Natural-key matching (Requirement 17.3) is implemented as one `NaturalKeyIndex` interface with one implementation per section inside each `SectionWriter`, loading the project's existing rows of that entity type once per section task (same pattern `RoomsSectionWriter`/`EstimateSectionWriter` already use to load `RoomDao.findByProjectId`/`EstimateDao.findByProjectId` before writing) and exposing `boolean exists(ParsedItem item)`. | Keeps matching logic co-located with the writer that already has the DAOs and the parsed-model types wired in, instead of a generic cross-section matcher that would need reflection or a parallel model. |
| A13 | The admin script-catalog screen (Requirement 7) is a **new tab inside the existing AI settings page** (`/settings/ai`, resource `AI_SETTINGS`), not a new route or a new ABAC resource: `AiSettingsController`'s permission (`AI_SETTINGS` `READ`/`UPDATE`) already matches "operational view of an AI feature's behaviour" and the entity-creation-rules checklist's own guidance that a technical/operational view riding an existing resource does not need a new one (mirrors FOR-05-04b design D9's reasoning for the import tables themselves). | Consistent with FOR-05-04b precedent (no new resource for `gdrive_import_jobs`/`sections`) and avoids a sixth managed-entity checklist run for a read-mostly diagnostic view. |
| A14 | **Second increment (Requirements 21-32).** The pause for a decision is a **section status and a job status** (`AWAITING_DECISION`), not a new table of paused jobs and not a callback held in memory. The coordinator already keeps its graph state in `gdrive_import_sections`; a paused `ESTIMATE` is one more non-terminal state of that graph. | FOR-05-04b has no approval step: its review is built once, when the job is terminal (`ReviewBuilder`, `ReviewPublisher` run from `GdriveImportJobTerminator`). A pause that survives a restart needs state in the database, and the section table already is that state. |
| A15 | **Resume is stateless.** After the user answers, the Coordinator runs again for the same job: it downloads the workbook, builds a fresh `ParseCache`, skips every terminal section and submits `ESTIMATE` (reset to `WAITING`). No parse result, validator result or decision request is kept in memory or serialized. The only persisted inputs are the `gdrive_import_decisions` row and the stored `import_reference_date`. | A pause can last days and the backend restarts in between. Re-running the parse costs one more script run per group (and, if scripts failed again, one more AI call); the alternative, serializing `ParseResult`, would add a second storage format for every group. The **chosen amount** is stored as a number, so the resumed run applies it even if a re-parse yields slightly different figures. |
| A16 | **A decision never edits lines.** The chosen sum becomes the *reference total* the estimate is reconciled against; quantities, prices and lines are written exactly as FOR-05-04b Requirement 6.1-6.5 define. | Rescaling lines to hit a total would invent prices the workbook does not contain, and the importer cannot know which line is wrong. The user keeps the lines and gets a clear, accepted difference in the report (`estimateTotalDecided`). Confirmed by the user (Q1): the chosen sum is only the reference total; nothing is adjusted or rescaled and the remaining difference is shown (Requirement 25.11). |
| A17 | **One banding function.** `Tolerances.band(difference, Unit)` returns `PASS` (<= base), `MINOR` (<= minor band) or `MAJOR`. Validators keep finding mismatches with the base tolerance as today and then call `ValidationResult.banded(code, mismatches, tolerances, unit)`: all mismatches `MINOR` gives `WARN` with `messageCode=minorDeviation`, any `MAJOR` gives `FAIL`. Checkpoint evaluation in `CheckpointCatalog` uses the same function. | One rule in one place; validators and checkpoints cannot drift apart. The existing `ValidationResult.of(code, onMismatch, mismatches)` stays for `WorkerQtyVsProgress` (already WARN-only). |
| A18 | **Where the decision outcome is raised.** `SheetParseOrchestrator.parse` keeps its order (script versions, generation, AI re-parse). In the "not accepted by either route" branch, for the essential group `OFERTA`: if the group is structurally `ok` and the only FAIL results are `ofertaVsSumaTotal` (and, as detail, `ofertaVsSumaCategories`), it returns a `ParseOutcome` with a `DecisionRequest` instead of throwing. The returned result is the AI result when it is structurally ok, otherwise the script result. Every other failure throws as today. The same branch exists for the essential group `WYMIARY` (A28). | The recovery attempts that can fix a mis-parse run first, so a decision is asked only when the workbook itself disagrees. The change is confined to one branch per essential group. |
| A19 | **`precheck` hook.** `SectionWriter` gains `default void precheck(SectionContext)`, called by `SectionTask` **before** the delete step. `EstimateSectionWriter.precheck` reads `parseOwn(OFERTA)` (cached) and raises `DecisionRequiredException` when a decision is needed and none is resolved. | `IMPORT_AND_REPLACE` deletes first and parses second; the natural-key index is loaded in `parse`, so parse cannot simply move before delete. `precheck` lets a replace stop before it deletes anything (Requirement 24.10). |
| A20 | **Status detection runs in the `PROJECT` section** over the already cached groups (`context.parse`, never `parseOwn`), and writes its result to the job row. Groups that fail to parse give no signal. | Requirement 27.3. Cost: signal groups are parsed before `ROOMS` starts, so the first sections wait for the slowest signal group once. The `ParseCache` runs each group once per job, so no work is repeated. |
| A21 | **Import status of an action job is derived, not detected.** `ImportProjectStatusResolver.forJob(job)` returns the stored `import_project_status` for `INITIAL_IMPORT`; for any other mode it maps the project's current `ProjectStatus` (`ACTIVE`, `ON_HOLD`, `COMPLETED` → `ACTIVE`, else `DRAFT`). A `NULL` stored value (job from before this increment) reads as `ACTIVE`, the earlier behaviour. | An action must not promote a draft or approve an offer (Requirement 28.8); a legacy job keeps its meaning. |
| A22 | **`NOT_APPLICABLE` is a fifth checkpoint result.** `ReviewBuilder.score` and `verdict` ignore it; `SKIPPED` keeps its meaning (a section did not run) and still makes the verdict `PARTIAL`. | A draft has no offer to approve by design. Reusing `SKIPPED` would make every draft import `PARTIAL`. |
| A23 | **One stage resolver.** `WorkerLineStageResolver` is a pure class in the writer package; `TeamSectionWriter`, `ScheduleSectionWriter` and `WorkReportsSectionWriter` call it, replacing the separate lookups each has today (`WorkerLineSupport.match`, the Oferta category in `WorkReportsSectionWriter.writeUnit`, member categories in `TeamSectionWriter`). | The three sections currently derive the category in different ways, which is the likely source of `categoryNotCovered` and misplaced reports. |
| A24 | **Reference date is stored on the job** (`import_reference_date`, a `date`), set when the job row is created, in the zone `foremen.gdrive-import.zone`. | Resume after days, a restart and `IMPORT_AND_ADD` reruns must not change which stages count as past within one job; `LocalDate.now()` inside the writer would. |
| A25 | **Room-type detection is a pre-pass inside `RoomsSectionWriter.parse`.** It builds the batch of unresolved names, calls the detector once, and stores `Map<normalizedName, DetectedType>` in the `Plan`. `writeUnit` reads the map; it never calls the model. | One call per run, deterministic unit writes, no model call inside a unit transaction. |
| A26 | **`decision-auto`** (default false) resolves a decision with the recommended candidate at once. It exists so integration tests and a CI profile can run the pipeline end to end without a human. | Keeps the pause testable without a second client; never enabled in the Docker or production profile. |
| A28 | **A floor-area conflict pauses `ROOMS` the same way as a money conflict (decision `FLOOR_AREA`).** `DecisionRequest`, `DecisionRequiredException`, `GdriveImportDecisionService`, `precheck` and the coordinator pause are generic over the decision code; each decision carries a `unit` (`MONEY` or `AREA`) and its candidates carry `value` instead of `amount`. `RoomsSectionWriter` gets the same `precheck`/`parse` hooks as `EstimateSectionWriter`. The chosen area becomes `ReferenceFloorArea`; rooms are never changed. | User decision (Q2): a floor-area mismatch above the minor band must ask the user instead of failing `ROOMS` and skipping its dependents. Generalizing the model now avoids a second pause mechanism. The decisions table is not yet migrated (task 18.1 is open), so it is generic from the start. |
| A29 | **Status detection is a heuristic over parsed data, no AI.** Strong signals alone make a project `ACTIVE`; weak signals need two. The signals are defined in H1. | User decision (Q4). Deterministic rules are testable, free and explainable in the report; an ambiguous or unreadable workbook gives `DRAFT` and a warning, the safe state. |
| A30 | **`PAYMENTS` for a `DRAFT` import follows the content of the source, not a service probe.** The section imports planned and paid payments; it is skipped with `paymentSkippedDraftProject` only when the source has neither. | User decision (Q6/Q7 of the earlier list). Task 22.4 still checks the payment-schedule service's constraints for a project without an approved offer, but only to make the write succeed, not to decide the product rule. |
| A27 | **In-progress stages get no report.** Only a stage with `end < referenceDate` produces a work report; a stage that is running today is assigned only. | Explicit user rule (item 6). The `Progres` quantity of an in-progress stage is not turned into a report; it stays visible as `workReportDeferredStage`. Confirmed by the user (Q3). |

## Architecture

The diagrams above (script catalog call flow, section action call flow) and the decisions table are the
architecture of this spec. Both additions slot into the existing FOR-05-04b control flow at one seam
each: the script step's bound function (script catalog) and the job's mode/target-sections fields read
by the coordinator (section actions). No other control flow of FOR-05-04b changes.

## Components and Interfaces

## B. Backend — Script catalog (Requirements 1-9)

### B1. Package `com.foremen.service.gdriveimport.script.catalog` (new)

| Class | Role |
|---|---|
| `ScriptVersionEntity`, `ScriptVersionStatus` (`ACTIVE`, `INACTIVE`, `FAILED`), `ScriptVersionOrigin` (`SEED`, `AI`), `ScriptVersionDao` | maps `gdrive_import_script_versions` |
| `ScriptCatalogSeeder` | `ApplicationRunner`: for each `ParseGroup` with a script, insert version 1 (`SEED`, `ACTIVE`) from the classpath file when the group has no row yet (Requirement 1.3-1.4) |
| `ScriptCatalogService` | `attemptOrder(group, projectId)` (Requirement 2.1-2.2, reads `ScriptVersionDao` + the latest terminal section row per A4), `recordAttempt(versionId, passed)` (Requirement 2.4), `lastSuccessfulVersion(projectId, group)`, `deactivate(versionId)` (Requirement 7.2-7.3), `list()` (Requirement 7.1) |
| `ScriptCatalogRunner` | the `BiFunction<ParseGroup, Path, ParseResult>` bound into `SheetParseOrchestrator` (A3); orchestrates the attempt loop of Requirement 2, calls `ScriptGenerator` when every version fails (Requirement 3), writes the selected version's source into the run directory before calling `ScriptRunner` (A1/A2), and returns the `ParseResult` plus records (version id, attempts tried, generation outcome) into a `ThreadLocal`/per-call result object that `SectionContext`/`ImportReportBuilder` read for Requirement 8 |
| `ScriptGenerator`, `GeminiScriptGenerator`, `DisabledScriptGenerator`, `StubScriptGenerator` | Gemini call of Requirement 3.1, feature `GDRIVE_IMPORT_SCRIPT_GEN`; stub returns the seed source unchanged (docker profile, mirrors `StubAiReparseClient`) |
| `ScriptStaticCheck` | `verify(source) -> CheckResult(ok, reasonCode)`; runs `check.py` through `ScriptRunner` (A6/A7) |
| `ScriptCatalogController` | admin endpoints of B5 |

### B2. Data model

One Liquibase changeset, registered last, guarded `tableExists`/`onFail=MARK_RAN`:

```
gdrive_import_script_versions(
  id bigserial PK,
  group_code varchar(40) NOT NULL,
  version_no integer NOT NULL,
  origin varchar(10) NOT NULL,                 -- SEED | AI
  status varchar(10) NOT NULL,                 -- ACTIVE | INACTIVE | FAILED
  source text NOT NULL,
  success_count integer NOT NULL DEFAULT 0,
  failure_count integer NOT NULL DEFAULT 0,
  last_success_at timestamptz NULL,
  last_failure_at timestamptz NULL,
  created_by_job_id bigint NULL REFERENCES gdrive_import_jobs(id) ON DELETE SET NULL,
  prompt_context jsonb NULL,                   -- Requirement 1.5: failing version id, failure codes, group, job id
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (group_code, version_no)
)
```

Additions, each `columnExists`-guarded, to `gdrive_import_jobs`:

```
mode varchar(40) NULL              -- Requirement A8; NULL read as INITIAL_IMPORT
target_sections text[] NULL        -- Requirement A8; NULL read as "all sections" (FOR-05-04b behaviour)
source_file_id varchar(128) NULL   -- Requirement 11.1 (also usable by the project; see B8)
source_file_name varchar(512) NULL
```

Additions to `gdrive_import_sections`:

```
script_version_id bigint NULL REFERENCES gdrive_import_script_versions(id)
attempts_tried integer NULL
generated_version_id bigint NULL REFERENCES gdrive_import_script_versions(id)
```

### B3. Attempt loop and generation (Requirements 2, 3)

`ScriptCatalogRunner.run(group, workbook)`:

1. Resolve `projectId`/`jobId` from the enclosing `SectionContext` (passed in by the bound-function call site, since `SheetParseOrchestrator.script` is invoked with just `(group, workbook)` — the runner captures `projectId`/`jobId` via a request-scoped holder set by `SectionTask` before calling `parse`, mirroring how `SectionContext` is already thread-confined per section task).
2. `order = ScriptCatalogService.attemptOrder(group, projectId)` (Requirement 2.1).
3. For each `version` in `order`: if `version.origin == AI`, re-run `ScriptStaticCheck.verify(version.source)` (Requirement 4.6); a check failure here marks the version `FAILED` on the spot (it could only have been active if it passed before — this guards against a source row edited directly in the database, belt-and-braces) and skips it without counting an attempt. Otherwise write `version.source` into `<runDir>/<group-module>.py`, call `ScriptRunner.run(group, workbook)` (unchanged signature — `ScriptRunner` always executes `run.py --group <group>`, which imports the file that now holds the selected version), apply the existing structural+validator passing rule (Requirement 2.3 restates FOR-05-04b's existing acceptance rule, computed by the orchestrator **after** this function returns — so the runner itself cannot know "validators passed" synchronously; see B3a).
4. Return the first result that the orchestrator's caller reports as accepted; `ScriptCatalogService.recordAttempt` is therefore called **after** the orchestrator validates (not inside step 3), via a callback the orchestrator invokes once per attempt.

#### B3a. Where "passed" is actually decided

`SheetParseOrchestrator.parse` already runs the structural check and the validators strictly after calling `script.apply(group, workbook)` (see current code: `structuralOk = scriptResult != null && scriptResult.ok()`, then `validate(...)`). A single-attempt `BiFunction` therefore cannot itself loop on "try the next version until validators pass", because validation happens one level up. `ScriptCatalogRunner` resolves this by **not** being a single-attempt function: it performs the whole attempt loop of Requirement 2 *inside* its own call, running the structural check and the same validators the orchestrator would run (via an injected `Validators` + `ValidationContext` built the same way `SheetParseOrchestrator.validate` builds it, using the job's `ParseCache` for reference groups) for each candidate version, and only returns once a version structurally+validator-passes or every version has been exhausted. It returns that version's raw `ParseResult`, which `SheetParseOrchestrator` then validates *again* (same validators, same inputs) as part of its own unchanged flow — a harmless repeat of a pure check, not a behavioural change, and it is what lets `SheetParseOrchestrator`'s own `noFailure(scriptValidators)` branch and the AI-re-parse branch continue to work without modification. When `ScriptCatalogRunner` itself cannot produce a passing version, it returns the **last attempted** version's raw result (or throws the same `ScriptRunException` a single script would throw, when even the last attempt crashed), so `SheetParseOrchestrator`'s existing "script failed structurally" and "validators failed, try AI re-parse" branches trigger exactly as they do today — `SheetParseOrchestrator` cannot tell the difference between "the one script failed" and "every catalog version failed", which is intentional (Requirement 9.1).

Script generation (Requirement 3) is attempted by `ScriptCatalogRunner` *before* returning that last failing result: when the ordered list is exhausted without a pass and the per-job generation budget for this group is not spent (A5), it calls `ScriptGenerator.generate`, runs the static check and a trial attempt on the fresh version exactly like any other candidate, activates it on success (Requirement 3.4) and returns its passing result, or marks it `FAILED` and falls through to returning the last failure (Requirement 3.5), letting `SheetParseOrchestrator` take over from there (which will invoke the *existing* AI re-parse, unaware a script-generation attempt already happened).

### B4. Static check (Requirement 4)

`security_check.py` (new, classpath `gdrive-import/parsers/`, loaded by `ScriptRunner.scriptsDir()` like every other shared file) + `check.py` entry point:

```
python3 check.py --source <path-to-candidate-module.py>
```

prints `{"ok": true}` or `{"ok": false, "reason": "forbiddenImport"|"forbiddenCall"|"forbiddenAttribute"|"tooLarge"|"syntaxError", "detail": "<module or call name>"}`.

Allowlist logic (`ast.walk`):
- `ast.Import`/`ast.ImportFrom`: `names[].name` (`Import`) or `module` (`ImportFrom`) must be one of
  `openpyxl`, `re`, `datetime`, `decimal`, `json`, `math`, `common`, `headers`, `links`, or a dotted
  submodule of `openpyxl` (e.g. `openpyxl.utils`) — else `forbiddenImport`.
- `ast.Call` whose `func` resolves (by name, for `ast.Name`, or by attribute chain ending in these
  names for `ast.Attribute`) to `eval`, `exec`, `compile`, `__import__`, `open` — `forbiddenCall`.
- `ast.Attribute` whose `attr` starts and ends with `__` (dunder) — `forbiddenAttribute`. `ast.Name`
  whose `id` is `os`, `sys`, or `subprocess` anywhere (not just in an import) — `forbiddenAttribute`
  (Requirement 4.3's defence against referencing an already-imported name).
- Source byte length over the configured limit (default 200 KB, `foremen.gdrive-import.script-max-size`)
  — `tooLarge`, checked before parsing.

`ScriptStaticCheck.verify(source)` runs this through `ScriptRunner`'s sandbox with its own short timeout
(reuses `script-timeout`, since the checker is a pure AST walk and is always fast) and treats any
non-`{"ok":true}` outcome, any crash, timeout, or malformed JSON as a failure with reason `checkerFailed`
(A7).

### B5. Admin API (Requirement 7)

| Method | Path | Body / response |
|---|---|---|
| GET | `/api/ai-settings/gdrive-scripts` | `[{ id, group, versionNo, origin, status, successCount, failureCount, lastSuccessAt, lastFailureAt, createdByJobId, source }]`, resource `AI_SETTINGS` `READ` |
| POST | `/api/ai-settings/gdrive-scripts/{id}/deactivate` | `204`; `409 error.gdriveScript.lastActiveVersion` when it is the group's last `ACTIVE` version (Requirement 7.3); resource `AI_SETTINGS` `UPDATE` |

`AiSettingsPage.tsx` gets a second tab/section "Import scripts" (Requirement 19.2) listing the table
above, grouped by group code, with a source viewer (read-only) and a Deactivate button per `ACTIVE` row.

### B6. AI feature registration (Requirement 6)

`AiFeatureCode.GDRIVE_IMPORT_SCRIPT_GEN`; `AiFeatureCatalog` definition: `testable=false`, yaml model
supplier = the same `EstimateAiProperties.llm()` fallback `GeminiAiReparseClient` already uses, default
instruction supplier = a new classpath prompt `gdrive-import/script-generation-system-prompt.md`
(English), credential endpoint = the same Gemini endpoint. No liquibase seed (Requirement 6.3), per the
`ai-feature-config` rule.

### B7. Report fields (Requirement 8)

`ImportReportBuilder` gains `scriptVersion(groupOrSection, versionId, versionNo, attemptsTried,
generatedVersionId, generationOutcome)`, stored in the section's `part` jsonb next to the existing
`validator`/`parseMethod` entries; `GdriveImportSectionDto` gains `scriptVersionNo`, `attemptsTried`,
`generatedVersion?: { versionNo, outcome }`. A generated-and-activated version additionally produces one
`ReviewBuilder` problem-list entry (severity `INFO`, a new severity value used only for this
non-blocking, informational case — see design note below) with code `scriptVersionGenerated`, so
Requirement 8.2's "reviewable entry" is visible without overloading the existing `WARNING`/`ERROR`
severities that drive the verdict computation of FOR-05-04b Requirement 22.4 (an `INFO` severity never
participates in the verdict's failed/warned counts).

## Data Models

The complete schema additions are given in section B2 (script catalog: `gdrive_import_script_versions`,
and the new columns on `gdrive_import_jobs`/`gdrive_import_sections`) and section C4 (section actions:
further columns on `gdrive_import_sections`/`projects`, and the provenance column pairs added to every
table a `SectionWriter` creates rows in). Both are one Liquibase changeset each, registered last in
`changelog.xml`, guarded with `tableExists`/`columnExists` and `onFail="MARK_RAN"`, consistent with
FOR-05-04b's own migration (changeset `412`).

## C. Backend — Section actions (Requirements 10-19)

### C1. Package `com.foremen.service.gdriveimport.action` (new)

| Class | Role |
|---|---|
| `GdriveImportMode` | enum `INITIAL_IMPORT`, `IMPORT_ONLY`, `IMPORT_AND_ADD`, `IMPORT_AND_REPLACE`, `DELETE_IMPORTED` |
| `GdriveImportActionService` | `start(userId, projectId, mode, sections, fileId?)`: validation (C2), source-file resolution (C3), job+section-row creation restricted to `sections`, dispatch |
| `SectionActionGuard` | Requirement 14 (dependency refusal) and Requirement 15 (approved-offer refusal) checks, each returning a coded refusal or passing |
| `ProjectSourceFile` (embedded on `ProjectEntity` via two columns, or a tiny `@Embeddable`) | `fileId`, `fileName` (Requirement 11.1); `ProjectService`/`GdriveImportService`/`GdriveImportActionService` all read/write it |

### C2. Validation before creating an action job (Requirements 14, 15, 17.1)

`GdriveImportActionService.start` runs, per targeted section, in this order:

1. **Active-job check**: existing partial unique index on `gdrive_import_jobs (project_id) WHERE status
   IN (QUEUED, RUNNING)` (FOR-05-04b design B7) — unchanged, so a concurrent action/initial job is
   refused the same way.
2. **Approved-offer rule** (Requirement 15): `SectionActionGuard.checkOfferApproved(projectId, mode,
   section)` — refuses `IMPORT_AND_REPLACE`/`DELETE_IMPORTED` on `ESTIMATE`/`OFFER` while
   `OfferDao.findByProjectId(projectId)` is `APPROVED` or the project is `ACTIVE`; downgrades
   `IMPORT_ONLY` on an already-imported `ESTIMATE` to the `IMPORT_AND_ADD` codepath (Requirement 15.3)
   by rewriting the stored `mode` for that section's row only — a job can therefore carry **one mode for
   most sections and an effective different mode for `ESTIMATE`** when this carve-out applies; the mode
   actually used per section is what `SectionTask` reads (`gdrive_import_sections.mode_override`, a
   third new nullable column on that table, Requirement C-model below), not a job-wide field alone.
3. **Dependency rule** (Requirement 14.2): `SectionActionGuard.checkDependents(projectId, mode,
   section)` — for `DELETE_IMPORTED`/`IMPORT_AND_REPLACE`, queries whether any section that depends on
   `section` (`GdriveImportSectionCode.ordered()` filtered by `dependsOn().contains(section)`) has at
   least one tagged, non-edited-after-import row (A11); refuses with
   `error.gdriveImportAction.blockedByDependents` and the list of blocking codes.
4. **Upstream-missing rule** (Requirement 14.3): for `IMPORT_ONLY`/`IMPORT_AND_ADD`, checks that every
   section in `section.dependsOn()` has at least one prior `COMPLETED`/`COMPLETED_WITH_WARNINGS`
   terminal row (any job); refuses with `error.gdriveImportAction.upstreamMissing`.
5. **Already-imported rule** (Requirement 17.1): for `IMPORT_ONLY`, refuses when the section already has
   a tagged, non-edited-after-import row, unless the Requirement 15.3 carve-out already downgraded it to
   `IMPORT_AND_ADD` in step 2.
6. **`OFFER` add rule** (Requirement 17.5): refuses `IMPORT_AND_ADD` on `OFFER` unconditionally.

All checks run inside the same transaction that would create the job, so a failing section refuses the
whole multi-section request (Requirement 10.3) before anything is persisted.

### C3. Source file resolution (Requirement 11)

`ProjectEntity` gains `sourceFileId`, `sourceFileName` (nullable, changeset-guarded). `start` resolves
the workbook id as: `fileId` argument when given (and then writes it onto the project on successful job
creation) else `project.sourceFileId` else, for any mode other than `DELETE_IMPORTED`, refuses with
`error.gdriveImportAction.noSourceFile`. `DELETE_IMPORTED` never touches the Drive client or the
`sourceFileId` (Requirement 11.4) — the coordinator skips the download step entirely for a job whose mode
is `DELETE_IMPORTED` (C5).

`GdriveImportService.start` (the FOR-05-04b initial-import entry point) is updated to also write
`sourceFileId`/`sourceFileName` onto the project it creates, so the very first import already populates
the field the rest of this spec reads.

### C4. Data model (continued)

Changeset additions to `gdrive_import_sections` (beyond B2's `script_version_id` etc.):

```
mode_override varchar(40) NULL   -- C2 step 2: per-section effective mode when it differs from the job's
```

Changeset additions to `projects`:

```
source_file_id varchar(128) NULL
source_file_name varchar(512) NULL
```

Provenance columns (Requirement 12, A9) added, each `columnExists`-guarded, to every table a
`SectionWriter` creates rows in that did not already carry an import marker, plus the two-column pair
added alongside each existing marker:

```
rooms:                      import_job_id, import_section_code           (alongside existing ai_imported)
offers:                     import_job_id, import_section_code           (alongside existing imported)
procurement_documents:      import_job_id, import_section_code           (alongside existing imported)
amendments / amendment_lines:           import_job_id, import_section_code
work_reports:                           import_job_id, import_section_code
schedule_bars / schedule_assignments:   import_job_id, import_section_code
project_members:                        import_job_id, import_section_code  (nullable: most members are not import-created)
payment_tranches / client_payments:     import_job_id, import_section_code
purchase_requests / purchase_positions / project_materials: import_job_id, import_section_code
```

Each pair is a plain `bigint NULL` + `varchar(40) NULL`, no foreign-key cascade on the business table
(A9); every `SectionWriter.writeUnit` sets both columns in the same transaction that creates the row
(Requirement 12.2), using the `SectionContext.jobId()`/section code already available to every writer
today — no new parameter needs to be threaded through `SectionWriter`.

### C5. Coordinator and `SectionTask` changes

`GdriveImportCoordinator.schedule` reads the job's `target_sections` (A8) and restricts the
`GdriveImportSectionCode.ordered()` loop to that set (an `INITIAL_IMPORT`/`NULL` job keeps iterating all
eleven, unchanged). `run` skips `driveClient.fetchWorkbook` when `mode == DELETE_IMPORTED` (Requirement
11.4) and passes `null` as the job's workbook path; `SectionTask`/`SectionWriter.parse` are never called
in that case — a new `SectionWriter.delete(SectionContext)` method is called instead (C6), bypassing
`parse`/`total`/`writeUnit` entirely for that mode.

For `IMPORT_AND_REPLACE`, `SectionTask.execute` calls `writer.delete(ctx)` first (counting its own units
against the section's counters, stage `DELETING`, a new `GdriveImportSectionStage` value inserted before
`PARSING`), then proceeds into the existing `parse`/`total`/`writeUnit` flow unchanged, so the second half
of a replace is indistinguishable from `IMPORT_ONLY` other than having just deleted first.

`GdriveImportSectionStage` gains `DELETING` (between `WAITING` and `PARSING`); a mode that never deletes
skips straight to `PARSING` as today.

### C6. `SectionWriter` contract extension

```java
public interface SectionWriter<P> {
    GdriveImportSectionCode code();
    P parse(SectionContext context);
    int total(P parsed);
    UnitOutcome writeUnit(SectionContext context, P parsed, int index);
    default List<Checkpoint> checkpoints(SectionContext context, P parsed) { return List.of(); }

    // NEW (Requirements 12, 13, 16):
    /** Deletes this section's tagged, non-edited-after-import rows for the project. One unit per
     *  deleted record (or natural group), using the section's existing domain delete path. Edited
     *  rows are counted as `kept`, listed in the report, and never passed to a delete call. */
    DeletePlan delete(SectionContext context);

    /** Total units of a resolved DeletePlan; UnitOutcome per index, mirroring writeUnit. */
    record DeletePlan(int toDelete, int kept, List<KeptRecord> keptRecords, IntFunction<UnitOutcome> deleteUnit) { }
    record KeptRecord(String code, Map<String, ?> params) { }
}
```

Each of the ten writers (all but none — `PROJECT` is explicitly out of scope, Requirement
"Out of scope", so `ProjectSectionWriter` does not implement `delete`/is never targeted by an action job;
`GdriveImportActionService` rejects `PROJECT` in `sections` at the API boundary) implements `delete` by:
1. loading its tagged rows for the project (`<entity>Dao.findByProjectIdAndImportSectionCode(projectId,
   code.name())`, a new derived-query method per DAO);
2. partitioning them by `updatedDate > owningJob.finishedAt` (A10) into `toDelete`/`kept`;
3. deleting `toDelete` through the writer's existing domain service call (the same `RoomService`,
   `EstimateAssignmentService`, `AmendmentService.deleteAmendment`, `WorkReportService`,
   `ProjectScheduleService`, `ProjectMemberService`, payment-schedule service, `PurchaseRequestService`
   calls the writer already imports — see FOR-05-04b design B9's "Existing seam" column; no new
   deletion seam is invented per section).

`IMPORT_AND_ADD`'s natural-key skip (Requirement 17.2-17.3) is implemented inside each writer's existing
`writeUnit`/plan-building step: the `Plan` record each writer already builds in `parse` (e.g.
`RoomsSectionWriter.Plan`, `EstimateSectionWriter`'s plan) gains a pre-computed `Set<NaturalKey>
existing` loaded once (A12), and `writeUnit`/the plan-building loop marks an item `alreadyPresent`
(report entry, `UnitOutcome.skipped`) instead of creating it when its key is in that set. `IMPORT_ONLY`
builds the same `existing` set but — because Requirement 17.1 only allows `IMPORT_ONLY` when it is empty
— it is always empty in practice for that mode except for the Requirement 15.3 carve-out, where it
behaves exactly like `IMPORT_AND_ADD`.

### C7. API (Requirement 10)

| Method | Path | Body / response |
|---|---|---|
| POST | `/api/projects/{id}/import/gdrive/sections` | `{ action: IMPORT_ONLY\|IMPORT_AND_ADD\|IMPORT_AND_REPLACE\|DELETE_IMPORTED, sections: [code,...], fileId? }` → `{ jobId }`; `409` per C2's coded refusals |
| GET | `/api/projects/{id}/import/gdrive/sections/preview` | `{ action, sections }` query → `{ blockedBy: [code,...], deletionCounts: { code: { toDelete, kept } }, missingUpstream: [code,...] }`, used by the confirmation dialog (Requirement 18.2-18.3) without creating a job |

`current`/`report`/`cancel` (FOR-05-04b Requirement 3.4) are reused unchanged — an action job is a
`gdrive_import_jobs` row like any other, so the existing polling and report dialog work by construction
(Requirement 10.6).

### C8. Error codes (new)

`error.gdriveImportAction.offerApproved`, `.blockedByDependents`, `.upstreamMissing`,
`.alreadyImported` (Requirement 17.1), `.offerCannotAdd` (Requirement 17.5), `.noSourceFile`
(Requirement 11.2), `.projectSectionNotActionable` (rejects `PROJECT` in `sections`).

## D. Frontend (`foremen-frontend`)

(continues Components and Interfaces)

| Component / file | Role |
|---|---|
| `features/gdrive-import/components/SectionActionsMenu.tsx` (new) | per-section menu of the four actions, reachable from `GdriveImportProgressPanel`'s per-section row (an overflow menu) and from a new `GdriveImportSectionTab` surfaced as a project "Import" tab entry in `workspaceTabs.ts`; disabled items read `GET .../sections/preview` |
| `features/gdrive-import/components/SectionActionConfirmDialog.tsx` (new) | shows `deletionCounts`/`blockedBy` from the preview endpoint (Requirement 18.2-18.3) before calling the start endpoint |
| `features/gdrive-import/components/DriveFileBrowser.tsx` (existing) | reused unchanged to let the user pick a different source file before a section action (Requirement 11.3) |
| `features/gdrive-import/api/hooks.ts` | add `useSectionActionPreview`, `useStartSectionAction`, reusing `useCurrentGdriveImport`/`useGdriveImportReport` unchanged for progress/report (Requirement 18.4) |
| `features/ai-settings/AiSettingsPage.tsx` | add an "Import scripts" tab listing `GET /api/ai-settings/gdrive-scripts` with a Deactivate button |
| `locales/pl.json`, `locales/ru.json` | new key groups `gdriveImport.action.*` (menu, confirm dialog, kept/already-present/blocked messages), `gdriveImport.scriptCatalog.*` (admin tab) |

## E. Backend — Room-type detection (Requirements 21, 22)

### E1. Existing behaviour this changes

`RoomsSectionWriter.writeUnit` resolves the type per room with `RoomTypeResolver.resolve(null, null, label,
name)` (exact match on `code`, `nameRU`, `namePL` of the active `room_types`), retries without a trailing
counter, and otherwise uses `NEUTRAL_TYPE_CODE` (`pokoj`) with the report entry `roomTypeUnresolved`. It also
re-reads `roomTypeDao.findAll()` for every room. This increment leaves exact matching first and adds two tiers
for the names it cannot resolve.

### E2. Package `com.foremen.service.gdriveimport.roomtype` (new)

| Class | Role |
|---|---|
| `RoomTypeDetector` | interface: `Result detect(List<String> names, List<CatalogueEntry> catalogue)` returning, per name, `Optional<Detected(code, confidence)>`; never throws for a model problem (a failed call returns an empty result with a failure code) |
| `GeminiRoomTypeDetector` | one Gemini call for the whole batch (model `AiRuntimeConfig.model(GDRIVE_IMPORT_ROOM_TYPE, yaml)`, instruction `AiRuntimeConfig.instruction(...)`, default prompt `gdrive-import/room-type-system-prompt.md`), JSON answer `[{"name": "...", "code": "...|null", "confidence": 0.0-1.0}]`, parsed defensively like `AiReparseAnswer`; names and answers are not logged |
| `StubRoomTypeDetector` | `ai-stub` profile: `RoomTypeNameMatcher` result with confidence 0.9 |
| `DisabledRoomTypeDetector` | returns "unknown" for every name |
| `RoomTypeNameMatcher` | pure rule-based fallback: normalizes names with `WorkMatcher.normalizeName`, scores against each catalogue entry's `nameRu`, `namePl`, `code` (similarity = 1 − Levenshtein/max length, containment of a whole token counts 0.8 as in `RoomTypeResolver.score`), accepts the unique best with score >= 0.8 and a margin >= 0.15 over the second |
| `RoomTypeAssigner` | pure: `assign(names, catalogue, detectorAnswer, minConfidence)` → `Map<name, Assigned(roomTypeId, code, method)>`; implements the order exact → AI (validated) → rule → unknown; the single place Property 8 is tested |
| `RoomTypeDetectorConfig` (in `config/gdrive`) | picks the implementation: stub when `props.aiStub()`, disabled when `!props.enabled() || !props.roomTypeAiEnabled()`, else Gemini; mirrors `AiReparseClientConfig` |

`AiFeatureCode.GDRIVE_IMPORT_ROOM_TYPE`, `AiFeatureCatalog` definition (Russian and Polish names and
descriptions, `testable=false`, `estimate.llm().model()`, `GdriveImportPrompts::roomTypeSystem`,
`endpoint(estimate)`), sort order 110. No liquibase seed (workspace rule `ai-feature-config`).

### E3. Flow inside `RoomsSectionWriter`

```
parse(ctx):
    ... existing: items, report entries ...
    toCreate = items not matched by the ROOMS natural-key index (Requirement 21.10)
    catalogue = active room_types, read once            [replaces the per-room findAll in writeUnit]
    assigned = RoomTypeAssigner.assign(names(toCreate), catalogue,
                   detectorOrEmpty(unresolvedOnly(names)), minConfidence)
    Plan(..., assigned)
writeUnit(i):
    type = plan.assigned[name]            // exact / AI / RULE / unknown -> neutral
    create room; report roomTypeDetected (INFO) for AI/RULE; roomTypeUnresolved for unknown
checkpoints: + roomTypesResolved (passed = rooms with a non-neutral type, total = rooms created)
```

The detector is called at most once per `parse` and only with names the exact resolver left open. A detector
exception is caught in `parse` and treated as an empty answer (Requirement 21.9).

### E4. Report and i18n

`ReportCodes.ROOM_TYPE_DETECTED = "roomTypeDetected"` with `ProblemCatalog.severity` returning `INFO`;
`CheckpointCatalog` gets `roomTypesResolved` (ratio kind: `PASSED` all, `WARNED` otherwise). Keys
`gdriveImport.report.roomTypeDetected`, `gdriveImport.checkpoint.roomTypesResolved` in both locales.

## F. Backend — Validator bands, minor deviations, decision outcomes (Requirements 23, 24.1, 24.12)

### F1. Bands

`GdriveImportProperties` gains `toleranceMoneyMinor` (default `10.00`) and `toleranceQuantityMinor` (default
`0.10`); the compact constructor rejects a minor band below its base tolerance (Requirement 23.1).
`Tolerances` becomes `Tolerances(money, quantity, moneyMinor, quantityMinor)` with
`band(BigDecimal diff, Unit unit)`; `Tolerances.defaults()` and `from(properties)` fill the new fields, and the
two-argument constructor stays for existing tests (minor band = base tolerance, i.e. no change in behaviour).

### F2. Which validator failures are downgraded and which stay blocking

| Validator (owner group) | Unit | Up to base tolerance | Within minor band | Above minor band |
|---|---|---|---|---|
| `ofertaVsSumaTotal` (OFERTA, essential) | money | PASS | **WARN** `minorDeviation` | FAIL → AI re-parse → still FAIL: **decision** (Requirement 24) |
| `ofertaVsSumaCategories` (OFERTA, essential) | money | PASS | **WARN** | FAIL → AI re-parse → still FAIL: accepted as WARN `categoryOnly` when the total ties (Requirement 23.6), part of the decision otherwise |
| `wymiaryFloorSum` (WYMIARY, essential) | quantity | PASS | **WARN** | FAIL → AI re-parse → still FAIL: **decision** `FLOOR_AREA` (Requirement 24.12); `ROOMS` pauses, dependents stay `WAITING` |
| `workerSheetTotals` (WORKERS) | money | PASS | **WARN** | FAIL → re-parse → accepted with the FAIL and a warning (unchanged) |
| `harmonogramVsSuma` (HARMONOGRAM_PRAC) | money | PASS | **WARN** | as `workerSheetTotals` |
| `annexSums` (DODATKOWE) | money | PASS | **WARN** | as `workerSheetTotals` |
| `rozliczenieTotals` (ROZLICZENIE) | money | PASS | **WARN** | as `workerSheetTotals` |
| `materialsTotal` (MATERIALS) | money | PASS | **WARN** | as `workerSheetTotals` |
| `workerQtyVsProgress` (WORKERS) | quantity | PASS | WARN (unchanged: always WARN) | WARN (unchanged) |

Stays blocking, unchanged: structural failures (`structure:notOk`, script crash, invalid JSON, missing
mandatory field) and a section whose every unit failed.
`inputMissing` stays `WARN` as today. The rule "essential group failure fails the section" is unchanged
except for the three cases of Requirement 9.3.

### F3. How the downgrade reaches the report

A WARN validator is recorded by `SectionContext.recordValidators` as today. For `messageCode=minorDeviation`
it additionally calls `report.entry(ReportCodes.VALIDATOR_MINOR_DEVIATION, sheet, row, params)` once per
mismatch; `ReviewBuilder.listProblems` then makes a `WARNING` problem with the summed absolute difference as
`amount`, and `verdict` returns `SUCCESS_WITH_WARNINGS` (it already treats any non-`INFO` problem as a
warning). No change to the verdict code is needed for this part. The validator sheet and row come from
`Mismatch.row()`; the sheet name from the validator's owner group (`ValidatorSheets` small map).

`CheckpointCatalog.evaluate` for `Kind.MONEY` returns `PASSED` up to the base tolerance, `WARNED` within the
minor band and `FAILED` above it (today: `FAILED` above the base tolerance). The writers that add
`reconciliation.estimateTotalMismatch` (`EstimateSectionWriter.checkpoints`) add `validatorMinorDeviation`
(`subject=estimateTotal`) instead when the difference is minor.

### F4. The decision outcome in `SheetParseOrchestrator`

```java
// new
public record DecisionRequest(String code, String group, Map<String, Object> details) { }
// ParseOutcome gains: Optional<DecisionRequest> decision (empty for every existing constructor call)
```

In the branch after both routes failed, before the throw:

```
if (group == OFERTA) {
    best = aiResult != null ? aiResult : (structuralOk ? scriptResult : null)
    failing = FAIL results of `best`'s validators
    if (best != null && failing.codes ⊆ {ofertaVsSumaTotal, ofertaVsSumaCategories}
        && failing contains ofertaVsSumaTotal)
        return new ParseOutcome(best, method, validators, messages, /*accepted-with-failure*/ true, aiFailure,
                                Optional.of(DecisionRequest("ESTIMATE_TOTAL", "OFERTA", details(best, validators))));
}
if (group == WYMIARY) {
    best = aiResult != null ? aiResult : (structuralOk ? scriptResult : null)
    failing = FAIL results of `best`'s validators
    if (best != null && failing.codes == {wymiaryFloorSum})
        return new ParseOutcome(best, method, validators, messages, true, aiFailure,
                                Optional.of(DecisionRequest("FLOOR_AREA", "WYMIARY", details(best, validators))));
}
```

`DecisionRequest.details` of `FLOOR_AREA` carry the declared total, the sum of the rooms, their difference and the
row of the totals line. A `WYMIARY` group that fails for any other reason (structure, a second validator) still
throws and `ROOMS` fails as before.

`ofertaVsSumaCategories` failing alone (total ties) is accepted by a second rule placed before: the category
result is rewritten as `WARN` (`categoryOnly`) and the group passes (Requirement 23.6).

The script-catalog loop (B3a) is unchanged: it decides pass/fail of a *version* by the same validators, and a
money-total FAIL still counts as a failed attempt, so versions, generation and re-parse all run first.

## G. Backend — Decisions: pause, answer, resume (Requirements 24, 25)

### G1. States

```mermaid
stateDiagram-v2
    [*] --> WAITING
    WAITING --> RUNNING: dependencies done
    RUNNING --> AWAITING_DECISION: DecisionRequiredException (precheck/parse)
    AWAITING_DECISION --> WAITING: decision RESOLVED (reset, job RUNNING)
    AWAITING_DECISION --> CANCELLED: job cancelled / expired
    RUNNING --> COMPLETED
    RUNNING --> COMPLETED_WITH_WARNINGS
    RUNNING --> FAILED
```

Job: `QUEUED → RUNNING → AWAITING_DECISION → RUNNING → terminal`. Enum changes:
`GdriveImportStatus.AWAITING_DECISION` (non-terminal, in `ACTIVE`, new list `IN_PROCESS = {QUEUED, RUNNING}`
used by the sweep and the `QUEUED → RUNNING` update), `GdriveImportSectionStatus.AWAITING_DECISION`
(`isTerminal()` false), `GdriveImportSectionStage.AWAITING_DECISION`. Because `ACTIVE` is the list every
lock/one-active/cancel query already uses, the project lock, `alreadyRunning` and cancel keep working with no
further change; the partial unique index `uq_gdrive_import_jobs_active_project` is rebuilt to include
`'AWAITING_DECISION'` (changeset 422).

### G2. Data model (changeset 422, registered last, `tableExists`/`columnExists` guarded)

```
gdrive_import_decisions(
  id bigserial PK,
  job_id bigint NOT NULL REFERENCES gdrive_import_jobs(id),
  section_code varchar(40) NOT NULL,
  decision_code varchar(60) NOT NULL,            -- ESTIMATE_TOTAL | FLOOR_AREA
  unit varchar(10) NOT NULL,                     -- MONEY | AREA
  status varchar(20) NOT NULL,                   -- PENDING | RESOLVED | EXPIRED
  candidates jsonb NOT NULL,                     -- [{code(s), value, sheet, row, labelParams}]
  details jsonb NULL,                            -- category differences, validator figures
  recommended_code varchar(60) NOT NULL,
  chosen_code varchar(60) NULL,
  chosen_value numeric(19,4) NULL,               -- money (2 decimals used) or area in m2
  resolved_by_id bigint NULL REFERENCES users(id),
  resolution_method varchar(10) NULL,            -- USER | AUTO
  created_at timestamptz NOT NULL DEFAULT now(),
  resolved_at timestamptz NULL
)
UNIQUE INDEX uq_gdrive_import_decisions_pending (job_id, decision_code) WHERE status = 'PENDING'

gdrive_import_jobs  ADD  import_project_status varchar(20) NULL,      -- DRAFT | ACTIVE (H)
                         project_status_source varchar(10) NULL,       -- AUTO | USER
                         status_signals jsonb NULL,
                         import_reference_date date NULL,              -- NULL on legacy rows; read as the start date
                         decision_requested_at timestamptz NULL
```

Like `gdrive_import_jobs`, the decisions table is a technical table with no ABAC resource (design D9 of
FOR-05-04b); `DatasetCoverageTest` is unaffected.

### G3. Classes (package `com.foremen.service.gdriveimport.decision`, new)

| Class | Role |
|---|---|
| `DecisionEntity`, `DecisionStatus`, `DecisionDao` | maps the table |
| `DecisionCandidates` | pure: `buildEstimateTotal(OfertaData, SumaData, DodatkoweData, Tolerances)` → candidates (four codes of Requirement 24.3, merged when equal within the base tolerance) and `recommended(candidates)` (largest agreement group, tie → `OFERTA_PRICED_SUM`); `buildFloorArea(WymiaryData, Tolerances)` → `WYMIARY_SHEET_TOTAL` and `WYMIARY_ROOMS_SUM` (merged when equal within the base quantity tolerance), recommended `WYMIARY_ROOMS_SUM`; the unit under Property 10 |
| `DecisionRequiredException` | thrown by a writer's `precheck`/`parse`; carries the `DecisionRequest` |
| `GdriveImportDecisionService` | `raise(jobId, section, request)` (insert `PENDING`, or reuse the existing pending row; with `decision-auto` resolve at once), `resolve(projectId, decisionId, choice, userId)` (validations of Requirement 25.2, status-conditional update, section reset, job `AWAITING_DECISION → RUNNING`, dispatch after commit), `resolvedFor(jobId, code)`, `expire(jobId)` |
| `ReferenceTotal`, `ReferenceFloorArea` | pure: the Reference_Total / Reference_Floor_Area of a job: the chosen value of the resolved `ESTIMATE_TOTAL` / `FLOOR_AREA` decision, or `null`; used by the writers' checkpoints (Requirements 25.5, 25.10) |
| `GdriveImportDecisionController` | `POST /api/projects/{id}/import/gdrive/decisions/{decisionId}`; `@PermissionResource("PROJECTS")`, `@PermissionOperation(UPDATE)`; the project must be the job's project |

The list endpoints need no new route: `GdriveImportJobDto` gains `pendingDecisions[]` and
`resolvedDecisions[]` (read from `DecisionDao` by job id), so `current` and `report` carry them (Requirement 25.1).

### G4. Coordinator, task and terminator changes

- `SectionWriter.precheck(SectionContext)` (default no-op) is called by `SectionTask.runSection` before the
  delete step. `EstimateSectionWriter.precheck`: `ParseOutcome o = context.parseOwnOutcome(OFERTA)` (new method
  next to `parseOwn`); if `o.decision().isPresent()` and `decisionService.resolvedFor(jobId, ESTIMATE_TOTAL)`
  is empty, throw `DecisionRequiredException`. `EstimateSectionWriter.parse` repeats the check (a section
  without `IMPORT_AND_REPLACE` reaches `parse` directly) and stores the chosen amount in the `Plan`.
  `RoomsSectionWriter.precheck`/`parse` do the same for `WYMIARY` and `FLOOR_AREA` and store the chosen area in
  its `Plan`.
- `SectionTask.execute` catches `DecisionRequiredException`: it calls `decisionService.raise`, then
  `store.awaitDecision(jobId, code)` (`RUNNING → AWAITING_DECISION`, stage `AWAITING_DECISION`, counters left
  as they are) and returns without `store.finish`. `onEnded` still runs, so the coordinator re-evaluates.
- `GdriveImportCoordinator.advance` after `schedule` and `terminator.finish` calls
  `terminator.pauseIfAwaitingDecision(jobId)`: when the job is `RUNNING`, at least one section is
  `AWAITING_DECISION` and none is `RUNNING`, a status-conditional update sets the job
  `RUNNING → AWAITING_DECISION` and `decision_requested_at = now()`. `schedule` is unchanged: a section whose
  dependency is not terminal stays `WAITING` (`ready=false`), which is exactly the required behaviour for the
  dependents.
- `GdriveImportJobTerminator.finish` returns 0 while any section is non-terminal (existing rule), so the job
  cannot end while paused. `OPEN` in the DAO update guard gains `AWAITING_DECISION`.
- `cancel` (existing) additionally expires `PENDING` decisions and ends `AWAITING_DECISION` sections as
  `CANCELLED` (`sectionDao.terminateAll` for that status).
- `GdriveImportSweepService`: `failStale` uses `IN_PROCESS`; a new scheduled `sweepDecisions` fails jobs in
  `AWAITING_DECISION` older than `decision-timeout` (`error.gdriveImport.decisionTimeout`) and expires their
  decisions. `onStartup` uses `IN_PROCESS`, so a restart leaves paused jobs alone.
- Resume: `resolve(...)` runs in one transaction (decision `PENDING → RESOLVED`, `ESTIMATE` `AWAITING_DECISION
  → WAITING` (or `ROOMS`, by the decision's `section_code`), job `AWAITING_DECISION → RUNNING`), then `dispatcher.dispatch(jobId)` after commit. When another decision is still `PENDING`, the pause check after the next `schedule` returns the job to `AWAITING_DECISION`. The existing
  `Coordinator.run` already skips terminal sections and re-evaluates `WAITING` ones from the database
  (A15), so no new scheduling code is needed.

### G5. Applying the chosen sum (Requirement 25.5)

`EstimateSectionWriter`: `Plan.referenceTotal` = the chosen amount (else `contractTotal`, else the sum of line
values, as today). `checkpoints` use it as `expected` of `totalMatchesSuma` and, when `|written − expected|` is
above the base tolerance, report `estimateTotalDecided` (instead of `estimateTotalMismatch`) and `WARNED` for a
difference above the minor band. `ReviewBuilder.moneyChecks` already reads `expected`/`actual` from the
checkpoint params, so the review needs no change. `AnnexSectionWriter` (`sumaNetto`), `PaymentsSectionWriter`
and `MaterialsSectionWriter` read `ReferenceTotal.of(jobId)` where they compare with the `Suma` figure.
`SectionContext.recordValidators` writes the two money validators of the group as `WARN`/`decidedByUser`
when a resolved decision exists. `ReviewBuilder` adds the `INFO` problem `moneyDecisionApplied` from the job's
resolved decisions (new field `ReviewInput.decisions`).

### G6. Applying the chosen area (Requirement 25.10) and the no-rescale display (Requirement 25.11)

`RoomsSectionWriter`: `Plan.referenceFloorArea` = the chosen area (else the declared total `totals.floorArea`,
as today). `floorAreaMatches` uses it as `expected`; above the base quantity tolerance it reports
`floorAreaDecided` (instead of the plain mismatch entry) and is `WARNED` above the minor band. `recordValidators`
writes `wymiaryFloorSum` as `WARN`/`decidedByUser`. `ReviewBuilder` adds the `INFO` problem `areaDecisionApplied`.
Rooms are written exactly as parsed.

For both codes nothing is fitted: no writer receives the reference figure as an input to a quantity, price,
room or area. The reference only changes what the checkpoints compare with. The user sees the remaining
discrepancy in three places: the report entries `estimateTotalDecided` and `floorAreaDecided` (chosen, written,
difference), the review's money check and floor-area check (`expected`, `actual`, difference, already read from
the checkpoint params by `ReviewBuilder.moneyChecks`), and the report dialog's resolved-decision block.
Property 11 states this as an invariant.

## H. Backend — Project status (Requirements 27, 28)

### H1. Detection

Package `service.gdriveimport.status` (new): `ImportProjectStatus {DRAFT, ACTIVE}`, `StatusSignals` (one
boolean per signal below plus the list of groups that were read), `ProjectStatusDetector.detect(StatusSignals,
ImportProjectStatus override)` → `Detection(status, source, ambiguous, undetected, signals)`, and
`StatusSignalReader` (reads the groups through `SectionContext.parse` and the reference date; each group read in
its own try block; a group that fails to parse is left out of `groupsRead` and gives no signal). The detection
is a heuristic over parsed data only (A29); no AI call is made.

Signal definitions with the real parse fields (the exact field names are confirmed against the parse model in
task 22.1):

| Signal | Class | Source group and field |
|---|---|---|
| S1 progress | strong | `WORKERS`: any `WorkerLine.qty > 0`; `OFERTA`: any `OfertaLine.progressQty > 0` or `OfertaData.progressTotal > 0` |
| S2 money received | strong | `ROZLICZENIE`: `RozliczenieSummary` settled total > 0, or any `Payment` with a paid amount > 0 |
| S3 active annex | strong | `DODATKOWE`: an `Annex` with `active == TRUE` and at least one non-zero line |
| S4 purchases made | strong | `MATERIALS`: a row with gross > 0 and a date on or before the reference date |
| S5 deliveries received | strong | `DOSTAW`: a `DeliveryRow.status` that `DeliveryStatusMap` maps to a delivered status |
| W1 schedule exists | weak | `HARMONOGRAM_PRAC`: at least one stage with dates and the earliest `start <= referenceDate` |
| W2 workers assigned | weak | `WORKERS`: at least one worker tab with a worker name and at least one line (any quantity) |
| W3 estimate approved | weak | `ROZLICZENIE.summary.contract > 0` and `OFERTA.contractTotal > 0` and `ofertaVsSumaTotal` is not `FAIL` |
| W4 payment dated | weak | `ROZLICZENIE`: a payment row with a date on or before the reference date |

Combination rule (the only rule; thresholds are fixed in code, not configurable):

| Strong signals | Weak signals | Groups read | Result |
|---|---|---|---|
| >= 1 | any | any | `ACTIVE` |
| 0 | >= 2 (for example W1+W2, W2+W3, W1+W3) | any | `ACTIVE` |
| 0 | exactly 1 | any | `DRAFT`, `ambiguous=true` (`projectStatusAmbiguous`, WARNING) |
| 0 | 0 | >= 1 | `DRAFT`, no warning |
| 0 | 0 | 0 | `DRAFT`, `undetected=true` (`projectStatusUndetected`, WARNING) |

A user override returns the override with source `USER` and skips the table. Because adding a signal can only
move a result from the lower rows to the upper rows, the detection is monotone (Property 12).
`ProjectSectionWriter.writeUnit` stores the detection on the job (`import_project_status`,
`project_status_source`, `status_signals`) in the same unit that fills the card, and `checkpoints` adds
`projectStatusDetected` (`PASSED` for a user choice or an unambiguous automatic result, `WARNED` for the
ambiguous and undetected cases) with the status and the signal codes as params. The report entries
`projectStatusAmbiguous` and `projectStatusUndetected` use the row-less form (sheet `Suma`, row 0, like other
workbook-level entries).

`GdriveImportService.start` accepts `projectStatus` (`AUTO`/`DRAFT`/`ACTIVE`) and stores the user override as
`import_project_status` with `project_status_source=USER`; for `AUTO` it stores neither (the `PROJECT` section
fills them). It also sets `import_reference_date = LocalDate.now(zone)` on every job it creates;
`GdriveImportActionService.start` does the same for action jobs.

### H2. `ImportProjectStatusResolver`

`forJob(jobId)`: initial job → stored value (`NULL` → `ACTIVE`); other modes → current `ProjectStatus` mapping
(A21). The resolver is read by `OfferSectionWriter`, `AnnexSectionWriter`, `PaymentsSectionWriter`,
`WorkReportsSectionWriter` and `SectionActionGuard`.

### H3. Writers by status

| Section | `ACTIVE` | `DRAFT` |
|---|---|---|
| `OFFER` | unchanged (`createApprovedOffer`, `activateProject`) | `total()` returns 0; no call to `ImportLifecycleService`; checkpoints `offerCreated`, `offerApproved`, `projectActive` return `NOT_APPLICABLE` |
| `ANNEXES` | unchanged | `total()` 0; each active block reported as `annexSkippedDraftProject` with its sum; checkpoints `NOT_APPLICABLE` where they only make sense for created annexes |
| `PAYMENTS` | unchanged | imported (client payment tranches and client payments added) when the source has a planned payment (`Payment.amounts.total > 0` or `planPct > 0`) or a payment marked as paid (`Payment.paid` is a set flag or an amount above zero); skipped with zero units and `paymentSkippedDraftProject` (`reason=noPlannedOrPaid`) when it has neither (A30). Task 22.4 checks the `PaymentScheduleService` / `ProjectStatus` guards for a project without an approved offer only to make the write succeed |
| `WORK_REPORTS` | Requirement 30 | `total()` 0; `workReportsNotCreatedDraft` (INFO) |
| `SCHEDULE`, `TEAM`, `ROOMS`, `ESTIMATE`, `MATERIALS`, `DELIVERIES`, `PROJECT` | unchanged | unchanged |

`SectionActionGuard.checkOfferApproved` is unchanged (it already reads `OfferStatus.APPROVED` and
`ProjectStatus.ACTIVE`), so a draft import is outside Requirement 15 automatically. A new
`SectionActionGuard.checkDraftProject` refuses every action except `DELETE_IMPORTED` for `OFFER` and
`ANNEXES` while `ImportProjectStatusResolver` gives `DRAFT` (`error.gdriveImportAction.projectDraft`); the
preview endpoint reports it as a refusal code like the other rules.

### H4. `NOT_APPLICABLE` in the review

`Checkpoint.Result.NOT_APPLICABLE`; `SectionWriter.Checkpoint.result` accepts the string. `ReviewBuilder.score`
counts only `PASSED/WARNED/FAILED/SKIPPED` in `checkpointsTotal`; `verdict` ignores `NOT_APPLICABLE`.
`CheckpointCatalog.evaluate` returns it when the writer reports it. The frontend renders it as a neutral chip
and leaves it out of the "N of M checkpoints" count.

## I. Backend — Stage resolver, worker line matching, work reports (Requirements 29, 30)

### I1. What exists and what is imprecise

`ScheduleSectionWriter` places a worker line with `WorkerLineSupport.match` (Oferta row by normalized Russian
name, then catalogue exact name) and requires the member to cover the category of the matched work.
`WorkReportsSectionWriter.writeUnit` takes the category number from the `Oferta` row (else the catalogue
category's `orderNo`) and the period from `ScheduleCategory.start/end` clipped to today. `TeamSectionWriter`
derives member work categories on its own. Three derivations of one fact; a line placed by one rule can fail
the check of another (`categoryNotCovered`), and a report for a stage that has not happened is created with
`from = to = today`.

### I2. `WorkerLineStageResolver` (package `writer`, new)

```java
final class WorkerLineStageResolver {
    record Context(WorkMatcher matcher, Map<String, OfertaLine> ofertaByRu, Map<Integer, ScheduleCategory> stagesByNo,
                   Map<Long, ScheduleCategory> stagesByCatalogueCategory, NameIndex fuzzyIndex) { }
    record Placement(Long workItemId, WorkMatcher.Method method, boolean fuzzy, Integer stageNo,
                     ScheduleCategory stage, boolean stageConflict, Confidence confidence, String unmatchedReason) { }
    Placement place(WorkerLine line, Context ctx);          // pure
}
```

Order (Requirement 29.2-29.4): `OFERTA` row by name → `WorkMatcher` (code, Polish name, Russian name) →
catalogue Russian name → `NameIndex.uniqueBest(name, 0.85, 0.10)` (similarity = 1 − Levenshtein over the
token-sorted normalized names). Two candidates within 0.10 give `unmatchedReason=ambiguousWork`. Stage: the
`Oferta` row's category number to `stagesByNo`; otherwise the work's catalogue category to
`stagesByCatalogueCategory`; if both exist and differ, the first wins and `stageConflict=true`. A stage
without both dates gives `unmatchedReason=noStageDates`. `Confidence` is `HIGH` when the work came from the
`Oferta` row exactly and the stage from the row's category with no conflict, else `MEDIUM`.

`TeamSectionWriter` calls `place` for every line of a worker to derive `workCategories` of the member (same
function, so the three sections agree); `ScheduleSectionWriter.writeLine` calls it and then keeps its
existing member, bar and `ScheduleAssignmentService.assign` steps; `WorkReportsSectionWriter.writeUnit` calls
it and uses `placement.stage()` for the dates. `WorkerLineSupport.match` stays as the exact-match tier the
resolver calls.

Report additions: `workerLineFuzzyMatched`, `workerLineStageConflict`, `workerLineOverAssigned` (the last in
`ScheduleSectionWriter.checkpoints`, comparing the sum of placed quantities per estimate line with the
estimate quantity), new unmatched reasons `ambiguousWork`, `noStageDates`, and the checkpoint
`workerLinesMatchConfidence` of the `SCHEDULE` section.

### I3. Work report rule

```java
record ReportDecision(Kind kind, LocalDate from, LocalDate to) {       // pure
    enum Kind { CREATE, DEFER_NOT_PAST, NO_STAGE_DATES, DRAFT_SKIP }
    static ReportDecision of(ImportProjectStatus status, LocalDate stageStart, LocalDate stageEnd, LocalDate referenceDate) {
        if (status == DRAFT) return DRAFT_SKIP;
        if (stageStart == null || stageEnd == null) return NO_STAGE_DATES;
        if (stageEnd.isBefore(referenceDate)) return CREATE(stageStart, stageEnd);   // strictly before
        return DEFER_NOT_PAST;
    }
}
```

`WorkReportsSectionWriter.parse` places every positive-quantity line with the resolver and applies
`ReportDecision.of` once per line. Only the lines with `CREATE` become units, so `total()` is the number of
reports to create (0 for `DRAFT`). The other outcomes are report entries written in `parse`, not units:
`DEFER_NOT_PAST` → `workReportDeferredStage` (INFO), `NO_STAGE_DATES` → `scheduleWithoutDates` (WARNING),
`DRAFT_SKIP` → one `workReportsNotCreatedDraft` (INFO) with the line count. Deferred lines therefore do not
raise `itemsSkipped` and do not turn a clean import into `SUCCESS_WITH_WARNINGS`. `writeUnit` keeps the
existing create path (period = stage dates, natural key `WorkReportKey(worker, workItem, from, to)`, tag,
`SUBMITTED`). The reference date is `jobDao.findById(jobId).getImportReferenceDate()`. `clipPeriod` is deleted
and its tests replaced. The checkpoints `quantitiesVsProgress` and `progressWithoutWorker` consider only
past-stage works and return `NOT_APPLICABLE` for the rest; `noApprovedReports` is unchanged.

Interaction with Requirements 12-17: the tag, `WorkReportKey` natural key, `IMPORT_AND_ADD` skip as
`alreadyPresent`, delete/replace partition (`EditedAfterImportPartitioner`) and `DeletePlan` are unchanged. A
report created before this increment for a past stage has the same period as the new rule produces (the old
clip changed only stages ending after today), so `IMPORT_AND_ADD` matches it. A report created earlier for a
stage that has not ended (period `today..today`) will not match any new key; `IMPORT_AND_REPLACE` removes it
when unedited.

## J. Frontend (`foremen-frontend`) — second increment

| Component / file | Role |
|---|---|
| `features/gdrive-import/types.ts` | add `AWAITING_DECISION` to job, section and stage unions; `NOT_APPLICABLE` to `GDRIVE_IMPORT_CHECKPOINT_RESULTS`; `INFO` to `GDRIVE_IMPORT_SEVERITIES`; the new report, problem and checkpoint codes; `GdriveImportDecisionDto` (`id`, `code`, `section`, `unit`, `candidates[]` (`code(s)`, `value`, `sheet`, `row`), `recommendedCode`, `status`, `chosenCode?`, `chosenValue?`, `resolvedBy?`, `resolvedAt?`); `pendingDecisions`/`resolvedDecisions` on `GdriveImportJobDto`; `ProjectStatusChoice = 'AUTO' | 'DRAFT' | 'ACTIVE'`; new error keys |
| `api/gdrive-import-api.ts`, `api/hooks.ts` | `submitGdriveDecision(projectId, decisionId, choice)`, `useSubmitGdriveDecision` (invalidates `current` and the project queries); `startGdriveImport` input gains `projectStatus` |
| `components/GdriveImportDecisionDialog.tsx` (new) | radio candidates with value in its unit (currency or m²), source row, differences, recommended badge, category differences (money) or area difference (floor area), a note that no line, price or room is changed; confirm button; read-only for users without update permission; one dialog per pending decision |
| `components/GdriveImportBanner.tsx`, `GdriveImportProgressPanel.tsx` | the "waiting for your decision" state and the button; section chip `AWAITING_DECISION`; polling continues while the job is `AWAITING_DECISION`; `import-lock` keeps the project locked in that state (`GDRIVE_IMPORT_JOB_TERMINAL` does not contain it) |
| `components/GdriveImportReportDialog.tsx` | resolved decision block; `INFO` severity styling; `NOT_APPLICABLE` chip; excluded from the checkpoint ratio |
| `components/GdriveImportStep.tsx` | project status selector (Auto / Draft / Active) with a one-line explanation of Auto |
| `locales/pl.json`, `ru.json` | `gdriveImport.decision.*`, `gdriveImport.status.AWAITING_DECISION` (job, section, stage), `gdriveImport.wizard.projectStatus.*`, the new report, problem and checkpoint codes, the new `error.gdriveImport.*` and `error.gdriveImportAction.projectDraft` keys |
| `features/gdrive-import/lib/*` | `useImportLock` and `useImportSectionRefresh` treat `AWAITING_DECISION` as active |

## Error Handling

| Case | Behaviour |
|---|---|
| Room-type detector times out, errors, or returns malformed JSON | batch result empty; rule-based fallback, then the neutral type with `roomTypeUnresolved`; the section does not fail (Requirement 21.9) |
| Detector answer names a code not in the active catalogue, or confidence below the threshold | treated as unknown for that name |
| Validator difference within the minor band | `WARN minorDeviation`, `validatorMinorDeviation` entry, verdict `SUCCESS_WITH_WARNINGS` |
| `wymiaryFloorSum` above the minor band after the AI re-parse | `ROOMS` → `AWAITING_DECISION` (`FLOOR_AREA`); sections that do not depend on `ROOMS` run; dependents of `ROOMS` stay `WAITING`; job `AWAITING_DECISION` |
| `ofertaVsSumaTotal` above the minor band after the AI re-parse | `ESTIMATE` → `AWAITING_DECISION`; independent sections run; job `AWAITING_DECISION` |
| Decision submitted twice, or after cancel/expiry | 409 `error.gdriveImport.decisionNotPending` |
| `choice` is not a candidate code | 400 `error.gdriveImport.decisionChoiceInvalid` |
| Job in `AWAITING_DECISION` longer than `decision-timeout` | job `FAILED` `error.gdriveImport.decisionTimeout`, decision `EXPIRED`, lock lifted |
| Backend restarts while `AWAITING_DECISION` | nothing happens; the answer resumes the job from the database (A15) |
| Resumed parse gives different figures than the first parse | the chosen amount is applied as the reference total; the lines come from the new parse; the report shows both figures |
| `IMPORT_AND_REPLACE` of `ESTIMATE` or `ROOMS` hits a money-total or floor-area conflict | `precheck` raises the decision before the delete step; nothing is deleted until the user answers |
| `ESTIMATE_TOTAL` raised after `FLOOR_AREA` was answered (`ESTIMATE` depends on `ROOMS`) | the job pauses a second time; each decision resumes only its own section |
| `PAYMENTS` of a `DRAFT` import with no planned and no paid payment in the source | section skipped, `paymentSkippedDraftProject` (WARNING, `reason=noPlannedOrPaid`), zero units |
| Status detection reads no group | `DRAFT` with `projectStatusUndetected` |
| One weak signal only | `DRAFT` with `projectStatusAmbiguous` |
| Groups readable, no signal | `DRAFT`, no warning |
| Action on `OFFER`/`ANNEXES` of a project whose derived status is `DRAFT` | 409 `error.gdriveImportAction.projectDraft` (except `DELETE_IMPORTED`) |
| Worker line cannot be placed (ambiguous work, no stage dates, no member, category not covered) | `workerLineUnmatched` warning with its reason; no assignment, no report; section continues |
| Stage ends on or after the reference date in an `ACTIVE` import | assignment only; `workReportDeferredStage` (INFO) |

## Error Handling (script catalog and section actions)

| Case | Behaviour |
|---|---|
| Every script version of a group fails, generation budget spent or generation also fails | falls through to the existing FOR-05-04b AI re-parse, then the essential/non-essential rule — identical to today's single-script failure path (Requirement 9.1) |
| Generated script fails the static check | version stored `FAILED` with the specific reason; never executed; never retried automatically (Requirement 4.5) |
| Static checker process itself crashes/times out | treated as a check failure (`checkerFailed`), never as a pass (A7) |
| Action job targets a section blocked by a dependent | `409 error.gdriveImportAction.blockedByDependents` before any job row is created |
| Action job targets `ESTIMATE`/`OFFER` while offer `APPROVED`/project `ACTIVE` | `409 error.gdriveImportAction.offerApproved`, except the `IMPORT_AND_ADD`-on-`ESTIMATE` carve-out |
| `DELETE_IMPORTED`/replace would remove an edited-after-import row | row is kept, listed in the report, not deleted (Requirement 13.2) |
| Action job's delete step fails partway | already-deleted records stay deleted (per-unit transactions); report states how many were removed before the failure (Requirement 16.4) |
| `fileId` omitted and project has no stored source file (non-`DELETE_IMPORTED` action) | `400 error.gdriveImportAction.noSourceFile` |

## Testing Strategy

PBT is appropriate for the **attempt-ordering**, **static-check allowlist**, **tagging**,
**edited-after-import partition**, **natural-key matching**, and **dependency/upstream refusal** logic:
all are pure functions over a generated input space (version lists, source-code token combinations,
timestamp pairs, key sets, presence vectors over a fixed graph). It is not appropriate for the
Drive/Gemini network calls, the Liquibase migration, or the UI — those use representative examples and
integration tests instead. See Correctness Properties below for the seven properties this spec adds;
everything else uses unit/integration tests:

- **Python** (`pytest`): `security_check.py` property test (Property 2) generating small ASTs from an
  allowed/disallowed token vocabulary, plus example tests against the current nine seed scripts (must
  all pass) and a few hand-written adversarial sources (nested `getattr(os, '__class__')`-style evasion
  attempts).
- **Java unit**: `ScriptCatalogService.attemptOrder` (Property 1), the shared tagging helper (Property
  3), `DeletePlan` partitioning (Property 4), `NaturalKeyIndex` (Property 5), `SectionActionGuard`
  dependency/upstream refusals (Properties 6-7), and the approved-offer decision table (example-based:
  the table has 5 modes x 2 sections x 2 offer states, each one example).
- **Integration**: `ScriptCatalogRunner` end-to-end over a workbook crafted to fail the seed `OFERTA`
  script, asserting a generated version is created, activated, and used; a section action job over the
  stub Drive/AI pipeline for each of the four modes on `ROOMS` (cheapest section) and one dependency
  refusal case end-to-end through the controller.
- **Frontend**: Vitest for the actions menu's disabled states, the confirmation dialog's counts, and
  PL/RU key parity, mirroring FOR-05-04b's frontend testing strategy.
- Run only affected test classes (workspace rule `test-execution-rules.md`).

### Second increment (Requirements 21-32)

PBT applies to the pure decision logic: `RoomTypeAssigner`, `Tolerances.band`/`ValidationResult.banded`,
`DecisionCandidates`, `ReferenceTotal`, `ProjectStatusDetector`, the `NOT_APPLICABLE` handling of `ReviewBuilder`,
`WorkerLineStageResolver` and `ReportDecision`. It does not apply to the Gemini call, the coordinator pause and
resume, the Liquibase changeset, the sweep or the UI; those use examples and integration tests. The library is
jqwik (already used by the spec's other property tests), at least 100 tries per property, tag
`Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, Property N: <text>`.

- **Unit (Java):** each validator of design F2 with a difference in each band; `ReviewBuilder` with one
  `validatorMinorDeviation` entry (verdict `SUCCESS_WITH_WARNINGS`) and with `moneyDecisionApplied` (verdict
  unchanged); `SheetParseOrchestrator` decision branch (total fails, categories fail alone, structural failure
  still throws, `WYMIARY` above the band raises `FLOOR_AREA`, `WYMIARY` structural failure still throws); `GdriveImportDecisionService.resolve` (invalid choice,
  second submission, concurrent submissions with a status-conditional update, wrong project); coordinator with
  a fake store (`ESTIMATE` paused, `TEAM` and `MATERIALS` still submitted, dependents `WAITING`, job paused,
  resume completes the job); sweep (`decision-timeout`, restart leaves a paused job alone); `OfferSectionWriter`
  for `DRAFT` and `ACTIVE`; `SectionActionGuard.checkDraftProject`; `WorkReportsSectionWriter` for `DRAFT`,
  `ACTIVE` with a past, a running and a future stage, an undated stage, and a rerun with `IMPORT_AND_ADD`.
- **Integration:** one workbook with a money-total conflict end to end through the controller (pause, answer,
  resume, report), run with `decision-auto=false`; a restart between pause and answer (the context is rebuilt);
  a draft workbook and an active workbook through the stub Drive, asserting the project status, offer, annex,
  payment and work-report outcomes; the Gemini room-type detector against a recorded response and the stub.
- **Frontend (Vitest):** decision dialog (recommended preselected, confirm, read-only), banner and panel in
  `AWAITING_DECISION`, wizard status selector, report dialog with `NOT_APPLICABLE` and `INFO`, PL/RU key parity
  for every new key.

## Correctness Properties

*A property is a characteristic or behavior that should hold true across all valid executions of a
system — essentially, a formal statement about what the system should do. Properties serve as the bridge
between human-readable specifications and machine-verifiable correctness guarantees.*

### Property 1: Attempt order is a permutation driven only by success count and recency

*For any* set of `ACTIVE` script versions of a group with arbitrary success/failure counts, and any
optional "last successful version for this project", the order `ScriptCatalogService.attemptOrder`
returns SHALL contain every `ACTIVE` version exactly once, SHALL place the project's last successful
version first when it is `ACTIVE`, and SHALL otherwise be non-increasing in success count (ties broken
by ascending version number).

**Validates: Requirements 2.1**

### Property 2: The static check accepts a source if and only if every import, call and attribute it contains is allowed and it is within the size limit

*For any* syntactically valid Python source built from a vocabulary of allowed and disallowed imports,
calls and attribute accesses (in arbitrary nesting and position) and any byte length, `ScriptStaticCheck`
SHALL report `ok=true` exactly when every import name is in the allowlist, no disallowed call or
dunder/`os`/`sys`/`subprocess` reference occurs anywhere in the source, and the source is within the
size limit; otherwise it SHALL report `ok=false` with a reason naming the specific violated rule.

**Validates: Requirements 4.1, 4.2, 4.3, 4.4**

### Property 3: The import tag, once set, is never changed by a later update

*For any* record created through the shared tagging helper with a given job id and section code, and
any sequence of subsequent field updates to that record that do not go through the tagging helper again,
the record's tag (job id, section code) SHALL equal the values the helper set at creation.

**Validates: Requirements 12.1, 12.2**

### Property 4: A tagged record is deleted by that section's delete step if and only if it is not edited after its owning job finished

*For any* set of tagged records of a section, each carrying an `updatedDate` and a reference to its
owning job's `finishedAt`, the partition `DeletePlan` computes into `toDelete`/`kept` SHALL satisfy: a
record is in `toDelete` exactly when `updatedDate <= owningJob.finishedAt`, and the two partitions
together contain every tagged record of the section exactly once.

**Validates: Requirements 13.1, 13.2, 13.4, 16.1**

### Property 5: Natural-key matching never creates a duplicate and never loses an unmatched item

*For any* set of existing tagged or untagged records of a section (each with a natural key) and any
parsed batch of items for that section (each with a natural key, possibly repeating within the batch or
colliding with an existing record), partitioning the batch by `NaturalKeyIndex.exists` into "skip
(already present)" and "create" SHALL satisfy: every skipped item's key is present in the existing set;
every created item's key is absent from the existing set and from every other created item's key in the
same batch (no duplicate is created even when two parsed items share a key); and every item of the batch
appears in exactly one of the two partitions (nothing is silently dropped).

**Validates: Requirements 17.2, 17.3**

### Property 6: The dependent-data refusal fires if and only if at least one dependent section holds imported, unedited data

*For any* section targeted by `DELETE_IMPORTED`/`IMPORT_AND_REPLACE` and any assignment of
"holds imported, unedited data: yes/no" to each of its dependent sections (FOR-05-04b's fixed dependency
graph), `SectionActionGuard.checkDependents` SHALL refuse the action exactly when at least one dependent
section is assigned "yes", and SHALL name every "yes" section in the refusal.

**Validates: Requirements 14.2**

### Property 7: The upstream-missing refusal fires if and only if at least one upstream dependency never completed

*For any* section targeted by `IMPORT_ONLY`/`IMPORT_AND_ADD` and any assignment of "has a terminal
`COMPLETED`/`COMPLETED_WITH_WARNINGS` row: yes/no" to each of its upstream dependencies (FOR-05-04b's
fixed dependency graph), `SectionActionGuard.checkUpstream` SHALL refuse the action exactly when at least
one upstream dependency is assigned "no", and SHALL name every "no" section in the refusal.

**Validates: Requirements 14.3**

### Property 8: Room-type assignment always lands in the catalogue and never overrides an exact match

*For any* set of room names, any active Room_Type_Catalogue, any detector answer (valid codes, unknown codes,
any confidence, an empty answer, an exception) and any confidence threshold, `RoomTypeAssigner.assign` SHALL
give every name a type that is an active catalogue entry or the Neutral_Room_Type; a name that
`RoomTypeResolver` resolves exactly SHALL keep that type whatever the detector answers; a detector answer SHALL
be used only when its code is an active catalogue code and its confidence is at least the threshold; and the
detector SHALL receive only the names the exact resolver left open.

**Validates: Requirements 21.1, 21.4, 21.5, 21.6, 21.11**

### Property 9: Deviation classification partitions the differences and is monotone

*For any* non-negative difference `d`, base tolerance `T` and minor band `M >= T`, `Tolerances.band` SHALL
return `PASS` exactly when `d <= T`, `MINOR` exactly when `T < d <= M` and `MAJOR` exactly when `d > M`; a
larger difference SHALL never receive a lower class; and `ValidationResult.banded` over any list of mismatches
SHALL return `WARN` with `messageCode=minorDeviation` exactly when every mismatch is `MINOR` and `FAIL` when at
least one is `MAJOR`.

**Validates: Requirements 23.1, 23.4**

### Property 10: Decision candidates come from the parsed figures, are distinct, and include the recommendation

*For any* parsed `Oferta`, `Suma` and `Dodatkowe` figures, `DecisionCandidates.buildEstimateTotal` SHALL return candidates
whose amounts are each computed from those figures (the four sources of Requirement 24.3), no two of which
differ by no more than the base tolerance, and `recommended` SHALL be one of the candidates and SHALL be the
amount that the largest number of source figures agree on within the base tolerance (ties resolved to
`OFERTA_PRICED_SUM`). *For any* parsed `Wymiary` data, `DecisionCandidates.buildFloorArea` SHALL return candidates
that are the declared floor-area total and the sum of the room floor areas (merged into one when equal within the
base quantity tolerance), and the recommended candidate SHALL be `WYMIARY_ROOMS_SUM` whenever it is present.

**Validates: Requirements 24.3, 24.4, 24.14**

### Property 11: Applying a decision changes the reference figure only

*For any* parsed `Oferta` lines and any candidate chosen from `DecisionCandidates.buildEstimateTotal`, the planned estimate
lines with the decision applied SHALL be identical (work, quantities, prices) to the planned lines without a
decision, and `ReferenceTotal` SHALL equal the chosen candidate's amount. *For any* parsed rooms and any candidate
chosen from `DecisionCandidates.buildFloorArea`, the planned rooms (names, dimensions, areas) SHALL be identical
with and without the decision, and `ReferenceFloorArea` SHALL equal the chosen candidate's value. In both cases
the difference between the written figure and the reference SHALL be reported as it is, never reduced.

**Validates: Requirements 25.5, 25.10, 25.11**

### Property 12: Status detection is deterministic, monotone in the signals, and an override always wins

*For any* set of signals (strong S1-S5, weak W1-W4 of design H1), `ProjectStatusDetector.detect` SHALL return `ACTIVE` exactly when at least one strong
signal or at least two weak signals are present, `DRAFT` otherwise (with `ambiguous` exactly when one weak signal
and no strong signal is present, and `undetected` exactly when no group could be read); adding a signal to a set
SHALL never change `ACTIVE` to `DRAFT`; and *for any* signals and any user override `DRAFT` or `ACTIVE`, the
result SHALL equal the override with source `USER`.

**Validates: Requirements 27.2, 27.4, 27.5**

### Property 13: NOT_APPLICABLE checkpoints do not change the score or the verdict

*For any* list of checkpoints and any number of added `NOT_APPLICABLE` checkpoints, `ReviewBuilder` SHALL produce
the same score (`checkpointsTotal`, `Passed`, `Warned`, `Failed`) and the same verdict as for the list without
them.

**Validates: Requirements 28.6**

### Property 14: Every worker line is placed once or reported unmatched with a reason

*For any* worker lines, `Oferta` rows, catalogue works, stages and members, `WorkerLineStageResolver.place`
SHALL return for each line either a placement with exactly one work, exactly one stage that has both dates, and
a confidence of `HIGH` or `MEDIUM`, or an unmatched result with exactly one reason from the closed set; the
number of placed plus unmatched lines SHALL equal the number of lines (nothing is dropped); a `HIGH` placement
SHALL have its work from the `Oferta` row and its stage from that row's category; two candidates within the
ambiguity margin SHALL give `ambiguousWork`; and the same input SHALL always give the same output.

**Validates: Requirements 29.2, 29.3, 29.4, 29.6, 29.7, 29.9**

### Property 15: A work report is created exactly for an active import and a past stage, with the stage period

*For any* import status, stage start and end (each possibly absent) and reference date,
`ReportDecision.of` SHALL return `CREATE` exactly when the status is `ACTIVE`, both dates are present and the
stage end is strictly before the reference date, in which case the period SHALL be exactly the stage start and
end; `DRAFT_SKIP` for every `DRAFT` input; `NO_STAGE_DATES` for an `ACTIVE` input with an absent date; and
`DEFER_NOT_PAST` otherwise. *For any* set of placed lines and a second run with the same reference date over an
index that holds the first run's keys, the second run SHALL create no report.

**Validates: Requirements 30.1, 30.2, 30.3, 30.4, 30.5, 30.7, 30.8**

## Open Questions

The second increment follows the defaults below. Each one is cheap to change before the related task starts.

| # | Question | Default used in this spec |
|---|---|---|
| Q1 | What should "continue with the chosen sum" change? | The chosen figure is the reference total for reconciliation, checkpoints and the review; lines are never rescaled (A16). If the user wants the estimate lines or prices adjusted to hit the chosen total, that is a new requirement (it invents prices). |
| Q2 | Should a large `wymiaryFloorSum` mismatch (essential group `WYMIARY`) also pause for a decision instead of failing `ROOMS`? | **Resolved (user): yes.** `ROOMS` pauses with decision `FLOOR_AREA`; options `WYMIARY_SHEET_TOTAL` and `WYMIARY_ROOMS_SUM` (recommended); dependents stay `WAITING`; the import then continues. The decision model, API, UI and tests are generic over the code and unit (A28, F2, F4, G2-G6, Requirements 24.12-24.15, 25.10). |
| Q3 | Should a stage that is running today (start <= today <= end) get a report for the work done so far? | **Resolved (user): no.** Assignment only; no report (A27, Requirement 30.4). |
| Q4 | Is an AI call wanted for project status detection? | **Resolved (user): no.** Heuristic only. `ACTIVE` when a strong signal (progress, money received, active annex, purchases, delivered deliveries) or two weak signals (schedule exists, workers assigned, estimate approved, dated payment) are present; otherwise `DRAFT`; ambiguous or unreadable gives `DRAFT` with a warning (A29, H1, Requirements 27.4-27.5). |
| Q5 | Should `AWAITING_DECISION` notify the user (push or e-mail)? | **Resolved (default kept):** no new notification type (Requirement 24.11); the banner and progress panel show it. |
| Q6 | Minor band: absolute or relative? | **Resolved (user): absolute and configurable** (money 10.00, quantity 0.10); no relative band (F1, Requirement 23.1). |
| Q7 | `PAYMENTS` for a `DRAFT` import: what is imported? | **Resolved (user):** the section is imported when the source has planned or paid payments, and skipped with the warning `paymentSkippedDraftProject` when it has neither (A30, H3, Requirement 28.4). Task 22.4 only verifies the payment-schedule service's draft-state constraints so the write succeeds. |
| Q8 | Source of the room-type directory: FOR-05-14 does not define room types. | **Resolved (default kept):** the directory is `room_types` (`RoomTypeEntity`, `RoomTypeDao`), the one `RoomsSectionWriter` already reads. |
| Q9 | Detection runs in `PROJECT` and parses the signal groups before `ROOMS` can start (A20). | **Resolved (default kept):** accepted. If the delay matters in practice, move the detection into a memoized lazy resolver without changing the requirements. |
