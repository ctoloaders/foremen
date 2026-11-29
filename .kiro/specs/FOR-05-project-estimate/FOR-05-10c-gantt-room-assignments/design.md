# Design Document — FOR-05-10c Gantt Room Assignments
## Overview
FOR-05-10c replaces the equal-share category bars of FOR-05-10b with a **room-level assignment plan**.
The persisted truth becomes `project_schedule_assignments` (one row per assigned `(workItem, room)`).
The existing `project_schedule_bars` rows become a **derived aggregate** that is rewritten in the same
transaction as every assignment change, so `PlanActualService`, `CrossProjectScheduleProjector`,
`ScheduledCategoryService` and the bar datasets keep working unchanged.
Requirement references are `R<n>.<criterion>` into `requirements.md`; decisions `D-*` are in its §Decisions.
Changeset numbers are written `NNN` = next free number at implementation time (highest today: `279`);
consecutive changesets of this spec are `NNN`, `NNN+1`, `NNN+2`.
## Architecture
```mermaid
graph TD
    subgraph Backend
        EL[EstimateLineEntity + RoomQty] --> RWD[RoomWorkDerivation - pure]
        RWD --> RVC[RoomValueCalculator - pure]
        NCC[NaturalCodeComparator - pure] --> RA[RoomAllocator - pure]
        RVC --> RA
        RA --> AL[AssignmentLayout - pure]
        WC[WorkingCalendar + PolishHolidays - pure] --> AL
        AL --> PSS[ProjectScheduleService.autoCreate]
        ASV[ScheduleAssignmentService assign/unassign/settings/repack/adopt] --> AL
        ASV --> ABA[AssignmentBarAggregator]
        PSS --> ABA
        ABA --> BARS[(project_schedule_bars derived)]
        ASV --> ASG[(project_schedule_assignments)]
        PSS --> ASG
        AMS[AmendmentSigningService.onDocumentFullySigned] --> AMT[AmendmentMaterializationService]
        AMT --> EL
        AMT --> ASV
        WRS[WorkReportService.progress / assertCoveringWork] --> ASG
        WRS --> PRICE[resolveClientUnitPrice by line of workItem,room]
        RSS[ScheduleRoomSummaryService] --> ASG
        DS[ScheduleAssignmentsDataset] --> ASG
    end
    subgraph Frontend
        GG[GanttGrid view mode + expanded rows] --> GB[GanttBar segments]
        GB --> RSD[RoomSummaryDialog]
        GG --> AD[AssignWorkerDialog]
        ACD[AutoCreateDialog + calendar checkboxes] --> API
        SET[DailyOutputSetting in ScheduleToolbar] --> API
        PA[PlanActual CategoryDrillDown link] --> GG
    end
```
### Component map (what changes)
| Component | Change |
|---|---|
| `ProjectScheduleAssignmentEntity` + `ProjectScheduleAssignmentDao` (new) | Assignment persistence |
| `ProjectScheduleEntity` | + `dailyOutputPerWorker`, `skipWeekends`, `skipHolidays`, `assignmentsAdopted`, `assignments` list |
| `ProjectScheduleBarEntity` | unchanged shape; becomes derived (written only by `AssignmentBarAggregator`, except null-member virtual bars) |
| `service/schedule/NaturalCodeComparator` (new) | Natural_Code_Order |
| `service/schedule/RoomWorkDerivation`, `RoomValueCalculator` (new) | Room_Work list + Room_Value from estimate lines |
| `service/schedule/RoomAllocator` (new) | Whole-room distribution among covering workers |
| `service/schedule/AssignmentLayout` (new) | Sequential per-worker placement; uses `WorkingCalendar` |
| `service/schedule/WorkingCalendar`, `PolishHolidays` (new) | Calendar math |
| `service/schedule/AssignmentBarAggregator` (new) | Assignments → Category_Bars and Work_Bars (+ Segments) |
| `ScheduleCalculator` | + `ceilHalfDaysForValue(value, dailyOutput)`; existing half-day helpers reused |
| `WorkerScheduleLayout` | kept for the virtual null-member category layout and legacy adoption; no longer the main path |
| `ProjectScheduleService` | `autoCreate` rewritten; `getView` extended; `saveBars` shift semantics |
| `ScheduleAssignmentService` (new) | assign / unassign / settings / repack / adoption |
| `ScheduleRoomSummaryService` (new) | per-room summary |
| `ScheduleAssignmentController` (new) | endpoints under `/api/project-schedules`, resource `WORK_SCHEDULE` |
| `AmendmentSigningService` | calls `AmendmentMaterializationService` |
| `AmendmentMaterializationService` (new) | writes amendment works/volumes into the estimate |
| `WorkReportService` | progress filter, validation, price resolution per `(workItem, room)` |
| `AmendmentLineDao` | seam query excludes `ADDITIONAL_WORK` |
| `ScheduleAssignmentsDataset` (new) | dashboard dataset |
| Frontend `features/project-schedule` | view modes, segments, summary, assign dialog, calendar options, setting |
| Frontend `features/project-execution/plan-actual` | link to schedule |
## Data model
### New table `project_schedule_assignments` (changeset `NNN`)
| Column | Type | Notes |
|---|---|---|
| `id` | bigint PK | `BaseEntity` sequence as other tables |
| `schedule_id` | bigint NOT NULL | FK → `project_schedules(id)` ON DELETE CASCADE |
| `project_member_id` | bigint NOT NULL | FK → `project_members(id)` ON DELETE CASCADE (R1.6) |
| `work_item_id` | bigint NOT NULL | FK → `work_items(id)` ON DELETE RESTRICT |
| `room_id` | bigint NOT NULL | FK → `rooms(id)` ON DELETE CASCADE (a deleted room drops its assignments) |
| `start_half_days` | int NOT NULL | CHECK `>= 1` |
| `duration_half_days` | int NOT NULL | CHECK `>= 1` |
| audit columns | | as `BaseEntity` |
Constraints/indexes: unique `ux_psa_schedule_workitem_room (schedule_id, work_item_id, room_id)`;
index `ix_psa_schedule_member (schedule_id, project_member_id, start_half_days)`; index on `work_item_id`.
Precondition: `<not><tableExists tableName="project_schedule_assignments"/></not>`, `onFail="MARK_RAN"`.
The work category is **not** stored: it is `workItem.workCategory` (a work item belongs to one category).
### Alter `project_schedules` (changeset `NNN+1`)
| Column | Type | Default / backfill |
|---|---|---|
| `daily_output_per_worker` | numeric(12,2) NULL | CHECK `> 0` when not null; null = global default |
| `skip_weekends` | boolean NOT NULL | default `false` for existing rows; entity default for new schedules is `true` |
| `skip_holidays` | boolean NOT NULL | same |
| `assignments_adopted` | boolean NOT NULL | default `false` |
Each `addColumn` is guarded by `columnExists` preconditions (`MARK_RAN`). New schedules are created by
`ProjectScheduleService` with `skipWeekends = skipHolidays = true` and `assignmentsAdopted = true`
(nothing to adopt).
### Alter `estimate_lines`, `amendment_lines`, `estimate_amendments` (changeset `NNN+2`)
| Table.column | Type | Purpose |
|---|---|---|
| `estimate_lines.source_amendment_line_id` | bigint NULL, FK → `amendment_lines(id)` ON DELETE SET NULL | marks lines created from an amendment (R8.2, R9.2) |
| `amendment_lines.applied_delta_quantity` | numeric(12,4) NULL | quantity actually applied after clamping (R8.3) |
| `estimate_amendments.materialized_at` | timestamp NULL | idempotency (R8.5) |
Index on `estimate_lines(source_amendment_line_id)`.
No seed changeset: no new `resources` row (D-resource), so entity-creation-rules steps 1–2 do not apply.
### JPA
```java
@Entity @Table(name = "project_schedule_assignments",
  uniqueConstraints = @UniqueConstraint(name = "ux_psa_schedule_workitem_room",
     columnNames = {"schedule_id", "work_item_id", "room_id"}))
public class ProjectScheduleAssignmentEntity extends BaseEntity {
  @ManyToOne(fetch = LAZY, optional = false) @JoinColumn(name = "schedule_id") ProjectScheduleEntity schedule;
  @ManyToOne(fetch = LAZY, optional = false) @JoinColumn(name = "project_member_id") ProjectMemberEntity projectMember;
  @ManyToOne(fetch = LAZY, optional = false) @JoinColumn(name = "work_item_id") WorkItemEntity workItem;
  @ManyToOne(fetch = LAZY, optional = false) @JoinColumn(name = "room_id") RoomEntity room;
  @Column(name = "start_half_days", nullable = false) Integer startHalfDays;
  @Column(name = "duration_half_days", nullable = false) Integer durationHalfDays;
}
```
`ProjectScheduleEntity.assignments`: `@OneToMany(mappedBy="schedule", cascade=ALL, orphanRemoval=true, LAZY)`,
mirroring `bars`. Optimistic locking stays on `ProjectScheduleEntity.version` (`@Version`); every write that
touches assignments or bars calls `schedule.touch()` semantics already used by `saveBars` so `version` increments.
## Pure helpers
### `NaturalCodeComparator`
`compare(a, b)`: split on `.`; per segment, if both are `^\d+$` compare as `BigInteger` (strip leading zeros),
numeric before non-numeric, otherwise `String.compareTo`; when all shared segments are equal, the shorter code
sorts first; `null`/blank codes sort last; callers add id as the final tie-break. Used by auto-create, room
summary, adoption, and by `WorkReportService` row ordering (replaces `CODE_ORDER` only if the two orders are
identical in tests; otherwise left untouched).
Examples: `1.1 < 1.2 < 2.3 < 2.12 < 3.3 < 3.5`, `2.3 < 2.3.1`, `10 > 9`.
### `RoomWorkDerivation` and `RoomValueCalculator`
`RoomWorkDerivation.derive(Collection<EstimateLineEntity>)` returns `List<RoomWork>`:
`RoomWork(workItemId, workItemCode, categoryId, roomId, roomSortOrder, quantity, unitCode, value, lineIds)`.
One `RoomWork` per distinct `(workItem, room)` even when several lines hold it (quantities and values summed).
`value = Σ rq.quantity × coalesce(line.unitPriceOverride, line.unitPrice)` (same net price rule as
`EstimateLineEntity.effectiveValueNet`), scale 2, HALF_UP.
`RoomValueCalculator.halfDays(value, dailyOutput)` = `max(1, ceil(value × 2 / dailyOutput))` using `BigDecimal`
(`RoundingMode.CEILING`); a value of zero or null gives 1 (R2.1).
Rounding note: each room is rounded up separately, so Σ room durations can exceed the category total of
FOR-05-10b. This is intended (a room is the atomic unit of work).
### `RoomAllocator`
```java
record WorkerRef(long memberId, Set<Long> categoryIds) {}
record Allocation(RoomWork room, long memberId) {}
static List<Allocation> allocate(List<RoomWork> works /* any order */, List<WorkerRef> workers,
                                 Map<Long,Integer> initialLoadHalfDays, DailyOutput d)
```
1. Group works by work item; order work items by `NaturalCodeComparator`.
2. For a work item with eligible workers `E` (categoryIds contains the item's category), `|E| = 0` → emitted as
   unassigned; `|E| = 1` → every room to that worker; otherwise LPT: rooms by `value` desc, tie by
   `(sortOrder, roomId)`; each room goes to `argmin(load[w] + duration(room))`, tie by lowest `memberId`;
   `load[w]` accumulates and carries to the next work item (this is what balances finish times across items).
3. The result is deterministic and total: every input room appears exactly once (property P2).
`initialLoadHalfDays` carries existing worker load for manual "append" assignment (R7.1).
### `WorkingCalendar` and `PolishHolidays`
`PolishHolidays.holidays(int year): Map<LocalDate, HolidayKey>` ports `polishHolidays.ts`: Meeus/Jones/Butcher
Easter; fixed days; `12-24` from 2025; Easter Monday, Pentecost (+49), Corpus Christi (+60).
`WorkingCalendar(LocalDate anchor, boolean skipWeekends, boolean skipHolidays)`:
- `boolean isWorkingDay(LocalDate d)`.
- `int calendarHalfDayOfWorking(int n)`: calendar half-day (1-based from anchor) of the n-th Working_Half_Day.
- `int workingHalfDaysBefore(int calendarHalfDay)`: count of Working_Half_Days strictly before a calendar half-day.
- `int nextWorkingHalfDayOnOrAfter(int calendarHalfDay)`.
- `List<Segment> segments(int startHalfDay, int workingHalfDays)`: runs of consecutive Working_Half_Days, each
  `(startHalfDay, lengthHalfDays)`; gaps are skipped days.
- Both halves of a day share the day's working flag (R4.10). Holiday sets are cached per year; scanning is
  bounded by the 7300 half-day horizon (≤ 3650 days) plus skipped days, with a safety cap of 20 years.
- When both flags are false the calendar is the identity (`calendarHalfDayOfWorking(n) = n`).
Shared test vectors: `foremen-backend/src/test/resources/calendar/polish-holidays-vectors.json`
(`[{"year": 2025, "holidays": {"2025-01-01": "newYear", ...}}, ...]` for 2024–2032) copied verbatim to
`foremen-frontend/src/features/project-schedule/lib/__tests__/polish-holidays-vectors.json`; a task-level check
(task 3.2) asserts the two files are byte-identical.
### `AssignmentLayout`
Input: allocations (member, RoomWork), per-member starting cursor (default calendar half-day 1), calendar,
daily output. For each member:
1. Order the member's allocations by `(NaturalCodeComparator(workItemCode), roomSortOrder, roomId)`.
2. `cursor = calendar.nextWorkingHalfDayOnOrAfter(startCursor)`.
3. For each allocation: `duration = RoomValueCalculator.halfDays(value, dailyOutput)`;
   `start = cursor`; `finish = calendar.calendarHalfDayOfWorking(workingBefore(start) + duration)`;
   next `cursor = calendar.nextWorkingHalfDayOnOrAfter(finish + 1)`.
4. Fail with `BarInvalid` when `finish > MAX_HALF_DAY` (R3.9).
Properties: P3 (per-member intervals `[start, finish]` strictly increasing and non-overlapping), P4 (order is
natural code then room order), P5 (no Working_Half_Day of any assignment falls on a skipped day).
### `AssignmentBarAggregator`
`aggregate(List<Assignment>, WorkingCalendar)` returns:
- **Category_Bars**: group by `(memberId, categoryId)`: `start = min(start)`, `finish = max(finish)`,
  `durationHalfDays = finish - start + 1` (Calendar_Span, so `ScheduleBarView.finishDay` equals the true end),
  Segments = union of member assignment Segments merged where adjacent.
- **Work_Bars**: group by `(memberId, workItemId)` the same way.
The service writes the Category_Bars to `project_schedule_bars` by reusing the existing upsert helper
(`ProjectScheduleService` lines ~973–1030: keep matching bar, update, add, remove orphans) and keeps the
null-member virtual bars untouched unless auto-create regenerates them.
## Services and algorithms
### Auto-create (`ProjectScheduleService.autoCreate`)
Request adds `skipWeekends`, `skipHolidays` (both required booleans).
1. Load schedule + project (access, version check as today); reject flags with no `Project.startDate` (R4.8).
2. `works = RoomWorkDerivation.derive(estimate lines)`; `dailyOutput = schedule.dailyOutputPerWorker ?? properties`.
3. Workers = ACTIVE WORKER members with their `workCategories`.
4. `allocations = RoomAllocator.allocate(...)`; `layout = AssignmentLayout.layout(...)`.
5. Unassigned works whose category has **no** covering worker: build the null-member virtual bar via the existing
   `WorkerScheduleLayout.autoLayout` path (one virtual worker, category-level duration = Σ room durations).
6. Replace `schedule.assignments`, regenerate Category_Bars through `AssignmentBarAggregator`, store flags,
   increment version, write audit (R13.3). Return `AutoCreateResult` (existing alert fields for uncovered categories remain).
### Assign / unassign (`ScheduleAssignmentService`)
`assign(AssignRequest)` — `{projectId, version, projectMemberId, workCategoryId | workItemId (exactly one), roomIds?, confirmReassign}`:
1. Version check; member must be ACTIVE WORKER of the project covering the category (R7.7).
2. Target Room_Works: all works of the category (scope CATEGORY) or of the work item (scope WORK_ITEM), filtered by `roomIds` when given.
3. Conflicts = targets already assigned to a different member. If any and `!confirmReassign` → 409
   `error.schedule.assignment.room.conflict` with body `conflicts[]` (R7.4). Targets already owned by the same
   member are skipped (idempotent).
4. Remove conflicting assignments from their owners; repack those owners (R7.5; `AssignmentLayout` re-run on the
   owner's remaining allocations keeping their original start as the cursor floor, so earlier items stay put).
5. `initialLoad` = the member's last assignment finish; allocate the targets to the single member with
   `RoomAllocator` (single worker path) and lay them out starting at `nextWorkingHalfDayOnOrAfter(lastFinish + 1)`;
   ordering by Natural_Code_Order then room order within the appended block (R7.1, R7.2).
6. Persist, re-aggregate bars, bump version, audit, return the updated `ScheduleView`.
`unassign(UnassignRequest)` — `{projectId, version, workItemId, roomIds?}`: delete matching rows, repack
affected members, re-aggregate.
`repack(member)` = re-run step 4 logic: sort by `(code, room)`, recompute durations from current values, keep the
first assignment's start, lay out sequentially.
### Settings (`PUT /api/project-schedules/settings`)
`{projectId, version, dailyOutputPerWorker}`: validate `> 0`, scale ≤ 2; store (null clears); recompute durations
and repack every member (R2.4). Because repacking resets manual gaps, the UI asks for confirmation when the
schedule has assignments.
### Bar shift (`PUT /api/project-schedules/bars`, existing)
For a real-member bar entry whose `(projectMemberId, workCategoryId)` has Assignments: accept only a changed
`startDay`/`startHalfDays`; shift all the member's Assignments of the category by the delta, then run the
FOR-05-10b cascade rule on the member's later Assignments (they move by the same overlap amount). A changed
duration is rejected: 400 `error.schedule.bar.derived` (R7.9). Null-member virtual bars behave as in 10b.
### Adoption (legacy migration; `ScheduleAssignmentService.adoptIfNeeded`)
Called at the start of `getView` and of every write when `assignmentsAdopted = false` (so `getView` is
`@Transactional` without `readOnly` for this path). Under `PESSIMISTIC_WRITE` on the schedule row:
1. If a unique-conflict or `assignmentsAdopted = true` appears, return.
2. For every category that has real bars: eligible = bar members; allocate the category's works among them with
   `RoomAllocator`; per member, lay out sequentially starting at that member's **earliest bar start** (calendar
   flags `false`), durations from R2.1.
3. Re-aggregate bars (starts preserved; lengths may change because durations are now per-room), set
   `assignmentsAdopted = true`. `version` is **not** incremented, so open clients are not invalidated by the adoption.
4. Schedules without bars are simply flagged adopted.
Write failure rolls back and the legacy bars remain served (read path catches the exception once and logs).
## Amendment materialisation
`AmendmentSigningService.onDocumentFullySigned` (after `setStatus(EFFECTIVE)` and `applyScheduleDelta`):
```java
amendmentMaterializationService.materialize(saved);   // same transaction, REQUIRED
```
`AmendmentMaterializationService.materialize(amendment)`:
1. If `materializedAt != null` return (R8.5). Load the project's live estimate (the estimate the project's lines
   belong to; `EstimateLineDao.findByProjectIdWithWorkItemCategoryAndUnit`).
