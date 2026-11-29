# Requirements Document
## Introduction
This spec (**FOR-05-10c-gantt-room-assignments**) moves the planning Gantt from a per-worker,
per-work-category plan (FOR-05-10b) to a **granular assignment plan**. A worker is assigned at
**work category → work item → room** level. The plan is built from the money value of each room,
respects a working calendar (weekends and Polish public holidays), and is extended by **amendment
works** that become part of the estimate when an amendment turns `EFFECTIVE`.
Today a bar is one `(projectMember, workCategory)` block whose length is an equal share of the
category's value (`WorkerScheduleLayout`, `perWorkerHalfDays`). Nothing records which worker owns
which work item or room, so the worker's report matrix (FOR-06-01 R14) can only be filtered by the
worker's category list. Amendment works (FOR-06-08/09) never reach the estimate or the schedule.
It builds on:
- **FOR-05-10-project-gantt** — `ProjectScheduleEntity`, `ProjectScheduleService`, `ScheduleRowDerivation`,
  `ScheduleCalculator`, ABAC resource `WORK_SCHEDULE`, controller `/api/project-schedules`, frontend
  `features/project-schedule`.
- **FOR-05-10b-gantt-granularity** — half-day storage, per-worker bars, `project_member_work_categories`,
  `WorkerScheduleLayout`, `ScheduleBarView`, readiness contributors.
- **FOR-06-01-work-reporting** — progress matrix (R14), worker selection and matrix surface (R17),
  Covering_Works validation.
- **FOR-06-02-plan-fact-gantt** — read-only plan/actual overlay reading the schedule's bars.
- **FOR-06-08-amendments / FOR-06-09-amendment-signing** — amendment lines and the signed → `EFFECTIVE`
  transition (`AmendmentSigningService.onDocumentFullySigned`).
### Scope boundaries
In scope:
1. **Granular assignment** `(work category → work item → room)` persisted per schedule; one room of a
   work item belongs to exactly one worker.
2. **Money-based duration** per room with a **per-project daily output** setting (global default).
3. **Auto-planning** by natural work-item code order, rooms first, whole-room distribution across
   several covering workers.
4. **Working calendar**: skip weekends and/or Polish public holidays, computed on the backend.
5. **Views**: category view (one bar per worker per category), expanded category (worker × work item),
   per-room summary on bar click.
6. **Manual assignment** by category, by work item, optionally restricted to selected rooms, with
   explicit conflict confirmation.
7. **Amendment works** materialised into the estimate on `EFFECTIVE`, including the price-seam change.
8. **Unassigned works** from amendments appear in the schedule; the manager assigns a performer; plan/actual
   gets a link into the schedule.
9. **Work reporting** matrix and report validation filtered by the new assignments (with fallback).
10. i18n (pl + ru) for all new UI texts.
Out of scope (non-goals):
- Email / SMS / in-app notifications (see §Notifications).
- Per-work productivity norms (one money-based daily output per project only).
- Non-Polish calendars; regional or company-specific non-working days.
- Splitting one room's volume between workers.
- Changes to the work-category / work-item / room catalogs themselves.
- Making plan/actual editable (it stays read-only apart from the entry-point link, R10).
### Relationship to existing specs and code (source of truth)
- `ProjectScheduleBarEntity` (`project_schedule_bars`, unique `(schedule, projectMember, workCategory)`,
  half-day columns) stays and becomes a **derived aggregate** (D-bars). Consumers keep reading it:
  `PlanActualService`, `CrossProjectScheduleProjector`, `CrossProjectScheduleService`,
  `ScheduledCategoryService`, `ScheduleBarsDataset` / `CompanyScheduleBarsDataset`.
- `ScheduleRowDerivation.deriveRows` derives category rows from estimate lines; this spec adds a
  room-level derivation beside it.
- `ProjectMemberEntity.workCategories` (`project_member_work_categories`) remains the coverage source
  (who *may* do a category). The new assignments say who *does* a work item in a room.
