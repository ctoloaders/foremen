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
