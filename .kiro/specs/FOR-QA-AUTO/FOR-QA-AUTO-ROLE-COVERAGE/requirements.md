# Requirements: FOR-QA-AUTO-ROLE-COVERAGE

## Introduction

FOR-QA-AUTO-ROLE-COVERAGE defines the work needed to bring the automated E2E suite
(`foremen-qa-auto`, Cucumber-JVM + Playwright-for-Java) from "selected slices per spec" to **systematic
coverage of every shipped feature for every role**. The suite today has 96 feature files and 568
scenarios grouped by the spec that introduced them. A control run on 2026-12-09 executed 303 scenarios:
173 passed, 101 failed, 29 skipped. The failures cluster in a few causes (changed readiness rule when
activating a project, browser CSP `EvalError`/timeouts in UI scenarios, test-user login), so the suite
cannot yet be trusted as a regression net.

This spec is **a study-and-planning spec**. It does not change product code. Its output is:

1. a **feature inventory** built from all shipped specs together with their later improvements and
   bug-fix rounds (`test-cases.md`, `bug-report.md`, `tasks.md`, git history of each spec);
2. a **role × feature coverage matrix** generated from the real permission model (ABAC seeds,
   `NAV_CONFIG`, workspace tabs, route permissions, project membership scoping);
3. a **gap analysis** against the existing feature files;
4. the **E2E scenario set** (Gherkin) for every feature and every role, including a regression
   scenario for each closed bug-report item, plus the harness additions they need;
5. a repaired baseline: the currently failing scenarios fixed or consciously re-scoped.

This is a QA-automation spec: it introduces no domain entities, no new user-facing UI text and no
notifications, so it carries no i18n fields or translation keys and defines no notification types.
It only verifies existing localized behavior (PL and RU). All spec documents are in English; the
`test-cases.md` run scenarios are in Russian per the `.kiro/steering/test-cases.md` standard.

### Terminology

- **Feature**: a user-visible capability delivered by one leaf spec folder (for example
  `FOR-05-07-offer-approval`), including every later improvement recorded in its `bug-report.md`
  rounds and `tasks.md`.
- **Role**: one of the ten seeded system roles — ADMIN, MANAGER, FOREMAN, WORKER, CLIENT, ESTIMATOR,
  BUYER, FINANCIER, SALESMAN, OTHER — plus the **anonymous** actor (no session) for guard scenarios.
- **Project role**: membership of a user on a project (MANAGER, FOREMAN, WORKER, CLIENT, FINANCIER).
  Data access is the combination of system role, the ABAC matrix and project membership.
- **Cell**: one (feature, role) pair in the coverage matrix.
- **Outcome class**: `FULL` (role can perform the main flow), `READ_ONLY`, `DENIED` (hidden menu,
  redirect to `/403`, HTTP 403/404 for out-of-scope data), `NOT_APPLICABLE`.
- **Bug-fix scenario**: a scenario that reproduces a closed `bug-report.md` item and asserts the fixed
  behavior.
- **run-id**: per-run unique token used to generate collision-free test data.

## Requirements

### Requirement 1 — Feature inventory from specs, improvements and bug fixes

**User Story:** As a QA lead, I want one authoritative list of everything the product does, so that no
shipped behavior is left without an E2E scenario.

#### Acceptance Criteria

1. THE study SHALL read every spec folder under `.kiro/specs/` that carries a `test-cases.md`
   (95 leaf folders at the time of writing, families FOR-02, 03, 04, 05, 06, 07, 08, 10, 11) and
   SHALL additionally cover the shipped families without a `test-cases.md` (FOR-09 client portal,
   FOR-12 infrastructure, FOR-QA-AUTO itself is excluded).
2. FOR each leaf spec THE inventory SHALL record: spec id, user-visible capabilities (from
   `requirements.md`), the routes/tabs/API areas involved, the ABAC resources involved, the number of
   documented test cases, and the list of bug-report rounds with their closed items.
3. THE inventory SHALL fold later changes into the feature they modify: improvements recorded in
   `tasks.md` of later specs and in `bug-report.md` rounds (49 files, 367 closed items, 66 open and 55
   partial at the time of writing) SHALL be attached to the originating feature, so scenarios assert
   the **current** behavior, not the original requirement text.
