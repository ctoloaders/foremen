# Implementation Plan: FOR-05-04c-gdrive-import-scripts-and-section-actions — Database-managed parser scripts with AI generation, and per-section import actions

## Overview

Backend (root repo, `foremen-backend/`) adds a script-version catalog that replaces the fixed-classpath
script step of `SheetParseOrchestrator` with an ordered-attempt loop over database rows, a Gemini-backed
script generator gated by a Python `ast` static check, and a per-section action path (delete / import-only
/ add / replace) that reuses the existing job/coordinator/report machinery of FOR-05-04b with a new mode
and target-section set. Frontend (nested repo `foremen-frontend/`, committed separately) adds the admin
script-catalog tab on the AI settings page and the per-section actions menu/confirmation dialog in the
project workspace.

Test execution rule (workspace standard `test-execution-rules.md`): run only the affected test classes
with `--tests`, redirect to `/tmp/for-05-04c-test.log`, read the JUnit XML under
`foremen-backend/build/test-results/test/`. Never run the full suite unless the user asks. Frontend: run
only the affected Vitest files (`vitest --run <file>`). Python: `pytest` for the parser/security-check
directory only.

Execution model: this spec changes **only** the script-step binding inside `SheetParseOrchestrator`
(design A3/B3/B3a) and **adds** a job `mode`/`target_sections` the existing coordinator reads (design C5)
— every validator, essential-group rule, report/review shape, lock guard and sweep of FOR-05-04b stays
as implemented. Every section writer task of this plan (4.x, 5.x) **extends** the existing
`SectionWriter` implementation of FOR-05-04b with a `delete` method and natural-key-aware `writeUnit`
logic; it never replaces the existing `parse`/`total`/`writeUnit` behaviour for the modes that already
work today (`INITIAL_IMPORT`/`IMPORT_ONLY` on an empty section).

Entity-creation checklist: no new managed entity and no new ABAC resource (design A13/C1: the script
catalog rides the existing `AI_SETTINGS` resource, the action job rides the existing `PROJECTS` resource
and the existing `gdrive_import_jobs`/`sections` tables); task 1.1 and task 6.1 each assert this with a
test. AI feature rule `ai-feature-config`: task 2.3.

Git: backend, specs, docs go to the root repo; frontend files go to the nested `foremen-frontend/` repo.
Commit only when asked.

**Second increment (tasks 18-28).** Tasks 1-17 are implemented and stay checked. Tasks 18-28 implement
Requirements 21-32: AI room-type detection (19), validator bands and the decision outcome (20), the
`AWAITING_DECISION` pause and resume for the money-total and floor-area decisions (21), project status detection and status-dependent sections (22), the
shared stage resolver (23), status-aware work reports (24), the frontend (26) and the extended test-cases
(28). Test execution follows the same rule: affected classes only, log to `/tmp/for-05-04c-test.log`, read the
JUnit XML. Tests of existing classes that the increment changes (`SheetParseOrchestrator`, the validators,
`ReviewBuilder`, `OfferSectionWriter`, `WorkReportsSectionWriter`, the coordinator and sweep) are updated in the
task that changes the class. For a `DRAFT` import, `PAYMENTS` follows the product rule of Requirement 28.4 (import when the source has
planned or paid payments, otherwise skip with a warning); task 22.4 only checks the payment-schedule service's
draft-state constraints so that the write succeeds (design H3, A30).

## Tasks

- [x] 1. Script catalog data model and seeding
  - [x] 1.1 Liquibase changeset, entities and DAO
    - One changeset registered last in `changelog.xml`: `gdrive_import_script_versions` (design B2) with
      `UNIQUE (group_code, version_no)`; new nullable columns `mode`, `target_sections`,
      `source_file_id`, `source_file_name` on `gdrive_import_jobs`; new nullable columns
      `script_version_id`, `attempts_tried`, `generated_version_id`, `mode_override` on
      `gdrive_import_sections`. All guarded with `tableExists`/`columnExists` and `onFail="MARK_RAN"`.
    - `ScriptVersionEntity`, `ScriptVersionStatus`, `ScriptVersionOrigin`, `ScriptVersionDao`
      (`UserDao`/`RoomDao`-style Spring Data interface with derived queries for group+status lookups).
    - Test: migration test, and a test that the `resources` seed has no new code for this spec and
      `DatasetCoverageTest` is unchanged.
    - _Requirements: 1.1, 1.2_
    - _Depends on: none_
  - [x] 1.2 `ScriptCatalogSeeder`
    - `ApplicationRunner` that, for each `ParseGroup` with a classpath script, inserts version 1
      (`SEED`, `ACTIVE`) from the current classpath file content when the group has no row yet; never
      overwrites an existing row; logs (does not fail startup on) a group missing its classpath file.
    - _Requirements: 1.3, 1.4_
    - _Depends on: 1.1_
  - [x] 1.3 Unit tests for the seeder
    - Idempotent re-run inserts nothing more; a group with an existing row of a different source is left
      untouched; a missing classpath file logs and does not throw.
    - _Requirements: 1.3, 1.4_
    - _Depends on: 1.2_

