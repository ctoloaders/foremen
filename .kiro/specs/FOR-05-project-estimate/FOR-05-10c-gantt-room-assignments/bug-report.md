# Bug report: FOR-05-10c-gantt-room-assignments

Screen URL: https://dev.foremen.eu/projects/5/planActual

## Round 1 (2026-11-29)

- [x] 1. Highlight a work category that has unassigned works, including works added in an annex, and allow assigning a worker
  - Triage: observed — a category on plan/actual is not highlighted when it still has works with no worker, and there is no control to assign one. Annex-added works are included in that gap. Expected — the category row is visually marked, and a manager (or other caller who may update the schedule) can assign a worker to those works.
  - Feature-sized. This is not a small defect in the shipped overlay. FOR-05-10c R5.5, R7, and R10 already specify it, and that spec is not implemented: `tasks.md` leaves manual assignment (task 5) and amendment materialisation (task 6) unchecked, and there is no `ScheduleAssignmentService`. Plan/actual (`PlanActualService`) only draws categories that already exist as schedule rows; it has no `hasUnassigned` flag. R10.4's intended plan/actual behavior is narrower than an inline assign dialog: the tab stays read-only and shows an "Assign performer" link, only for `WORK_SCHEDULE` UPDATE, which opens the schedule tab on `?assignCategory=<id>`. R10.1 says works materialised from an effective amendment stay unassigned until that assignment. Doing the user's request properly means building that assignment path (and materialisation, if annex lines are not yet real estimate room quantities), not a button on FOR-06-02.
  - Recommended split: implement FOR-05-10c tasks 5 and 5.4 (assignment API, assign dialog, unassigned marker, plan/actual link), plus task 6 when annex lines must become estimate room works first. Do not fold that into the FOR-06-02 approval round.
  - New user-facing strings, once the spec is built (PL and RU): unassigned marker, "Assign performer". No new persisted i18n columns; category and worker names stay on their existing entities. Notifications: none in FOR-05-10c.
  - _Requirements: FOR-05-10c R5.5, R7, R8, R10.1, R10.2, R10.4_
  - _Depends on: none_
- [x] V1. Validate Round 1 in the browser
  - Only after the assignment path exists. On https://dev.foremen.eu/projects/5/planActual (locally, the same project): a category with unassigned room works, including a work that came from an effective annex, is highlighted; a caller with `WORK_SCHEDULE` UPDATE can assign a worker; a caller without UPDATE sees the highlight and no assign action. After assignment the highlight clears for that work.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — blocked on the FOR-05-10c assignment and annex-materialisation work; not safe to parallelize with a plan/actual-only patch.
- **Wave 2:** V1 — browser validation, depends on 1.

## Round 2 (2026-11-29)

Screen URL: https://dev.foremen.eu/projects/5/planActual

Feature-sized. These three lines are the unimplemented assignment model of this spec (tasks 1, 4, and 5 are still `[ ]`; there is no `project_schedule_assignments` table and no `ScheduleAssignmentService`). They are not a patch on the plan/actual overlay. Round 1 only shipped the R10.4 link to `scheduleDesign`, and that page refuses writes while the project is `ACTIVE` (`error.schedule.locked`). Recommended path: implement the assignment slice of this spec (adoption, expanded assignment rows, manual assign) and change R10.4 so the matrix lives on plan/actual. Leave the working calendar (task 3), amendment materialisation (task 6), and the work-report filter (task 7) out of this round unless a "new work" is not yet an estimate room quantity.

- [x] 1. Data migration: the schedule must account for how works and rooms are distributed among workers. Works that are already assigned only to a work group must be distributed
  - Triage: observed — a worker is stored only as a category bar (`ProjectScheduleBar` per worker and work category). Nothing records which work item or room that worker owns, so plan/actual cannot show or edit a distribution. Expected — existing category bars are adopted into room assignments: each room of a work item goes to exactly one of the workers who already have a bar in that category, covering the room's full planned quantity. Layer: backend. Suspect: new `project_schedule_assignments` plus the R12.2 adoption on first read (`assignments_adopted`). Liquibase creates the table only; it does not rewrite rows (R12.1). Distribution follows R3.4 (one covering worker takes every room) and R3.5 (several covering workers split whole rooms by value, never a fraction of one room).
  - _Requirements: FOR-05-10c R1, R3.4, R3.5, R12.2, R12.3_
  - _Depends on: none_
