# Bug report: FOR-11-02-position-approval

Screen URL: http://localhost:3000/projects/<id>/approvals (staff view), client approval screen

## Round 1 (2026-11-16)

Source: e2e run of `foremen-qa-auto/e2e/tests/for11/02-position-approval` (64 passed, 7 skipped as bugs).
Evidence: `tests/for11/02-position-approval/FINDINGS.md`.

Decisions taken for conflicting documents: BUG-1 follows requirements R19.1 (design.md "at least one round"
is outdated); BUG-5 makes the reason required in the UI (API and test-case B6-04 agree); BUG-6 opens the
approvals tab to a role holding `POSITION_APPROVALS` READ through a route-guard exception, not a new
`PROJECTS` grant.

- [x] 1. The staff view never lists positions that were not sent yet
  - Triage: observed: `GET /staff/projects/{id}` returns `[]` until a round exists, so a first block can never be sent from the UI; expected: AGREED/PACKAGE positions listed with state "Nie wysłano" and the SEND action. Layer: backend. Suspect: `service/procurement/approval/StaffApprovalQueryService.java` (`HAS_ROUND` filter in `queryPositions`).
  - _Requirements: R19.1, R19.2_
  - _Depends on: none_
- [x] 2. The client cannot confirm a package choice (400)
  - Triage: observed: 400 `fieldErrors.expectedUnitSalePrice` because the DTO requires it; expected: a price-less choice is accepted (service already handles it). Layer: backend. Suspect: `PositionApprovalClientController.AcceptRequest` (`@NotNull expectedUnitSalePrice`).
  - _Requirements: R7, R8, R18.3, R18.4_
  - _Depends on: none_
- [x] 3. A blank comment returns the generic validation error instead of `decision.commentRequired`
  - Triage: observed: 400 "Błąd walidacji" + `fieldErrors.comment`; expected: 400 `error.positionApproval.decision.commentRequired`. Layer: backend. Suspect: `@NotBlank` on `RejectRequest.comment` (client controller), `DecideOnBehalfRequest.comment`, `ClientOwnOnBehalfRequest.comment` (staff controller).
  - _Requirements: R7.2, R12.2_
  - _Depends on: 2_ (same client controller)
- [x] 4. A 409 stale / price-changed conflict is not reported in the client UI
  - Triage: observed: 409 from the API, but no toast, dialog stays open with the old price; expected: "Pozycja została zmieniona. Odśwież widok." toast, list reloaded, dialog closed. Layer: both. Suspect: error bodies carry no machine code (`exception/dto/ErrorResponse.java`, `ForemenControllerAdvice`), `features/position-approval/components/clientDialogUtils.ts` maps by `ApiError.code`.
  - _Requirements: R18.4, R7_
  - _Depends on: none_
- [x] 5. Declining a client suggestion without a reason fails
  - Triage: observed: the dialog labels the reason optional, posts `{note:null}`, API answers 400; expected: the reason is required in the dialog (confirm disabled until typed), matching the API. Layer: frontend. Suspect: `RoundActionDialogs.tsx` (`DeclineSuggestionDialog`), locale key `positionApproval.staff.declineNote`.
  - _Requirements: R10.3_
  - _Depends on: none_
- [x] 6. A BUYER cannot open the approvals tab (redirected to /403)
  - Triage: observed: `/projects/<id>/approvals` redirects BUYER to `/403` (route needs `PROJECTS` READ; BUYER has only `POSITION_APPROVALS` READ); expected: the tab opens read-only. Layer: frontend (route guard), plus the project shell fetches. Suspect: `foremen-frontend/src/config/route-permissions.ts`, project workspace shell.
  - _Requirements: R17 (tab visibility), R19.8_
  - _Depends on: none_
- [x] V1. Validate Round 1
  - Rebuild, remove `.skip` from the BUG tests, run `npx e2e run tests/for11/02-position-approval`.
  - _Depends on: 1, 2, 3, 4, 5, 6_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 1, 2, 4, 5, 6 — different files (6 edits `route-permissions.ts`, shared with FOR-11-03 BUG-1/2; done by the same executor).
- **Wave 2:** 3 — depends on 2 (client controller).
- **Wave 3:** V1

## Round 1 — fixes and validation results (2026-11-16)

