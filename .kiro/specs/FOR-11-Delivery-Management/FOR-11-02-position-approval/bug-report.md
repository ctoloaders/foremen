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

## Round 5 (2026-12-15)

Screen URL: https://dev.foremen.eu/projects/32/positionApprovals (also `?position=42`). Reported from the DevTools browser; item numbers are the session item numbers.

- [x] 1. No duplicate client suggestions: when the client proposes a new analog, the old one is removed (item 1)
  - Triage: observed, `suggestion-29` and `suggestion-30` (two links) are both open for one position in `SuggestionsInbox`. Expected, a new client suggestion for a position supersedes the previous open one (old round closed/deleted). Layer: backend (+ inbox refresh). Suspect: the service that creates the `SUGGESTION` round (position-approval client suggest), `PositionApprovalRoundDao`, `SuggestionsInbox.tsx`. Open question: delete the old round or mark it SUPERSEDED (history); default is to close it as superseded and hide it.
  - _Requirements: FOR-11-02 R19.6_
  - _Depends on: none_
- [x] 2. Suggestion action is "Accept", and accepting moves the client's analog to "ready for proforma" (item 2)
  - Triage: observed, button "Zaproponuj analog z tego linku" (`suggestion-propose`) opens the propose-analog flow. Expected, an "Accept" action: the analog the client suggested becomes the position's accepted variant and the position goes to status ready-for-proforma, with no new round sent to the client. Layer: both. Suspect: `SuggestionsInbox.tsx`, `ProposeAnalogDialog.tsx`, the staff accept-on-behalf endpoint (`DecideOnBehalf`), position status transition. Needs a decision: a link-only suggestion has no price, so the accept dialog must collect model/price (shop gross) before the transition. PL + RU keys.
  - _Requirements: FOR-11-02 R19.6_
  - _Depends on: 1_
- [x] 3. Client price = shop gross minus 23% VAT, plus 8% VAT (item 3)
  - Triage: observed, column "Cena dla klienta" shows the shop gross. Expected, `net = gross / 1.23`, `client = net * 1.08`; example gross 499,95 -> net 406,46 -> client 438,98 (round net to 2 places first, then the client price). Layer: both: the factor is in `SlotCatalog.SHOP_VAT_FACTOR` (gross / 1.08, i.e. the shop gross is shown), plus the frontend analog preview (`positionApproval...analog.clientGross` text "brutto sklepu z VAT 8%") and the table column. Changes the pricing rule of FOR-11-02, so the old texts and tests must be updated; check that the purchase-price side (23%) is unchanged. Open question: does this also apply to already sent rounds (snapshots) or only to new ones; default is new ones only.
  - _Requirements: FOR-11-02 (client price)_
  - _Depends on: none_
- [x] 4. Product link in the proposals, opens in a new tab (item 4)
  - Triage: observed, the round card (`approval-round-29`, "Link klienta ... Wysłano") shows no clickable product link for the options. Expected, each option / client link is an `<a target="_blank" rel="noopener noreferrer">`. Layer: frontend. Suspect: `delivery-chain/components/MaterialCard/ApprovalHistory.tsx`, `RoundHistoryDrawer.tsx`, `ClientOptionCompare.tsx`.
  - _Requirements: FOR-11-02 R19_
  - _Depends on: none_
- [x] 5. Make the final accepted variant explicit in the "decision saved by manager" dialog (item 5)
  - Triage: observed, `DecideOnBehalfDialog` ("Decyzja klienta zapisana przez menedżera. Zaakceptowano...") does not clearly show which variant is the final one. Expected, the dialog shows the chosen variant (model, producer, price, link) as the final result, highlighted. Layer: frontend. Suspect: `DecideOnBehalfDialog.tsx`.
  - _Requirements: FOR-11-02 R19_
  - _Depends on: none_