4. WHERE a requirement was superseded by a later change (for example a menu item moved to a project
   tab, or a rule renamed), THE inventory SHALL mark the old text obsolete and cite the superseding
   spec or commit.
5. THE inventory SHALL be stored as a machine-readable file (`feature-inventory.json`) plus a human
   summary (`feature-inventory.md`) in the spec folder, with stable feature ids (`F-<spec-id>`).

### Requirement 2 — Role × feature coverage matrix from the real permission model

**User Story:** As a QA lead, I want the matrix of which role may do what to be generated from the
actual permission data, so that scenarios follow the product instead of an out-of-date document.

#### Acceptance Criteria

1. THE matrix generator SHALL read the permission model from the sources of truth: the Liquibase seed
   changesets (`resources`, `role_resources`, `role_resource_operations`), `config/navigation.ts`
   (`NAV_CONFIG`, `requiredPermission`, `onlyForRoles`, `hiddenForRoles`), `workspaceTabs.ts`,
   `route-permissions.ts`, and the backend `@PermissionResource`/`@PermissionOperation` annotations.
2. FOR every feature and each of the ten roles plus anonymous, THE matrix SHALL assign an outcome class
   (`FULL`, `READ_ONLY`, `DENIED`, `NOT_APPLICABLE`) and SHALL record the evidence (resource +
   operations, menu/tab visibility, project-membership rule).
3. THE matrix SHALL distinguish system-role access from project-scoped access: for project-scoped
   features it SHALL define both the "member of the project" and the "not a member" outcome.
4. WHEN the live database permission matrix differs from the seeded one, THE generator SHALL report
   the drift instead of silently choosing one.
5. THE matrix SHALL be re-generated by a Gradle task so it cannot rot; the generated file SHALL be
   committed and reviewed.

### Requirement 3 — Gap analysis against the existing suite

**User Story:** As a QA lead, I want to know exactly which (feature, role, outcome) cells already have
a passing scenario, so that effort goes to the missing ones first.

#### Acceptance Criteria

1. THE analysis SHALL parse the existing feature files (96 files, 568 scenarios) and map each scenario
   to features via its `@FOR-…` tags and names, and to roles via its steps (login role, test-user
   role).
2. THE analysis SHALL produce a coverage report listing, per cell: covered by N scenarios,
   covered-but-failing, or uncovered.
3. THE analysis SHALL assign a priority: **P0** access-control cells (`DENIED` and `READ_ONLY`
   outcomes, cross-project isolation, client data isolation), **P1** main flows of each role,
   **P2** secondary flows and bug-fix regressions.
4. THE report SHALL be regenerated by a Gradle task from the repository state (feature files and
   latest run results).

### Requirement 4 — E2E scenarios for every feature and every role

**User Story:** As a QA engineer, I want a ready, uniform set of scenarios for each feature and role,
so that a new build can be accepted by running one command.

#### Acceptance Criteria

1. FOR every `FULL` or `READ_ONLY` cell THE suite SHALL contain at least one scenario that logs in as
   that role through the real UI (password login for employees, OTP for clients) and performs the
   role's main flow of the feature, asserting the visible result.
2. FOR every `DENIED` cell THE suite SHALL contain a scenario asserting the denial in the form the
   product uses: the menu item or tab is absent, a direct URL redirects to `/403`, and — where the
   feature has an API — the API returns 403 (or 404 for out-of-scope project data).
3. FOR every closed item of every `bug-report.md` THE suite SHALL contain a bug-fix scenario that
   reproduces the original symptom and asserts the fixed behavior, tagged `@bugfix` with the item id;
   items that cannot be automated (external provider, physical device) SHALL be listed with the reason
   and an alternative check.
4. SCENARIOS SHALL be grouped as Gherkin feature files per feature, using `Scenario Outline` with an
   `Examples` table over roles where the steps are identical except for the role and expected outcome,
   so adding a role changes a table row and not the step code.
5. EACH scenario SHALL carry the tags `@FOR-<nn>` (source spec), `@role-<code>`, `@P0|@P1|@P2`, and
   `@bugfix-<id>` where applicable, so any slice (one role, one spec, one priority) can be run alone.
6. SCENARIOS SHALL be bilingual-aware: key flows SHALL run in both PL and RU (locale set through the
   `foremen-locale` storage key) and assert localized labels from the real catalogs rather than
   hard-coded text.