2. `ADDITIONAL_WORK` lines (require `workItem`, `room`, `deltaQuantity > 0`; invalid lines are skipped with a warn
   log and `applied_delta_quantity = 0`):
   - `price = effectiveUnitPrice(line)` (parallel FOR-06-08 Round 1: base catalog price × (1 + surcharge%/100),
     scale 2; falls back to `extraUnitPrice` until that field exists).
   - Find an estimate line with the same work item and effective price (`coalesce(override, unitPrice)`) equal
     to `price`; otherwise create `EstimateLineEntity` (`unit` = the work item's measurement unit, `unitPrice = price`,
     `source_amendment_line_id = line.id`, `lineNo` = next).
   - Upsert `EstimateLineRoomQtyEntity(line, room)` adding `deltaQuantity`.
3. `VOLUME_CHANGE` lines: find the room quantity row for `(workItem, room)` across lines (baseline line first, then
   amendment lines); `reported = Σ non-REJECTED report quantity for (workItem, room)` (reuse
   `WorkReportDao` aggregate); `newQty = max(old + delta, reported)`; missing row with positive delta → create on
   the baseline line (or a new amendment line when no line exists for the work item); store
   `applied_delta_quantity = newQty - old`.
4. Recompute `line.quantity = Σ roomQty.quantity` and `valueNet` for each touched line.
5. Set `amendment.materializedAt = now`. Write audit entries via the existing audit DAO.
6. Call `scheduleAssignmentService.onEstimateChanged(projectId, touchedRoomWorks)`: for assigned Room_Works whose
   value changed → recompute duration and repack the owner (R10.3); new Room_Works stay unassigned (R10.1).
   When the project has no schedule the call is a no-op.