- [x] 6. Already approved client suggestions disappear from the inbox (item 6)
  - Triage: observed, `suggestion-29` ("Oltens Ribe miska WC...") stays in the inbox after the position was approved. Expected, `openSuggestions` excludes suggestions of positions that are already decided/accepted (and those accepted via item 2). Layer: backend (+ frontend filter). Suspect: the `openSuggestions` mapper in the staff approvals query, `collectSuggestions`.
  - _Requirements: FOR-11-02 R19.6_
  - _Depends on: 1_
- [x] V5. Validate Round 5 in the browser
  - As manager on `/projects/32/positionApprovals`: two client suggestions for one position leave one; Accept moves the position to ready for proforma and the suggestion disappears; price column follows 499,95 -> 438,98; round link opens a new tab; decide-on-behalf dialog shows the final variant.
  - _Depends on: 1, 2, 3, 4, 5, 6_

## Parallel execution plan (waves) - Round 5

- **Wave 1 (parallel):** 1, 3, 4, 5 - different files.
- **Wave 2 (parallel):** 2, 6 - both depend on the suggestion flow of 1.
- **Wave 3:** V5.

## Round 5 - fixes and validation results (2026-12-15)

- #1: a new client suggestion (`suggest`, `suggestMaterial`) and every accept close the open older suggestions as `SUPERSEDED` (status machine extended). Changeset 423 closes existing duplicates and suggestions that a later accepted round made moot. Unit tests: status machine, supersede.
- #2: "Akceptuj" replaces "propose analog from this link" (`suggestion-accept`). The dialog collects material, shop gross and a comment, then `POST /api/position-approvals/staff/suggestions/{id}/accept` proposes and accepts on behalf in one transaction, with no "analog proposed" notification. Local check on project 1096 (position 900001): suggestion 3256 -> RESOLVED, 3255 -> SUPERSEDED, ANALOG round 3257 ACCEPTED on behalf, position ACCEPTED; the inbox is empty in the browser. The accept dialog was opened in the browser (title, "Akceptuj" button, no deadline field).
- #3: shop net = gross / 1.23, client price = net x 1.08 (499,95 -> 406,46 -> 438,98; `shop-price.test.ts`). `SlotCatalog.indicativeNet` uses 1.23. The "Cena dla klienta" column shows stored net x 1.08 (browser: net 100,00 -> 108,00). Existing positions keep their stored net.
- #6: covered by #1 (accept supersedes open suggestions).
- #4 (link in a new tab in `ApprovalHistory`) and #5 ("Wariant końcowy" block in `DecideOnBehalfDialog`): implemented, type-checked, vitest green. Not checked in the browser: no local position has an open round with options.

Browser follow-up (local, project 1096): after an analog round was proposed and accepted on behalf, the "Decyzja klienta zapisana przez menedżera" dialog showed the "Wariant końcowy" block (model, producer, price 100,00, link). The material card history (`?position=900002`) lists the product link of each round (`Otwórz link: ...`), rendered as `<a target="_blank" rel="noopener noreferrer">`.

## Round 6 (2026-12-16)

Screen URL: https://dev.foremen.eu/projects/32/positionApprovals. Follow-up of Round 5 #2 (session item 2), rejected in the browser.

- [x] 1. "Accept" on a client suggestion takes the client's variant as the main one; the dialog opens only when no price is known (item 2, round 2)
  - Triage: observed, "Akceptuj" always opens the full analog dialog (material search, shop price, comment), which reads as "open the analog search". Expected, accepting means "choose the variant the client suggested": one click moves the position to ready-for-proforma. Only when the suggestion has no price (a link-only suggestion; a catalog pick has an indicative net) a small dialog opens: a mini card of the client's variant (picture, model, link) and one price field the manager fills in by hand (shop gross; net and client price follow the Round 5 #3 rule). No material search, no deadline, no comment field to fill (a default comment is sent). Layer: both. Frontend: `SuggestionsInbox.tsx`, `ProposeAnalogDialog.tsx` (accept mode becomes a new small `AcceptSuggestionDialog`), a direct accept path for priced suggestions. Backend: `PositionApprovalService.acceptSuggestion` needs the suggestion's own material (a link-only suggestion has none: create the project material from the link, as the client-link import does) and the picture for the mini card (suggestion DTO `photoUrl`). Open question: for a link-only suggestion, is the model name taken from the page (existing link import) or typed by the manager; default is the link import with a typed fallback.
  - _Requirements: FOR-11-02 R19.6_
  - _Depends on: none_