- [x] 2. In the schedule, keep the bar for the whole work group, and when it is expanded show who is assigned to which work and in what volume. Add a workers column with the assigned workers' names
  - Triage: observed — expanding a category on plan/actual (`CategoryDrillDown.tsx`) lists work item, room, and quantities, with no worker. Expected — the category bar stays; the expanded rows name the worker assigned to each work and the quantity that assignment covers, in a workers column. Layer: both. Suspect: `ScheduleView` assignment fields, `PlanActualCategory` cells, `CategoryDrillDown.tsx`. Volume is the full room quantity of that assignment, not a split of one room.
  - _Requirements: FOR-05-10c R5.1, R5.2, R5.3; FOR-06-02 drill-down is the surface_
  - _Depends on: 1_
- [x] 3. Assign a worker to a new work, or to a work with no worker, without leaving for the schedule page. Show volumes by room in place: rows are work types, columns are rooms. Let one worker take a whole work in every room, or every work in one room, or check cells for one worker and save, then pick another worker and save the same way
  - Triage: observed — "Przypisz wykonawcę" is a link to `/scheduleDesign?assignCategory=<id>` (`PlanActualGantt.tsx`, `CategoryDrillDown.tsx`). On an ACTIVE project that page is read-only, so the assignment cannot be saved. Expected — the matrix opens on this plan/actual category. Rows are work items, columns are rooms, a cell shows the planned quantity. One save assigns the selected worker to a whole work item (all rooms), to every work item in one room, or to the checked cells. A later save with another worker covers the remaining cells. Layer: both. Suspect: a new assign endpoint under `WORK_SCHEDULE` UPDATE (R7), and a matrix in place of the link. This replaces R10.4's navigation. A cell already owned by someone else follows R7.4 (409 until the user confirms the reassignment).
  - Open decision: project 5 is the live plan/actual screen, and an ACTIVE schedule rejects every write today, including ADMIN. This round needs assignment writes on an ACTIVE project. It does not unlock moving or resizing schedule bars.
  - New user-facing strings (PL and RU, no new persisted i18n columns): workers column header, matrix title, "whole work", "whole room", save, reassignment confirm. Worker, work, and room names stay on their existing entities. Notifications: none.
  - _Requirements: FOR-05-10c R7.1, R7.2, R7.3, R7.4, R7.10, R10.2, R10.4 (this round replaces the link)_
  - _Depends on: 1_
- [x] V2. Validate Round 2 in the browser
  - On the local plan/actual screen for an ACTIVE project whose schedule still has only category bars: after open, those bars have been adopted into room assignments and a second open does not redistribute them. Expanding a category shows the workers column with names and quantities, and the category bar is still there. The assign control does not navigate to schedule design. From the matrix, save one worker on a whole work, one worker on a whole room, and one worker on checked cells, then a second worker on the remaining cells. A caller without `WORK_SCHEDULE` UPDATE sees the column and no matrix. Bar drag on the schedule page stays locked.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — assignment table and adoption of existing category bars.
- **Wave 2:** 2 — workers column on the expanded plan/actual category. Same screen as 3, so it lands first.
- **Wave 3:** 3 — in-place assignment matrix and the ACTIVE-project assignment write.
- **Wave 4:** V2 — browser validation, depends on every leaf.

## Round 2 — validation results

Local stack. Project 5 is not in the local database.

1. Opening plan/actual for project 2 (15 worker category bars, schedule version 21) adopted 335 room assignments, one worker per room, and set `assignments_adopted`. A second open left the count at 335 and the version at 21. Liquibase changesets 284 and 285 only created the table and columns.
2. On ACTIVE project 9617 the category bar stays. Expanding it shows the "Pracownicy" column. After the save below, both rooms show the worker's name next to the planned quantity.
3. "Przypisz wykonawcę" stays on `/projects/9617/planActual`. The matrix has work rows and room columns (Salon, Sypialnia), quantities in the cells, and a worker select. Clicking the work name assigned that worker to both rooms (`POST /api/project-schedules/assignments` → 204) while the project is ACTIVE. The room-header and checked-cell buttons use the same save; they were on screen and were not clicked separately. The category has one covering worker, so a second worker was not saved. Each save writes one `ASSIGN_ROOMS` audit row on `ProjectScheduleEntity`.