| Bug | Fix | Files |
|-----|-----|-------|
| 1 | Staff view also lists AGREED/PACKAGE positions without a round (SEND/SEND_CHOICE actions); CLIENT_OWN without a round stays hidden; design.md section 4 reworded to R19.1. | `service/procurement/approval/StaffApprovalQueryService.java`, `design.md` |
| 2 | `@NotNull` removed from `AcceptRequest.expectedUnitSalePrice`; the service keeps the price rule. | `PositionApprovalClientController.java` |
| 3 | `@NotBlank` removed from the decision comments; the service answers `decision.commentRequired`. | `PositionApprovalClientController.java`, `PositionApprovalStaffController.java` |
| 4 | `ErrorResponse` carries the machine `code` (message code of `ForemenApiException`, omitted when null); the client dialogs already map `stale`/`priceChanged` to toast + refetch + close. Applies to all API errors (additive field). | `exception/dto/ErrorResponse.java`, `controller/advice/ForemenControllerAdvice.java`, `lib/api-client.ts` (comment) |
| 5 | The decline reason is required (confirm disabled until non-blank); label "Powód" / "Причина". | `RoundActionDialogs.tsx`, `types.staff.ts`, `locales/pl.json`, `locales/ru.json` |
| 6 | Route-guard alternative grant: `/projects/:id/positionApprovals` opens with `POSITION_APPROVALS` READ; for a role without `PROJECTS` READ (BUYER) the workspace renders an approvals-only page without fetching the project. | `config/route-permissions.ts`, `app/guards/PermissionGuard.tsx`, `features/project-workspace/pages/ProjectWorkspacePage.tsx` |

Tests: position-approval ABAC tests, `StaffApprovalQueryServiceIntegrationTest`, `ForemenControllerAdviceTest`,
`ForemenControllerAdviceIntegrationTest`, `ErrorResponseTest`; vitest `position-approval` (+ `declineSuggestionDialog.test.tsx`),
`config/__tests__/route-granted.for11.test.ts`.
Validation: all former BUG tests of `tests/for11/02-position-approval` run unskipped and pass; the toast waits in
`ui-client.e2e.ts` got a 15 s timeout (the accept call is slower under the full parallel run). Full
`tests/for10 tests/for11` run green.

## Round 2 (2026-11-29)

Screen URL: https://dev.foremen.eu/projects/5/positionApprovals

- [~] 1. Fix the pictures
  - Triage: observed — pictures on the approval screen do not display. Expected — each position shows its material photo. Layer: both. Suspect: the approval query returns `photo` as a stored object key (`SuggestionView` documents it as the raw key) and the card renders that key as an image URL. Confirm on the live card before changing storage.
  - _Requirements: FOR-11-02 R18_
  - _Depends on: none_
- [x] 2. Add a column with the date the material is needed on site (the work-category start on the schedule), and sort by that column
  - Triage: observed — the list has no column for when the work that consumes the material starts, and it cannot be sorted by that date. Expected — a column whose value is the schedule start of the position's work category, and a sort on that column. This is the category bar start, not the position's own `needByDate`. Layer: both. Suspect: the staff approval list and `WorkCategoryResolver` / schedule bar start.
  - _Requirements: FOR-11-02 R19; schedule start from FOR-11-01 R5_
  - _Depends on: none_
- [~] 3. Choosing a material offers an AI search. Paste a product link, or search with Gemini and page through the top 20 web results. Once a link is pasted or chosen, AI reads the page and stores the material. The client can use the same search. The material is saved as a project material, not in the global catalog. The seller is saved in the global seller directory, and an import looks up an existing seller first so the same seller is not created twice. Analog search works the same way
  - Triage: feature-sized. This is a new search-and-import flow, not a defect in the current material picker. Expected — a button on material selection. Two inputs: a URL, or a Gemini web search that returns 20 results per page. Choosing or pasting a URL makes the AI read that page and fill the material fields. The material row is project-scoped (`project_id` set, hidden from the global catalog). The seller is a global `material_sellers` row, reused when the same seller is already stored (match before insert). Analog suggestion uses the same search, parse, project material, and seller reuse. A client sees the same button on the client view; purchase-side fields stay hidden from the client. Layer: both.
  - Offer: this can be its own spec (search provider, page parse, project material, seller dedup) instead of one bug leaf. It is recorded here so it is not dropped. No new ABAC resource: staff keep `POSITION_APPROVALS` / planner update, the client keeps the client approval surface.
  - New user-facing strings (PL and RU): search button, link field, result list, next page, parse-in-progress, saved. No new notification type in this leaf.
  - _Requirements: FOR-11-02 R7, R18; project materials and sellers from FOR-11 overview_
  - _Depends on: none_
