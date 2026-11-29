# Implementation Plan — FOR-05-10c Gantt Room Assignments
Tasks are ordered so data model and pure helpers land before services, services before the frontend.
Changeset numbers are written `NNN` (next free number at implementation time; highest today is `279`),
consecutive changesets `NNN`, `NNN+1`, `NNN+2`. Run only the affected test classes per
`.kiro/steering/test-execution-rules.md` (`--tests` filters, results to `/tmp/for-05-10c-test.log` and the JUnit XML).
- [ ] 1. Data model, derivation and migration
  - [ ] 1.1 Changeset `NNN-create-project-schedule-assignments.xml`: table, FKs (schedule CASCADE, member CASCADE,
    work item RESTRICT, room CASCADE), CHECKs, unique `(schedule_id, work_item_id, room_id)`, indexes; idempotent
    precondition; register last in `changelog.xml`.
    - _Requirements: 1.1, 1.2, 1.3, 1.6, 12.1_
  - [ ] 1.2 Changeset `NNN+1-alter-project-schedules-assignment-settings.xml`: add `daily_output_per_worker`,
    `skip_weekends`, `skip_holidays`, `assignments_adopted` with `columnExists` preconditions; existing rows get
    `false` flags; register after `NNN`.
    - _Requirements: 2.2, 4.2, 12.1, 12.2_
  - [ ] 1.3 JPA: `ProjectScheduleAssignmentEntity`, `ProjectScheduleAssignmentDao` (`findAssignedKeys`,
    `existsByScheduleProjectId`, member/work-item queries), `ProjectScheduleEntity` new columns + `assignments`
    list; new schedules default flags `true`/adopted `true`. `getDiagnostics` + `compileJava`.
    - _Requirements: 1.1, 1.2, 2.2, 4.2_
  - [ ] 1.4 `NaturalCodeComparator` (pure) with unit tests and property test P1 (numeric-segment order, `2.3 < 2.12`,
    prefix first, null last).
    - _Requirements: 3.1, 15.1, 15.2_
  - [ ] 1.5 `AssignmentBarAggregator` (Category_Bars with Calendar_Span + Segments, Work_Bars) and writing derived
    bars through the existing bar upsert helper; unit tests.
    - _Requirements: 5.1, 5.2, 5.6, 15.1_
  - [ ] 1.6 `ScheduleAssignmentService.adoptIfNeeded` (legacy bars → assignments, pessimistic lock, idempotent, no
    version bump) called from `getView` and writes; unit + `ScheduleAdoptionIntegrationTest`.
    - _Requirements: 12.2, 12.3, 12.4, 12.5_
- [ ] 2. Room-level auto-plan and daily output
  - [ ] 2.1 `RoomWorkDerivation` + `RoomValueCalculator` (value per `(workItem, room)`, `halfDays` with ceil, min 1);
    unit tests incl. several lines for one work item.
    - _Requirements: 2.1, 15.1_
  - [ ] 2.2 `RoomAllocator` (single worker, LPT multi-worker, load carry-over, uncovered → unassigned); unit tests +
    property tests P2 (one worker per room, total, deterministic) and P4 (balance bound).
    - _Requirements: 1.4, 3.4, 3.5, 3.7, 3.8, 15.2_
  - [ ] 2.3 `AssignmentLayout` (per-worker sequential placement in code/room order, horizon check) with calendar
    abstraction (identity calendar first); unit tests + property test P3 (sequential, non-overlap, natural order).
    - _Requirements: 3.2, 3.3, 3.6, 3.9, 15.2_
  - [ ] 2.4 Rewrite `ProjectScheduleService.autoCreate`: new request flags, allocation + layout, replace assignments,
    virtual null-member bars for uncovered categories via `WorkerScheduleLayout`, regenerate Category_Bars, store
    flags, version bump, audit; extend `ScheduleView` build is task 4.1. `ScheduleAssignmentAutoCreateIntegrationTest`.
    - _Requirements: 3.1–3.10, 4.2, 4.8, 13.3_
  - [ ] 2.5 `ScheduleAssignmentService.updateSettings` + `PUT /api/project-schedules/settings` + new
    `ScheduleAssignmentController` skeleton (class `@PermissionResource("WORK_SCHEDULE")`, handler
    `@PermissionOperation`); validation `error.schedule.dailyOutput.invalid`; recompute + repack; default from
    `ScheduleProperties`; update `application.yml` comment (no longer "no per-project override").
    - _Requirements: 2.2–2.6, 13.1_