Side effect: project 9617's work "Zabezpieczenie na czas prac…" in Salon and Sypialnia is now assigned to the project's worker. Project 2's category bars were adopted into 335 room rows.

## Round 1 — validation results

Approved scope was the R10.4 link, not `ScheduleAssignmentService` or amendment materialisation.

On local ACTIVE project 9617, category "PRACE WSTĘPNE, DEMONTAŻE" (`hasUnassigned: true`, bar with no worker) renders with an amber row (`data-unassigned="true"`), the badge "Nieprzypisane prace", and "Przypisz wykonawcę". The link opens `/projects/9617/scheduleDesign?assignCategory=1`. The schedule shows that category and the read-only notice "Harmonogram jest tylko do odczytu w bieżącym statusie projektu". The worker dialog does not open, and the highlight does not clear, because an ACTIVE project schedule cannot be saved (`error.schedule.locked`). Assignment on a still-editable project status was not exercised.

## Round 3 (2026-11-30)

Screen URL: http://localhost:3000/projects/9617/planActual

The category row packs the trajectory badge ("Po planie"), the unassigned badge, and "Przypisz wykonawcę" into the same flex line as the schedule bar (`PlanActualGantt.tsx`). The expanded area is two stacked tables (`AssignmentMatrix` plus a flat work/room list in `CategoryDrillDown.tsx`), so a row does not read as one work. The quantities the cells need (planned, pending, confirmed) are already on `PlanActualCategory.cells`. Clicking the category bar already opens `PendingReportsDialog`. This round only changes that layout. It does not add a table or a new approval path.

- [x] 1. The "on plan", "unassigned works", and "add a worker" controls overlap the schedule row
  - Triage: observed — those controls sit in the category flex row and cover the bar. Expected — the bar stays clear; the controls stay in the label column or wrap under the category name. Layer: frontend. Suspect: `PlanActualGantt.tsx` label button plus the assign button that follows it.
  - _Requirements: FOR-05-10c R5.5, R10.2_
  - _Depends on: none_
- [x] 2. Expanding a category makes every row ambiguous, and the table falls apart
  - Triage: observed — the drill-down is a flat list (work, room, worker, quantities as columns) under a second assignment grid. Expected — one grid whose axes are obvious. Layer: frontend. Suspect: `CategoryDrillDown.tsx`, `AssignmentMatrix.tsx`.
  - _Requirements: FOR-05-10c R5.2, R7.10_
  - _Depends on: 3, 4_
- [x] 3. Viewing works shows the work name on the row, the room name on the column, and in the cell the volumes: plan, awaiting a report, an approved report, and unassigned work
  - Triage: observed — room is a column of a list, not a header, and a cell is one quantity. Expected — rows are work items, columns are rooms, and each cell shows planned, pending, confirmed, and the unassigned quantity. Layer: frontend. Suspect: `CategoryDrillDown.tsx`.
  - _Requirements: FOR-05-10c R5.2, R5.3, R7.10; FOR-06-02 drill-down quantities_
  - _Depends on: none_
- [x] 4. Expanding a work shows one row per worker
  - Triage: observed — workers are a single column on the flat list. Expected — expanding a work row lists that work's workers, each with the rooms and volumes they hold. Layer: frontend. Suspect: `CategoryDrillDown.tsx`.
  - _Requirements: FOR-05-10c R5.1, R5.3_
  - _Depends on: 3_
- [x] 5. Clicking a cell approves pending reports the same way a click on the category bar does
  - Triage: observed — only the category bar opens `PendingReportsDialog`. Expected — a cell click opens that same dialog for the reports of that work and room. The category-bar click stays. Layer: frontend. Suspect: `PlanActualGantt.tsx`, `PendingReportsDialog`.
  - _Requirements: FOR-06-02 category-bar approval; FOR-05-10c R5.2 is the cell_
  - _Depends on: 3_
- [x] V3. Validate Round 3 in the browser
  - On `/projects/9617/planActual`, the category bar is not covered by the three controls. Expanding a category shows work rows and room columns, with plan / pending / approved / unassigned in each cell. Expanding a work lists its workers. Clicking a cell with a pending report opens the same approval dialog as the category bar.
  - _Depends on: 1, 2, 3, 4, 5_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 1 — move the category controls off the bar. Same file as the cell click, so it lands first.