- [~] V2. Validate Round 2 in the browser
  - Photos render on a position that has one. The new date column shows the category's schedule start and sorting by it reorders the list. Staff and client can paste a link and can page a Gemini search, and the saved material is project-scoped while the seller is reused from the directory. An analog uses the same path.
  - _Depends on: 1, 2, 3_
  - Partial. The "Potrzebny od" column shows the category start (17.11.2026, 16.01.2027, 13.11.2026) and sorts. Photos: the local materials have no stored photo, so every cell is the "Brak zdjęcia" placeholder; a broken external URL could not be checked. AI: pasting a URL saves a project material and reuses the seller (example.com, seller 2289). The container could not read the page, so the stored name is the URL, and Gemini search stays empty while no key is configured. Analog dialog on project 2: the search box is prefilled with the position model, the three mode checkboxes are shown, and on a 700px-tall window the middle of the dialog scrolls while Anuluj and Zaproponuj analog stay on screen and the client note scrolls into view. A Gemini result row and the post-select seller/name fill were not rechecked in this pass.

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — photos. 2 — schedule-start column and sort. Different files.
- **Wave 2:** 3 — AI search, parse, project material, and seller reuse. Do not start this leaf in parallel with 1 if both edit the material card.
- **Wave 3:** V2 — browser validation, depends on every leaf.

## Round 3 (2026-11-30)

Screen: project position approval (`/projects/{id}/positionApprovals`), shown on the client call.

- [x] 1. The price the client is asked to decide is the last proposed price, not the original
  - Triage: observed after choosing an analog — the history still shows the original price. Expected: the price on the proposal and in the decision history is the price of the latest proposal. Layer: both. Suspect: the position approval proposal payload and the history list on the position card.
  - _Requirements: the approval round stores the price the client is asked to accept_
  - _Depends on: none_
- [x] 2. An analog taken from a shop page prices the client at netto + 8% VAT and our purchase at 23% VAT
  - Triage: observed the imported shop price is gross, the client price did not gain 8% VAT, and the purchase side showed 0%. Expected: the page gross is converted to netto, the client price is that netto plus 8% VAT, and the purchase price carries 23% VAT so the margin between them is visible. Layer: backend pricing on analog import, shown on the position card. Suspect: the analog import price mapping.
  - _Requirements: client-visible price versus purchase price; margin is the difference_
  - _Depends on: none_
- [ ] 3. A proposal can add delivery and related goods before the client decides
  - Triage: feature-sized. The call asked to offer paid delivery and related goods together with the analog, because the shop price often excludes them. Not a one-line price fix. New amounts on the proposal, visible to the client, included in the price they accept.
  - _Requirements: the price the client accepts is the full price they will pay_
  - _Depends on: 2_
- [~] V3. Validate Round 3 in the browser — leaves 1 and 2 validated; leaf 3 (delivery and related goods) remains.
  - Propose an analog from a real product page. The card and the history show that analog's price, the client price is netto + 8%, the purchase price includes 23%, and the margin is not zero. Delivery and related goods only if leaf 3 is in scope.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 1 — last proposed price. 2 — VAT split. Different fields of the same proposal; do them in this order if they share the price mapper, otherwise together.
- **Wave 2:** 3 — delivery and related goods, after the price rule in 2.
- **Wave 3:** V3 — browser validation. Leaf 3 (delivery and related goods) was not approved and stays open.

### Round 3 — validation results

Leaves 1 and 2 only. On project 2 position 5236 the stored sale and purchase were both 859.90. A temporary analog at net 100 / purchase 123 made the staff row show `100,00`, `123,00`, and margin `-23,0%` instead of the original 859.90. The round was withdrawn; the position is `ACCEPTED` at 859.90 again. The propose-analog dialog shows "Zakup zawiera VAT 23%" and "Cena dla klienta (netto + 8% VAT)". `pricesFromShopBrutto(123)` is net 100, purchase 123, client gross 108. Leaf 3 was not in this pass.

