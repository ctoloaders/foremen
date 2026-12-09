# Implementation Plan: FOR-QA-AUTO-ROLE-COVERAGE

Order: repair the current baseline, study the shipped specs into an inventory, generate the role
matrix and the gap report, extend the harness, then write the scenarios (access control first, then
main flows per spec family, then bug-fix regressions), and finish with stabilization and
documentation. Verification runs against a live Docker stack. No production code changes; frontend
changes are limited to `data-testid` additions recorded in `testid-additions.md`.

- [ ] 1. Repair the current baseline (2026-12-09 control run: 101 failed, 29 skipped of 303)
  - [ ] 1.1 Triage the failing and skipped scenarios
    - Parse the latest `build/test-results/featureTest` XML and Cucumber JSON; classify each failure as
      test defect, environment defect or product defect; write `baseline-triage.md` with the table
      (cause, count, scenarios, fix location, owner).
    - _Requirements: 6.1_
  - [ ] 1.2 Single project-activation builder
    - Create `ProjectBuilder` that produces a project in each lifecycle stage and satisfies the current
      readiness rule for hand-over to execution; migrate the ≈40 scenarios whose setup fails on
      `PUT /api/projects/{id}` ("project not ready for hand-over").
    - _Requirements: 5.2, 6.2_
  - [ ] 1.3 Fix browser evaluation errors and timeouts
    - Replace string-based JavaScript evaluation in harness helpers with function-based evaluation
      (cause of `EvalError: Refused to evaluate a string as JavaScript`); root-cause and fix UI
      timeouts (locators, waits, slow screens) without relaxing the application's CSP.
    - _Requirements: 6.3_
  - [ ] 1.4 Fix provisioned-user login failures and stale assertions
    - Fix the fixture behind `login failed: HTTP 401` (password/status/lockout handling) and update the
      expectations of the remaining mismatching scenarios (signing status, workspace tab visibility).
    - _Requirements: 6.1, 5.1_
  - [ ] 1.5 Re-run and close the baseline
    - Run the featureTest slice; zero unexplained failures; every remaining skip tagged `@wip` or
      `@manual` with reason and owner; record product defects as new bug-report rounds.
    - _Requirements: 6.4, 8.2_

- [ ] 2. Feature inventory from specs, improvements and bug fixes
  - [ ] 2.1 Study FOR-02 (admin panel) and FOR-03 (auth system)
    - Study note per leaf spec: current capabilities after all rounds, routes/tabs, resources,
      obsolete statements, bug-fix items with ids and whether they can be automated.
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [ ] 2.2 Study FOR-04 (base entities, 22 leaf specs)
    - Same method; include dictionaries, work catalog, materials, rooms, projects.
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [ ] 2.3 Study FOR-05 (project estimate, 25 leaf specs)
    - Same method; include estimate, packages, offers/approval, signing, team, Gantt, readiness,
      collaborative estimate, rooms visual editor.
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [ ] 2.4 Study FOR-06 (project in progress, 13 leaf specs)
    - Same method; include work reporting, plan/fact, procurement OCR, purchases, payments, amendments,
      payroll cost, client communication.
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [ ] 2.5 Study FOR-07 (company-wide, 8 leaf specs)
    - Same method; staffing Gantt, company procurement, payroll, bank ledger, expense upload.
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [ ] 2.6 Study FOR-08, FOR-09, FOR-10 and FOR-12
    - AI estimate (chat, planning, rooms import), client portal (no `test-cases.md`: derive from
      `requirements.md` and code), dashboard and widgets, infrastructure (deployable checks only).
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [ ] 2.7 Study FOR-11 (delivery management, 10 leaf specs)
    - Same method; purchase planner, position approval, proformas/external orders, shipments, goods
      receipt, delivery screen v8.
    - _Requirements: 1.1, 1.2, 1.3, 1.4_
  - [ ] 2.8 Assemble the inventory
    - Merge the notes into `feature-inventory.json` and `feature-inventory.md` with stable ids
      (`F-<spec-id>`), obsolete markers and the bug-fix item list (367 closed items).
    - _Requirements: 1.5_