- `EstimateLineEntity` + `EstimateLineRoomQtyEntity` (`quantity` per `(line, room)`) are the volume source.
- `WorkReportService.progress` / `assertCoveringWork` / `resolveClientUnitPrice` are changed (R9, R11).
- `AmendmentSigningService.onDocumentFullySigned` is extended (R8).
- Frontend `lib/polishHolidays.ts` is the reference holiday logic ported to the backend (R4).
### Amendments to other specs (explicit)
| Spec / clause | Today | After this spec |
|---|---|---|
| FOR-06-08 R7.3 ("SHALL NOT mutate `Estimate` / `EstimateLine` / `EstimateLineRoomQty`", overlay only) | Amendment deltas are an overlay | `ADDITIONAL_WORK` and `VOLUME_CHANGE` lines **are written into** the estimate when the amendment becomes `EFFECTIVE` (R8). Overlay remains for price deltas on non-additional lines (R9). |
| FOR-06-09 R4 ("only `Project.endDate` is written", volume/additional works are an overlay via `extraUnitPrice`) | Only `Project.endDate` changes | Becoming `EFFECTIVE` also materialises works and adjusts room quantities (R8). `Project.endDate` shift is unchanged. |
| FOR-06-08 `resolveClientUnitPrice` seam | Adds Σ `extraUnitPrice` of all `EFFECTIVE` lines for the work item | `ADDITIONAL_WORK` lines are excluded from the sum; lines they created carry the amendment's effective unit price themselves (R9). |
| FOR-05-10 R9.2 / R9.3 (daily output has no per-project override, never returned by the API or shown in UI) | Global config only, hidden | Per-project value, returned by the API and editable in the schedule UI (R2). Global config stays the default. |
| FOR-05-10b "Working-day calendars" out of scope | Calendar days only | Optional weekend / Polish-holiday skipping (R4). |
The same edits are recorded in the affected specs' documents by task 6.5.
## Glossary
- **Assignment**: one row `(schedule, workItem, room) → (projectMember, startHalfDays, durationHalfDays)`.
- **Room_Work**: a `(workItem, room)` pair with a planned quantity on the project's estimate. The unit of assignment.
- **Room_Value**: Σ over estimate lines of that work item of `roomQty.quantity × line effective net unit price`
  (override if set, else `unitPrice`), PLN net.
- **Daily_Output**: net PLN one worker produces per working day (default 2000 PLN, `foremen.schedule.daily-output-per-worker`).
- **Working_Half_Day**: a half-day (0.5 day) that is not skipped by the schedule's calendar flags.
- **Calendar_Span**: the calendar half-days from the first to the last Working_Half_Day of a bar, including skipped half-days.
- **Segment**: a maximal run of consecutive Working_Half_Days of a bar; gaps between segments are skipped days.
- **Natural_Code_Order**: comparison of work-item codes by dot-separated segments, numeric segments compared as numbers (`2.3 < 2.12`).
- **Category_Bar**: derived `(projectMember, workCategory)` aggregate stored in `project_schedule_bars`.
- **Work_Bar**: derived `(projectMember, workItem)` aggregate (computed, not stored).
- **Covering_Worker**: an ACTIVE WORKER project member whose `workCategories` contain the category.
- **Unassigned_Room_Work**: a Room_Work with no Assignment.
- **Amendment_Line**: `AmendmentLineEntity` (`ADDITIONAL_WORK`, `VOLUME_CHANGE`, `SCHEDULE_CHANGE`).
- **Effective_Unit_Price**: the amendment line's catalog base price adjusted by its signed surcharge/discount %
  (added by FOR-06-08 bug-fix Round 1). Until that lands, the line's `extraUnitPrice` is used.
## Decisions
- **D-bars.** Category_Bars stay in `project_schedule_bars` and are **recomputed from Assignments in the
  same transaction** on every assignment change. The table, `ScheduleBarView` fields (`startDay`,
  `finishDay`, `projectMemberId`, `workCategoryId`) and the unique key are unchanged, so every consumer
  keeps working. Segments are an additive field.
- **D-model.** New table `project_schedule_assignments` (changeset `NNN`, next free number at implementation
  time; the highest today is `279`). Unassigned Room_Works are **not stored**; they are computed on read as
  estimate Room_Works minus Assignments.
- **D-position.** `startHalfDays` is the 1-based **calendar** half-day of the first Working_Half_Day;
  `durationHalfDays` counts **Working_Half_Days**. The calendar finish is computed by `WorkingCalendar`.