## Round 4 (2026-12-03)

Screen URL: https://dev.foremen.eu/projects/32/positionApprovals (client view)

- [~] 1. The client gets no notifications
  - Triage: observed, no bell notification for the client. The spec already confirms the set (`notification.position.decisionRequested`, `analogProposed` for the project CLIENT members), and `PositionApprovalNotificationEmitter` exists, so this is a defect, not a missing feature. Suspect: the events `PositionsSentForDecisionEvent` / `PositionAnalogProposedEvent` are not published on the send path, the recipient lookup (`members(projectId, "CLIENT")`) does not find the client member, or the emitter swallows an error. To reproduce locally with a CLIENT member and read `notifications`. Layer: backend.
  - Notifications: no new types; the existing ones must reach the client. Confirm with the user if other client notifications are expected (for example, a position returned for review).
  - _Requirements: FOR-11-02 R15_
  - _Depends on: none_
- [~] 2. For the client, accepted positions show no action buttons, only the history
  - Triage: observed, buttons are still shown on accepted cards. Expected, an accepted position is read-only with the decision history. Layer: frontend. Suspect: `ClientPositionCard.tsx`, `ClientApprovalsView.tsx`. The backend must also refuse a decision on an accepted position (check `PositionApprovalService`).
  - _Requirements: FOR-11-02 (client decision)_
  - _Depends on: none_
- [~] 3. The client can search for analogs
  - Triage: feature-sized. Today analog search is in the manager flow (`MaterialAiSearch.tsx`, `ProposeAnalogDialog.tsx`, R9). Expected, the client can run the search for a position and send the chosen analog as a suggestion (`notification.position.suggestionReceived` already exists for the manager/buyer). Layer: both: a client endpoint (`POSITION_APPROVALS` grant for the CLIENT role, scoped to the client's own project), UI entry point on the card. Offer to split into its own spec if the user wants a larger scope (price display, limits).
  - _Requirements: FOR-11-02 R9 (to be extended to the client)_
  - _Depends on: 2_
- [~] 4. For analog search, save the last results per position
  - Triage: observed, results vanish on close. Expected, the last search result set is stored per position and shown again when the search is reopened, with a refresh action. Layer: both: a persisted result per position (new table or a JSON column, migration), read by the client and the manager. Open question: keep only the last result, or the last N; how long to keep. Feature-sized (migration).
  - _Requirements: FOR-11-02 R9 (to be extended)_
  - _Depends on: 3_
- [ ] V4. Validate Round 4 in the browser
  - As CLIENT: a sent position raises a bell notification with a link; accepted cards have no actions, history is visible; analog search runs and reopens with the saved results.
  - _Depends on: 1, 2, 3, 4_

## Parallel execution plan (waves) - Round 4
- **Wave 1 (parallel):** 1, 2 - independent (backend events, card actions).
- **Wave 2:** 3.
- **Wave 3:** 4.
- **Wave 4:** V4.

## Round 4 - implementation status (2026-12-03)

Decisions: keep one last page of results per position in a JSON column; find out why the agent is slow.

- 1: the existing notifications do reach CLIENT members locally (six rows in `notifications`), so the dev report could not be reproduced. Added the missing client notification `notification.position.decidedOnBehalf` (the manager decided for the client). If another event had no notification on dev, name it.
- 2: for a client an accepted position has no actions (`ApprovalActionRules`), the server refuses client-own and suggest on it (staff on behalf still may), and "Discuss" is hidden; history stays. Unit tests updated.
- 3: the client card has "Znajdź analogi": search dialog; picking a result sends it as a suggested link.
- 4: `purchase_positions.analog_search_last` (jsonb, migration 394) stores the last non-empty result page per position; the search dialog loads it on open (`GET /api/project-materials/ai/last-search`).
- Slowness: the page checks ran in parallel but `ExecutorService.close()` waited for every slow page (up to four redirects of six seconds each) after the answer was assembled. Now one shared 6 second deadline, `shutdownNow`, and 12 results instead of 20. The Gemini call itself (web search) was not measured.
- V4 stays open (no client login locally).