The service writes through DAOs directly (not the guarded estimate edit API), which is the documented bypass of
estimate edit guards (R8.7). Offer snapshots are separate frozen rows and are not touched (R8.9).
Failure handling: any exception propagates → the surrounding transaction (callback) rolls back (R8.6).
### Price seam (`resolveClientUnitPrice`)
Before: `unitPrice + Σ extraUnitPrice(EFFECTIVE lines of the work item, effectiveDate <= reportDate)`.
After:
- `AmendmentLineDao.sumExtraUnitPriceForEffectiveWorkItem` adds `AND l.changeType <> ADDITIONAL_WORK`
  (R9.1). Method name kept; javadoc documents the exclusion.
- The base `unitPrice` is the price of the line that holds the report's `(workItem, room)`; amendment lines carry
  the Effective_Unit_Price in `unitPrice` and are never given a delta (R9.2, R9.4).
- `WorkReportService.findEstimateLine(projectId, workItemId)` is replaced by `findEstimateLines(projectId,
  workItemId, roomId)`; one holder → its price; several holders → weighted average by room quantity (R9.3, O3).
- `planQuantityFor` sums the quantities across holders.
Existing unit tests of the seam are updated: an `EFFECTIVE` amendment with an `ADDITIONAL_WORK` line no longer
changes the baseline line's price.
### Report matrix and validation
`WorkReportService.progress`:
```java
Set<RoomWorkKey> assigned = assignmentDao.findAssignedKeys(projectId, workerMemberId); // (workItemId, roomId)
boolean hasAssignments = assignmentDao.existsByScheduleProjectId(projectId);
```
- `hasAssignments` → keep a work item only if the worker has at least one assigned room of it, and only the
  assigned `(workItem, room)` cells (others are not added to `cells` nor to `roomColumns`).