- **D-calendar-flags.** `skipWeekends` / `skipHolidays` are stored on `project_schedules` (last choice), applied
  at auto-create, and reused by manual assignment and repacking. New schedules default both to `true`;
  schedules existing before the migration default both to `false` (legacy plans are contiguous).
- **D-legacy.** Existing Category_Bars are adopted into Assignments lazily on first read of the schedule (R12).
- **D-resource.** No new ABAC resource. Assignment endpoints live under `/api/project-schedules` and use
  `WORK_SCHEDULE` (READ for reads, UPDATE for writes).
- **D-notify.** No notifications (see §Notifications).
## Requirements
### Requirement 1 — Granular assignment model
**User Story:** As a manager, I want each room of each work item assigned to one worker, so that the plan
says who does what and where.
#### Acceptance Criteria
1. THE System SHALL persist Assignments in `project_schedule_assignments` with `schedule_id`, `project_member_id`,
   `work_item_id`, `room_id`, `start_half_days`, `duration_half_days`, audit columns from `BaseEntity`.
2. THE System SHALL enforce uniqueness of `(schedule_id, work_item_id, room_id)` at the database level so that
   a Room_Work belongs to at most one worker.
3. THE System SHALL enforce `start_half_days >= 1` and `duration_half_days >= 1` by CHECK constraints and service
   validation, and a horizon of at most 7300 half-days (3650 days, same as `ScheduleCalculator.MAX_HALF_DAY`).
4. THE System SHALL NOT split a room's quantity between workers: an Assignment always covers the full
   estimate quantity of its Room_Work.
5. THE System SHALL accept an Assignment only when `project_member` is an ACTIVE WORKER of the schedule's project,
   the work item exists on the project's estimate with a quantity for that room, and the member covers the
   work item's category.
6. WHEN an Assignment's project member is removed from the project, THE System SHALL delete that member's
   Assignments (FK `ON DELETE CASCADE`) and recompute the Category_Bars, leaving the rooms unassigned.
7. THE System SHALL keep Room_Works that no worker covers as Unassigned_Room_Work and SHALL keep representing a
   category with no Covering_Worker by the existing virtual (null-member) Category_Bar of FOR-05-10b.
### Requirement 2 — Money-based duration and daily output setting
**User Story:** As a manager, I want durations to follow the money value of each room and to tune the daily
output of a worker for my project.
#### Acceptance Criteria
1. THE System SHALL compute an Assignment's `durationHalfDays` as
   `max(1, ceil(Room_Value / (Daily_Output / 2)))` working half-days.
2. THE System SHALL store `daily_output_per_worker` (nullable, `> 0`, scale 2) on `project_schedules`; WHEN it is
   null THE System SHALL use `foremen.schedule.daily-output-per-worker` (default 2000).
3. THE System SHALL return `dailyOutputPerWorker` (effective value), `dailyOutputDefault` and the stored
   override in the `ScheduleView`, and SHALL show and edit the value in the schedule UI.
4. WHEN a caller holding `WORK_SCHEDULE` UPDATE sends `PUT /api/project-schedules/settings` with a positive
   value, THE System SHALL store it, SHALL recompute every Assignment duration, SHALL repack each worker's
   timeline preserving worker assignment and order (R3.5), and SHALL return the updated view.
5. IF the value is `<= 0`, null where a number is required, or has more than 2 decimals, THEN THE System SHALL
   respond 400 `error.schedule.dailyOutput.invalid`.
6. WHEN `PUT .../settings` sends `dailyOutputPerWorker: null`, THE System SHALL clear the override and use the default.
7. THE System SHALL NOT expose Room_Value or Daily_Output to callers without schedule READ access, and SHALL
   return Room_Value as `null` for callers who lack the money-visibility the plan/actual view already applies.
### Requirement 3 — Auto-planning order and room allocation
**User Story:** As a manager, I want auto-create to lay out each worker's rooms in a predictable, natural order.
#### Acceptance Criteria
1. THE System SHALL order work items by Natural_Code_Order: compare dot-separated segments left to right;
   segments consisting only of digits compare as integers, other segments compare lexically; a shorter prefix
   sorts first; ties break by work-item id.