- [ ] 3. Role × feature matrix
  - [ ] 3.1 Matrix generator and Gradle task
    - Implement `MatrixGenerator` (seed changesets, `NAV_CONFIG`, workspace tabs, route permissions,
      backend annotations) and task `generateRoleMatrix`; member / not-member dimension for
      project-scoped features.
    - _Requirements: 2.1, 2.2, 2.3, 2.5_
  - [ ] 3.2 Role rules file
    - Create `role-rules.yaml` for rules the matrix cannot express (WORKER-only "Submit report", CLIENT
      OTP-only login, FOREMAN assigned-projects only, bypass for ADMIN) with the code reference of each.
    - _Requirements: 2.2_
  - [ ] 3.3 Generate and review the matrix
    - Run the generator for ten roles plus anonymous; produce `role-feature-matrix.json/.md`; add the
      seed-versus-live-database drift report; review with the owner and commit.
    - _Requirements: 2.2, 2.4_

- [ ] 4. Gap analysis
  - [ ] 4.1 Gap analyzer and Gradle task
    - Implement `GapAnalyzer` (Gherkin parser, tag/step/role/outcome resolution, last-result merge) and
      task `generateCoverageGap`.
    - _Requirements: 3.1, 3.2, 3.4_
  - [ ] 4.2 Produce the prioritized backlog
    - Run it against the 96 existing feature files; write `coverage-gap.md` with per-cell state and a
      P0/P1/P2 backlog sorted by priority then spec.
    - _Requirements: 3.2, 3.3_

- [ ] 5. Harness additions
  - [ ] 5.1 RoleSession
    - ACTIVE user per role, optional project membership with project role, logged-in page; password
      login for employees; OTP login for CLIENT reading the code from `otp_tokens`.
    - _Requirements: 5.1_
  - [ ] 5.2 Data builders
    - Estimate, offer (all statuses), procurement (positions, requests, shipments, receipts), work
      report (all statuses), payments/proformas, bank transactions, client messages; run-id naming and
      LIFO teardown; no dependency on developer-database rows.
    - _Requirements: 5.2, 5.3, 5.4_
  - [ ] 5.3 AI stub
    - Deterministic stand-in for the AI provider for estimate plan/chat, rooms import, OCR, analog
      search, translation, bank classification, widget draft; profile switch; `@live-ai` opt-in.
    - _Requirements: 4.8_
  - [ ] 5.4 Shared steps
    - `RoleAssertions` (menu item/tab present or absent, redirect to `/403`, API 403/404) and
      `LocaleSteps` (switch `foremen-locale`, resolve labels from `pl.json`/`ru.json`); record any
      added `data-testid` in `testid-additions.md`.
    - _Requirements: 4.2, 4.6, 8.1_
  - [ ] 5.5 Reporting and Gradle tasks
    - `CoverageReport` (feature × role MD table with totals), tasks `roleCoverageTest`, `roleTest`
      (`-DQA_ROLE`), `p0Test`, `bugfixTest`; failure evidence (screenshot, trace, last API response,
      redacted).
    - _Requirements: 7.1, 7.2, 7.4_