- [ ] 3. Working calendar
  - [ ] 3.1 `PolishHolidays` + `WorkingCalendar` (backend port of `polishHolidays.ts`, half-day mapping, segments);
    shared vector file `src/test/resources/calendar/polish-holidays-vectors.json` (2024–2032); unit tests and
    property test P5 (no working half-day on a skipped day; flags false = identity).
    - _Requirements: 4.3, 4.4, 4.6, 4.7, 4.10, 15.2_
  - [ ] 3.2 Frontend vector test for `lib/polishHolidays.ts` using the same JSON (copied into
    `lib/__tests__/`), plus a check that both copies are identical.
    - _Requirements: 4.5_
  - [ ] 3.3 Wire `WorkingCalendar` into `AssignmentLayout` and `AssignmentBarAggregator`; layout tests with
    weekends/holidays (Christmas, Easter Monday, 2025-12-24).
    - _Requirements: 4.6, 4.7, 4.9, 5.4_
- [ ] 4. Views and room summary
  - [ ] 4.1 Extend `ScheduleView` (`settings`, `bars[].segments/roomCount/assignedValue`, `workBars`, `unassigned`),
    mapper and money gate; keep existing fields; `ProjectScheduleService.getView` calls adoption.
    - _Requirements: 2.3, 5.3, 5.5, 5.6, 6.5_
  - [ ] 4.2 `ScheduleRoomSummaryService` + `GET /api/project-schedules/assignments/rooms` (sorting, dates via
    `WorkingCalendar`, money gate); unit + integration test.
    - _Requirements: 6.1–6.5_
  - [ ] 4.3 Frontend `types.ts`, `scheduleApi.ts`, hooks, `queryKeys.ts` for settings, summary, assign, unassign.
    - _Requirements: 5.3, 6.2, 7.4_
  - [ ] 4.4 `GanttGrid` / `GanttRow` view-mode toggle, expanded work-item rows, `GanttBar` segments with gap
    connectors, "unassigned" marker, derived-bar drag/resize rules; component tests.
    - _Requirements: 5.1, 5.2, 5.4, 5.5, 7.9_
  - [ ] 4.5 `RoomSummaryDialog` opened from bar click; component test.
    - _Requirements: 6.1, 6.3, 6.4, 6.5_
  - [ ] 4.6 `AutoCreateDialog` calendar checkboxes (prefilled, disabled without start date) and
    `DailyOutputSetting` in `ScheduleToolbar` (UPDATE only, confirm, reset); component tests.
    - _Requirements: 2.3, 2.4, 4.1, 4.2_
