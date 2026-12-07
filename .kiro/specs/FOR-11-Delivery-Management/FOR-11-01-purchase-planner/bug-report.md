# Bug report: FOR-11-01-purchase-planner

Screen URL: http://localhost:3000/deliveries?project=<id> (planner, board tab)

## Round 1 (2026-11-16)

Source: e2e run of `foremen-qa-auto/e2e/tests/for11/01-purchase-planner` (94 passed, 8 skipped as bugs).
Evidence: `tests/for11/01-purchase-planner/FINDINGS.md`.

- [x] 1. An emptied request disappears from the planner, so "Delete empty request" is unreachable
  - Triage: observed: after its last position is removed the request is still returned by `GET /api/purchase-requests` (`positionCount: 0`) but `GET /api/purchase-positions/planner/groups` no longer returns its group, so the header action never shows; expected: the empty request group stays visible with "Delete" (R15.2). Layer: both. Suspect: `service/procurement/planner/PlannerGroupService.java` (groups built from positions only), `components/RequestHeaderActions.tsx` (`canDelete` needs `positionCount === 0`).
  - _Requirements: R15.2, R3.1, R3.2_
  - _Depends on: none_
- [x] 2. Buyer board cards ignore the API payload (model "—", no price/ceiling block, no over-ceiling warning)
  - Triage: observed: card shows "—" for the model and no `board-card-money`; expected: material (photo, model, producer), sale price as ceiling next to the purchase price, "Powyżej limitu" warning. Layer: frontend. Suspect: `features/purchase-planner/types/index.ts` (`BoardCard` is flat, backend `BoardService.BoardCard` nests `material{}`/`money{}`), `components/BoardCard.tsx`, `BoardColumn.tsx`.
  - _Requirements: R16.1_
  - _Depends on: none_
- [x] 3. "Dodaj pozycję" does nothing; positions cannot be created from the UI (also found by FOR-11-00)
  - Triage: observed: the button has no handler; expected: it opens the create sheet. Layer: frontend. Suspect: `PurchasePlannerPage.tsx` renders `<PlannerTab … />` without `onAddPosition`; `PositionFormSheet` is mounted only in edit mode (`RowActionsMenu.tsx`).
  - _Requirements: R13.2, R14.1; FOR-11-00 R17.8, R20.6_
  - _Depends on: none_
- [x] 4. The edit sheet of an existing position cannot be saved (project and material lost on open)
  - Triage: observed: project and material are empty on open, save fails with the raw "Number must be greater than 0"; expected: the sheet is prefilled and saves; server errors keep input. Layer: frontend. Suspect: `components/PositionFormSheet.tsx` (project `Select` `onValueChange` fires with an empty value and resets `projectId`/`plannedMaterialId`), `schemas/position-form.ts` (raw message).
  - _Requirements: R14.1, R14.4, R14.7_
  - _Depends on: 3_ (same component)
- [x] 5. Every URL filter change remounts the whole page, so text typed into the planner search is lost (found during validation)
  - Triage: observed: TC-B1-02 typed a search right after toggling "Pilne"; the `q` filter never reached the URL and the box was empty; live check showed every query-string change remounts the route subtree (all node ids change). Expected: filters kept in the URL update without a remount (R12.3). Layer: frontend (app shell, all pages). Cause: `foremen-frontend/src/app/layout/RouteErrorBoundary.tsx` keyed the boundary by `location.key`, which changes on every navigation, including `replace` of the query string.
  - _Requirements: R12.3_
  - _Depends on: none_
- [x] V1. Validate Round 1
  - Rebuild, remove `.skip` from the BUG tests, run `npx e2e run tests/for11/01-purchase-planner`.
  - _Depends on: 1, 2, 3, 4, 5_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 1, 2, 3 — different files.
- **Wave 2:** 4 — depends on 3 (`PositionFormSheet.tsx`).
- **Wave 3:** V1

## Round 1 — fixes and validation results (2026-11-16)