- else → current category-coverage logic (fallback, R11.2).
`assertCoveringWork(projectId, workerId, workItem, workItemId)` gains `roomId`; with assignments it requires the
`(workItem, room)` assignment, else it throws `WORK_ITEM_NOT_COVERED`. Without assignments the category check stays.
The check is evaluated per report room row at the existing call site (line ~1007) inside the room loop.
## API changes
All under `/api/project-schedules`, class resource `WORK_SCHEDULE` (READ / UPDATE).
### `GET /api/project-schedules?projectId` — `ScheduleView` (additive)
```json
{
  "settings": { "dailyOutputPerWorker": 2000.00, "dailyOutputDefault": 2000.00,
                "dailyOutputOverridden": false, "skipWeekends": true, "skipHolidays": true },
  "rows": [{
    "workCategoryId": 4, "...existing...": "...",
    "bars": [{ "...existing...", "projectMemberId": 12,
               "segments": [{"startHalfDay": 3, "durationHalfDays": 8}, {"startHalfDay": 15, "durationHalfDays": 6}],
               "roomCount": 9, "assignedValue": 14500.00 }],
    "workBars": [{ "projectMemberId": 12, "workItemId": 301, "workItemCode": "2.3", "workItemName": "…",
                   "startHalfDay": 3, "durationHalfDays": 8, "segments": [...], "roomCount": 3 }],
    "unassigned": { "roomCount": 2, "workItemCount": 1, "value": 3200.00,
                    "workItems": [{ "workItemId": 305, "code": "2.12", "name": "…", "roomIds": [7, 9] }] }
  }]
}
```
`value`/`assignedValue` are `null` for non-money viewers (the same gate as `PlanActualService`: view `currency`
non-null only for a money viewer). Existing fields keep their meaning; `startDay`/`finishDay` are the Calendar_Span.
### `GET /api/project-schedules/assignments/rooms`
Query: `projectId`, `projectMemberId` (optional), `workCategoryId` (optional), `workItemId` (optional). Returns
```json
[{ "workItemId": 301, "workItemCode": "2.3", "workItemName": "…", "roomId": 7, "roomName": "Kitchen",
   "quantity": 12.5, "unit": "m2", "value": 1875.00, "startHalfDay": 3, "durationHalfDays": 4,
   "startDate": "2026-03-04", "finishDate": "2026-03-05", "projectMemberId": 12, "workerName": "Jan Kowalski" }]
```
Dates are computed with `WorkingCalendar` (null when the project has no `startDate`).
### `POST /api/project-schedules/assignments`
Body `{projectId, version, projectMemberId, workCategoryId | workItemId, roomIds?, confirmReassign?}` →
`ScheduleView`. Errors: 400 `error.schedule.assignment.invalid`, 409 `error.schedule.conflict` (version),
409 `error.schedule.assignment.room.conflict` with `conflicts: [{workItemId, workItemCode, roomId, roomName, projectMemberId, workerName}]`.
### `POST /api/project-schedules/assignments/unassign`
Body `{projectId, version, workItemId, roomIds?}` → `ScheduleView`.
### `PUT /api/project-schedules/settings`
Body `{projectId, version, dailyOutputPerWorker}` → `ScheduleView`. Error 400 `error.schedule.dailyOutput.invalid`.
### `POST /api/project-schedules/auto-create` (extended)
Adds `skipWeekends`, `skipHolidays` (required). Other behavior as in 10b.
### Error codes (new; backend message bundles ru/pl/en as the existing `error.schedule.*` keys)
`error.schedule.dailyOutput.invalid`, `error.schedule.calendar.anchor.required`,
`error.schedule.assignment.room.conflict`, `error.schedule.bar.derived`, `error.schedule.assignment.notEstimated`
(target room/work item not on the estimate).
## ABAC and entity rules (entity-creation-rules mapping)
1. Seed changeset: **not needed** — no new resource (D-resource).
2. ADMIN grant: existing `WORK_SCHEDULE` grants (153) cover ADMIN/MANAGER CRUD, FOREMAN/ESTIMATOR READ+UPDATE.
3. `@PermissionResource("WORK_SCHEDULE")` on `ScheduleAssignmentController`; each handler carries
   `@PermissionOperation` (GET → READ; POST/PUT → UPDATE) so `PermissionAnnotationValidator` passes at startup.