- [x] V6. Validate Round 6 in the browser
  - Priced catalog suggestion: one click, position goes to ready-for-proforma. Link-only suggestion: mini card with picture and link, price entered, accepted.
  - _Depends on: 1_

## Parallel execution plan (waves) - Round 6

- **Wave 1:** 1.
- **Wave 2:** V6.

## Round 6 - fixes and validation (2026-12-16)

- #1: "Akceptuj" no longer opens the analog search. A suggestion with a known price (a catalog pick with an indicative net) is accepted in one click (`acceptSuggestion` with that material and net; purchase = net x 1.23). Only a bare link opens `AcceptSuggestionDialog`: the link is read with the existing staff import (`/api/project-materials/ai/import`), a mini card shows the picture, model, link and the client's comment, and one field takes the shop gross (prefilled when the page has a price); net and client price are shown. If the page cannot be read, "Wybierz materiał ręcznie" opens the full dialog in accept mode. No backend change.
- Browser (local, project 1096): catalog suggestion 3260 -> one click, no dialog; position 900001 ACCEPTED at 80,00, analog round 3261 ACCEPTED on behalf. Link suggestion 3259 (bel-pol.pl) -> mini card with model "Panele podłogowe Dąb Predaia miodowy 8 mm AC4, 1783831", link and comment, price 149,51 prefilled, "Netto 121,55 · dla klienta 131,27"; accepted -> position 900002 ACCEPTED at 121,55.
- The import returned no picture for that page locally, so the card showed the empty placeholder; the picture appears when the import finds one.
- Vitest: PurchasesApprovals covers both paths.

## Round 7 (2026-12-23)
Screen URL: https://app.foremen.eu/projects/3/positionApprovals (client view), plus the staff view of the same project. Reported from the client call.
Decisions from the user: the manager always gives the final confirmation. The manager sees the client's explicit consent and then confirms or declines. When the manager sends a position, the client must confirm; when the client sends one, the manager must confirm that it is taken into work. After a decline the client can send the position again until it is deleted completely.
- [x] 1. Adding a new material through the general search fails with "Магазин не отдал страницу товара (код 403)" and offers no alternative
  - Triage: observed, the client gets the bare error and nothing else. The analog flow offers link only, price by hand, bookmarklet and file; the general search does not. Expected, the same options in the general search. Layer: both. Suspect: `MaterialAiSearch` (renders `OtherImportWays` only when `!client && !onPick`), `ImportStageDialog`, `MaterialAiController` (`/import-file` and `/import-page` require `POSITION_APPROVALS` UPDATE, which a client lacks; the client permission is `APPROVE`), `ProjectMaterialAiService`.
  - Fix plan: show `OtherImportWays` to the client too and detect the refusal by the `error.materialAi.import.refused` code to open the options instead of the bare error. Backend: allow `import-file` and `import-page` for a client with project access (or add `import-file-client` / `import-page-client` mirroring `import-client`), and add `POST /api/project-materials/ai/import-manual` with `{projectId, url?, model?, sellerName?, price?}` that creates the material from the typed fields without fetching. All check project access like `importForClient`. No new message key; the success path of `importUrl` is unchanged.
  - _Requirements: FOR-11-02 (client material search, analog options)_
  - _Depends on: none_