- [ ] 6. Scenarios
  - [ ] 6.1 P0 access-control scenarios for all families
    - For every `DENIED` and `READ_ONLY` cell and every project-scoped feature: menu/tab absence,
      direct-URL redirect to `/403`, API 403/404, cross-project isolation, client data isolation.
    - _Requirements: 4.2, 3.3_
  - [ ] 6.2 FOR-02 and FOR-03 role scenarios
    - Admin panel (roles, matrix, users, audit), employee login, OTP login, invitations, password reset,
      Google login (stubbed), session refresh, logout.
    - _Requirements: 4.1, 4.4, 4.5_
  - [ ] 6.3 FOR-04 role scenarios
    - Dictionaries, work catalog, materials, projects, rooms, work executors, per role.
    - _Requirements: 4.1, 4.4, 4.5_
  - [ ] 6.4 FOR-05 role scenarios
    - Estimate and packages, offers and approval rounds, document signing, team selection, Gantt,
      readiness, collaborative estimate, rooms visual editor, per role.
    - _Requirements: 4.1, 4.4, 4.5, 4.7_
  - [ ] 6.5 FOR-06 role scenarios
    - Work reporting and approval, plan/fact, procurement OCR (stub), purchases, materials and margin
      matrices, client payments, amendments, client communication, per role.
    - _Requirements: 4.1, 4.4, 4.5, 4.7_
  - [ ] 6.6 FOR-07 role scenarios
    - Staffing Gantt, company procurement, payroll, bank ledger, expense upload, per role.
    - _Requirements: 4.1, 4.4, 4.5_
  - [ ] 6.7 FOR-08, FOR-09 and FOR-10 role scenarios
    - AI estimate flows (stub), client portal, dashboard and widgets, per role.
    - _Requirements: 4.1, 4.4, 4.5, 4.8_
  - [ ] 6.8 FOR-11 role scenarios
    - Purchase planner, position approval, proformas and external orders, shipments, delivery board,
      goods receipt, delivery screen, per role.
    - _Requirements: 4.1, 4.4, 4.5, 4.7_
  - [ ] 6.9 Bug-fix regression scenarios: FOR-02, FOR-03, FOR-04, FOR-10
    - One `@bugfix-<id>` scenario per closed item (or a recorded non-automatable reason).
    - _Requirements: 4.3_
  - [ ] 6.10 Bug-fix regression scenarios: FOR-05
    - Same rule for the 17 bug-report specs of FOR-05.
    - _Requirements: 4.3_
  - [ ] 6.11 Bug-fix regression scenarios: FOR-06 and FOR-07
    - Same rule for FOR-06 and FOR-07 rounds.
    - _Requirements: 4.3_
  - [ ] 6.12 Bug-fix regression scenarios: FOR-11 and FOR-08
    - Same rule for FOR-11 rounds and FOR-08.
    - _Requirements: 4.3_
  - [ ] 6.13 PL and RU variants of key flows
    - Run the main flow of each family in both locales with labels from the real catalogs.
    - _Requirements: 4.6_

- [ ] 7. Stabilize and document
  - [ ] 7.1 Repeatability, parallelism and timing
    - Run the P0 slice and the full matrix twice on the same stack; confirm identical results and no
      leftover data; split into parallel forks; record durations against the 15-minute P0 target.
    - _Requirements: 7.3, 5.3_
  - [ ] 7.2 Documentation
    - Extend `foremen-qa-auto/README.md`: regenerating matrix and gap report, adding a role, a feature
      or a scenario, tag cheat-sheet, AI stub versus `@live-ai`.
    - _Requirements: 8.4_
  - [ ] 7.3 Record product defects
    - Add every product defect found while writing scenarios as a new round in the owning spec's
      `bug-report.md`.
    - _Requirements: 8.2_

- [ ] 8. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard
    (feature grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group,
    MD report template). The scenarios verify the deliverables of this spec (inventory, matrix, gap
    report, harness, role scenarios) against the live stack. Written in Russian.
  - _Requirements: 1, 2, 3, 4, 5, 6, 7_

- [ ] 9. Final checkpoint
  - Coverage report shows no uncovered P0 and P1 cell; baseline has zero unexplained failures; every
    closed bug-report item maps to a scenario or a documented reason; the feature × role MD report is
    generated; README is complete.
  - _Requirements: all_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "2.1", "2.2", "2.3", "2.4", "2.5", "2.6", "2.7", "3.1", "3.2", "4.1", "5.3", "5.4"] },
    { "id": 1, "tasks": ["1.2", "1.3", "1.4", "2.8"] },
    { "id": 2, "tasks": ["1.5", "3.3", "5.1", "5.2"] },
    { "id": 3, "tasks": ["4.2", "5.5"] },
    { "id": 4, "tasks": ["6.1"] },
    { "id": 5, "tasks": ["6.2", "6.3", "6.4", "6.5", "6.6", "6.7", "6.8"] },
    { "id": 6, "tasks": ["6.9", "6.10", "6.11", "6.12", "6.13"] },
    { "id": 7, "tasks": ["7.1", "7.3"] },
    { "id": 8, "tasks": ["7.2", "8"] },
    { "id": 9, "tasks": ["9"] }
  ]
}
```