2. THE System SHALL order rooms of a work item by the project's room order (`RoomEntity.sortOrder`, then id).
3. WHEN auto-create runs, THE System SHALL, for each worker, place Assignments sequentially without overlap in
   the order (work item in Natural_Code_Order, then room in project order): a work item fills all its rooms
   before the worker moves to the next work item.
4. WHEN a work item is covered by exactly one worker, THE System SHALL assign all its rooms to that worker.
5. WHEN a work item is covered by more than one worker, THE System SHALL distribute whole rooms: rooms are
   considered in descending Room_Value (ties by room order) and each goes to the covering worker whose
   timeline would finish earliest after adding it (ties by lowest member id); each worker then places the
   received rooms in project room order. Each Room_Work receives exactly one worker.
6. THE System SHALL run workers in parallel, each worker's first Assignment starting at half-day 1 (the first
   Working_Half_Day on or after the anchor).
7. THE System SHALL leave Room_Works whose category has no Covering_Worker unassigned and lay out the virtual
   null-member Category_Bar for such a category as in FOR-05-10b (as if one worker covered it).
8. THE System SHALL make auto-create deterministic: the same inputs yield identical Assignments.
9. THE System SHALL keep the FOR-05-10b horizon rule: IF the plan would exceed 7300 half-days, THEN respond
   400 (existing `error.schedule.bar.invalid`) and persist nothing.
10. THE System SHALL keep the existing optimistic `version` check and overwrite semantics of auto-create:
    all Assignments and Category_Bars of the schedule are replaced in one transaction.
### Requirement 4 — Working calendar
**User Story:** As a manager, I want bars to skip weekends and Polish public holidays when I choose so.
#### Acceptance Criteria
1. THE `AutoCreateDialog` SHALL present two separate checkboxes, "skip weekends" and "skip Polish public
   holidays", pre-set to the schedule's stored choice.
2. THE System SHALL persist `skip_weekends` and `skip_holidays` on `project_schedules` when auto-create
   succeeds, and SHALL return them in the `ScheduleView`.
3. WHERE `skipWeekends` is true, THE System SHALL treat Saturdays and Sundays as non-working; WHERE
   `skipHolidays` is true, THE System SHALL treat Polish public holidays as non-working. The two flags are independent.
4. THE System SHALL compute Polish holidays in a backend `WorkingCalendar` helper that ports
   `lib/polishHolidays.ts`: fixed days 01-01, 01-06, 05-01, 05-03, 08-15, 11-01, 11-11, 12-25, 12-26, plus 12-24 for
   `year >= 2025`; movable Easter Sunday, Easter Monday, Pentecost (Easter + 49), Corpus Christi (Easter + 60);
   Easter by the anonymous Gregorian algorithm.
5. THE System SHALL keep the backend helper and `polishHolidays.ts` in sync with a shared JSON test-vector file
   (years, expected date → holiday key) asserted by both a backend and a frontend test.
6. THE System SHALL count `durationHalfDays` in Working_Half_Days and extend the Calendar_Span over skipped
   days; a bar crossing skipped days SHALL expose Segments with gaps.
7. THE System SHALL start a worker's next Assignment at the first Working_Half_Day after the previous one finishes.
8. IF a calendar flag is true and `Project.startDate` is null, THEN THE System SHALL respond 400
   `error.schedule.calendar.anchor.required`.
9. THE System SHALL NOT apply calendar skipping to schedules whose flags are false: positions equal Working_Half_Day
   counts (legacy behavior).
10. WHERE a Working_Half_Day pair falls on one day, THE System SHALL treat both halves of that day as working or
    both as skipped.
### Requirement 5 — Category view and expanded view
**User Story:** As a manager, I want a compact view per category and a detailed view per work item.
#### Acceptance Criteria
1. WHILE the view mode is "by category", THE `GanttGrid` SHALL render per work-category row one Category_Bar per
   worker that holds at least one Assignment in the category (start = earliest Assignment start, finish = latest
   Assignment finish), in the worker's color.
2. WHEN a category row is expanded, THE `GanttGrid` SHALL render under it one sub-row per work item with one
   Work_Bar per worker holding Assignments of that work item.