- [x] 2. Script catalog service: attempt order and recording
  - [x] 2.1 `ScriptCatalogService`
    - `attemptOrder(group, projectId)` (design A4: last successful version for the project first when
      `ACTIVE`, then remaining `ACTIVE` versions by descending success count, ties by ascending version
      number), `recordAttempt(versionId, passed)` (updates success/failure count and the matching
      timestamp in the same transaction as the caller's outcome), `lastSuccessfulVersion(projectId,
      group)` (reads the latest terminal `gdrive_import_sections` row of that group/project, design A4).
    - _Requirements: 1.1, 2.1, 2.2, 2.4_
    - _Depends on: 1.1_
  - [x] 2.2 Property test for `attemptOrder`
    - **Property 1: Attempt order is a permutation driven only by success count and recency**
    - **Validates: Requirements 2.1**
  - [x] 2.3 AI feature registration for script generation
    - Add `AiFeatureCode.GDRIVE_IMPORT_SCRIPT_GEN` and its `AiFeatureCatalog` definition (names in
      Russian and Polish, `testable=false`, yaml model supplier reusing `EstimateAiProperties.llm()`,
      default instruction supplier from a new classpath prompt
      `gdrive-import/script-generation-system-prompt.md`, the existing Gemini credential endpoint). No
      liquibase seed.
    - Test: catalog test that the feature is registered and the seeder inserts the row.
    - _Requirements: 6.1, 6.2, 6.3_
    - _Depends on: none_

- [x] 3. Static check and sandboxed execution of generated scripts
  - [x] 3.1 `security_check.py` and `check.py` entry point
    - New classpath script implementing the `ast`-based allowlist of design B4 (allowed imports; forbidden
      `eval`/`exec`/`compile`/`__import__`/`open` calls; forbidden dunder attribute access and bare
      `os`/`sys`/`subprocess` name references; size limit), printing the `{"ok": ...}` envelope.
    - _Requirements: 4.1, 4.2, 4.3, 4.4_
    - _Depends on: none_
  - [x] 3.2 Property test for the static check (Python, `pytest` + `hypothesis`)
    - **Property 2: The static check accepts a source if and only if every import, call and attribute it contains is allowed and it is within the size limit**
    - **Validates: Requirements 4.1, 4.2, 4.3, 4.4**
  - [x] 3.3 `ScriptStaticCheck` (Java)
    - Runs `check.py` through the existing `ScriptRunner` sandbox (own temp dir, existing
      `script-timeout`); treats any non-`{"ok":true}` result, crash, timeout, or malformed JSON as a
      failure with reason `checkerFailed` (design A7); exposes `verify(source) -> CheckResult(ok,
      reasonCode, detail)`.
    - _Requirements: 4.5, 4.6_
    - _Depends on: 3.1_
  - [x] 3.4 Unit tests for `ScriptStaticCheck`
    - A checker crash/timeout/malformed-JSON output is treated as failed, never as an ambiguous pass.
    - _Requirements: 4.5, 4.6_
    - _Depends on: 3.3_

- [x] 4. Script generation and the attempt-loop runner
  - [x] 4.1 `ScriptGenerator`, `GeminiScriptGenerator`, `DisabledScriptGenerator`, `StubScriptGenerator`
    - Gemini call of design B1/B3 (Requirement 3.1): failing version's source, structural/validator
      failure messages, bounded `SheetDumper` dump, the group's JSON contract; reads model/instruction via
      `AiRuntimeConfig`; stub (docker profile) returns the current seed source unchanged.
    - _Requirements: 3.1, 3.7_
    - _Depends on: 2.3_
  - [x] 4.2 `ScriptCatalogRunner`
    - The attempt-loop runner of design B3/B3a: resolves `projectId`/`jobId` from the enclosing section
      task, builds the attempt order via `ScriptCatalogService`, re-checks any `AI`-origin version with
      `ScriptStaticCheck` before every run (design B3 step 3), writes the selected version's source into
      the run directory before invoking `ScriptRunner`, runs the same structural check and validators the
      orchestrator would run (reusing the existing `Validators`/`ValidationContext`) to decide pass/fail
      per attempt, records each attempt via `ScriptCatalogService.recordAttempt`, calls `ScriptGenerator`
      plus the static check plus a trial attempt when every catalog version fails and the per-job
      generation budget (default 2, config `foremen.gdrive-import.max-script-generations`) is not spent,
      activates a passing generated version immediately, marks a failing one `FAILED`, and returns the
      best available `ParseResult` so `SheetParseOrchestrator`'s existing branches continue unchanged.
    - Bind `ScriptCatalogRunner::run` instead of `scriptRunner::run` into `SheetParseOrchestrator`'s
      production constructor (design A3).
    - _Requirements: 2.1, 2.3, 2.4, 2.5, 2.6, 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 9.1, 9.2_
    - _Depends on: 2.1, 3.3, 4.1_
  - [x] 4.3 Unit and integration tests for `ScriptCatalogRunner`
    - Unit: generation budget is respected (example: budget 2, three consecutive failures call the
      generator exactly twice); a version's source is correctly swapped into the run directory before
      `ScriptRunner` executes.
    - Integration: a workbook crafted to fail the seed `OFERTA` script end to end through
      `ScriptCatalogRunner` asserts a generated version is created, activated, and used for that job's
      accepted parse, and that a workbook already handled by the seed script is unaffected (Requirement
      9.2 regression against the two FOR-05-04b sample workbooks).
    - _Requirements: 3.2, 3.4, 3.5, 9.1, 9.2_
    - _Depends on: 4.2_

- [x] 5. Script catalog report fields and admin API
  - [x] 5.1 Report fields
    - `ImportReportBuilder.scriptVersion(section, versionId, versionNo, attemptsTried,
      generatedVersionId, generationOutcome)`; `GdriveImportSectionDto` gains `scriptVersionNo`,
      `attemptsTried`, `generatedVersion?`; `ReviewBuilder` emits the informational `scriptVersionGenerated`
      problem entry (design B7's new non-blocking severity) when a version was generated and activated
      during the job.
    - _Requirements: 8.1, 8.2, 8.3_
    - _Depends on: 4.2_
  - [x] 5.2 Admin API and deactivation
    - `ScriptCatalogController`: `GET /api/ai-settings/gdrive-scripts` and
      `POST /api/ai-settings/gdrive-scripts/{id}/deactivate` (design B5), both under `@PermissionResource
      ("AI_SETTINGS")`; `ScriptCatalogService.deactivate(versionId)` refuses deactivating a group's last
      `ACTIVE` version with `error.gdriveScript.lastActiveVersion`.
    - _Requirements: 7.1, 7.2, 7.3, 7.4_
    - _Depends on: 2.1_
  - [x] 5.3 Unit tests for deactivation and the admin list
    - Deactivating the last `ACTIVE` version of a group is refused; deactivating one of two leaves the
      group with exactly one `ACTIVE` version; the list endpoint returns every version with its counts.
    - _Requirements: 7.2, 7.3_
    - _Depends on: 5.2_

- [x] 6. Checkpoint — script catalog backend complete
  - Ensure all tests pass, ask the user if questions arise.

- [x] 7. Section-action data model and provenance tagging
  - [x] 7.1 Liquibase changesets for section actions
    - One changeset: `source_file_id`, `source_file_name` on `projects`. One changeset: the provenance
      column pairs (`import_job_id bigint NULL`, `import_section_code varchar(40) NULL`) added to
      `rooms`, `offers`, `procurement_documents`, `amendments`, `amendment_lines`, `work_reports`,
      `schedule_bars`, `schedule_assignments`, `project_members`, `payment_tranches`, `client_payments`,
      `purchase_requests`, `purchase_positions`, `project_materials` (design C4/A9), all
      `columnExists`-guarded, `onFail="MARK_RAN"`, registered last in `changelog.xml`.
    - `ProjectEntity.sourceFileId`/`sourceFileName`; a `ProjectDao` method to read/write them.
    - Test: migration test asserting every listed table gained exactly the two new nullable columns and
      no existing column changed; `DatasetCoverageTest` unaffected.
    - _Requirements: 11.1, 12.1_
    - _Depends on: none_
  - [x] 7.2 Shared tagging helper
    - A small `ImportTagger` utility (or a default method added to `SectionWriter`) that every writer
      calls exactly once per created record, inside the same transaction as the create, setting
      `importJobId`/`importSectionCode` from the `SectionContext` already passed to `writeUnit`.
    - _Requirements: 12.1, 12.2_
    - _Depends on: 7.1_
  - [x] 7.3 Property test for the tagging helper
    - **Property 3: The import tag, once set, is never changed by a later update**
    - **Validates: Requirements 12.1, 12.2**

- [x] 8. `GdriveImportMode`, job/section model extensions and the coordinator
  - [x] 8.1 `GdriveImportMode` enum and job/section row support
    - `GdriveImportMode` (`INITIAL_IMPORT`, `IMPORT_ONLY`, `IMPORT_AND_ADD`, `IMPORT_AND_REPLACE`,
      `DELETE_IMPORTED`); `GdriveImportJobEntity.mode`/`targetSections` (reading `NULL` as
      `INITIAL_IMPORT`/"all sections", design A8); `GdriveImportSectionEntity.modeOverride`; a new
      `GdriveImportSectionStage.DELETING` inserted before `PARSING`.
    - _Requirements: 10.2_
    - _Depends on: 7.1_
  - [x] 8.2 Coordinator and `SectionTask` changes
    - `GdriveImportCoordinator.schedule` restricts `GdriveImportSectionCode.ordered()` to the job's
      `target_sections` when present (design C5); `run` skips `driveClient.fetchWorkbook` when
      `mode == DELETE_IMPORTED` and passes no workbook path to the section tasks of that job.
      `SectionTask.execute` calls `writer.delete(ctx)` (stage `DELETING`) first for
      `DELETE_IMPORTED`/`IMPORT_AND_REPLACE`, counting its own units against the section's counters,
      before (for `IMPORT_AND_REPLACE`) continuing into the existing `parse`/`total`/`writeUnit` flow
      unchanged; `DELETE_IMPORTED` ends the section after `delete` without calling `parse`.
    - _Requirements: 10.3, 10.5, 10.6, 11.4, 16.1, 16.2, 16.4, 21.3 (FOR-05-04b, extended with `DELETING`)_
    - _Depends on: 8.1_
  - [x] 8.3 Unit tests for the restricted coordinator loop
    - A job with `target_sections = [ROOMS]` runs only `ROOMS` and never submits the other ten sections;
      a `DELETE_IMPORTED` job never calls the Drive client.
    - _Requirements: 10.3, 11.4_
    - _Depends on: 8.2_

- [x] 9. `SectionWriter` contract extension: `delete` and the edited-after-import partition
  - [x] 9.1 `SectionWriter.delete` contract and `DeletePlan`/`KeptRecord`
    - Add `delete(SectionContext) -> DeletePlan` to the interface (design C6); `DeletePlan` carries
      `toDelete`, `kept`, `keptRecords`, and a per-index delete-unit function, mirroring the existing
      `parse`/`total`/`writeUnit` shape so `SectionTask` can drive it the same way.
    - A shared `EditedAfterImportPartitioner` helper: given a job's `finishedAt` and a record's
      `updatedDate`, returns `toDelete`/`kept` per design A10.
    - _Requirements: 12.3, 13.1, 13.2, 13.4, 16.1_
    - _Depends on: 7.2, 8.1_
  - [x] 9.2 Property test for the edited-after-import partition
    - **Property 4: A tagged record is deleted by that section's delete step if and only if it is not edited after its owning job finished**
    - **Validates: Requirements 13.1, 13.2, 13.4, 16.1**
  - [x] 9.3 `NaturalKeyIndex` per section
    - One small interface (`exists(item) -> boolean`, design A12) plus one implementation per writer
      (loaded once per section task from that writer's existing DAOs): `ROOMS` by normalized room name,
      `ESTIMATE` by work item id, `ANNEXES` by annex number, `TEAM` by resolved user id, `SCHEDULE` by
      work-category id (bars) and (bar, member) (assignments), `WORK_REPORTS` by (worker, work item,
      period), `MATERIALS` by (supplier, date, gross total, description), `PAYMENTS` by tranche
      label/order, `DELIVERIES` by (order reference, product/model) — per the table of Requirement 17.3.
    - _Requirements: 17.3_
    - _Depends on: none_
  - [x] 9.4 Property test for natural-key matching
    - **Property 5: Natural-key matching never creates a duplicate and never loses an unmatched item**
    - **Validates: Requirements 17.2, 17.3**

- [x] 10. Extend each section writer with `delete` and natural-key-aware `writeUnit`
  - [x] 10.1 `RoomsSectionWriter`
    - Implement `delete` (loads `rooms` tagged `ROOMS`, partitions via `EditedAfterImportPartitioner`,
      deletes the `toDelete` set through `RoomService`'s existing delete path); extend `parse`'s plan with
      the `ROOMS` `NaturalKeyIndex` so `IMPORT_AND_ADD`/carve-out `IMPORT_ONLY` skip rooms whose
      normalized name already exists, reporting them as `alreadyPresent`.
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3, 17.4_
    - _Depends on: 9.1, 9.3_
  - [x] 10.2 `EstimateSectionWriter`
    - Implement `delete` for `ESTIMATE` (estimate lines tagged `ESTIMATE`); natural-key-aware add path by
      work item id; honours the Requirement 15.3 carve-out (an `ESTIMATE` row whose effective mode was
      downgraded to `IMPORT_AND_ADD` behaves exactly like that mode).
    - _Requirements: 12.1, 13.2, 15.3, 16.1, 17.2, 17.3_
    - _Depends on: 9.1, 9.3_
  - [x] 10.3 `OfferSectionWriter`
    - Implement `delete` for `OFFER` (the offer row tagged `OFFER`); `delete` is reachable only when
      `SectionActionGuard` already refused `IMPORT_AND_REPLACE`/`DELETE_IMPORTED` under Requirement 15 —
      implement the write side's unconditional refusal of `IMPORT_AND_ADD` (Requirement 17.5) in the
      writer as a defence-in-depth check in addition to the guard.
    - _Requirements: 12.1, 13.2, 16.1, 17.5_
    - _Depends on: 9.1_
  - [x] 10.4 `AnnexSectionWriter`
    - Implement `delete` for `ANNEXES` (via `AmendmentService.deleteAmendment`, tagged amendments/lines);
      natural-key-aware add path by annex number.
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3_
    - _Depends on: 9.1, 9.3_
  - [x] 10.5 `TeamSectionWriter`
    - Implement `delete` for `TEAM` (tagged `project_members`, and the imported user when it has no other
      project membership and no manual edits — left untouched otherwise); natural-key-aware add path by
      resolved user id.
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3_
    - _Depends on: 9.1, 9.3_
  - [x] 10.6 `ScheduleSectionWriter`
    - Implement `delete` for `SCHEDULE` (tagged schedule bars and assignments); natural-key-aware add
      path by work-category id (bars) and (bar, member) (assignments).
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3_
    - _Depends on: 9.1, 9.3_
  - [x] 10.7 `WorkReportsSectionWriter`
    - Implement `delete` for `WORK_REPORTS` (tagged work reports, via the existing work-report delete
      path); natural-key-aware add path by (worker, work item, period).
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3_
    - _Depends on: 9.1, 9.3_
  - [x] 10.8 `MaterialsSectionWriter`
    - Implement `delete` for `MATERIALS` (tagged `procurement_documents`, via the existing procurement
      delete path); natural-key-aware add path by (supplier, date, gross total, description).
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3_
    - _Depends on: 9.1, 9.3_
  - [x] 10.9 `PaymentsSectionWriter`
    - Implement `delete` for `PAYMENTS` (tagged payment tranches and client payments, via the existing
      payment-schedule service); natural-key-aware add path by tranche label/order.
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3_
    - _Depends on: 9.1, 9.3_
  - [x] 10.10 `DeliveriesSectionWriter`
    - Implement `delete` for `DELIVERIES` (tagged purchase requests/positions/materials, via the existing
      `PurchaseRequestService`/`PurchasePositionService` delete paths); natural-key-aware add path by
      (order reference, product/model).
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3_
    - _Depends on: 9.1, 9.3_
  - [x] 10.11 Unit tests per writer's `delete` and natural-key behaviour
    - For each writer of 10.1-10.10: a tagged-unedited record is deleted; a tagged-edited record is kept
      and reported; a natural-key match is skipped and reported as `alreadyPresent` without being
      modified.
    - _Requirements: 12.1, 13.2, 16.1, 17.2, 17.3_
    - _Depends on: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6, 10.7, 10.8, 10.9, 10.10_

- [x] 11. Checkpoint — section writers extended
  - Ensure all tests pass, ask the user if questions arise.

- [x] 12. `SectionActionGuard`, `GdriveImportActionService` and the action API
  - [x] 12.1 `SectionActionGuard`
    - `checkOfferApproved` (Requirement 15: refuses `IMPORT_AND_REPLACE`/`DELETE_IMPORTED` on
      `ESTIMATE`/`OFFER` while the offer is `APPROVED` or the project is `ACTIVE`; downgrades `ESTIMATE`
      `IMPORT_ONLY` to the `IMPORT_AND_ADD` codepath via `mode_override`; refuses every `OFFER` action
      under the same condition), `checkDependents` (Requirement 14.2, design A11: queries tagged,
      non-edited-after-import rows of every dependent section), `checkUpstream` (Requirement 14.3: every
      upstream dependency has a terminal completed row).
    - _Requirements: 14.2, 14.3, 15.1, 15.2, 15.3_
    - _Depends on: 9.1, 8.1_
  - [x] 12.2 Property tests for the guard's graph-presence rules
    - **Property 6: The dependent-data refusal fires if and only if at least one dependent section holds imported, unedited data**
    - **Validates: Requirements 14.2**
    - **Property 7: The upstream-missing refusal fires if and only if at least one upstream dependency never completed**
    - **Validates: Requirements 14.3**
  - [x] 12.3 Example tests for the approved-offer decision table
    - Every combination of the 5 modes x `{ESTIMATE, OFFER}` x `{offer APPROVED/project ACTIVE, not}`
      table of Requirement 15.
    - _Requirements: 15.1, 15.2, 15.3_
    - _Depends on: 12.1_
  - [x] 12.4 `GdriveImportActionService`
    - `start(userId, projectId, mode, sections, fileId?)` (design C2/C3): rejects `PROJECT` in
      `sections`; runs the active-job check (existing partial unique index), `SectionActionGuard` checks,
      the already-imported check for `IMPORT_ONLY` (Requirement 17.1), and the `OFFER`
      `IMPORT_AND_ADD` refusal (Requirement 17.5); resolves the source file (project's stored file or the
      given `fileId`, Requirement 11.2); creates the job + section rows restricted to `sections`; writes
      `sourceFileId`/`sourceFileName` onto the project on success; dispatches via the existing
      `GdriveImportDispatcher`.
    - Update `GdriveImportService.start` (FOR-05-04b) to also write `sourceFileId`/`sourceFileName` onto
      the project it creates.
    - _Requirements: 10.2, 10.3, 10.4, 11.1, 11.2, 11.3, 17.1, 17.5_
    - _Depends on: 12.1_
  - [x] 12.5 Unit tests for `GdriveImportActionService.start`
    - Each refusal path returns its documented coded error without creating a job row; a multi-section
      request is refused whole when any one named section would be refused individually (Requirement
      10.3); a `DELETE_IMPORTED` request with no `fileId` and no stored source file still succeeds
      (Requirement 11.4).
    - _Requirements: 10.3, 11.4_
    - _Depends on: 12.4_
  - [x] 12.6 Controller and preview endpoint
    - `POST /api/projects/{id}/import/gdrive/sections` and
      `GET /api/projects/{id}/import/gdrive/sections/preview` (design C7): the preview endpoint runs the
      same guard checks read-only and additionally computes `deletionCounts` (`toDelete`/`kept` per
      section via each writer's `delete`-planning logic without executing it) for the confirmation dialog.
    - _Requirements: 10.2, 18.2, 18.3_
    - _Depends on: 12.4_
  - [x] 12.7 Integration tests for the four modes end to end
    - Over the stub Drive/AI pipeline (docker profile fixtures): `IMPORT_ONLY`, `IMPORT_AND_ADD`,
      `IMPORT_AND_REPLACE`, `DELETE_IMPORTED` on `ROOMS` (cheapest section) through the controller; one
      dependency-refusal case (`DELETE_IMPORTED` on `ROOMS` while `ESTIMATE` still holds imported data)
      end to end.
    - _Requirements: 10.3, 10.5, 10.6, 14.2, 16.1, 16.2, 16.3_
    - _Depends on: 12.6, 10.1_

- [x] 13. Checkpoint — section-action backend complete
  - Ensure all tests pass, ask the user if questions arise.

- [x] 14. Frontend: admin script catalog
  - [x] 14.1 Script catalog API client
    - `features/ai-settings/ai-settings-api.ts` (or a sibling module) gains `fetchGdriveScripts`,
      `deactivateGdriveScript`.
    - _Requirements: 7.1, 7.2_
    - _Depends on: 5.2_
  - [x] 14.2 "Import scripts" tab on `AiSettingsPage`
    - A new tab/section listing versions grouped by group code (version, origin, status, success/failure
      counts, last-success/last-failure timestamps, a read-only source viewer, a Deactivate button per
      `ACTIVE` row that is disabled with an explanation when it is the group's last `ACTIVE` version).
    - _Requirements: 7.1, 7.2, 7.3, 19.2_
    - _Depends on: 14.1_
  - [x] 14.3 Vitest for the script catalog tab
    - Renders versions grouped by group; Deactivate disabled on the last active version; PL/RU key
      parity for the new `gdriveImport.scriptCatalog.*` keys.
    - _Requirements: 19.2_
    - _Depends on: 14.2_

- [x] 15. Frontend: per-section actions menu and confirmation
  - [x] 15.1 Section-action API client and hooks
    - `features/gdrive-import/api/hooks.ts` gains `useSectionActionPreview`, `useStartSectionAction`,
      calling the endpoints of design C7; reuses `useCurrentGdriveImport`/`useGdriveImportReport`
      unchanged for progress/report.
    - _Requirements: 10.2, 18.4_
    - _Depends on: 12.6_
  - [x] 15.2 `SectionActionsMenu`
    - Per-section overflow menu (reachable from `GdriveImportProgressPanel`'s row and from a new project
      "Import" workspace-tab entry) listing the four actions; each item reads
      `useSectionActionPreview` and is disabled with the backend's refusal reason when blocked.
    - _Requirements: 10.1, 18.1_
    - _Depends on: 15.1_
  - [x] 15.3 `SectionActionConfirmDialog`
    - Shows `deletionCounts` (per entity type) and the kept-edited-record count from the preview before
      calling `useStartSectionAction`; names blocking dependent sections instead of letting the user
      submit a refused request; offers picking a different file through the existing `DriveFileBrowser`.
    - _Requirements: 11.3, 13.3, 18.2, 18.3_
    - _Depends on: 15.1_
  - [x] 15.4 i18n keys
    - `gdriveImport.action.*` and `gdriveImport.scriptCatalog.*` key groups added to both `pl.json` and
      `ru.json` with the same key set (menu labels, confirm dialog text, blocked-action explanations,
      kept/already-present/blocked report codes of Requirements 8, 13, 16, 17).
    - _Requirements: 19.1, 19.2, 19.3_
    - _Depends on: 15.2, 15.3, 14.2_
  - [x] 15.5 Vitest for the actions menu and confirmation dialog
    - Menu items disabled per preview response; confirmation dialog shows counts and blocking sections;
      PL/RU key parity for `gdriveImport.action.*`.
    - _Requirements: 18.1, 18.2, 18.3, 19.1_
    - _Depends on: 15.2, 15.3, 15.4_

- [x] 16. Final checkpoint — ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [x] 17. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard
    (feature grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group,
    MD report template). API scenarios for the script-catalog endpoints and the section-action job
    endpoints against the Dockerized stack (stub Drive and stub AI); UI scenarios for the per-section
    actions menu and confirmation dialogs run by the browser engine. A regression group covering the
    FOR-05-04b initial-import scenarios that must keep passing unchanged. Result artifacts are MD
    reports with tables.
  - _Requirements: 20.1, 20.2_
  - _Depends on: 16_

- [x] 18. Second increment: foundations (Requirements 22.3, 23.1, 24.6, 27.7, 31)
  - [x] 18.1 Liquibase changeset 422, entities and status enums
    - Next free changeset after 421 (re-check `ls database_files/changesets | sort -n | tail` before
      numbering), registered last in `changelog.xml`, `tableExists`/`columnExists`/`onFail="MARK_RAN"` guarded:
      table `gdrive_import_decisions` (generic over the decision code: `unit` `MONEY`/`AREA`, `chosen_value`) with its partial unique index; columns `import_project_status`,
      `project_status_source`, `status_signals`, `import_reference_date`, `decision_requested_at` on
      `gdrive_import_jobs`; rebuild `uq_gdrive_import_jobs_active_project` to include `'AWAITING_DECISION'`
      (guarded by a `sqlCheck` on the index definition).
    - `DecisionEntity`, `DecisionStatus`, `DecisionDao`; new fields on `GdriveImportJobEntity`;
      `AWAITING_DECISION` in `GdriveImportStatus` (non-terminal, in `ACTIVE`; new `IN_PROCESS` list),
      `GdriveImportSectionStatus` (non-terminal) and `GdriveImportSectionStage`; `OPEN` guard of
      `GdriveImportJobDao.terminateIfAllSectionsTerminal` includes the new section status.
    - Test: migration test (new table, columns, index definition); `DatasetCoverageTest` unchanged (no ABAC
      resource for the decisions table, design G2); existing status-enum tests updated.
    - _Requirements: 24.6, 24.7, 24.8, 25.1, 27.6, 27.7_
    - _Depends on: none_
  - [x] 18.2 Configuration properties, bands and sweep switch
    - `GdriveImportProperties`: `toleranceMoneyMinor` (10.00), `toleranceQuantityMinor` (0.10),
      `roomTypeAiEnabled` (true), `roomTypeMinConfidence` (0.7), `decisionTimeout` (7d), `decisionAuto`
      (false), `zone` (`Europe/Warsaw`); compact-constructor validation that a minor band is not below its base
      tolerance; defaults in `application.yml`; `Tolerances(money, quantity, moneyMinor, quantityMinor)` with
      `band(diff, unit)` returning `PASS`/`MINOR`/`MAJOR` and a two-argument constructor that keeps today's
      behaviour (minor band equals base tolerance).
    - _Requirements: 22.5, 23.1, 24.7, 25.9, 27.7_
    - _Depends on: none_
  - [x] 18.3 Report, problem and checkpoint catalogs; `NOT_APPLICABLE`
    - `ReportCodes`: `roomTypeDetected`, `validatorMinorDeviation`, `estimateTotalDecided`,
      `projectStatusAmbiguous`, `projectStatusUndetected`, `annexSkippedDraftProject`,
      `paymentSkippedDraftProject`, `workerLineFuzzyMatched`, `workerLineStageConflict`,
      `workerLineOverAssigned`, `workReportsNotCreatedDraft`, `workReportDeferredStage`, `floorAreaDecided`
      (added to `ALL`).
      `ProblemCatalog`: severity `INFO` for `roomTypeDetected`, `workReportsNotCreatedDraft`,
      `workReportDeferredStage`, `moneyDecisionApplied`, `areaDecisionApplied`; actions for the warning codes. `CheckpointCatalog`:
      `roomTypesResolved`, `projectStatusDetected`, `workerLinesMatchConfidence`; money-kind evaluation uses
      `Tolerances.band` (`PASSED`/`WARNED`/`FAILED`); `Checkpoint.Result.NOT_APPLICABLE` accepted by `evaluate`.
      `ReviewBuilder`: `NOT_APPLICABLE` excluded from `checkpointsTotal` and from the verdict;
      `ReviewInput` gains the job's resolved decisions; `moneyDecisionApplied` and `areaDecisionApplied` are
      emitted as `INFO` problems.
    - _Requirements: 21.7, 23.3, 23.4, 25.6, 25.10, 28.6, 31.1, 31.2_
    - _Depends on: 18.2_
  - [x] 18.4 Property test for `NOT_APPLICABLE` neutrality
    - **Property 13: NOT_APPLICABLE checkpoints do not change the score or the verdict**
    - **Validates: Requirements 28.6**
    - _Depends on: 18.3_
  - [x] 18.5 Property test for the banding function
    - **Property 9: Deviation classification partitions the differences and is monotone**
    - **Validates: Requirements 23.1, 23.4**
    - _Depends on: 18.2_

- [x] 19. Room-type detection by name (Requirements 21, 22)
  - [x] 19.1 AI feature registration
    - `AiFeatureCode.GDRIVE_IMPORT_ROOM_TYPE`; `AiFeatureCatalog` definition (Russian and Polish names and
      descriptions, `testable=false`, `estimate.llm().model()`, `endpoint(estimate)`, sort order 110);
      `GdriveImportPrompts.roomTypeSystem()` and classpath prompt `gdrive-import/room-type-system-prompt.md`.
      No liquibase seed (workspace rule `ai-feature-config`).
    - Test: catalog test that the feature is registered and the startup seeder inserts its row.
    - _Requirements: 22.1, 22.2, 22.3_
    - _Depends on: none_
  - [x] 19.2 `RoomTypeDetector` and its implementations
    - `RoomTypeDetector`, `GeminiRoomTypeDetector` (one batch call, model and instruction through
      `AiRuntimeConfig`, defensive JSON parsing, no logging of names or answers), `StubRoomTypeDetector`
      (`RoomTypeNameMatcher` result at confidence 0.9), `DisabledRoomTypeDetector`, and
      `RoomTypeDetectorConfig` choosing by `ai-stub`, `enabled`, `room-type-ai-enabled`.
    - _Requirements: 21.2, 21.3, 21.9, 22.4, 22.5, 22.6_
    - _Depends on: 19.1, 18.2_
  - [x] 19.3 `RoomTypeNameMatcher` and `RoomTypeAssigner`
    - Pure rule-based matcher (similarity >= 0.8, unique best, margin >= 0.15) and the assigner implementing
      exact resolver → validated detector answer → rule → neutral type.
    - _Requirements: 21.1, 21.4, 21.5, 21.6, 21.11_
    - _Depends on: none_
  - [x] 19.4 Property test for room-type assignment
    - **Property 8: Room-type assignment always lands in the catalogue and never overrides an exact match**
    - **Validates: Requirements 21.1, 21.4, 21.5, 21.6, 21.11**
    - _Depends on: 19.3_
  - [x] 19.5 Integrate into `RoomsSectionWriter`
    - Pre-pass in `parse`: catalogue read once, names of rooms to create (not `alreadyPresent`), one detector
      call, `Plan` carries the assignment map; `writeUnit` uses it (no per-room `findAll`, no model call);
      `roomTypeDetected` entries; checkpoint `roomTypesResolved`; `floorAreaMatches` uses the band.
    - _Requirements: 21.1, 21.2, 21.6, 21.7, 21.8, 21.9, 21.10, 23.4_
    - _Depends on: 19.2, 19.3, 18.3_
  - [x] 19.6 Unit tests for the writer integration
    - Counting fake detector (one call per run, only unresolved names), a throwing detector (section still
      completes), `alreadyPresent` rooms not sent, an answer with an unknown code ignored.
    - _Requirements: 21.2, 21.9, 21.10_
    - _Depends on: 19.5_

- [x] 20. Minor deviations and the decision outcomes of the parse (Requirements 23, 24.1, 24.12)
  - [x] 20.1 Banded validators and minor-deviation entries
    - `ValidationResult.banded(...)`; the eight validators of design F2 return `WARN`/`minorDeviation` inside
      the minor band and `FAIL` above it (`workerQtyVsProgress` untouched); `SectionContext.recordValidators`
      writes one `validatorMinorDeviation` entry per mismatch of a `minorDeviation` result (sheet from a small
      validator-to-sheet map); `MaterialsSectionWriter` checkpoints use the band. Update the existing validator
      and checkpoint tests whose expectations sit between the base tolerance and the minor band.
    - _Requirements: 23.1, 23.2, 23.3, 23.4, 23.7_
    - _Depends on: 18.2, 18.3_
  - [x] 20.2 Unit tests for the bands
    - Each validator with a difference in each band; `ReviewBuilder` gives `SUCCESS_WITH_WARNINGS` for one
      `validatorMinorDeviation` entry and nothing else.
    - _Requirements: 23.2, 23.3_
    - _Depends on: 20.1_
  - [x] 20.3 Decision outcome in `SheetParseOrchestrator`
    - `DecisionRequest`; `ParseOutcome.decision` (empty for every existing construction); the branches of design
      F4 for `OFERTA` (`ESTIMATE_TOTAL`) and `WYMIARY` (`FLOOR_AREA`); the `categoryOnly` rule (Requirement
      23.6); essential groups otherwise unchanged.
    - _Requirements: 23.5, 23.6, 24.1, 24.12_
    - _Depends on: 20.1_
  - [x] 20.4 Unit tests for the orchestrator branches
    - Total fails after re-parse gives a decision; categories alone fail with the total tying gives an accepted
      parse with a warning; a structural failure still throws; `WYMIARY` above the band after the re-parse gives a
      `FLOOR_AREA` decision (and a `WYMIARY` structural failure or a second failing validator still throws);
      the script-catalog attempt loop is unaffected.
    - _Requirements: 23.5, 23.6, 24.1, 24.12_
    - _Depends on: 20.3_

- [x] 21. Decision pause, answer and resume for `ESTIMATE_TOTAL` and `FLOOR_AREA` (Requirements 24, 25)
  - [x] 21.1 `DecisionCandidates`, `ReferenceTotal` and `ReferenceFloorArea`
    - Pure candidate builders: `buildEstimateTotal` (four sources, merge within the base tolerance, recommended
      rule) and `buildFloorArea` (`WYMIARY_SHEET_TOTAL`, `WYMIARY_ROOMS_SUM`, merge within the base quantity
      tolerance, recommended `WYMIARY_ROOMS_SUM`); the reference-total and reference-floor-area readers.
    - _Requirements: 24.3, 24.4, 24.14, 25.5, 25.10_
    - _Depends on: 18.2_
  - [x] 21.2 Property tests for candidates and application
    - **Property 10: Decision candidates come from the parsed figures, are distinct, and include the recommendation**
    - **Validates: Requirements 24.3, 24.4, 24.14**
    - **Property 11: Applying a decision changes the reference figure only**
    - **Validates: Requirements 25.5, 25.10, 25.11**
    - _Depends on: 21.1_
  - [x] 21.3 `GdriveImportDecisionService` and `DecisionRequiredException`
    - Generic over the decision code and unit: `raise`, `resolve` (validations of Requirement 25.2,
      status-conditional update, reset of the section that raised the decision to `WAITING`, job to `RUNNING`,
      dispatch after commit), `resolvedFor`, `expire`, `decision-auto`; two pending decisions per job allowed
      (one per code).
    - Test: an assertion that no ABAC resource or `resources` seed is added for the decisions table.
    - _Requirements: 24.8, 24.15, 25.2, 25.3, 25.4, 25.7, 25.9_
    - _Depends on: 18.1, 21.1_
  - [x] 21.4 `precheck`, pause in `SectionTask`, `EstimateSectionWriter` and `RoomsSectionWriter` hooks
    - `SectionWriter.precheck` (default no-op) called before the delete step; `SectionContext.parseOwnOutcome`;
      `SectionTask` catches `DecisionRequiredException` (raise, `store.awaitDecision`, no `finish`);
      `GdriveImportSectionStore.awaitDecision`; `EstimateSectionWriter.precheck` and `parse` read the resolved
      decision and keep the chosen amount in the `Plan`; `RoomsSectionWriter.precheck` and `parse` do the same for
      `FLOOR_AREA` (rooms parsed before the delete step of `IMPORT_AND_REPLACE`, chosen area kept in the `Plan`).
    - _Requirements: 24.2, 24.9, 24.10, 24.13_
    - _Depends on: 20.3, 21.3_
  - [x] 21.5 Coordinator pause, terminator, cancel and sweep
    - `GdriveImportJobTerminator.pauseIfAwaitingDecision`, `cancel` expires pending decisions and ends
      `AWAITING_DECISION` sections as `CANCELLED`; the coordinator calls the pause check after `schedule`;
      `GdriveImportSweepService` uses `IN_PROCESS` for the restart and job-timeout sweeps and adds the
      decision-timeout sweep (`error.gdriveImport.decisionTimeout`).
    - _Requirements: 24.5, 24.6, 24.7, 24.15, 25.7_
    - _Depends on: 21.4_
  - [x] 21.6 Decision endpoint and DTO fields
    - `GdriveImportDecisionController` (`PROJECTS` `UPDATE`); `pendingDecisions[]` and `resolvedDecisions[]` on
      `GdriveImportJobDto` (so `current` and `report` carry them); error codes of Requirement 31.3.
    - _Requirements: 25.1, 25.2, 31.3_
    - _Depends on: 21.3, 21.5_
  - [x] 21.7 Apply the chosen sum and the chosen area (no rescaling)
    - `EstimateSectionWriter.checkpoints`: reference total as `expected`, `estimateTotalDecided`, minor band;
      `recordValidators` writes `decidedByUser`; `AnnexSectionWriter`, `PaymentsSectionWriter` and
      `MaterialsSectionWriter` read `ReferenceTotal` where they compare with the `Suma` figure.
    - `RoomsSectionWriter.checkpoints`: `ReferenceFloorArea` as `expected` of `floorAreaMatches`,
      `floorAreaDecided`, minor band; `recordValidators` writes `wymiaryFloorSum` as `decidedByUser`. No writer
      receives a reference figure as input to a quantity, price, room or area; the remaining difference is
      carried in the entries and checkpoint params the review reads.
    - _Requirements: 25.5, 25.6, 25.10, 25.11, 23.4_
    - _Depends on: 21.4, 22.4, 20.1_
  - [x] 21.8 Unit and integration tests for the pause
    - Service (invalid choice, second and concurrent submissions, wrong project); coordinator with a fake store
      (`ESTIMATE` paused, `TEAM` and `MATERIALS` still run, dependents `WAITING`, job paused, resume completes);
      sweep (timeout; restart leaves a paused job); end to end through the controller with a money-total
      conflict workbook and one with a floor-area conflict (an assertion that lines, prices and rooms equal a
      run without a decision and that the difference is reported), including a context rebuild between pause
      and answer, two sequential pauses (`FLOOR_AREA` then `ESTIMATE_TOTAL`), and an `IMPORT_AND_REPLACE` of
      `ESTIMATE` and of `ROOMS` that deletes nothing before the answer.
    - _Requirements: 24.1, 24.2, 24.5, 24.6, 24.7, 24.10, 24.12, 24.13, 24.15, 25.2, 25.3, 25.4, 25.5, 25.10, 25.11_
    - _Depends on: 21.6, 21.7_

- [x] 22. Project status detection and status-dependent sections (Requirements 27, 28)
  - [x] 22.1 `ProjectStatusDetector` and `StatusSignalReader`
    - Pure heuristic detector (no AI call) and the signal definitions of design H1 over the real parse model
      fields (confirm the field names against the parse model first): strong S1 progress, S2 money received,
      S3 active annex, S4 purchases made, S5 deliveries received; weak W1 schedule exists, W2 workers assigned,
      W3 estimate approved, W4 dated payment; the combination table (`ACTIVE` for one strong or two weak signals;
      one weak signal gives `DRAFT` with `projectStatusAmbiguous`; no signal with a readable group gives `DRAFT`;
      nothing readable gives `DRAFT` with `projectStatusUndetected`); a user override always wins.
    - _Requirements: 27.3, 27.4, 27.5, 27.8_
    - _Depends on: none_
  - [x] 22.2 Property test for detection
    - **Property 12: Status detection is deterministic, monotone in the signals, and an override always wins**
    - **Validates: Requirements 27.2, 27.4, 27.5**
    - _Depends on: 22.1_
  - [x] 22.3 Start request, job fields, `PROJECT` section and status resolver
    - `GdriveImportService.start` accepts `projectStatus`, stores the override and `import_reference_date`;
      `GdriveImportActionService.start` stores the reference date; `ProjectSectionWriter` runs the detection,
      stores it on the job, adds the checkpoint `projectStatusDetected` and the ambiguity entries;
      `ImportProjectStatusResolver` (design H2); `GdriveImportJobDto` and the start request DTO updated.
    - _Requirements: 27.1, 27.2, 27.6, 27.7, 27.9_
    - _Depends on: 18.1, 22.1_
  - [x] 22.4 Sections by status and the draft guard
    - `OfferSectionWriter`, `AnnexSectionWriter`, `PaymentsSectionWriter` per design H3. `PAYMENTS` for a
      `DRAFT` import: import the section (client payment tranches and client payments) when the source has a
      planned payment (`amounts.total > 0` or `planPct > 0`) or a payment marked as paid (`paid` is a set flag or an amount above zero); skip
      with zero units and `paymentSkippedDraftProject` (`reason=noPlannedOrPaid`) when it has neither. Check
      the draft-state constraints of `PaymentScheduleService` and the `ProjectStatus` guards on client payments
      for a project without an approved offer and make the write succeed under them; record any unavoidable
      deviation from the product rule in the task notes and raise it to the user; `NOT_APPLICABLE` checkpoints; `SectionActionGuard.checkDraftProject`,
      `error.gdriveImportAction.projectDraft`, preview integration; `floorAreaMatches`-style money checkpoints
      of `ANNEXES` and `PAYMENTS` use the band.
    - _Requirements: 23.4, 28.1, 28.2, 28.3, 28.4, 28.5, 28.6, 28.7, 28.8, 28.9_
    - _Depends on: 22.3, 18.3_
  - [x] 22.5 Unit tests for the status behaviour
    - Offer, annex and payment outcomes for `DRAFT` and `ACTIVE` (including `DRAFT` payments with planned rows only, with paid rows only, and with neither); legacy job (`NULL` status) reads `ACTIVE`;
      the Requirement 15 decision table is unchanged and a draft import is outside it; the draft guard.
    - _Requirements: 27.9, 28.1, 28.2, 28.3, 28.4, 28.7, 28.8_
    - _Depends on: 22.4_

- [x] 23. Stage resolver and worker line matching (Requirement 29)
  - [x] 23.1 `WorkerLineStageResolver`
    - Pure resolver, `NameIndex` (token-sorted Levenshtein similarity), `Placement`, `Confidence`, the closed
      set of unmatched reasons.
    - _Requirements: 29.2, 29.3, 29.4, 29.6, 29.7, 29.9_
    - _Depends on: none_
  - [x] 23.2 Property test for placement
    - **Property 14: Every worker line is placed once or reported unmatched with a reason**
    - **Validates: Requirements 29.2, 29.3, 29.4, 29.6, 29.7, 29.9**
    - _Depends on: 23.1_
  - [x] 23.3 Use the resolver in `TEAM`, `SCHEDULE` and `WORK_REPORTS`
    - `TeamSectionWriter` derives member categories with it; `ScheduleSectionWriter.writeLine` places lines
      with it, reports `workerLineFuzzyMatched`, `workerLineStageConflict`, `workerLineOverAssigned`, the new
      unmatched reasons and the checkpoint `workerLinesMatchConfidence`; `WorkReportsSectionWriter` takes the
      work and stage from it (the period rule itself is task 24.1).
    - _Requirements: 29.1, 29.5, 29.6, 29.7, 29.8_
    - _Depends on: 23.1, 18.3_
  - [x] 23.4 Unit tests for the three sections
    - A line whose Oferta category and catalogue category differ; a fuzzy match; an ambiguous name; a stage
      without dates; the member category agreeing between `TEAM` and `SCHEDULE`.
    - _Requirements: 29.2, 29.3, 29.4, 29.5, 29.7_
    - _Depends on: 23.3_

- [x] 24. Work reports by status and stage dates (Requirement 30)
  - [x] 24.1 `ReportDecision` and `WorkReportsSectionWriter`
    - `ReportDecision.of`; units only for `CREATE` lines, report entries for the others (design I3); period =
      stage dates; reference date from the job; `clipPeriod` removed; `quantitiesVsProgress` and
      `progressWithoutWorker` restricted to past-stage works with `NOT_APPLICABLE` otherwise; natural key, tag
      and delete/replace behaviour of Requirements 12-17 unchanged.
    - _Requirements: 30.1, 30.2, 30.3, 30.4, 30.5, 30.6, 30.7, 30.8, 30.9_
    - _Depends on: 22.3, 23.3_
  - [x] 24.2 Property test for report eligibility and idempotency
    - **Property 15: A work report is created exactly for an active import and a past stage, with the stage period**
    - **Validates: Requirements 30.1, 30.2, 30.3, 30.4, 30.5, 30.7, 30.8**
    - _Depends on: 24.1_
  - [x] 24.3 Unit and integration tests
    - `DRAFT` (no reports), `ACTIVE` with a past, a running and a future stage, an undated stage, a rerun with
      `IMPORT_AND_ADD` after time passed (catch-up creates only the newly past stages), `IMPORT_AND_REPLACE`
      with a kept edited report, tags on created rows only.
    - _Requirements: 30.1, 30.2, 30.4, 30.5, 30.7, 30.8_
    - _Depends on: 24.1_

- [x] 25. Checkpoint — second increment backend complete
  - Ensure all tests pass, ask the user if questions arise.

- [x] 26. Frontend: decision, status selector, new statuses (Requirements 26, 27.2, 28.6, 31)
  - [x] 26.1 Types, API and hooks
    - `types.ts` additions of design J (decision `unit`, candidate `value`, `chosenValue`); `submitGdriveDecision`,
      `useSubmitGdriveDecision`; `projectStatus` in the start input.
    - _Requirements: 25.1, 25.2, 27.2, 31.2_
    - _Depends on: 25_
  - [x] 26.2 Decision dialog, banner, progress panel, lock
    - `GdriveImportDecisionDialog` for both codes (money and m² values, recommended preselected, "no line, price
      or room is changed" note, confirm, read-only without update permission; one dialog per pending decision);
      banner and panel for `AWAITING_DECISION`; `useImportLock` and `useImportSectionRefresh` treat the status
      as active.
    - _Requirements: 26.1, 26.2, 26.3, 26.4, 26.5_
    - _Depends on: 26.1_
  - [x] 26.3 Status selector and report dialog
    - `GdriveImportStep` Auto/Draft/Active selector; `GdriveImportReportDialog` resolved decision block,
      `INFO` styling, `NOT_APPLICABLE` chip excluded from the checkpoint ratio.
    - _Requirements: 26.6, 27.2, 28.6_
    - _Depends on: 26.1_
  - [x] 26.4 i18n keys
    - `pl.json` and `ru.json` with the same key set for every new code, status, dialog and wizard text of
      Requirement 31.4.
    - _Requirements: 26.7, 31.4_
    - _Depends on: 26.2, 26.3_
  - [x] 26.5 Vitest
    - Decision dialog (money and floor-area variants), banner and panel in `AWAITING_DECISION`, status selector, report dialog with
      `NOT_APPLICABLE` and `INFO`, PL/RU key parity.
    - _Requirements: 26.1, 26.2, 26.3, 26.4, 26.6, 26.7, 27.2_
    - _Depends on: 26.4_

- [x] 27. Final checkpoint — second increment complete
  - Ensure all tests pass, ask the user if questions arise.

- [x] 28. Extend test-cases.md
  - Extend the existing Russian `test-cases.md` per `.kiro/steering/test-cases.md` (Requirement 32): API
    scenarios for the decision endpoint (money total and floor area, including the pause of `ROOMS`), the status
    override and the detected status with the signal combinations, the minor-deviation downgrade, the no-rescale
    display of the remaining discrepancy, the payments import rule for a `DRAFT` project, room-type detection
    with the stub detector and the work-report rules for `DRAFT` and `ACTIVE`; UI scenarios
    for the decision dialog, the paused banner and the wizard selector; the extra workbook fixtures; the
    regression group extended with the amended FOR-05-04b behaviours; the report template.
  - _Requirements: 32.1, 32.2_
  - _Depends on: 27_

## Notes

- Task 17 (the first test-cases task) stays checked; task 28 extends the same file for Requirements 21-31.
- Tasks 18-28 are the second increment. Tasks 1-17 are implemented and are not reopened; the increment amends
  behaviour of `SheetParseOrchestrator`, `OfferSectionWriter`, `WorkReportsSectionWriter`, `ReviewBuilder` and
  the coordinator, so the tests of those classes are updated inside the task that changes them.
- Open questions of the second increment are all resolved (section "Open Questions" at the end of
  `design.md`): the floor-area decision, the heuristic-only status detection with its signal rules, the
  payments rule for a draft, the no-rescale display, absolute minor bands and no report for a running stage.
- Tasks marked with `*` are optional and can be skipped for faster MVP.
- Each task references specific requirements for traceability.
- Checkpoints ensure incremental validation at the boundary between the two feature areas and before the
  frontend work begins.
- Property tests validate the seven universal correctness properties of `design.md`; unit and integration
  tests validate everything else (decision tables, writer-specific examples, end-to-end pipeline runs).

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "2.3", "3.1", "7.1", "9.3"] },
    { "id": 1, "tasks": ["1.2", "2.1", "3.2", "3.3", "8.1", "7.2"] },
    { "id": 2, "tasks": ["1.3", "2.2", "3.4", "4.1", "8.2", "7.3"] },
    { "id": 3, "tasks": ["4.2", "8.3", "9.1"] },
    { "id": 4, "tasks": ["4.3", "5.1", "5.2", "9.2", "9.4", "12.1"] },
    { "id": 5, "tasks": ["5.3", "10.1", "10.2", "10.3", "10.4", "10.5", "10.6", "10.7", "10.8", "10.9", "10.10", "12.2", "12.3"] },
    { "id": 6, "tasks": ["6", "10.11"] },
    { "id": 7, "tasks": ["12.4"] },
    { "id": 8, "tasks": ["12.5", "12.6"] },
    { "id": 9, "tasks": ["12.7", "14.1", "15.1"] },
    { "id": 10, "tasks": ["11", "14.2", "15.2", "15.3"] },
    { "id": 11, "tasks": ["13", "14.3", "15.4"] },
    { "id": 12, "tasks": ["15.5"] },
    { "id": 13, "tasks": ["16"] },
    { "id": 14, "tasks": ["17"] },
    { "id": 15, "tasks": ["18.1", "18.2", "19.1", "19.3", "22.1", "23.1"] },
    { "id": 16, "tasks": ["18.3", "18.5", "19.2", "19.4", "21.1", "22.2", "22.3", "23.2"] },
    { "id": 17, "tasks": ["18.4", "19.5", "20.1", "21.2", "21.3", "22.4", "23.3"] },
    { "id": 18, "tasks": ["19.6", "20.2", "20.3", "22.5", "23.4", "24.1"] },
    { "id": 19, "tasks": ["20.4", "21.4", "24.2", "24.3"] },
    { "id": 20, "tasks": ["21.5", "21.7"] },
    { "id": 21, "tasks": ["21.6"] },
    { "id": 22, "tasks": ["21.8"] },
    { "id": 23, "tasks": ["25"] },
    { "id": 24, "tasks": ["26.1"] },
    { "id": 25, "tasks": ["26.2", "26.3"] },
    { "id": 26, "tasks": ["26.4"] },
    { "id": 27, "tasks": ["26.5"] },
    { "id": 28, "tasks": ["27"] },
    { "id": 29, "tasks": ["28"] }
  ]
}
```