4. `getProjectIdPath()`: assignments are accessed only through `ProjectScheduleService`/`ScheduleAssignmentService`,
   which call `loadAccessibleProject(projectId)` as the 10b service does; `ProjectScheduleAssignmentEntity`
   itself is not exposed through a generic admin controller. Dataset project path: `schedule.project.id`.
5. Dataset decision: add `ScheduleAssignmentsDataset` (below); `ScheduleBarsDataset` stays (derived bars).
### `ScheduleAssignmentsDataset`
Pattern of `AbstractScheduleBarsDataset`. `CODE = "SCHEDULE_ASSIGNMENTS"`, backing entity
`ProjectScheduleAssignmentEntity`, `requiredResources = Set.of("WORK_SCHEDULE")`, project path
`schedule.project.id`. Fields: `id` (ID), `schedule.project.id` (ID), `schedule.project.name`, `workItem.code`,
`workItem.nameRU`, `workItem.namePL`, `workItem.workCategory.nameRU/namePL`, `room.name`, `projectMember.user.name`
(display name only; never email/phone), `startHalfDays` (NUMBER, aggregatable), `durationHalfDays` (NUMBER,
aggregatable, sum = planned working half-days). No date field (positions are offsets, like `ScheduleBarsDataset`).
`DatasetCoverageTest` stays green (resource already covered); `SensitiveFieldGuardTest` verifies no sensitive path.
## Consumers (compatibility review)
| Consumer | Reads | Impact |
|---|---|---|
| `PlanActualService` | `ScheduleView` bars (`startDay`, `finishDay`) | none (Calendar_Span); adds `unassigned` flag to the category row for the link |
| `CrossProjectScheduleProjector` / `CrossProjectScheduleService` | `ProjectScheduleBarEntity` real bars | none; conflicts use the Calendar_Span (conservative, includes skipped days) |
| `ScheduledCategoryService` (procurement planner) | bars per category | none |
| `ScheduleBarsDataset`, `CompanyScheduleBarsDataset` | bars table | none |
| `ScheduleReadinessContributor` | bars + uncovered | unchanged; virtual null-member bar still marks uncovered categories (O5) |
| FOR-06-01 progress / create | member categories | changed (R11) |
## Frontend design
`foremen-frontend/src/features/project-schedule`:
- `types.ts`: `ScheduleSettings`, `BarSegment`, `WorkBar`, `UnassignedSummary`, `RoomSummaryRow`, request types.
- `scheduleApi.ts` + `hooks/`: `useScheduleRoomSummary`, `useAssignWorker`, `useUnassign`, `useScheduleSettings`;
  `queryKeys.ts` gets `roomSummary`.