- **Wave 2:** 3 — work-by-room volume grid. Replaces the flat drill-down that 4 and 5 sit on.
- **Wave 3:** 4, 5 — worker rows and the cell approval click. 4 and 5 touch the new grid; 5 also touches the dialog.
- **Wave 4:** 2 — the expanded table reads as that grid. Depends on 3 and 4.
- **Wave 5:** V3 — browser validation, depends on every leaf.

## Round 3 — validation results

Local `/projects/9617/planActual`, category "PRACE WSTĘPNE, DEMONTAŻE".

1. "Zgodnie z planem", "Nieprzypisane prace", and "Przypisz wykonawcę" sit under the category name. Their boxes end before the bar starts.
2–4. Expanding the category shows one work row and room columns Salon and Sypialnia. Each cell reads Plan / Oczekujące / Zatwierdzone / Nieprzypisane (Salon: 30 / 0 / 9 / 0). Expanding the work adds a row named with the assigned worker. The assignment grid stays closed until "Przypisz wykonawcę".
5. Clicking the Salon cell opens "Oczekujące raporty" titled with the work and "Salon", the same dialog as the category bar. This cell has no pending report, so the dialog says there is nothing to approve.

## Bug report — Round 4 (2026-11-30)

Screen: `http://localhost:3000/projects/9617/planActual`. After a worker is given the rooms of "Zabezpieczenie na czas prac…", the category still reads as unassigned.

- [x] 1. Assigned rooms stay marked unassigned
  - Triage: observed — both rooms of that work have worker 17907 and Nieprzypisane 0, but the category stays amber because two effective annex works (Rozbiórki ściany murowanej, Naprawa posadzek) are not estimate cells and still flip `hasUnassigned`. Expected — a room with a worker is not unassigned, and an annex room that has no worker appears in the grid so it can be assigned. Layer: backend. Suspect: `PlanActualService.hasUnassigned`.
  - _Requirements: FOR-05-10c R5.5, R10.2_
  - _Depends on: none_
- [x] V4. Validate Round 4 in the browser
  - On `/projects/9617/planActual`, the assigned work shows Nieprzypisane 0. The annex rooms show their own unassigned quantities. The category badge stays only while those rooms have no worker.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 4

- **Wave 1:** 1 — annex rooms become cells, and an adopted category is unassigned only when a cell has no worker.
- **Wave 2:** V4 — browser validation.

## Round 4 — validation results

Local `/projects/9617/planActual`, category "PRACE WSTĘPNE, DEMONTAŻE".

The assigned work "Zabezpieczenie na czas prac okien, drzwi, drogi transportu" reads Nieprzypisane 0 in Salon and Sypialnia. The category stays "Nieprzypisane prace" because three annex rooms now appear in the grid without a worker: Rozbiórki ściany murowanej (Salon 3, Sypialnia 2) and Naprawa posadzek i stropu po pracach wyburzeniowych (Salon 1). Those rooms can be given a worker from "Przypisz wykonawcę".

## Round 5 (2026-12-01)

Screen URL: https://dev.foremen.eu/projects/32/scheduleDesign (owning spec: FOR-05-10c)

Reported: assignment at the work / room / worker level is still not visible on the schedule design screen, only work group / worker.

- [x] 1. Default Gantt view shows, per worker, one bar of the work planned for them in the work-category row
  - Triage: observed, the schedule design screen shows category bars per worker but not which works or rooms the worker owns. Expected, the collapsed view is one bar per worker inside each work category, sized from the worker's assigned volume. Layer: frontend. Suspect: `GanttGrid.tsx`, `GanttRow.tsx`, `GanttBar.tsx`, `ScheduleTab.tsx`.
  - _Requirements: FOR-05-10c R5.1, R5.2_
  - _Depends on: none_