| Bug | Fix | Files |
|-----|-----|-------|
| 1 | For `groupBy=REQUEST` with no row-narrowing filter, request groups without positions are added (count 0, project scope applied), so "Delete empty request" is reachable. | `service/procurement/planner/PlannerGroupService.java`, `PlannerQueryService.java` |
| 2 | `BoardCard` type follows the backend shape (`material{}`, `money{}`); model, producer, photo, price/ceiling block and "Powyżej limitu" render. | `features/purchase-planner/types/index.ts`, `components/BoardCard.tsx`, `BoardColumn.tsx`, `PositionDrawer.tsx` |
| 3 | `PlannerTab` opens `PositionFormSheet` in create mode from "Dodaj pozycję" (default project = current filter). | `components/PlannerTab.tsx` |
| 4 | The project `Select` ignores empty/unchanged values (no reset on open); the schema uses the localized `purchasePlanner.form.validation.project`. | `components/PositionFormSheet.tsx`, `schemas/position-form.ts` |
| 5 | The route error boundary is keyed by `pathname` instead of `location.key`. | `app/layout/RouteErrorBoundary.tsx` |

Tests: `PlannerGroupsIntegrationTest` (new case `emptyRequestStaysVisible`), `PlannerGroupServiceTest`,
`PlannerAbacMatrixIntegrationTest`; vitest `purchase-planner` (fixtures updated, new form test).
The e2e test TC-B4-03 now injects the server refusal (a note-only edit is legal for any status).
Validation: `npx e2e run tests/for11/01-purchase-planner` — 0 failed, all former BUG tests unskipped;
full `tests/for10 tests/for11` run green (see FOR-11-00 report).

## Round 2 (2026-11-29)

Screen URL: https://dev.foremen.eu/deliveries

- [x] 1. Pending requests can be managed the same way as on position approvals: see the approval history, send a proposal to the client, and receive the client's approval or counter-proposal
  - Triage: observed — `/deliveries` plans and groups requests, and client agreement happens on the project `positionApprovals` tab. A pending request on the deliveries page has no approval history and no propose / client-decision actions. Expected — a pending request on this page shows the same rounds: history, a proposal to the client, and the client's accept or counter-proposal, without a second approval model. Layer: both. Suspect: `PurchasePlannerPage` request group, reusing `FOR-11-02` round actions and history.
  - Not a new entity. The rounds, the client surface, and the notifications stay the ones FOR-11-02 already has. This leaf adds them to the deliveries request.
  - _Requirements: FOR-11-01 R12, R15; FOR-11-02 approval rounds_
  - _Depends on: none_
- [~] V2. Validate Round 2 in the browser
  - On `/deliveries`, open a pending request: the approval history is visible, a proposal can be sent, and a client accept or counter-proposal on that request shows up in the same history.
  - _Depends on: 1_
  - Partial. On `/deliveries`, expanding "Bez zlecenia" shows "Historia uzgodnień" and "Wyślij do klienta" on each row. The history drawer opened for a tile. A client accept or counter-proposal was not produced in this pass, so that half of the drawer was not seen.

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — approval history and actions on the deliveries request, reusing the position-approval rounds.
- **Wave 2:** V2 — browser validation, depends on 1.

## Round 3 (2026-11-29)

Screen URL: http://localhost:3000/deliveries

- [x] 1. "Send to client" on a material that is already past approval returns 409. Hide the button on those cards
  - Triage: observed — every planner card renders "Wyślij do klienta", and sending a position whose status is no longer open for a decision answers 409. Expected — the button is absent on those cards, so the call is not made. Layer: frontend. Suspect: `PlannerDataRow.tsx` always renders `approval-send-${positionId}` and posts `sendForDecision` with no status check. The send endpoint stays the FOR-11-02 one; only the deliveries card changes.
  - _Requirements: FOR-11-01 R12, R15; FOR-11-02 send-for-decision_
  - _Depends on: none_