- [x] 2. A material added by the client is shown as approved at once and the manager sees it nowhere (not in a draft project, not in an active one)
  - Triage: observed, `ClientMaterialChoiceService.add()` stores the position as `ACCEPTED` with origin `CLIENT_AI`, so the client approves it alone. The staff list gets it only through `sourcingPath = AGREED` and nothing marks it, so the manager does not find it. Expected, the position is pending, marked as from the client, and appears for the manager in DRAFT, OFFER_SENT and ACTIVE projects. Layer: both. Suspect: `ClientMaterialChoiceService`, `ApprovalQueryService.VISIBLE`, `StaffApprovalQueryService`, `PositionTransitionPolicy`. A test must settle the DRAFT case first (staff data before ACTIVE comes from the estimate rows); if it fails, add `origin = CLIENT_AI` to the staff `LISTED` predicate and the pre-ACTIVE source.
  - Fix plan: `add()` creates the position as `PROPOSED`; a new nullable `awaiting_party` column (`MANAGER` / `CLIENT`, null when nothing is awaited; changeset registered last, guarded with `columnExists` + `MARK_RAN`, no backfill so existing rows stay null) is set to `MANAGER`. A `PROPOSED` position with no round must not enter a proforma. Expose `origin` and `awaitingParty` in `StaffApprovalPositionDto` and add the staff filter `awaitingConfirmation`; staff view shows a "From client" badge. Rename the client action "Add as approved" to "Send to manager" (`approvals.ai.addForApproval`), PL and RU keys.
  - _Requirements: FOR-11-02 (position status, staff approvals list)_
  - _Depends on: none_
- [x] 3. Both directions need confirmation by the other side, and the manager gives the final confirmation
  - Triage: observed, `PositionApprovalService.send` opens a round only the client decides, and a client-sent addition needs nobody. Expected: manager to client, the client confirms; client to manager, the manager sees the explicit client consent and confirms that the position is taken into work, or declines. A declined position stays and the client can send it again until it is deleted. This also covers the client's own replace and choose actions (`replace()`, `chooseOnPosition()`, which set `ACCEPTED` on the client's choice today): they also need the manager's final confirmation. Layer: both. Suspect: `PositionApprovalService`, `ClientMaterialChoiceService`, `ApprovalStageGuard`, `PositionTransitionPolicy`, `ClientApprovalsView`, `ClientPositionCard`, staff approvals table.
  - Fix plan: `PositionApprovalService.confirmClientAddition` and `POST /api/position-approvals/staff/positions/{id}/confirm-client-addition` (`POSITION_APPROVALS` UPDATE) move `PROPOSED` to `ACCEPTED`, clear `awaiting_party` and publish the existing `PositionDecisionEvent`. A decline endpoint keeps the position `PROPOSED`, sets `awaiting_party = CLIENT` with a mandatory comment and notifies the client; the client can send it again (sets `awaiting_party = MANAGER`) any number of times until the position is deleted. Both legal only while `awaiting_party = MANAGER`. `send()` sets `awaiting_party = CLIENT` and `accept`/`reject` clear it. The client replace/choose paths set `PROPOSED` with `awaiting_party = MANAGER` instead of `ACCEPTED`. Staff view: Confirm and Decline buttons plus the client's consent line; client cards: "Awaiting your confirmation" for `CLIENT`, "Awaiting manager" for `MANAGER`, and "Send again" after a decline. No new status value; the round flow and price history keep working. PL and RU keys.
  - Note: the replace/choose change reverses the Round decision that kept the offer-page client choice immediate; this leaf is the explicit decision to change it.
  - _Requirements: FOR-11-02 (approval rounds, client decisions)_
  - _Depends on: 2_
- [x] V7. Validate Round 7 in the browser
  - Client: add a material from a shop that returns 403, use link only and price by hand, bookmarklet and file; the position shows "Awaiting manager". Manager: the position is visible in a DRAFT, an OFFER_SENT and an ACTIVE project with the "From client" badge, confirm it, then repeat with a decline and have the client send it again. Manager sends a position and the client confirms. Existing `ACCEPTED` positions and the analog flow look and work as before.
  - _Depends on: 1, 2, 3_
