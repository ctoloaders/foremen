# FOR-QA-AUTO-ROLE-COVERAGE: E2E scenarios for every feature and every role

Child spec of FOR-QA-AUTO. It plans and then delivers E2E coverage of the whole shipped product by
role, derived from the existing specs, their later improvements and bug-fix rounds.

## Why

The suite has 96 feature files / 568 scenarios organized by the spec that introduced them. The control
run of 2026-12-09 executed 303 scenarios with 173 passed, 101 failed and 29 skipped, and there is no
view of which (feature, role) pairs are covered. Access control is the product's central concern
(10 roles, 67 resources, project scoping), so coverage must be measured per role.

## What the spec delivers

1. Baseline repair of the failing scenarios (readiness-rule setup, browser evaluation/timeouts,
   test-user login, stale expectations).
2. `feature-inventory.json/.md`: all shipped features, folded with later changes and 367 closed bug-fix
   items.
3. `role-feature-matrix.json/.md`: generated from ABAC seeds, menu/tab/route permissions and project
   scoping, for ten roles plus anonymous.
4. `coverage-gap.md`: existing coverage per cell with P0/P1/P2 backlog.
5. Harness: `RoleSession`, data builders per lifecycle stage, `AiStub`, shared access assertions, locale
   steps, feature × role report.
6. Gherkin scenarios per feature and role, bug-fix regressions, PL/RU variants.

## Files

| File | Content |
|------|---------|
| `requirements.md` | 8 requirements |
| `design.md` | four-stage pipeline, scenario pattern, harness, risks |
| `tasks.md` | 9 top-level tasks with dependency waves |
| `test-cases.md` | acceptance scenarios in Russian |

## Status

Specification only. Implementation has not started; no product code changes are planned.
