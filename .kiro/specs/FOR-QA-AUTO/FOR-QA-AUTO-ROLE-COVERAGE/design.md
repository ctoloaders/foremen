# Design: FOR-QA-AUTO-ROLE-COVERAGE

## Overview

The work has four stages, each with a machine-readable artifact that feeds the next, so the final
scenario set is derived rather than hand-guessed and can be regenerated when the product changes.

```
specs + bug reports + git history ──► feature-inventory.json
ABAC seeds + NAV_CONFIG + tabs ─────► role-feature-matrix.json   (generated, Gradle task)
feature files + last run results ───► coverage-gap.json / .md    (generated, Gradle task)
inventory × matrix × gaps ──────────► scenario backlog ──► Gherkin feature files + harness code
```

No product code changes. Frontend changes are limited to `data-testid` attributes recorded in
`testid-additions.md`.

## Stage 1 — Feature inventory

### Sources

| Source | What it gives |
|--------|---------------|
| `.kiro/specs/**/requirements.md` | capabilities, acceptance criteria |
| `.kiro/specs/**/test-cases.md` | documented cases (≈1 540 unique `TC-…` ids) and their feature grouping |
| `.kiro/specs/**/bug-report.md` | closed items per round (367), open (66), partial (55) |
| `.kiro/specs/**/tasks.md` | later improvements that change a feature |
| `git log -- .kiro/specs/<spec>` and `git log -- <paths>` | order of changes, superseding commits |
| `foremen-frontend/src/config/navigation.ts`, `workspaceTabs.ts`, `route-permissions.ts` | routes, tabs, permissions per route |
| backend `@PermissionResource` / `@RequestMapping` | API areas per resource |

### Method

For each of the 95 leaf specs a short study note is produced: *what the user can do now* (after all
rounds), *routes/tabs*, *resources*, *obsolete original statements*, *bug-fix items with ids*.
Families and sizes at the time of writing (leaf specs / documented cases / specs with bug reports):

| Family | Leaf specs | Documented cases | With bug-report |
|--------|-----------:|-----------------:|----------------:|
| FOR-02 admin panel | 3 | 34 | 0 |
| FOR-03 auth system | 11 | 190 | 1 |
| FOR-04 base entities | 22 | 547 | 3 |
| FOR-05 project estimate (design stage) | 25 | 873 | 17 |
| FOR-06 project in progress | 13 | 224 | 8 |
| FOR-07 company-wide | 8 | 173 | 6 |
| FOR-08 AI estimate | 1 | — (chat/AI cases tracked in bug report) | 1 |
| FOR-10 dashboard | 1 | 117 | 1 |
| FOR-11 delivery management | 10 | 548 | 9 |
| FOR-09 client portal, FOR-12 infrastructure | no `test-cases.md` | — | — |

Output: `feature-inventory.json`:

```json
{
  "id": "F-FOR-05-07",
  "spec": "FOR-05-project-estimate/FOR-05-07-offer-approval",
  "capabilities": ["manager proposes offer round", "client approves/rejects/requests discount"],
  "routes": ["/projects/:id/pricing"],
  "tabs": ["pricing"],
  "resources": ["OFFERS", "OFFER_ROUNDS"],
  "lifecycle": ["DRAFT", "OFFER_SENT"],
  "supersedes": [{"text": "…", "by": "FOR-05-07 round 3"}],
  "bugfixes": [{"round": 2, "item": 7, "title": "…", "automatable": true}]
}
```

## Stage 2 — Role × feature matrix

### Generator (`MatrixGenerator`, Gradle task `generateRoleMatrix`)

1. Parse the seed changesets to build `resource → role → operations` (the same data the admin panel
   shows on the "Access matrix" tab; the live DB is read through the QA DB helper for drift check).
2. Parse `NAV_CONFIG` and `workspaceTabs.ts` to map each route/tab to a `requiredPermission`
   (`resource`, `operation`) plus `onlyForRoles` / `hiddenForRoles`.
3. For each inventory feature, resolve its entry points (routes/tabs/API areas) to resources and read
   the role's operations:
   - READ only → `READ_ONLY`;
   - CREATE/UPDATE/DELETE/APPROVE present → `FULL` (the specific operations are kept as evidence);
   - no READ → `DENIED`.
4. Project-scoped features add the second dimension *member / not member*: a role that is `FULL` as a
   member is `DENIED` (404/empty list) as a non-member, except ADMIN, which bypasses the matrix.
5. Role-specific rules not expressible by the matrix (WORKER-only "Submit report" menu item,
   CLIENT OTP-only login, FOREMAN sees only assigned projects) are listed in a small hand-maintained
   `role-rules.yaml`, versioned and referenced by the generator.

Output: `role-feature-matrix.json` + `role-feature-matrix.md` (rows features, columns roles, cells
`F`, `R`, `D`, `–`). Drift between seeds and live DB is printed as a warning section.

## Stage 3 — Gap analysis

`GapAnalyzer` (Gradle task `generateCoverageGap`) parses `src/test/resources/features/**` with the
Gherkin parser, resolves each scenario's tags and steps:

- feature id from `@FOR-…` tags and a name-to-spec map;
- role from the login/provisioning step (`Given a logged-in <ROLE>`), or from the Examples column;
- outcome class from the assertion step family (`sees`, `cannot see`, `is redirected to 403`, …);
- last result from the latest Cucumber JSON/JUnit XML (pass/fail/skip).

Priority: P0 = `DENIED`/`READ_ONLY` cells and isolation checks, P1 = main flow of each role,
P2 = remaining flows and bug-fix regressions. Output `coverage-gap.md` with per-cell state and a
backlog sorted by priority then by spec.

