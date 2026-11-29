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

## Round 1 — validation results

Approved scope was the R10.4 link, not `ScheduleAssignmentService` or amendment materialisation.

On local ACTIVE project 9617, category "PRACE WSTĘPNE, DEMONTAŻE" (`hasUnassigned: true`, bar with no worker) renders with an amber row (`data-unassigned="true"`), the badge "Nieprzypisane prace", and "Przypisz wykonawcę". The link opens `/projects/9617/scheduleDesign?assignCategory=1`. The schedule shows that category and the read-only notice "Harmonogram jest tylko do odczytu w bieżącym statusie projektu". The worker dialog does not open, and the highlight does not clear, because an ACTIVE project schedule cannot be saved (`error.schedule.locked`). Assignment on a still-editable project status was not exercised.