- [x] 2. Expanding a category shows the same work x room matrix as plan/actual, plus a per-worker workload summary
  - Triage: confirmed by the user, the matrix is the plan/actual one (`project-execution/plan-actual/components/AssignmentMatrix.tsx`, used by `CategoryDrillDown.tsx`). Reuse it on the schedule design screen (move it to a shared location if needed) instead of building a second one. It is not tied to the calendar or chart scale. Plan quantities come from the schedule view, since this screen has no report cells. Each worker gets a summary of assigned volume (quantity, value, count of works and rooms). Layer: both (the schedule view must expose assignment cells and per-worker totals). Suspect: `ScheduleView`, `ScheduleAssignmentService`, `features/project-schedule`. New PL and RU strings: summary labels, matrix headers.
  - _Requirements: FOR-05-10c R5.2, R5.3, R7_
  - _Depends on: 1_
- [x] 3. Auto-create asks for a distribution mode: by work or by room
  - Triage: feature-sized (changes the allocation algorithm, the request contract, and the dialog). Observed, `AutoCreateRequest` carries only `version`; `RoomAllocator` / `ProjectScheduleService.autoCreate` use one fixed rule (natural work-item order, rooms first, whole rooms split by value, R3). Expected, the manager or foreman picks one mode in `AutoCreateDialog`. Total volume is divided among the suitable (covering) workers, then distributed in order. Mode "by work": the full volume of one work goes to the first worker across all rooms; if capacity remains, the next work, and so on. Mode "by room": take one room and give the first worker every work of the category in it until capacity runs out.
  - Open questions: capacity measure (money against daily output, or quantity); what happens to a work or room that does not fit the remaining capacity (whole to the next worker, or split); worker order (team list or by load).
  - Layer: both. Suspect: `AutoCreateRequest` (new `mode`, default keeps current behavior), `RoomAllocator`, `ProjectScheduleService.autoCreate`, `AutoCreateDialog.tsx`, openapi bot toolset. New PL and RU strings: mode label and two options. Notifications: none.
  - Recommended: amend FOR-05-10c R3 (requirements and design) first, then implement.
  - _Requirements: FOR-05-10c R3.1 to R3.5 (amended)_
  - _Depends on: none_
- [x] V5. Validate Round 5 in the browser
  - On the schedule design screen of a project in an editable status: one bar per worker per category; expanding shows the work x room matrix and per-worker summary; auto-create with each mode gives the described distribution.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) — Round 5

- **Wave 1 (parallel):** 1, 3 — different areas; 3 needs the open questions answered first.
- **Wave 2:** 2 — reuses the row component changed in 1.
- **Wave 3:** V5 — validation, depends on all.


## Round 5 - decisions and validation results

Decisions from the user: capacity is the worker's output per day at sales price. It is a new number on the worker profile (users.daily_output_norm, changeset 392, WORKER only, > 0); empty means the default 2000 (foremen.schedule.daily-output-per-worker). A work or room is never split: a worker may exceed the norm so a whole work (by work) or whole room (by room) stays with one worker. Workers go in team-list order. Each category's value is divided in proportion to the workers' norms, then handed out whole.

Local stack, DRAFT project 8687 (one worker), http://localhost:3000/projects/8687/scheduleDesign.
1. The collapsed view shows one bar per worker in the category row (already so); the new per-worker table under the legend shows works, rooms1. The collapseue1. The collapsed view shows one barg the category shows the plan/actual matrix (works as rows, rooms as columns, quantity and worker name per cell, worker select, save). Assign saves are not re-run here; the component is the shared plan/actual one.
3. The auto-create dialog offers "Wedlug prac" / "Wedlug pomieszczen". `POST auto-create` with BY_WORK and BY_ROOM both returned the version bump, the bar, and the cell owners. With one worker both modes give the same result, so the split between several workers is covered by `CapacityAllocatorTest` only, not in the browser.
Not checked in the browser: the new "Norma wydajnosci" field in the user form (covered by tsc and the schema only).

## Round 5 - second validation pass

- Fixed three stale frontend tests that were failing before this round: `plan-actual/__tests__/components.test.tsx` (react-i18next mock without `initReactI18next`; assertions moved to the work row and room column; the removed report deep-link assertion dropped) and `users/__tests__/preservation.test.tsx` (fetch stub lacked `headers` and `text`). `project-schedule`, `users` and `project-execution` suites: 658 tests pass.
- Browser, user form: the "Norma wydajnosci na dzien (cena sprzedazy)" field appears for a WORKER; saving 3500 stored `users.daily_output_norm = 3500.00`.
- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Browser,- Brr worker.