- [ ] 5. Manual assignment
  - [ ] 5.1 `ScheduleAssignmentService.assign` / `unassign` + endpoints (category / work item scope, optional
    rooms, conflict 409 + `confirmReassign`, owner repack, append-after-load, version check, audit);
    `ScheduleAssignmentApiIntegrationTest`.
    - _Requirements: 7.1–7.8, 7.10, 13.3_
  - [ ] 5.2 `ProjectScheduleService.saveBars` shift semantics for derived bars (reject duration change with
    `error.schedule.bar.derived`, cascade on the member's later assignments); tests.
    - _Requirements: 7.9_
  - [ ] 5.3 `AssignWorkerDialog` (scope by origin, covering workers only, room multi-select, conflict confirm
    step, unassign action); component tests.
    - _Requirements: 7.1–7.4, 7.8_
  - [ ] 5.4 Plan/actual entry point: `hasUnassigned` on the category row (backend `PlanActualService`), "Assign
    performer" link in `CategoryDrillDown` (UPDATE only) → schedule `?assignCategory=<id>` handled by `ScheduleTab`;
    plan/actual stays read-only; tests.
    - _Requirements: 10.2, 10.4, 10.5_
- [ ] 6. Amendment materialisation, price seam and spec amendments
  - [ ] 6.1 Changeset `NNN+2-amendment-materialization-columns.xml`: `estimate_lines.source_amendment_line_id`,
    `amendment_lines.applied_delta_quantity`, `estimate_amendments.materialized_at`; entity fields; register after `NNN+1`.
    - _Requirements: 8.2, 8.3, 8.5_
  - [ ] 6.2 `AmendmentMaterializationService` (ADDITIONAL_WORK reuse-or-create line by equal effective price +
    room quantities; VOLUME_CHANGE with never-below-reported clamp; line totals; idempotency; audit); unit tests +
    property test P6 (idempotent, never below reported).
    - _Requirements: 8.1–8.5, 8.7, 8.9_
  - [ ] 6.3 Hook into `AmendmentSigningService.onDocumentFullySigned` (same transaction, rollback on failure,
    `Project.endDate` shift unchanged); update class javadoc ("overlay, never mutate"); integration test.
    - _Requirements: 8.1, 8.6, 8.8_
  - [ ] 6.4 Price seam: `AmendmentLineDao.sumExtraUnitPriceForEffectiveWorkItem` excludes `ADDITIONAL_WORK`;
    `WorkReportService` resolves base price and plan quantity per `(workItem, room)` holders (weighted average);
    update existing seam tests.
    - _Requirements: 9.1–9.6_
  - [ ] 6.5 Spec amendments (documentation): add "Amended by FOR-05-10c" notes to FOR-06-08 `requirements.md` R7.3 and
    FOR-06-09 `requirements.md` (item 4 and the "only `Project.endDate`" statement), and to FOR-05-10 R9.2/R9.3.
    - _Requirements: Amendments to other specs (all)_
  - [ ] 6.6 `ScheduleAssignmentService.onEstimateChanged` after materialisation: recompute duration/repack for
    assigned rooms whose value changed; new rooms stay unassigned; integration test with schedule.
    - _Requirements: 10.1, 10.3_
- [ ] 7. Work-report matrix and validation
  - [ ] 7.1 `WorkReportService.progress` filter by assigned `(workItem, room)` with fallback to category coverage
    when the project has no assignments; tests incl. fallback.
    - _Requirements: 11.1, 11.2, 11.4, 11.5_
  - [ ] 7.2 Report creation validation (`assertCoveringWork` with room) using the same rule; unit +
    `WorkReportProgressAssignmentsIntegrationTest`.
    - _Requirements: 11.3_
- [ ] 8. Datasets and consumers
  - [ ] 8.1 `ScheduleAssignmentsDataset` (+ registration); `DatasetCoverageTest`, `SensitiveFieldGuardTest` green.
    - _Requirements: 13.4_
  - [ ] 8.2 Consumer regression: `PlanActualService`, `CrossProjectScheduleProjector`, `ScheduledCategoryService`,
    `ScheduleBarsDataset`, readiness tests green with derived bars (Segments additive).
    - _Requirements: 12.4, 15.4_
- [ ] 9. Localization and regression
  - [ ] 9.1 Add the i18n keys listed in `design.md` §i18n keys to `pl.json` and `ru.json` (identical sets) and the new
    backend message-bundle error keys; locale-parity test passes.
    - _Requirements: 14.1, 14.2, 14.3_
  - [ ] 9.2 Regression: run the affected FOR-05-10 / 10b / FOR-06-01 / 02 / 08 / 09 test classes (`--tests` only).
    - _Requirements: 15.4_
- [x] 10. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature grouping,
    step-by-step scenarios, repeatability via run-id generator / teardown, regression group, MD report template).
    API scenarios run against the Dockerized app; UI scenarios are browser-engine scenarios. Result artifacts are MD
    reports with tables.
  - _Requirements: 1.1–15.5 (calendar, auto-plan, views, manual assignment, amendments, price seam, report matrix)_
- [ ] 11. Final checkpoint
  - Compile backend (`compileJava compileTestJava`) and frontend (`tsc -b`); run only the affected test classes and
    confirm green; confirm all changesets are idempotent and registered in order; confirm no new ABAC resource and
    `PermissionAnnotationValidator` startup passes.
    - _Requirements: 13.1, 15.4_
## Task Dependency Graph
```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.4", "3.1", "9.1"] },
    { "id": 1, "tasks": ["1.2", "2.1", "2.2", "3.2"] },
    { "id": 2, "tasks": ["1.3", "2.3", "6.1"] },
    { "id": 3, "tasks": ["1.5", "3.3", "6.2"] },
    { "id": 4, "tasks": ["1.6", "2.4", "6.3", "6.4", "6.5", "8.1"] },
    { "id": 5, "tasks": ["2.5", "4.1", "4.2", "7.1"] },
    { "id": 6, "tasks": ["4.3", "5.1", "5.2", "7.2"] },
    { "id": 7, "tasks": ["4.5", "4.6", "6.6", "8.2"] },
    { "id": 8, "tasks": ["4.4"] },
    { "id": 9, "tasks": ["5.3"] },
    { "id": 10, "tasks": ["5.4"] },
    { "id": 11, "tasks": ["9.2", "10"] },
    { "id": 12, "tasks": ["11"] }
  ]
}
```