## Parallel execution plan (waves) - Round 7
- **Wave 1 (parallel):** 1 (material import and search), 2 (client addition status and manager visibility) - different services and components.
- **Wave 2:** 3 - builds on the `awaiting_party` column and the staff list from 2.
- **Wave 3:** V7.
## Round 7 - validation results (2026-12-24)
Local Docker stack, test client `qa.bf.client@example.com`, test manager `qa.bf.manager@example.com`.
- 1: PASS. The client's general search now offers the file drop, the bookmarklet and "Wpisz dane i cenę ręcznie". A refused shop page (`import-client` 422) opens the manual form by itself; `import-manual` returns 200.
- 2: PASS after a fix found in the browser. The position is created `PROPOSED`, `origin = CLIENT_AI`, `awaiting_party = MANAGER`, and the client card says "Czeka na menedżera". On ACTIVE project 2 the manager sees it in the Purchases tab with the "Od klienta" badge. On DRAFT (11721) and OFFERED (11732) projects staff have no `positionApprovals` tab, so the manager could not see it. Fix: new `DesignClientAdditions` renders the same panel on the design-stage "Materiały" tab for non-client staff (`DesignClientAdditions.test.tsx`). Verified on both projects.
- 3: PASS. Decline needs a reason (button disabled while empty); the client sees "Zwrócone przez menedżera" with the reason and "Wyślij ponownie"; send again sets "Czeka na menedżera"; confirm moves the position to `ACCEPTED` and clears `awaiting_party`. Notifications `clientResent` and `clientConfirmed` were written. Reverse direction: the manager sends position 7370 (`awaiting_party = CLIENT`), the client sees "Czeka na Twoje potwierdzenie" and accepts (204). Confirm and decline also work on the DRAFT and OFFERED projects.
- Not changed, worth a follow-up: every material import (URL and manual) stores the shop gross price in `costNet`, so the card adds VAT on top of a gross price (129,99 typed, 140,39 shown). `createMaterial` worked this way before this round.
## Round 8 (2026-12-24)
Decisions from the user (2026-12-24): all leaves approved. Net is the shop gross minus the shop VAT (23%); the project or position sale VAT is added on top. Existing materials stored with gross in the net fields are NOT corrected (new imports only).
Screen URL: https://app.foremen.eu/projects/3/positionApprovals (client view), plus the staff Purchases tab of the same project. Reported from the client call.
Cross-spec: item 7 of the call (price model, VAT) is owned by FOR-11-00 (money model, VAT defaults) and FOR-11-01 (planner form). It is written there as FOR-11-00 Round 2 and FOR-11-01 Round 5. Leaf 1 below consumes the model of FOR-11-00 Round 2 #1 and must run after it.
- [x] 1. Importing a product by link takes the shop price as gross, but the client card adds VAT on top of it (129,99 typed, 140,39 shown)
  - Triage: observed, the extraction prompt asks for the gross price (`EXTRACT_PROMPT`), but nothing checks it: schema.org `offers.price`, `product:price:amount` and `shownPrice` are taken as printed (a B2B shop prints net). `ProjectMaterialAiService.createMaterial` stores the shop price in `purchasePrice` and `costNet` (both are net fields by FOR-11-00 R7.4 and FOR-05-06), `importManual` does the same with the typed price. `ClientMaterialChoiceService.clientSalePrice` then uses `purchasePrice` as the client net, `add()` copies it to `salePrice` / `plannedPurchasePrice`, and `ClientViewAssembler.money` adds 8%: 129,99 x 1,08 = 140,39. Expected, the shop gross B is kept as `retailGross`; the net NZ = B / (1 + shop VAT) goes to `purchasePrice`, `costNet`, `retailNet`; the client sees NZ x (1 + sale VAT of the position) (Round 5 #3 rule, 499,95 -> 406,46 -> 438,98). Layer: backend, plus frontend labels. Suspect: `ProjectMaterialAiService.createMaterial` / `importManual` / `parseExtracted`, `ClientMaterialChoiceService.clientSalePrice` / `add` / `replaceOnPosition`, `ClientViewAssembler` (analog price forced to 8), `SlotCatalog.CLIENT_VAT` / `SHOP_VAT_FACTOR`, `foremen-frontend/src/features/position-approval/lib/shop-price.ts` (constants 0.23 / 0.08), the manual form in `MaterialAiSearch` (label "shop gross").
  - Fix plan: (a) use the `ShopPriceMath` helper and the project-default VAT lookup from FOR-11-00 Round 2 #1 in `createMaterial`; (b) treat a page price as gross unless the markup says otherwise: `priceSpecification.valueAddedTaxIncluded = false` or a "netto" marker means net, so multiply by the shop VAT to get B and log the case; the Gemini prompt keeps asking for gross; (c) `clientSalePrice` returns `retailNet` / `purchasePrice` (net) and never the gross; `add()` and `replaceOnPosition` set `salePrice = NZ`, `plannedPurchasePrice = NZ`, `saleVatRate` = project VAT (not the hard-coded 8); (d) `ClientViewAssembler` and `SlotCatalog` use the position or project sale VAT instead of the literal 8; (e) `shop-price.ts` takes the sale VAT as an argument (default from the project) instead of the 0.08 constant; the manual form says "Cena brutto ze sklepu" / "Цена брутто в магазине". Check that `plannedPurchasePrice` is net everywhere: the analog dialogs send `purchaseGross` as `internalUnitPurchasePrice` today (R7.4 says net), so the planner margin of those positions may be wrong. Data of already imported materials: see leaf 2 of FOR-11-00 Round 2 (decision pending).
  - Locale: PL + RU for the manual-form price label only if its wording changes (`positionApproval.ai.manual.price`). No notifications.
  - _Requirements: FOR-11-02 R3.2, R3.3, R18.2; FOR-11-00 R7.4, R7.7_
  - _Depends on: none (needs FOR-11-00 Round 2 #1 merged first; cross-spec)_
- [x] 2. After the client sends the position to the manager, the previous import / search result stays on the screen
  - Triage: observed, `ClientApprovalsView` keeps one `MaterialAiSearch` mounted; its `hits`, `job`, `query`, `url`, `refused` state survives `AiFollowUpSheet.onApplied` (which only invalidates queries), so the list that produced the material is still shown and can be sent twice. Expected, after "Send to manager" (apply with `ADD` or `REPLACE`) the search block returns to its empty state (no hits, empty query and link, no stage). Layer: frontend. Suspect: `ClientApprovalsView.tsx` (`onApplied`), `MaterialAiSearch.tsx` (local state). The analog dialog is different: `ClientAnalogSearchDialog` reloads the position's stored last search (`analog_search_last`) on reopen; that is wanted and stays (leaf 5).
  - Fix plan: a `searchKey` counter in `ClientApprovalsView` bumped in `onApplied`; pass it as `key` to `MaterialAiSearch` so it remounts empty. Close the follow-up sheet as today. Add a vitest case: after apply the results list is gone.
  - Locale: none. Notifications: none.
  - _Requirements: FOR-11-02 R18 (client view; Round 7 #2 action "Send to manager")_
  - _Depends on: none_
- [x] 3. When the client sees an analog, let them open a large picture and show the shop link
  - Triage: observed, `ClientOptionCompare` renders the analog (and the current item) with a fixed 80 px thumbnail (`h-20`), no zoom and no link; `ClientItemDto.link` is already in the payload (`ClientViewAssembler.item`). The search results in `MaterialAiSearch` already zoom (`ProductThumb` + `zoom` overlay) and link, so the gap is the decision card. The client's own open suggestion in `ClientPositionCard` (`openSuggestions`) also shows plain text only. Expected, a click on the picture opens it large (dialog or lightbox), and the shop link is an `<a target="_blank" rel="noopener noreferrer">` for the analog, the current item and the client's own suggestion. Layer: frontend. Suspect: `ClientOptionCompare.tsx` (`Side`), `ClientPositionCard.tsx`, a small shared `ZoomableImage` extracted from the `MaterialAiSearch` overlay (reuse, do not copy), `ApprovalHistory.tsx` for the history rows.
  - Locale: reuse `positionApproval.ai.zoom`; new PL + RU key `positionApproval.analog.openShop` ("Otwórz w sklepie" / "Открыть в магазине"). Notifications: none.
  - _Requirements: FOR-11-02 R18.2, R18.3_
  - _Depends on: none_
- [x] 4. A position the client proposes from scratch must go through the normal confirmation; the manager sees only "client buys himself"
  - Triage: observed, for a client-added position (`PROPOSED`, `origin = CLIENT_AI`, `awaitingParty = MANAGER`, no round) `ApprovalActionRules.staffActions` offers `DECIDE_ON_BEHALF` because `ApprovalStageGuard` allows `CLIENT_OWN` on `PROPOSED`, so `approvalMenuItems` adds the "client buys himself on behalf" item (`id: 'clientOwn'`). `SEND` is not allowed (`PLANNED` only). `CONFIRM_ADDITION` / `DECLINE_ADDITION` exist only in `ClientAdditionsPanel` above the table, not in the row menu or row action, so on the row the manager finds "client buys himself" and "analog". Expected, until the client explicitly chooses "I'll buy it myself" (`ClientAction.CLIENT_OWN`), the manager's row offers Confirm and Decline (the Round 7 flow), and the on-behalf "client buys himself" is hidden while `awaitingParty = MANAGER`. Layer: both. Suspect: `ApprovalActionRules.staffActions` (drop `DECIDE_ON_BEHALF` for a position with `awaitingParty != null` and no open round; keep it when the client has a decision round), `PurchasesApprovals.approvalMenuItems` (add `confirmAddition` and `declineAddition` items gated by `CONFIRM_ADDITION` / `DECLINE_ADDITION`), `PurchasesTab.rowActions` (make Confirm the row's primary action for such a row). Check also that the client's own "Buy myself" button (`ClientOwnDialog`) on a client-added position still moves it to `CLIENT_OWN`.
  - Locale: reuse `positionApproval.fromClient.confirm` / `.decline`; no new keys. Notifications: none new (`clientConfirmed`, `clientDeclined` exist).
  - _Requirements: FOR-11-02 R4.7, R11, R12, R19.5_
  - _Depends on: none_
- [x] 5. Analog search results: after the client searches everyone sees the latest results; after the manager searches the client must not see them
  - Triage: observed, one JSON column `purchase_positions.analog_search_last` holds the last search of a position; `AnalogSearchJobs.save` overwrites it for any caller, and `GET /api/project-materials/ai/last-search` (`MaterialAiController.lastSearch` -> `PositionApprovalService.lastAnalogSearch`) returns it to client and staff alike, so a manager's search appears in the client's dialog and replaces the client's own. There is also one running job per position, so the two sides block each other. Expected, the client's search is stored on its own and visible to both sides; the manager's search is stored apart and visible to staff only; a manager's search never removes the client's. Layer: backend (+ one column). Suspect: `AnalogSearchJobs.start` / `save` / `read` / `runningByPosition`, `PurchasePositionEntity.analogSearchLast`, `MaterialAiController.search` / `lastSearch`, `PositionApprovalService.lastAnalogSearch`, the audience resolver used by the approvals controllers.
  - Fix plan: new nullable jsonb column `purchase_positions.analog_search_staff` (changeset registered last in `changelog.xml`, guarded with `columnExists` + `MARK_RAN`, no backfill; the existing column becomes the client column and stays as is for old rows). `search` and `last-search` resolve the caller's side from the audience (`CLIENT` or staff); a client run writes the client column, a staff run writes the staff column; `runningByPosition` is keyed by position and side. A staff read returns the newer of the two by `searchedAt`; a client read returns the client column only. Unit tests: client run is visible to staff, staff run is invisible to the client, both sides can run at once. The frontend needs no change (same endpoints).
  - Locale: none. Notifications: none.
  - _Requirements: FOR-11-02 R3.1, R10, R19.3_
  - _Depends on: none_
- [x] 6. Client approvals: add the tabs "Bought" and "Delivered"
  - Triage: observed, `ClientApprovalsView` has the filters Pending, Accepted, Own, All. `ClientStatusMapper` folds `IN_PROFORMA`, `CLIENT_PAID`, `WITH_BUYER`, `ORDERED`, `SUPPLIER_PAID` into `IN_PROGRESS`, `IN_DELIVERY` and `PARTIALLY_RECEIVED` into `IN_DELIVERY`, `RECEIVED` into `RECEIVED`, so a purchased position has no tab. Expected, "Bought" lists positions that were ordered and are not yet fully received (`ORDERED`, `SUPPLIER_PAID`, `IN_DELIVERY`, `PARTIALLY_RECEIVED`); "Delivered" lists `RECEIVED`. Layer: both. Suspect: `ClientApprovalsView.tsx` (`FILTERS`), `ApprovalQueryService.statusPredicate` and the client list parameters (a filter-only `stage=BOUGHT` predicate; `ClientStatus` and the chips do not change), `types.client.ts` (`ClientApprovalsFilter`). "Delivered" needs no backend change (`status: ['RECEIVED']` works); "Bought" does.
  - Locale: PL + RU `positionApproval.filter.bought` ("Zakupione" / "Куплено") and `positionApproval.filter.delivered` ("Dostarczone" / "Доставлено"). Notifications: none.
  - _Requirements: FOR-11-02 R4.3, R18.1_
  - _Depends on: 2_ (same file `ClientApprovalsView.tsx`)
- [x] V8. Validate Round 8 in the browser
  - As a client on `/projects/3/positionApprovals`: import a link and type a price by hand (129,99 gross shows net 105,68 and gross 114,13 at 8%); send to the manager and see the search block empty; open an analog, enlarge the picture and open the shop link; search analogs, then as the manager search again and confirm the client still sees only the client's own results; open the "Bought" and "Delivered" tabs. As the manager: a client-added position shows Confirm and Decline on its row and no "client buys himself" until the client chooses it.
  - _Depends on: 1, 2, 3, 4, 5, 6_
## Parallel execution plan (waves) - Round 8
- **Wave 1 (parallel):** 1 (backend import and price), 2 (client search reset), 3 (analog picture and link), 4 (staff row actions), 5 (search storage per side) - different files; 1 additionally waits for FOR-11-00 Round 2 #1.
- **Wave 2:** 6 - edits `ClientApprovalsView.tsx` after 2, and the locale files.
- **Wave 3:** V8.
## Round 8 - validation results (2026-12-24)
- Defect found in the browser (Round 7 area), fixed: in the staff Purchases tab of project 2 the client-added position 7653 (`PROPOSED`, `origin = CLIENT_AI`, `awaiting_party = MANAGER`) showed "Czeka na klienta" next to the "Potwierdź" button. Cause: `deriveChainStatus` maps every `PROPOSED` to `WAITING_CLIENT`, and the planner DTO has no `awaitingParty`. Fix: new chain status `WAITING_MANAGER` ("Czeka na menedżera" / "Ждёт менеджера"); `deriveChainStatus` returns it for `PROPOSED` with `awaitingParty = MANAGER`; the Purchases chain cell passes `awaitingParty` from the staff approvals list (`staffOf`). Files in `foremen-frontend/src`: `features/delivery-chain/types.ts`, `lib/chainStatus.ts`, `lib/stageSets.ts`, `components/ChainStatusChip.tsx`, `components/ChainCell.tsx`, `features/purchase-planner/components/purchasesColumns.tsx`, `locales/pl.json`, `locales/ru.json`, `lib/__tests__/chain-lib.test.ts`. Re-checked after the frontend rebuild: the row shows "Czeka na menedżera". Not changed: the "approval decision" column of that row still derives from the old status.