- [x] 2. On a mobile layout the cards run past the screen width
  - Triage: observed — a planner card is wider than the viewport and the page scrolls sideways. Expected — the card stays inside the screen width. Layer: frontend. Suspect: `PlannerRowCells.tsx` (`PlannerRowCard`) and the planner table/card container, a min-width or nowrap row without a wrapping constraint.
  - _Requirements: FOR-11-01 R16_
  - _Depends on: none_
- [x] 3. Checkboxes can select materials from different projects. Forbid that, and on the inactive checkbox show a hover that the row belongs to another project
  - Triage: observed — ticks accumulate across projects; the quick-purchase path only notices afterwards (`quickMixedProjects`). Expected — the first ticked row fixes the project; checkboxes of other projects are disabled, and hovering a disabled checkbox says the row is from another project. Layer: frontend. Suspect: `PlannerTab.tsx` `toggleSelect` (no project guard) and the checkbox in `PlannerDataRow.tsx`.
  - _Requirements: FOR-11-01 planner selection; FOR-11-06 R11 (one project)_
  - _Depends on: none_

- [x] V3. Validate Round 3 in the browser
  - On `/deliveries`, a card past approval has no "Wyślij do klienta". A phone-width layout does not scroll sideways. After one tick, a checkbox from another project is disabled and its hover names the other project.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 2 — card width, `PlannerRowCells.tsx` only.
- **Wave 2:** 1 — hide "Wyślij do klienta" in `PlannerDataRow.tsx`.
- **Wave 3:** 3 — disable another project's checkbox; same row file as 1, plus `PlannerTab.tsx`.
- **Wave 4:** V3 — browser validation, depends on 1, 2, 3.

## Round 3 — validation results

Checked on `http://localhost:3000/deliveries` after the frontend image rebuild, group "Bez zlecenia" expanded, viewport about 490px wide.

- 1. "Wyślij do klienta" is only on the two PLANNED positions (`approval-send-5237`, `approval-send-900002`). The other nine cards have history and no send button.
- 2. Page `scrollWidth` equals the viewport width. Each card is about 295px and ends inside the window.
- 3. Ticking position 900002 disables the checkboxes of the other project. Their hover text is "Pozycja z innego projektu niż zaznaczone". The second position of the same project stays enabled.

## Round 4 (2026-12-07)

Screen URL: deliveries / purchases → "Dodaj pozycję" (buyer) → material picker → quick create of a project material.

- [x] 1. When the buyer adds a new position, the package is not required
  - Triage: observed `ProjectMaterialQuickCreate` requires at least one offer package (`offerPackageIds.min(1)`) and the API rejects an empty set (`ProjectMaterialCreateRequest` / `UpdateRequest` `@NotEmpty`). Expected: a project material may have no package. Layer: both. Suspect: `ProjectMaterialQuickCreate.tsx`, `ProjectMaterialCreateRequest`, `ProjectMaterialUpdateRequest`.
  - _Requirements: FOR-11-01 R14.3_
  - _Depends on: none_
- [x] V4. Validate Round 4 in the browser
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 4

- **Wave 1:** 1.
- **Wave 2:** V4.

## Round 4 — fixes and validation (2026-12-07)

- User note: procurement creates only project-specific materials, so only those drop the package rule; a catalog
  (global) finishing material still needs a package.
- Fix: `ProjectMaterialCreateRequest` / `UpdateRequest` no longer `@NotEmpty` on `offerPackageIds`;
  `FinishingMaterialService.validatePackages` skips a `ProjectMaterialServiceExtendedModel`; the quick-create form
  drops the `min(1)` rule and labels the field "Pakiety (opcjonalnie)" (PL + RU).
- ✅ BUYER `POST /api/project-materials` with `offerPackageIds: []` → 200 (material "R6 test bez pakietu").
  `ProjectMaterialControllerIntegrationTest` (13) and `project-material-quick-create.test.tsx` green.