7. SCENARIOS SHALL cover the project lifecycle stages the features depend on: DRAFT (design),
   offer sent/approved, ACTIVE (execution), COMPLETED; the data builders SHALL create these states
   through the API/DB fixtures, not by clicking through every earlier stage in each scenario.
8. THE AI-backed features (estimate planning/chat, rooms import, OCR, analog search, translation,
   bank classification, dashboard widget draft) SHALL be covered by scenarios that run against a
   deterministic stub of the AI provider by default, and by an opt-in `@live-ai` tag for runs against
   the real provider.

### Requirement 5 — Role provisioning and data builders

**User Story:** As a QA engineer, I want one reusable way to get a logged-in user of any role with the
right project membership, so that role scenarios stay short.

#### Acceptance Criteria

1. THE harness SHALL provide `RoleSession` (extension of the existing `TestUserFixture`) that creates
   an ACTIVE user of the requested role, optionally adds the user to a project with a project role,
   and returns a logged-in Playwright page (password login for employees; OTP code read from
   `otp_tokens` for clients).
2. THE harness SHALL provide data builders for: project in each lifecycle stage, rooms with
   dimensions, estimate with works in rooms, offer in each status, purchase positions and shipments,
   work reports in each status, client payments/proformas, bank transactions, client messages.
3. ALL created data SHALL be uniquely named with the run-id and removed in LIFO teardown, so the suite
   is repeatable without manual database cleanup.
4. THE builders SHALL not depend on mutable seed data of a developer database (for example specific
   project ids); a scenario SHALL create everything it asserts on.

### Requirement 6 — Repaired baseline

**User Story:** As a QA lead, I want the existing suite green or consciously re-scoped before new
scenarios are added on top of it.

#### Acceptance Criteria

1. THE 101 failing and 29 skipped scenarios of the 2026-12-09 control run SHALL be triaged into:
   test defect (stale expectation or setup), environment defect (CSP `EvalError`, timeouts, login),
   product defect. Each SHALL be fixed, re-scoped (documented reason) or filed as a product bug.
2. THE project-activation setup used by about 40 scenarios SHALL be moved into a single data builder
   that satisfies the current readiness rule, so a future rule change is fixed in one place.
3. THE browser-evaluation (`EvalError: Refused to evaluate a string as JavaScript`) and timeout
   failures SHALL be root-caused (harness evaluation helpers vs. application CSP) and fixed in the
   harness without weakening the application's security headers.
4. THE baseline run SHALL end with zero unexplained failures; every remaining skip SHALL carry a
   `@wip` or `@manual` tag with a reason and an owner.

### Requirement 7 — Reporting and execution

**User Story:** As a release owner, I want a single readable report that shows coverage and results by
role and feature.

#### Acceptance Criteria

1. THE suite SHALL provide Gradle tasks to run by role (`-DQA_ROLE=FOREMAN`), by spec
   (`-DQA_TAGS=@FOR-11`), by priority (`@P0`) and the full matrix task `roleCoverageTest`.
2. EACH run SHALL produce, besides the Cucumber report, an MD report with the table
   feature × role showing pass/fail/skipped/uncovered and totals per role and per spec, following the
   report template of `.kiro/steering/test-cases.md`.
3. THE full P0 slice (all access-control cells) SHALL complete in under 15 minutes on the Docker stack;
   the full matrix SHALL be splittable into independent slices that can run in parallel with separate
   data (run-id based), and SHALL report its total duration.
4. A scenario failure SHALL preserve evidence: screenshot, page URL, trace on failure, and the API
   response of the last failed call, with secrets redacted.

### Requirement 8 — Constraints

**User Story:** As an engineer, I want this work to stay in the test code and documentation.

#### Acceptance Criteria

1. THE work SHALL NOT change production behavior. Where a scenario needs a stable selector, THE work
   MAY add a `data-testid` attribute to the frontend and SHALL record each such addition.
2. WHERE a scenario exposes a product defect, THE work SHALL record it in the owning spec's
   `bug-report.md` (new round) rather than fixing the product inside this spec.
3. THE suite SHALL run against the Docker stack only and SHALL NOT write to or depend on a
   developer's local database content beyond its own run-id data.
4. THE documentation SHALL describe how to add a role, a feature, or a scenario, and how the matrix and
   gap report are regenerated.