## Stage 4 — Scenarios and harness

### Feature file layout

```
src/test/resources/features/roles/
  FOR-02/  admin-roles-and-matrix.feature
  FOR-03/  login-employee.feature  login-client-otp.feature  invitations.feature  …
  FOR-04/  projects.feature  rooms.feature  dictionaries.feature  work-catalog.feature  …
  FOR-05/  estimate.feature  offers.feature  documents-signing.feature  team.feature  gantt.feature …
  FOR-06/  work-reporting.feature  plan-fact.feature  procurement.feature  payments.feature  …
  FOR-07/  staffing-gantt.feature  company-procurement.feature  payroll.feature  bank-ledger.feature
  FOR-08/  ai-estimate.feature
  FOR-09/  client-portal.feature
  FOR-10/  dashboard.feature
  FOR-11/  deliveries.feature  board.feature  goods-receipt.feature  proformas.feature …
```

Existing `detailed/`, `for02/…for04/` files stay; the gap analysis decides which are kept, folded into
the new layout, or extended. No scenario is deleted without a recorded reason.

### Scenario pattern

```gherkin
@FOR-11 @P0
Scenario Outline: Delivery board visibility by role
  Given a project in stage "ACTIVE" with purchase positions
  And a logged-in <role> who is <membership> of the project
  When the user opens the menu
  Then the menu item "Delivery board" is <visibility>
  And opening "/deliveries/board" directly <direct>
  Examples:
    | role      | membership | visibility | direct                |
    | ADMIN     | not member | visible    | shows the board       |
    | BUYER     | member     | visible    | shows the board       |
    | WORKER    | member     | hidden     | redirects to /403     |
    | CLIENT    | member     | hidden     | redirects to /403     |
```

Rules: one outline per feature entry point; one extra scenario per bug-fix item; PL and RU variants for
the key flows through a `Given the interface language is <lang>` step reading labels from the real
`pl.json`/`ru.json` catalogs (no hard-coded UI text).

### Harness additions

| Component | Purpose |
|-----------|---------|
| `RoleSession` | ACTIVE user per role + optional project membership + logged-in page; OTP login for CLIENT |
| `ProjectBuilder` | project in DRAFT / OFFER_SENT / APPROVED / ACTIVE / COMPLETED satisfying the current readiness rule (single place) |
| `EstimateBuilder`, `OfferBuilder`, `ProcurementBuilder`, `WorkReportBuilder`, `PaymentBuilder`, `BankBuilder`, `MessageBuilder` | data per lifecycle stage via API/DB |
| `AiStub` | deterministic stand-in for the AI provider (estimate plan, rooms import, OCR, analogs, translation, classification, widget draft) selected by test profile; `@live-ai` bypasses it |
| `RoleAssertions` | shared steps: menu item present/absent, tab present/absent, redirect to `/403`, API 403/404 |
| `LocaleSteps` | switches `foremen-locale`, resolves labels from catalogs |
| `CoverageReport` | writes the feature × role MD table after each run |

### Baseline repair (stage 0)

Triage table of the 2026-12-09 failures drives the first tasks:

| Cause | Count | Fix location |
|-------|------:|--------------|
| `PUT /api/projects/N` rejected: project not ready for hand-over to execution | 40 | `ProjectBuilder` (one place) |
| Playwright timeouts in UI scenarios | 25 | locators/waits; root-cause slow screens |
| `EvalError: Refused to evaluate a string as JavaScript` | 11 | replace string-evaluation helpers with function-based evaluation |
| `login failed: HTTP 401` for provisioned user | 7 | fixture password/status handling |
| assertion mismatches (signing status, workspace tab) | ~18 | per-scenario expectation updates |

### Execution model

- Tags select slices: `@role-FOREMAN`, `@FOR-11`, `@P0`, `@bugfix`.
- Gradle tasks: `roleCoverageTest` (everything), `roleTest -DQA_ROLE=…`, `p0Test`,
  `bugfixTest`, plus `generateRoleMatrix` and `generateCoverageGap`.
- Parallelism: slices per spec family run as separate JVM forks; every scenario uses run-id data, so
  forks do not collide. Target: P0 ≤ 15 min; full matrix reports total time.
- Evidence on failure: screenshot, trace, last API response (redacted), page URL.

## Correctness properties

1. **Derivation**: every cell of `role-feature-matrix` is computed from the permission sources; a
   change to the seeds changes the matrix on the next generation.
2. **Completeness**: after the work, the coverage report shows no uncovered P0 cell and no uncovered
   P1 cell; remaining uncovered P2 cells are listed with a reason.
3. **Traceability**: each scenario id maps to a feature id (and bug-fix id when applicable); each
   closed bug-report item maps to a scenario or to a documented non-automatable reason.
4. **Repeatability**: running any slice twice in a row on the same stack leaves no data behind and
   produces the same result.
5. **Isolation**: no scenario depends on rows that it did not create.

## Risks and mitigations

| Risk | Mitigation |
|------|-----------|
| Specs describe superseded behavior | inventory marks obsolete statements; scenarios assert current behavior verified in the running app |
| Matrix generator diverges from guards implemented in code (menu rules) | `role-rules.yaml` for non-matrix rules; P0 scenarios verify UI and API independently |
| AI providers unavailable or costly | `AiStub` default; `@live-ai` opt-in; credentials expiry is reported as skipped, not failed |
| Long suite runtime | tag slicing, parallel forks, API-based data builders instead of UI set-up |
| Test defects hide product defects | defects found are recorded as new bug-report rounds in the owning spec |

## Out of scope

Performance and load testing, visual regression, mobile-native testing, penetration testing, and any
change of product behavior.