- `GanttGrid`: `viewMode: 'category' | 'workItem'` toggle in `ScheduleToolbar`; expanded rows keep their state in
  component state (per category id). In expanded rows `GanttRow` renders `workBars`.
- `GanttBar`: renders `segments` (each a positioned block) and a thin connector line across gaps; `onClick`
  opens `RoomSummaryDialog`; drag moves the whole bar (shift, R7.9); resize handles are hidden on derived bars.
- `RoomSummaryDialog` (new): table with columns room / work item / quantity / unit / value / start / finish / worker;
  value column hidden when `value` is null.
- `AssignWorkerDialog` (new, replaces `ManualBarDialog` for empty-cell clicks on covered rows): worker select
  (only covering ACTIVE workers), scope derived from where it was opened (category row or work-item row),
  checkbox "restrict to selected rooms" revealing a room multi-select; on 409 room conflict shows a confirm step
  listing conflicts and resends with `confirmReassign: true`.
- `AutoCreateDialog`: two checkboxes (`skipWeekends`, `skipHolidays`) initialised from `settings`; disabled with a
  hint when the project has no start date.
- `ScheduleToolbar`: `DailyOutputSetting` (numeric input + "default: 2000" hint + reset) visible only when the
  user has schedule UPDATE (`route-permissions` / existing permission hook as used for the Auto-create button);
  save asks for confirmation when assignments exist.