3. THE System SHALL return Category_Bars, Work_Bars, Segments, and the Unassigned_Room_Work summary per category
   in the `ScheduleView`.
4. THE `GanttBar` SHALL draw each Segment as a filled block and each gap as an empty connector.
5. WHERE a category has Unassigned_Room_Works, THE row SHALL show an "unassigned" marker with the count of
   unassigned rooms and the value share.
6. THE System SHALL keep `ScheduleBarView.startDay` / `finishDay` as the Calendar_Span (start of first, end of
   last Segment) so existing consumers are unaffected.
### Requirement 6 — Room summary on bar click
#### Acceptance Criteria
1. WHEN the user clicks a Category_Bar or a Work_Bar, THE System SHALL open a summary listing every room of the
   bar's Assignments: room name, work item (code + name), quantity, unit, value (PLN net), start date, finish
   date, worker.
2. THE System SHALL provide the summary through `GET /api/project-schedules/assignments/rooms`.
3. THE System SHALL sort summary rows by Natural_Code_Order, then room order.
4. WHERE the project has no `startDate`, THE summary SHALL show half-day positions instead of dates.
5. WHEN the caller lacks money visibility, THE System SHALL return `value: null` and THE UI SHALL hide the column.
### Requirement 7 — Manual assignment
**User Story:** As a manager, I want to assign a worker to a whole category, to one work item, or to chosen rooms.
#### Acceptance Criteria
1. WHEN in category view the user assigns a worker to a work category, THE System SHALL distribute all Room_Works
   of the category's work items to that worker with the ordering rules of R3.1–R3.3, appended after the worker's
   current load (new Assignments start after the worker's last Assignment finish).
2. WHEN in expanded view the user assigns a worker to a work item, THE System SHALL distribute all rooms of that
   work item to the worker, appended after the worker's current load.
3. THE assign dialog SHALL offer an option to restrict the assignment to selected rooms (multi-select); WHEN
   used, THE System SHALL assign only those rooms.
4. IF any targeted Room_Work is already assigned to another worker and `confirmReassign` is not true, THEN THE
   System SHALL respond 409 `error.schedule.assignment.room.conflict` listing the conflicting `(workItem, room,
   currentWorker)` and change nothing; WHEN the user confirms, THE UI SHALL resend with `confirmReassign: true`.
5. WHEN a Room_Work is reassigned, THE System SHALL remove it from the previous worker's timeline and close the
   gap by repacking that worker's following Assignments.
6. THE System SHALL apply the optimistic `version` check (`ScheduleEntity.version`) to every write and respond
   409 `error.schedule.conflict` on mismatch; every successful write increments `version`.
7. IF the worker does not cover the target category, or is not an ACTIVE WORKER of the project, THEN respond 400
   `error.schedule.assignment.invalid`.
8. THE System SHALL allow removing Assignments (`POST .../assignments/unassign`) for a work item or selected
   rooms, repacking the affected worker.
9. WHEN the user moves a Category_Bar (drag), THE System SHALL shift all of that worker's Assignments in the
   category by the same delta; resizing a derived bar SHALL be rejected (duration is money-derived) with 400
   `error.schedule.bar.derived`.
10. THE System SHALL only allow these writes to callers holding `WORK_SCHEDULE` UPDATE.
### Requirement 8 — Amendment works materialisation
**User Story:** As a manager, I want signed amendment works to become real, plannable estimate works.
#### Acceptance Criteria
1. WHEN an amendment reaches `EFFECTIVE` in `AmendmentSigningService.onDocumentFullySigned`, THE System SHALL,
   in the same transaction and after the status change, materialise its lines into the project's estimate.
2. FOR each `ADDITIONAL_WORK` line, THE System SHALL reuse an existing estimate line of the line's work item whose
   effective unit price equals the amendment line's Effective_Unit_Price, otherwise create a new
   `estimate_lines` row (`work_item`, unit of the work item, `unitPrice` = Effective_Unit_Price,
   `source_amendment_line_id` = the amendment line), and SHALL add an `estimate_line_room_qty` row per room with
   the line's quantity (adding to the existing room quantity when the room already exists on the reused line).
3. FOR each `VOLUME_CHANGE` line, THE System SHALL add `deltaQuantity` to the room quantity of the line holding
   `(workItem, room)`, creating the room quantity row when a positive delta targets a room without one, and
   SHALL never set the quantity below the quantity already reported (sum of non-REJECTED work reports for that
   `(workItem, room)`); a clamped delta is recorded as `applied_delta_quantity` on the amendment line.
4. THE System SHALL recompute the affected line's `quantity` (Σ room quantities) and `valueNet`.
5. THE System SHALL record `materialized_at` on the amendment and make materialisation idempotent: a repeated
   call for the same amendment changes nothing.
6. IF materialisation fails, THEN THE whole `SIGNED → EFFECTIVE` transaction SHALL roll back and be logged
   (the document stays fully signed; the existing retry path re-invokes the callback).
7. THE System SHALL write the estimate through an internal service path that bypasses estimate edit guards
   only for this operation, and SHALL write an audit entry per materialised line.
8. THE `Project.endDate` shift for `SCHEDULE_CHANGE` lines SHALL stay exactly as in FOR-06-09 R5.
9. THE System SHALL NOT mutate already-issued offer snapshots (FOR-05-07b); only the live estimate changes.
### Requirement 9 — Price seam
#### Acceptance Criteria
1. THE `AmendmentLineDao.sumExtraUnitPriceForEffectiveWorkItem` SHALL exclude `ADDITIONAL_WORK` lines.
2. THE `WorkReportService.resolveClientUnitPrice` SHALL resolve the base price from the estimate line that holds
   the report's `(workItem, room)`: a line created from an amendment carries its Effective_Unit_Price in
   `unitPrice` and receives no extra delta.
3. WHEN a `(workItem, room)` is held by more than one line, THE System SHALL value the report at the
   planned-quantity-weighted average of those lines' prices (open point O3).
4. THE System SHALL NOT double count: for one amendment `ADDITIONAL_WORK` line the client price used for revenue
   equals the Effective_Unit_Price exactly once.
5. FOR `VOLUME_CHANGE` lines the existing delta behavior of `extraUnitPrice` SHALL remain.
6. THE System SHALL leave reports already created before the amendment's `effectiveDate` unchanged.
### Requirement 10 — Amended works in the schedule and plan/actual entry point
#### Acceptance Criteria
1. WHEN materialisation adds Room_Works, THE schedule view SHALL show them as Unassigned_Room_Work in their
   categories (no automatic assignment).
2. THE manager SHALL be able to assign a performer through R7 (category → work item → room).
3. WHEN a `VOLUME_CHANGE` changes the quantity of an assigned Room_Work, THE System SHALL recompute that
   Assignment's duration and repack the worker's following Assignments, and increment `version`.
4. THE plan/actual view SHALL stay read-only and SHALL show, for a category with Unassigned_Room_Works, an
   "Assign performer" link that opens the schedule tab on that category (`?assignCategory=<id>`); the link is shown
   only to callers holding `WORK_SCHEDULE` UPDATE.
5. THE plan window of a category in plan/actual SHALL keep being computed from the derived Category_Bars.
### Requirement 11 — Work reporting by assignments
#### Acceptance Criteria
1. WHERE the project has at least one Assignment, THE `WorkReportService.progress(projectId, workerId)` SHALL
   include a work item row and room cell only for `(workItem, room)` pairs assigned to that worker.
2. WHERE the project has no Assignments, THE method SHALL use the current category coverage (R3.1 of FOR-06-01).
3. THE report creation validation (`assertCoveringWork` and the room check) SHALL apply the same rule and
   reject an unassigned `(workItem, room)` with 400 `error.workReport.workItem.notCovered` (existing key).
4. THE matrix SHALL keep its other rules (R14.2–R14.5: reported percent, 100% cells disabled, empty rows omitted).
5. WHEN Assignments change, THE matrix SHALL reflect them on next read; already created reports are unaffected.
### Requirement 12 — Migration and backward compatibility
#### Acceptance Criteria
1. THE migration SHALL only create tables/columns (no data rewrite in Liquibase); all changesets idempotent with
   `onFail="MARK_RAN"` preconditions and registered last in `changelog.xml`.
2. WHEN a schedule has real Category_Bars, no Assignments and `assignments_adopted = false`, THE System SHALL,
   on first read, adopt the bars: for each category distribute its Room_Works among the bars' members (R3.4/R3.5),
   place each member's Assignments sequentially from that bar's `startHalfDays`, recompute durations (R2.1), and
   set `assignments_adopted = true`.
3. THE adoption SHALL be idempotent and race-safe (unique key plus flag check under the schedule row lock).
4. THE System SHALL keep every FOR-05-10/10b endpoint contract (additive fields only).
5. THE System SHALL treat schedules with the flag true but no Assignments as "empty plan" (work reports use
   category fallback, R11.2).
### Requirement 13 — ABAC, audit, datasets
#### Acceptance Criteria
1. THE new endpoints SHALL use the existing resource `WORK_SCHEDULE` (class-level `@PermissionResource`, handler
   `@PermissionOperation` READ / UPDATE); no new resource and no new seed changeset is introduced.
2. THE `ProjectScheduleAssignmentEntity` SHALL be project-scoped via its schedule; access SHALL go through
   `ProjectScheduleService` (`getProjectIdPath()` = `project.id` of the schedule) so project filtering applies.
3. THE System SHALL audit assign / unassign / settings / auto-create / adoption with the existing schedule audit
   mechanism (snapshot of assignments by `workItemCode`, `roomName`, member id; never ids of catalogs only).
4. THE System SHALL add a `ScheduleAssignmentsDataset` (requiredResources `WORK_SCHEDULE`) and keep
   `ScheduleBarsDataset` valid; `DatasetCoverageTest` and `SensitiveFieldGuardTest` SHALL pass.
5. THE UPDATE grant on `WORK_SCHEDULE` is held by ADMIN, MANAGER, FOREMAN and ESTIMATOR today; the daily-output
   edit uses UPDATE as decided (open point O1).
### Requirement 14 — Localization
#### Acceptance Criteria
1. THE System SHALL add every new UI text as keys in `foremen-frontend/src/locales/pl.json` and `ru.json` with
   identical key sets (list in design §i18n keys).
2. THE System SHALL add no new entity fields with RU/PL variants; backend errors use message-bundle keys.
3. THE locale-parity test SHALL pass.
### Requirement 15 — Tests and regression
#### Acceptance Criteria
1. THE System SHALL include unit tests for `NaturalCodeComparator`, `RoomValueCalculator`, `RoomAllocator`,
   `AssignmentLayout`, `WorkingCalendar`, `AssignmentBarAggregator`, `AmendmentMaterializationService`.
2. THE System SHALL include jqwik property tests for: one worker per Room_Work, per-worker sequential
   non-overlap, natural code order, working-day skipping (no Working_Half_Day on a skipped day), whole-room
   allocation (Σ assigned = all rooms), determinism.
3. THE System SHALL include integration tests: auto-create end to end, assign/unassign/conflict, settings
   repack, adoption, amendment materialisation + price seam, report matrix filter and validation.
4. THE affected FOR-05-10/10b/FOR-06-01/02/08/09 test classes SHALL stay green (run with `--tests` filters only).
5. THE spec SHALL ship `test-cases.md` (Russian) per `.kiro/steering/test-cases.md`.
## Notifications
**None.** The product owner decided that assignment changes and amendment materialisation do not notify anyone.
Justification: assignment changes are visible to managers in the schedule and to workers in the report matrix
(which lists only their assigned works); amendment signing already triggers the FOR-06-09 lifecycle notifications.
No email, SMS or in-app notification is added by this spec.
## Open points
- **O1.** FOREMAN and ESTIMATOR also hold `WORK_SCHEDULE` UPDATE (changeset 153/136), so they can edit daily output
  and assignments. The owner asked for "roles holding UPDATE; ADMIN and MANAGER". A stricter guard (role check)
  is a one-line change if wanted.
- **O2.** Editing a calendar flag outside auto-create is not supported; flags change only by re-running auto-create.
- **O3.** Valuation of a report when one `(workItem, room)` sits in two lines of different price uses a weighted
  average; confirm with product.
- **O4.** Estimate edit guards and `estimate_line_room_materials` for materialised lines (no BoM rows are created).
- **O5.** Whether Unassigned_Room_Works of a covered category should block schedule readiness (this spec: no).