- `lib/polishHolidays.ts`: unchanged logic; new vector test. The grid keeps using it for weekend/holiday shading;
  bar positions come from the backend (Segments), the frontend never re-derives them.
- `BarWorkerDialog` / `ManualBarDialog` / `RowLinesPanel`: manual bar creation by free duration is retired for rows
  that have assignments (duration is money-derived); kept for legacy uncovered virtual bars.
`features/project-execution/plan-actual`: `CategoryDrillDown` shows `Assign performer` when
`category.hasUnassigned && canUpdateSchedule`; navigates to the schedule tab with `?assignCategory=<id>`;
`ScheduleTab` reads the param, scrolls to the row and opens `AssignWorkerDialog` for that category.
## i18n keys (new; pl + ru, identical sets)
Prefix `projectSchedule.` in `foremen-frontend/src/locales/{pl,ru}.json`.
| Key | PL | RU |
|---|---|---|
| `viewMode.label` | Widok | Вид |
| `viewMode.byCategory` | Wg kategorii | По категориям |
| `viewMode.byWorkItem` | Wg prac | По работам |
| `autoCreate.skipWeekends` | Pomijaj weekendy | Пропускать выходные |
| `autoCreate.skipHolidays` | Pomijaj polskie święta państwowe | Пропускать польские государственные праздники |
| `autoCreate.calendarNeedsStartDate` | Ustaw datę rozpoczęcia projektu, aby używać kalendarza | Укажите дату начала проекта, чтобы использовать календарь |
| `settings.dailyOutput.label` | Dzienna wydajność pracownika (PLN netto / dzień) | Дневная выработка работника (PLN нетто / день) |
| `settings.dailyOutput.default` | Domyślnie: {{value}} | По умолчанию: {{value}} |
| `settings.dailyOutput.reset` | Przywróć domyślną | Сбросить к значению по умолчанию |
| `settings.dailyOutput.save` | Zapisz | Сохранить |
| `settings.dailyOutput.repackConfirm` | Zmiana przeliczy czasy trwania i przesunie prace. Kontynuować? | Изменение пересчитает длительности и сдвинет работы. Продолжить? |
| `settings.dailyOutput.invalid` | Podaj wartość większą od zera (max 2 miejsca po przecinku) | Укажите значение больше нуля (не более 2 знаков после запятой) |
| `roomSummary.title` | Pomieszczenia: {{name}} | Помещения: {{name}} |
| `roomSummary.room` | Pomieszczenie | Помещение |
| `roomSummary.workItem` | Praca | Работа |
| `roomSummary.quantity` | Ilość | Количество |
| `roomSummary.unit` | Jedn. | Ед. |
| `roomSummary.value` | Wartość (netto) | Стоимость (нетто) |
| `roomSummary.start` | Początek | Начало |
| `roomSummary.finish` | Koniec | Конец |
| `roomSummary.worker` | Wykonawca | Исполнитель |
| `roomSummary.empty` | Brak przypisanych pomieszczeń | Нет назначенных помещений |
| `assign.title` | Przypisz wykonawcę | Назначить исполнителя |
| `assign.worker` | Wykonawca | Исполнитель |
| `assign.scopeCategory` | Cała kategoria: {{name}} | Вся категория: {{name}} |
| `assign.scopeWorkItem` | Praca: {{name}} | Работа: {{name}} |
| `assign.restrictRooms` | Tylko wybrane pomieszczenia | Только выбранные помещения |
| `assign.rooms` | Pomieszczenia | Помещения |
| `assign.submit` | Przypisz | Назначить |
| `assign.unassign` | Usuń przypisanie | Снять назначение |
| `assign.noCoveringWorkers` | Brak pracowników z tą kategorią | Нет работников с этой категорией |
| `assign.conflict.title` | Pomieszczenia są już przypisane | Помещения уже назначены |
| `assign.conflict.body` | Przypisanie zastąpi dotychczasowych wykonawców: {{list}}. Kontynuować? | Назначение заменит текущих исполнителей: {{list}}. Продолжить? |
| `assign.conflict.confirm` | Zastąp | Заменить |
| `unassigned.badge` | Nieprzypisane: {{count}} | Не назначено: {{count}} |
| `unassigned.assignLink` | Przypisz wykonawcę | Назначить исполнителя |
| `bar.derivedResize` | Czas trwania wynika z wartości pomieszczeń i nie może być zmieniony | Длительность считается по стоимости помещений и не меняется вручную |
| `error.dailyOutputInvalid` | Nieprawidłowa dzienna wydajność | Некорректная дневная выработка |
| `error.calendarAnchorRequired` | Kalendarz wymaga daty rozpoczęcia projektu | Для календаря нужна дата начала проекта |
| `error.roomConflict` | Pomieszczenie jest już przypisane innemu wykonawcy | Помещение уже назначено другому исполнителю |
| `error.barDerived` | Pasek jest wyliczany automatycznie | Полоса рассчитывается автоматически |
## Testing strategy
Unit: `NaturalCodeComparatorTest`, `RoomValueCalculatorTest`, `RoomAllocatorTest`, `AssignmentLayoutTest`,
`WorkingCalendarTest` (uses the shared vectors), `AssignmentBarAggregatorTest`,
`AmendmentMaterializationServiceTest`, `WorkReportServiceProgressAssignmentsTest`.
Property tests (jqwik), each ≥ 100 tries:
- P1 natural order is a strict total order and equals numeric-segment order (`NaturalCodeComparatorPropertyTest`).
- P2 allocation is total and functional: every Room_Work → exactly one worker; no room split; deterministic.
- P3 per-worker intervals sequential, non-overlapping, in increasing code/room order.
- P4 balance: LPT finish-time spread ≤ max single-room duration.
- P5 calendar: no assignment Working_Half_Day on a skipped day; Σ working half-days = Σ durations; flags false = identity.
- P6 materialisation idempotence: applying twice equals once; quantity never below reported.
Integration (Testcontainers, `--tests` filters only): `ScheduleAssignmentAutoCreateIntegrationTest`,
`ScheduleAssignmentApiIntegrationTest` (assign / conflict / unassign / settings / version),
`ScheduleAdoptionIntegrationTest`, `AmendmentMaterializationIntegrationTest` (+ price seam),
`WorkReportProgressAssignmentsIntegrationTest`.
Frontend: vitest for `polishHolidays` vectors, `GanttBar` segments, `AssignWorkerDialog` (scope, rooms, conflict
confirm), `AutoCreateDialog` checkboxes, locale parity.
Run per `.kiro/steering/test-execution-rules.md`: affected classes only, results via `/tmp/for-05-10c-test.log` and the
JUnit XML.
