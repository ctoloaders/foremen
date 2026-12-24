# Bug report: FOR-11-07b-deliveries-screen-v8

Screen URLs: `http://localhost:3000/deliveries` (quick sets `REQUIREMENT`, `APPROVAL`, `PROFORMA`),
`http://localhost:3000/deliveries/proformas`, `http://localhost:3000/deliveries/board`,
`http://localhost:3000/deliveries/external-orders/718`.

## Round 1 (2026-12-05)

- [x] 1. `/deliveries?stage=REQUIREMENT` shows 17 in the counter but the table is empty
  - Triage: observed: the quick-set counter (backend `PlannerSummaryService`, slot = no planned and no actual
    material) says 17, the table is empty. Cause: the frontend `isSlotRow` (`delivery-chain/lib/plannerChain.ts`)
    also requires an empty `material.model`, but the planner DTO puts the finishing type name into `model` for a
    slot, so no row is ever a slot. Expected: the table lists the same positions the counter counts. Also, after
    R26 a slot sent as a model choice is PROPOSED; it belongs to APPROVAL (waiting for the client), not to
    REQUIREMENT. Fix: slot = no material AND status PLANNED, on both sides (`isSlotRow` and the backend
    `slot` predicate). Layer: both. Suspect: `plannerChain.ts`, `chainStatus.ts`, `PlannerSummaryService.java`.
  - _Requirements: 5.2, 5.3, 4.1, 26.2_
  - _Depends on: none_
- [x] 2. `/deliveries` (all) and `/deliveries?stage=APPROVAL` need the date the material is needed on the project
  - Triage: observed: the `needBy` column is only in the REQUIREMENT set. Expected: "Potrzebne na" (`needByDate`)
    also in ALL and APPROVAL, after the quantity. Layer: frontend. Suspect: `delivery-chain/lib/stageColumns.ts`.
  - _Requirements: 5.3_
  - _Depends on: none_
- [x] 3. `/deliveries?stage=PROFORMA` shows materials that are already in a proforma; it must show materials ready
  for a proforma
  - Triage: observed: the set is ACCEPTED + WAITING_PAYMENT (IN_PROFORMA), and ACCEPTED rows already on a draft
    proforma line are included. Expected: only positions ready for a proforma: ACCEPTED, AGREED path, no active
    proforma line (the same rule as the `readyForProforma` KPI). Positions that are in a proforma (draft or issued,
    waiting for payment) stay visible in "All" and on the Proformas tab. Layer: both (frontend set + backend stage
    count). Suspect: `stageSets.ts`, `purchasesFetch.ts`, `PlannerSummaryService.java`.
  - _Requirements: 5.2, 4.1_
  - _Depends on: 1_ (same files: `PlannerSummaryService.java`, chain helpers)
- [x] 4. `/deliveries/proformas` "Mark payment": bank transactions do not fit, the dialog scrolls sideways
  - Triage: observed: the transaction rows overflow the dialog width (grid child without `min-w-0`, one-line row).
    Expected: rows fit; on narrow widths date / amount / button wrap under the counterparty. Layer: frontend.
    Suspect: `client-payments/proforma/components/ProformaPaymentDialog.tsx`.
  - _Requirements: 7.3, 3.6_
  - _Depends on: none_
- [x] 5. Cash payment: "received by" must be a searchable user picker, not a numeric id
  - Triage: observed: free numeric input "Received by (user id)". Expected: a searchable picker (server search,
    infinite scroll) of active staff users, preselected with the current user. Needs a small read-only lookup
    `GET /api/client-payments/cash-receivers?q=&page=&size=` (active non-client users; guarded by CLIENT_PAYMENTS
    READ), because MANAGER / FINANCIER may not read `/api/users`. Layer: both. Suspect: `ProformaPaymentDialog.tsx`,
    `ClientPaymentController.java`.
  - _Requirements: 12.2_
  - _Depends on: 4_ (same dialog file)
- [x] 6. Cash payment: prefill the amount and let it be changed
  - Triage: observed: the amount starts empty. Expected: prefilled with the remaining balance, editable. Layer:
    frontend. Suspect: `ProformaPaymentDialog.tsx`.
  - _Requirements: 12.2_
  - _Depends on: 5_ (same dialog file)
- [x] 7. Linking a bank transaction in another currency: no error, convert at the transaction date
  - Triage: observed: `BankLinkService.assertPln` answers 409 `error.bank.link.currencyMismatch` for a non-PLN
    line. Expected: for PROFORMA_PAYMENT (and EXTERNAL_ORDER_PAYMENT) a foreign-currency line is converted to PLN
    with the NBP table of the booking date (`NbpExchangeRateService.rates`, existing fallback to the last published
    table); the link amount is stored in PLN; the line's remaining amount is computed in PLN with the same rate; the
    rate and its table date go into the link note. No new column. The dialog shows the PLN amount next to the
    original. Layer: both. Suspect: `BankLinkService.java`, `ProformaPaymentDialog.tsx`. Medium size; owned
    behaviour is FOR-11-03 R7.4 (PLN only) — this round changes it.
  - _Requirements: 7.3 (this spec); FOR-11-03 R7.4_
  - _Depends on: 6_ (same dialog file)
- [x] 8. Board supply builder, extra purchase: choose any material category, type a name, the material is saved to
  the project materials catalog
  - Triage: observed: an extra row only picks an existing material (`MaterialPicker`). Expected: the row also offers
    "new": pick a material category (searchable), type the name; on save a project material is created
    (`POST /api/project-materials`, existing) in that category and used as the extra's material. Unit and base
    material: the category's first base material and its unit (or "szt." when none) — to confirm. Layer: frontend
    (+ maybe a lookup). Suspect: `delivery-chain/components/SupplyBuilder/ExtrasBlock.tsx`,
    `purchase-planner/components/ProjectMaterialQuickCreate.tsx`. Feature-sized edge: if the base-material / unit
    rule is not obvious it becomes a small design item.
  - _Requirements: 11.6_
  - _Depends on: none_
- [x] 9. Board supply builder: make the selected items in the extra-purchase dropdowns visible
  - Triage: observed: the chosen material / kind are not readable in the narrow grid cells of an extra row.
    Expected: the selected material label and kind are visible (full width row for the material on all widths,
    truncation with a tooltip). Layer: frontend. Suspect: `ExtrasBlock.tsx`.
  - _Requirements: 11.6, 3.6_
  - _Depends on: 8_ (same file)
- [x] 10. `/deliveries/external-orders/718`: after the supply is created the sale price is not visible
  - Triage: observed: the "Cena sprzedaży" column is empty (the cell renders only the above-ceiling warning) and the
    line shows `#5234` instead of the material (labels come only from the editable position list). The API returns
    `salePrice` per line. Expected: the sale price per unit (net) shown in every line; the line shows the material
    label. Layer: frontend (+ material label on the order line DTO if missing). Suspect:
    `external-orders/components/buyer/ExternalOrderLinesGrid.tsx`, `ExternalOrderEditor.tsx`.
  - _Requirements: 9.4, 11.4_
  - _Depends on: none_
- [x] 11. Supply: 8 % VAT by default
  - Triage: observed: the VAT select of a new line / of the delivery starts at "Stawka VAT pozycji" (empty) or 23 %.
    Expected: 8 % preselected for new supply lines and for the delivery cost when the user has not chosen one.
    Which fields exactly — to confirm (see question). Layer: frontend (+ backend default if the server picks 23 %).
    Suspect: `ExternalOrderEditor.tsx`, `ExternalOrderLinesGrid.tsx`, supply builder defaults.
  - _Requirements: 11.4_
  - _Depends on: 10_ (same files)
- [x] 12. `/deliveries`: project selector with search (server request, infinite scroll)
  - Triage: observed: a plain `Select` over the full `/api/procurement/projects` list. Expected: a searchable
    combobox ("All projects" + projects) that queries the server with the typed text and loads pages on scroll.
    Needs a paged variant `GET /api/procurement/projects/search?q=&page=&size=` (same access rule as the list).
    Layer: both. Suspect: `delivery-chain/components/DeliveriesLayout.tsx`, `ProcurementProjectsController.java`.
  - _Requirements: 2.3_
  - _Depends on: none_
- [x] V1. Validate Round 1 in the browser
  - Rebuild backend + frontend; MANAGER on `/deliveries` (quick sets, columns, selector), `/deliveries/proformas`
    (payment dialog: bank list width, cash picker, amount, foreign-currency link), the board supply builder
    (extras), `/deliveries/external-orders/718` (sale price, VAT); 360 px for the dialogs.
  - _Depends on: 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 1, 2, 4, 8, 10, 12 — independent files.
- **Wave 2 (parallel):** 3 (after 1: same summary service and chain helpers), 5 (after 4), 9 (after 8), 11
  (after 10).
- **Wave 3:** 6 (after 5).
- **Wave 4:** 7 (after 6; backend bank link + same dialog).
- **Wave 5:** V1 — validation, depends on all fixes.

### Round 1 — user decisions (2026-12-05)

- #3: positions already in a proforma stay in "All" and on the Proformas tab only.
- #4: one compact line per transaction, middle ellipsis, full text on hover.
- #5: no separate API; the picker reads `/api/users` and ABAC decides; active non-client users; default = me.
- #7: reuse `NbpExchangeRateService`; Polish rule: the NBP table of the last business day before the booking date.
- #8: the extra material is created with the existing project-material quick create (same fields as other
  materials) and is bound to the same estimate work (work category + estimate row) as the main purchase.
- #11: 8 % by default only for materials (supply lines, extras); the delivery keeps 23 %.
- #12: reuse the projects list API (`/api/projects`, server search, infinite scroll).

### Round 1 — validation results (2026-12-05, local stack rebuilt)

- #1 ✅ `/deliveries?project=2&stage=REQUIREMENT`: counter 17, table 17 rows (slot = no material AND PLANNED, frontend
  and `PlannerSummaryService`).
- #2 ✅ ALL and APPROVAL show "Potrzebne do" after the quantity (13.11.2026 on the slots).
- #3 ✅ PROFORMA: counter 2, table 2 rows, both "Do proformy"; `PlannerSummaryIT` updated (IN_PROFORMA out of the set).
- #4 ✅ payment dialog: no horizontal overflow at 1440 px (scrollWidth = clientWidth = 655) and 360 px; rows 42 px,
  middle ellipsis, `title` with the full text.
- #5 ✅ cash tab: "Przyjął" is a searchable user picker (search "QA" filters on the server), preselected with the
  current user.
- #6 ✅ cash amount prefilled with the remaining 226,79 and editable.
- #7 [~] `BankLinkService` converts PROFORMA / EXTERNAL_ORDER links of a foreign line with the NBP rate of the
  previous business day, stores PLN and restates the line remainder; unit test
  `foreignProformaLinkIsConvertedWithTheNbpRateOfThePreviousBusinessDay` green, NBP reachable from the container
  (`/api/bank/fx`). Not exercised live: linking a USD line would pay a real dev proforma.
- #8 [~] "+ Dodaj materiał projektu" in the extra row opens the project-material quick create; work + estimate row
  inheritance covered by `BuyerAddedPositionServiceTest.extraOfASupplyInheritsTheMainPurchaseWorkAndDefaultsTo8PercentVat`.
  Not exercised end to end (creating a supply changes dev data).
- #9 ✅ the extra row's material takes the full width (484 px trigger, label readable), kind "Towar" visible.
- #10 ✅ `/deliveries/external-orders/718`: lines show the material names and the sale prices 510,00 / 400,00.
- #11 [~] supply builder delivery VAT preselected 23 % (seen); material lines default to 8 % on the server
  (`ExternalOrderService.resolvePurchaseVatRate`) and extras to 8 % (unit test); not seen on a newly created supply.
- #12 ✅ selector: "Wszystkie projekty" + projects from `/api/projects`, server search ("Kazim"), infinite scroll
  (21 → 41 options), choosing "Wszystkie projekty" clears `?project`.

### Round 1 — live checks of #7, #8, #11 (2026-12-05, approved by the user)

- #7 ✅ PF/2026/001081 (remaining 226,79 PLN) linked to the USD line "EMPLOYER PAYROLL CONTRIBUTION" (1 500,00 USD,
  booked 2026-11-19) from the "Zaznacz płatność" dialog: link 725 = 226,79 PLN, note `NBP USD/PLN 4.017 (2026-11-18)`
  (previous business day), line PARTIALLY_LINKED, proforma remaining 0,00.
- #8 ✅ supply builder (board, project 2): "+ Dodaj materiał projektu" created project material 3489 "QA wniesienie na
  piętro" (category + base material + unit + package, as for other materials) and the extra used it. Found and fixed on
  the way: the quick create failed with 409 (`finishing_materials.cost_net` NOT NULL) — `ProjectMaterialService`
  now defaults the cost to 0. Work inheritance: with a work on the main purchase (5235 set to "HYDRAULIKA BIAŁY
  MONTAŻ", id 4) an extra added to supply 720 got `workCategoryId = 4`; when the main purchase has no stored link the
  automatic planner link (`PlannerWorkLinkService.preview`) is used.
- #11 ✅ supply 720: both material lines 8 %, the extra positions 8 % purchase VAT, the delivery 23 %. Fixed on the
  way: `QuickPurchaseService` passed the position's 23 % explicitly; the builder preview now uses 8 % for lines and
  extras (gross 309,90 = 230 × 1,08 + 50 × 1,23).
- Test data left in project 2: draft supply 720 (5235 + extras 7418, 7419), project material 3489, extra 7417
  cancelled, draft 719 deleted.

## Round 2 (2026-12-05)

Screen URL: `http://localhost:3000/deliveries` (Purchases table, selection bar, quick sets, KPI strip; material
card / approvals analog search).

- [x] 13. Ticked several positions and pressed the common button "Send to the client" at the bottom — the dialog says
  "0 selected"; the positions are in one status and one project
  - Triage: not reproduced locally (MANAGER on project 2 and ADMIN on "All projects", 2 PLANNED rows: the dialog says
    2). The dialog does not use the ticked rows: `useApprovalBulk` filters the ticked ids against the staff-approvals
    list loaded per project of the current page (`useStaffByPosition`), and `SendBlockDialog` lists as "not
    eligible" only rows found in that list. So a ticked row whose staff data is still loading, failed, or belongs to a
    project not on the page (ticked, then filter/page changed) silently becomes "0" with no reason; a row without a
    sale price is counted out too. Expected: the dialog counts the ticked rows; it loads the staff data of the
    selection's project itself (spinner while loading); every row that cannot be sent is listed with its reason
    (no price, not allowed, not loaded). Layer: frontend. Suspect: `purchase-planner/components/useApprovalBulk.tsx`,
    `position-approval/components/SendBlockDialog.tsx`, `PurchasesTab.tsx`.
  - _Requirements: 5.5, 5.6_
  - _Depends on: none_
- [x] 14. Clicking the quick set "Proforma" changes the numbers of other statuses (all = 67, proforma = 3; after the
  click "all" becomes 3)
  - Triage: reproduced on the KPI strip: "Pozycji do zakupu 63 · Czekają na działanie 57 · Do proformy 3 ·
    Opóźnienie 3" becomes "3 · 3 · 3 · 0" after "Proforma" (the quick-set counters themselves stay). Cause: the
    summary request sends `stage=PROFORMA`, and by R4.2 the stage restricts every KPI. Expected: the KPI strip and the
    quick-set counters describe the whole selection (project + table filters) and do not change with the quick set.
    Layer: frontend (summary request without `stage`) + spec R4.2 wording. Suspect: `PurchasesTab.tsx`
    (`usePlannerSummary(summaryFilter, stage)`).
  - _Requirements: 4.2, 5.2_
  - _Depends on: none_
- [x] 15. Analog search: asynchronous run with polling; after closing / reopening the card the progress and the
  ready results are shown (e.g. "3 of 20")
  - Triage: today `POST /api/project-materials/ai/search` is synchronous: one Gemini call with Google Search that
    returns title, manufacturer, price and seller per hit, then every page is opened and checked before the answer
    (up to 12 pages, shared page deadline); the UI waits for all of it. Expected: `POST .../ai/search` starts a job
    and returns at once; the job state lives in the position's existing `analog_search_last` JSON (status RUNNING /
    DONE / FAILED, total, done, hits) — no new column; `GET .../ai/last-search?positionId=` is polled every ~2 s while
    RUNNING; the dialog, the material card and a reopened dialog show "N of M" and the hits ready so far. A search
    without a position (client top bar) gets an in-memory job id with a short TTL. Layer: both. Suspect:
    `MaterialAiController.java`, `ProjectMaterialAiService.java`, `PositionApprovalService.saveAnalogSearch`,
    `position-approval/components/MaterialAiSearch.tsx`. Feature-sized; kept in this round at the user's request.
  - _Requirements: 15.1 (material card), FOR-11-02 R19.3_
  - _Depends on: none_
- [x] 16. Analog search: make the process as light as possible — first only the links from the search, shown as text;
  then add the picture and the price; manufacturer and seller are parsed only on import
  - Triage: expected stages of the job: (1) one light Gemini + Google Search call that returns only page links and
    titles; the hits are stored and shown as text at once; (2) per hit in parallel: open the page, take the picture
    (og/twitter image, stored as our CDN URL instead of a per-row `/ai/image` data URL) and the price (JSON-LD /
    meta); each finished hit increments "done"; (3) on "Select" the existing import parses the manufacturer and the
    seller. The analog modes and the free-text query stay. The default instruction of `AiFeatureCode.MATERIAL_ANALOG`
    changes through `AiRuntimeConfig` (a saved admin override keeps working but is still the heavy prompt — see
    question). Layer: backend + frontend. Suspect: `ProjectMaterialAiService.search/confirm/importUrl`,
    `AiFeatureCatalog`, `MaterialAiSearch.tsx`.
  - _Requirements: FOR-11-02 R19.3_
  - _Depends on: 15_ (same service and component)
- [x] V2. Validate Round 2 in the browser
  - Rebuild; tick rows on `/deliveries` (one project and "All projects") and send; quick sets vs KPI strip; analog
    search from the material card: progress, close/reopen, text first then pictures and prices, import fills
    manufacturer and seller.
  - _Depends on: 13, 14, 15, 16_

## Parallel execution plan (waves) — Round 2

- **Wave 1 (parallel):** 13, 14, 15 — different files (13 and 14 both touch `PurchasesTab.tsx` only in different
  places; serialize if they collide).
- **Wave 2:** 16 — after 15 (same service and search component).
- **Wave 3:** V2 — validation.

### Round 2 — user decisions (2026-12-05)

- #15/#16: 20 unique links per search; the instruction is edited on the AI settings screen (no stored override
  exists, so the new code default applies); a search without a position lives in memory (30 min); no notifications.
- The search must show clearly that an AI agent is working: agent icon with a spinner, stage text, "N / M" counter,
  progress bar and skeleton results.

### Round 2 — validation results (2026-12-06, local stack rebuilt)

- Root cause found on the way for "stale" behaviour after deploys: nginx served `index.html` without
  `Cache-Control`, so browsers kept an old bundle (seen in the test browser too). `location /` now sends
  `Cache-Control: no-cache`; hashed assets stay immutable.
- #13 ✅ `/deliveries?stage=APPROVAL`, 3 ticked rows → "Liczba wysyłanych pozycji: 3". The dialog now loads the
  selection's staff data itself and lists every non-sendable row with a reason (no price / not allowed / not
  loaded); `sendBlockDialogReasons.test.tsx` green.
- #14 ✅ quick set "Proforma": KPI strip stays "61 · 55 · 2 · 3" (was "2 · 2 · 2 · 0"), counters unchanged, table 2
  rows; R4.1 reworded.
- #15 ✅ `POST /ai/search` answers at once (RUNNING); the dialog polls every 2 s; closing and reopening the dialog
  resumes the progress and shows the hits ready so far; a search without a position is found by `jobId`.
- #16 ✅ stage 1: one light grounded call (no thinking, 60 s timeout, retry with default thinking if the model
  rejects a zero budget) → links shown as text at ~12–28 s (was > 85 s for the whole answer); stage 2: pages checked
  in parallel, pictures and prices fill in (thumb skeletons → images), 20 / 20 in ~30–35 s; pages the shop refuses to
  serve stay as plain links; stage 3: "Wybierz" imported material 3490 with producer "Geberit", seller
  "Lazienkaplus.pl", price 668,99. `AnalogSearchJobsTest` (5) green.
- Test data: analog searches stored on positions 7371–7373, project material 3490 from the import check.

## Round 3 (2026-12-06)

Screen URL: `/deliveries?position=<id>` → material card → "Wybierz materiał" / "Znajdź / zaproponuj zamiennik" →
AI analog search (`MaterialAiSearch`).

- [x] 17. The seller is `vertexaisearch.cloud.google.com` everywhere
  - Triage: observed the Google grounding redirect host as the seller; expected the real shop. Layer: backend.
    Suspect: `ProjectMaterialAiService.searchLinks` / `enrich`.
  - _Requirements: R26_
  - _Depends on: none_
- [x] 18. Found links belong to the Russian segment; search strictly Polish sites
  - Triage: observed `.ru` shops; expected Polish shops only. Layer: backend. Suspect: `SEARCH_INSTRUCTION`,
    `searchLinks`, `enrich`.
  - _Requirements: R26_
  - _Depends on: none_
- [x] 19. No pictures at all
  - Triage: observed empty thumbs; expected the product picture. Layer: backend. Suspect: `enrich`, `imageBytes`.
  - _Requirements: R26_
  - _Depends on: 17_
- [x] 20. No prices at all
  - Triage: observed no price; expected the shop price. Layer: backend. Suspect: `enrich`, `priceOf`, `metaPrice`.
  - _Requirements: R26_
  - _Depends on: 17_
- [x] 21. Layout broken (horizontal scroll); render results first, then parse manufacturer, price and picture of
  each result in parallel, with spinners in those fields
  - Triage: observed a wide table with horizontal scroll; expected a wrapping list with per-field spinners while a
    page is parsed. Layer: frontend (+ `AnalogSearchJobs`). Suspect: `MaterialAiSearch.tsx`,
    `ChooseMaterialDialog.tsx`, `ClientAnalogSearchDialog.tsx`.
  - _Requirements: R26_
  - _Depends on: none_
- [x] V3. Validate Round 3 in the browser
  - _Depends on: 17, 18, 19, 20, 21_

## Parallel execution plan (waves) — Round 3

- **Wave 1 (parallel):** 17, 18, 21 — 17/18 in the backend search service (serialized inside one file), 21 in the
  frontend.
- **Wave 2:** 19, 20 — page parsing in `enrich`, after 17 (real page address).
- **Wave 3:** V3 — validation.

### Round 3 — root causes and fixes
- Root cause of #18–#20: the search prompt asked for a JSON answer, and the model then answered from memory without
  running Google Search (no grounding metadata). It invented shop URLs, most of them dead (404) or foreign, so there
  was nothing to parse. The prompt is now a plain-language request (pick ~10 specific products, search each in
  Polish, `.pl` product pages only); the links come from the grounding chunks. A call without grounding is repeated
  once with default thinking; dead pages (404/410) are dropped.
- #17: the shop comes from the grounding chunk title (the shop domain) and, after the redirect is followed, from
  `og:site_name` / schema.org seller / the final host; placeholder or over-long site names fall back to the host;
  HTML entities are decoded.
- #18: `.pl` filter before stage 2 (known domain) and after the redirect (final host).
- #19: picture candidate from og/twitter image, schema.org `image`, `image_src`, `itemprop=image`; bytes are served
  through `POST /api/project-materials/ai/image` with a Referer (the CSP blocks shop hosts).
- #20: price from schema.org offers, `product:price:amount`, `itemprop=price`, or a visible price element
  (`main-price`, `product-price`, `price__value`, ...; a zero basket total is skipped); amounts normalised to 2
  decimals. Manufacturer also from `itemprop=brand` / `product:brand`.
- #21: results are a wrapping list; spinners in picture / price / manufacturer / seller until the page is parsed;
  the dialogs' grid column is `minmax(0,1fr)`; search batches 0 and 1 run in parallel, a third batch tops up to 20
  when pages are dropped.

### Round 3 — validation results (2026-12-06, local stack rebuilt)
- Query "Кнопка смыва" via API: 20 hits, all `.pl`; 16 with price, 17 with picture, 11 with manufacturer; no
  `vertexaisearch` seller.
- Browser 1440 px (MANAGER, `/deliveries?position=7397`, "Wybierz materiał"): skeleton + agent progress, rows appear
  at ~14 s with spinners, filled at ~20 s, done at ~44 s (was ~63 s with sequential batches); 4 pages of 5; all
  pictures load; dialog `scrollWidth == clientWidth`.
- Browser 360 px: dialog 327/327, document 360/360, no horizontal scroll (was 435/343 before the grid fix); 20 hits
  in ~26 s; pictures load. A second query "Смеситель для раковины" gave Polish shops with prices and pictures.
- "Wybierz" on the first hit filled seller "SANITINO" and material "Sigma20 115.882.KJ.1"; dialog cancelled, nothing
  saved.
- `AnalogSearchJobsTest` (7) green; frontend `position-approval` vitest 186 green; `tsc` clean.
- Remaining gaps are shop-side: pages with bot protection (Leroy Merlin, Allegro, Erli → 403) stay plain links
  without price or picture; some shops publish no brand markup.

## Round 4 (2026-12-06)

Screen URL: `/deliveries?position=<id>` → material card → "Wybierz materiał" / "Znajdź / zaproponuj zamiennik"
(and the client approval screens that host the same search).

- [~] 22. Import (a hit chosen from the search, or a pasted link): hide the whole picker, show a separate window with
  a spinner; on success close it and reload the table; on error show the error text and bring the picker back
  - Triage: observed the import runs inside the picker (small "importing…" line), then only fills the form; the
    user still confirms. Expected: a modal import step that ends the flow on success and returns to the picker on
    error. Layer: frontend (+ the backend error message for a failed import). Suspect: `MaterialAiSearch.tsx`
    (`importUrl`), `ChooseMaterialDialog.tsx`, `ProposeAnalogDialog.tsx`, `ClientAnalogSearchDialog.tsx`,
    `ClientApprovalsView.tsx`, `MaterialAiController` / `ProjectMaterialAiService.importFromUrl` (error codes).
  - _Requirements: R26_
  - _Depends on: none_
  - [~] Staff dialogs verified in the browser; the client dialog is covered by `importStage.test.tsx` only (a
    browser check would create a real client suggestion).
- [~] V4. Validate Round 4 in the browser
  - Staff "Wybierz materiał" and "Znajdź / zaproponuj zamiennik" done; the client dialog is not browser-checked.
  - _Depends on: 22_

## Parallel execution plan (waves) — Round 4

- **Wave 1:** 22 — one component chain.
- **Wave 2:** V4 — validation.

### Round 4 — user decisions (2026-12-06)
- "Wybierz materiał": success saves the material on the position at once (net sale price from the shop price),
  closes and reloads the table. The sale price is required: without a shop price the picker comes back with the
  material chosen and asks for the price.
- "Znajdź / zaproponuj zamiennik": success returns to the proposal form with the material, prices and note filled
  in; the manager reviews and sends (nothing is sent automatically).
- Client screens: the same window; success closes and reloads.
- Error: the import window shows the error text and "Back to the picker"; the search results stay (they are stored).

### Round 4 — fixes
- `ImportStageDialog` (new): spinner window while the import runs (cannot be dismissed), error window with the text
  and "Wróć do wyboru". `MaterialAiSearch` runs every import / client pick in it and tells the host
  (`onImportStageChange`) to hide its picker window; the host step (`onImported` / `onPick`) runs inside the window,
  so its error (no price, a save that failed) is shown the same way. A pasted link of the client dialog is a pick
  (suggestion) too.
- Backend import: the page is opened like a browser first (redirects followed); an unreachable page or a non-2xx
  answer is a 422 with a localized message (`error.materialAi.import.unreachable` / `.refused`, PL + RU) instead of a
  material made from an error page. The model reads the page's structured data, meta tags and visible text; the
  price falls back to the page markup; the response carries `price`. Picture via `imageCandidate`.

### Round 4 — validation results (2026-12-06, local stack rebuilt)
- `/deliveries?position=7415`, "Wybierz materiał", pasted Leroy Merlin link: picker hidden, spinner window "Import
  materiału", then "Sklep nie udostępnił strony produktu (kod 403). …"; "Wróć do wyboru" shows the picker again.
- Same dialog, AI search hit "Geberit Sigma20 … Sanitino.pl 288.98 PLN" → spinner window (picker hidden) → after
  ~7 s the window and the picker closed, the card reloaded: "Sigma20 115.882.KJ.1 · Producent: Geberit · Dostawca:
  Sanitino.pl", client price 234,94 / unit (288.98 / 1.23). Position 7415 restored afterwards (material and sale price
  back to null, as in its audit `snapshot_before`).
- "Znajdź / zaproponuj zamiennik": a 404 link → error window → back; a lazienkaplus.pl link → back to the form with
  sale 297.49, purchase 365.91, the analog note filled, "Send" enabled; cancelled, nothing sent.
- Tests: `importStage.test.tsx` (4), `position-approval` + `purchase-planner` vitest 378 green, `tsc` clean;
  `AnalogSearchJobsTest` (7), `DeliveryScreenV8MessagesParityTest` green.
- Test data left: project materials 3494–3498 from the imports (3494, 3495 without a picture, made before the
  credentials refresh).
- Picture: first imports had none because the local media-bucket credentials were expired (`invalid_rapt`). After
  the user re-logged gcloud ADC, `.secrets/adc.json` (the copy the image storage mounts) was refreshed (old copy kept
  as `adc.json.bak-20261130`) and the backend restarted: API import of the Sanitino page stored the picture (signed
  URL 200, `image/webp`); in the browser the proposal form shows the imported photo (947 px wide, loaded).

## Round 5 (2026-12-06)

Screen URL: `/deliveries?stage=REQUIREMENT&position=7412` → material card (drawer).

- [x] 23. Material card: add the work this position is needed for — category, work, planned work start, foreman (the
  manager when the project has no foreman); compact, placed before the "Prices" section
  - Triage: observed the card shows only "project · category · room · qty" in the header line; expected a compact
    "Work" block above `PriceTable`. Layer: both. Suspect: `PlannerRowDto` / `PlannerQueryService` (new fields
    `workName`, `workPlannedStart`, `responsibleName`, `responsibleRole`), `MaterialCardDrawer.tsx` (new
    `CardWork` block), locales PL/RU.
  - Proposed data rules: category = the effective work category already on the row; work = the work item of the
    estimate line the position comes from (locale name), "—" for a position without an estimate line; planned start
    = the schedule assignment start of that work in that room, else the earliest bar of the category (the existing
    `workStartDate`), else "—"; foreman = the ACTIVE FOREMAN members of the project, else the ACTIVE MANAGER members
    with a "manager" label.
  - _Requirements: R15.2_
  - _Depends on: none_
- [x] V5. Validate Round 5 in the browser
  - _Depends on: 23_

## Parallel execution plan (waves) — Round 5

- **Wave 1:** 23 — backend fields and the card block (one chain).
- **Wave 2:** V5 — validation.

### Round 5 — user decisions (2026-12-06)
- The proposed data rules are accepted; the block is shown to every audience of the card.

### Round 5 — fixes
- `PlannerRowDto` gains `workName`, `workPlannedStart`, `responsibleName`, `responsibleIsManager`,
  `workCategoryName`; `PlannerQueryService` fills them with three batched queries per page (estimate work and its
  category; earliest schedule assignment of that work in that room, converted with `WorkStartResolver.toDate`;
  ACTIVE FOREMAN, else ACTIVE MANAGER members of the project).
- Category on the card = the planner's effective work category, else the category of the estimate work (position
  7412 had no resolved planner link).
- `CardWork` (new) above `PriceTable`: a two-column `label: value` grid (one column below `sm`), "—" for a missing
  value; locales `materialCard.workInfo.*` PL + RU.

### Round 5 — validation results (2026-12-06, local stack rebuilt)
- `/deliveries?stage=REQUIREMENT&position=7412` (MANAGER): "Praca — Kategoria: PRACE MALARSKIE, SZTUKATERIA, DEKOR ·
  Praca: Tapeta winylowa, od · Plan rozpoczęcia: 30.01.2027 · Kierownik robót: Tomasz Lewandowski", placed before
  "Ceny". 30.01.2027 = project start 26.10.2026 + assignment half-day 193 (day 97).
- 1440 px: block 68 px high, drawer 575/575; 360 px: 116 px, 359/359 — no horizontal scroll.
- Tests: `CardWork.test.tsx` (3), `delivery-chain` + `purchase-planner` vitest 410 green, `tsc` clean;
  `PlannerQueryServiceIntegrationTest` (6), `PurchasePlannerIntegrationTest` (8) green.

## Round 6 (2026-12-07)

Screen URL: `/projects/2/positionApprovals?position=7371` (material card → "Znajdź / zaproponuj zamiennik").

- [x] 24. The position had "Send for approval" and "Find analog"; choosing an analog failed with an error (it cannot
  be sent for approval)
  - Triage: observed the card / row offers the analog for a `PLANNED` position (`CardActions` and `PurchasesTab`
    `ANALOG_STATUSES = PLANNED, PROPOSED, ACCEPTED`), but the backend stage matrix allows `PROPOSE_ANALOG` only on
    `PROPOSED` / `ACCEPTED` (`ApprovalStageGuard`), so the submit answers 409 `error.positionApproval.stage.notAllowed`.
    Position 7371 history: a PROPOSAL round sent, then the ANALOG round. Expected: an analog of a `PLANNED` position is
    sent as its first proposal (the position moves to `PROPOSED`). Layer: backend (+ the frontend rule stays). Suspect:
    `ApprovalStageGuard`, `PositionApprovalService.proposeAnalog`.
  - _Requirements: FOR-11-02 R14.4; R26.8_
  - _Depends on: none_
- [x] 25. Analog dialog: when the price was not parsed, entering prices is awkward — only the purchase price is
  entered and the net sale price is computed
  - Triage: observed two inputs (net sale, internal purchase); expected one input "purchase price (shop, gross)" and
    the net sale shown as computed (the same `pricesFromShopBrutto` rule the import uses), still editable on demand.
    Layer: frontend. Suspect: `ProposeAnalogDialog.tsx`, `ChooseMaterialDialog.tsx`, `lib/shop-price`.
  - _Requirements: R26_
  - _Depends on: none_
- [x] 26. 403 from a shop page (e.g. a pasted link): workaround for pages that cannot be parsed — fetch them through
  the user's own browser as a real user
  - Triage: feature-sized. Our server cannot open pages behind bot protection (Leroy Merlin, Allegro, Erli → 403).
    A browser page of our app cannot read another site's HTML (CORS), so "through the local browser" needs one of:
    (a) a small browser extension that fetches the shop page with the user's session and hands the HTML to our
    import; (b) a bookmarklet run on the open shop page that sends its HTML to our import; (c) "paste the page" —
    the user saves / copies the page and uploads it. A server-side residential proxy is a different option (paid
    service). Recommended: a small spec after the user picks the option.
  - _Requirements: R26_
  - _Depends on: none_
- [x] V6. Validate Round 6 in the browser
  - _Depends on: 24, 25_

## Parallel execution plan (waves) — Round 6

- **Wave 1 (parallel):** 24 (backend), 25 (frontend).
- **Wave 2:** 26 — after the option is chosen (separate spec).
- **Wave 3:** V6.

### Round 6 — user decisions (2026-12-07)
- #25: make the price input clearly visible.
- #26: support all three ways — link, file upload (any format: screenshots, text, office documents, PDF) and a
  bookmarklet with a convenient button that creates it.

### Round 6 — fixes
- #24: `ApprovalStageGuard` allows `PROPOSE_ANALOG` on an AGREED `PLANNED` position; `proposeAnalog` moves it to
  `PROPOSED` (the analog is its first proposal; withdraw restores `PLANNED`).
- #25: `ShopPriceFields` (new), pinned below the scrolling search in the analog dialog and used in "Wybierz
  materiał": a highlighted block with one input "Cena zakupu w sklepie, brutto"; the net sale is computed
  (`pricesFromShopBrutto`), shown with "Klient zobaczy … z VAT 8%", and "Zmień" opens it for a manual value; amber
  with a message while a material has no price.
- #26 file: `POST /api/project-materials/ai/import-file` (multipart). Pictures and PDF go to Gemini as they are
  (a picture is also stored as the material photo); text / CSV / JSON / RTF and zipped office files (docx, xlsx,
  pptx, odt, ods, odp — `OfficeText`, no new library) are read as text; saved pages (html / mhtml) go through the page
  import. In the dialog: a drop zone (click, drag and drop, Ctrl+V paste).
- #26 bookmarklet: "Wyślij do Foremen" button (drag to the bookmarks bar). On the shop page it opens our relay window
  `/page-import`, posts a reduced page (title, meta, ld+json, price / brand microdata, visible text); the relay hands
  it to the open picker over a same-origin `BroadcastChannel`; the picker calls `POST /ai/import-page` with the user's
  session (no CORS, no token on the shop side).
- Shared import code: `importHtml` / `createMaterial`; the extraction prompt also asks for the page `url`; a price
  in "zł" is accepted. The 403 message now points to the bookmarklet and the file upload (PL + RU).
- The client analog dialog keeps link / search picks (a client suggests a link); file and bookmarklet are for staff.

### Round 6 — validation results (2026-12-07, local stack rebuilt)
- #24 ✅ `POST …/positions/7370/propose-analog` (PLANNED) with a missing material now answers 404 (material) instead
  of 409 stage; the position stays PLANNED (no proposal sent to the real client). Card offers "Wyślij do uzgodnienia"
  and "Znajdź / zaproponuj zamiennik". `ApprovalStageGuardTest`, `ApprovalActionRulesTest` updated and green.
- #25 ✅ analog dialog of 7370: the price block is in view (y≈640 of 900); 123 → net 100.00, "Klient zobaczy 108.00";
  "Zmień" + 110 keeps the manual net when the purchase price changes.
- #26 ✅ text file → material 3504 "Sigma20 … 115.882.KJ.1", Sanitino.pl, 288.98, link from the text; screenshot PNG →
  3505, Geberit, 288.98, photo stored. Bookmarklet run on the real Sanitino page → relay → dialog: spinner window,
  then the form with purchase 288.98, net 234.94, photo and the note. `OfficeTextTest` (3) green.
- Tests: frontend 955 green after test updates; `tsc` clean.
- Test data: project materials 3504, 3505 and the one from the bookmarklet run.

## Round 7 (2026-12-07)

Screen URL: analog / choose-material dialog → price block.

- [x] 27. The shop gross is always the client's sale price; when the sale price and the net are shown, the net is
  computed with our 8 % VAT
  - Triage: observed 288.98 → net 234.94 (÷ 1.23) → client 253.74; expected net 267.57 (÷ 1.08) → client 288.98.
    Layer: both. Suspect: `lib/shop-price.ts`, `SlotCatalog` (client catalog indicative price), locales.
  - _Requirements: R26_
  - _Depends on: none_
- [x] V7. Validate Round 7 in the browser
  - _Depends on: 27_

## Parallel execution plan (waves) — Round 7

- **Wave 1:** 27.
- **Wave 2:** V7.

### Round 7 — fixes and validation
- `pricesFromShopBrutto`: saleNet = gross / 1.08, clientGross = the shop gross, purchaseGross = the shop gross (23 %
  VAT inside, unchanged). `SlotCatalog` restates a catalog gross as net with 1.08 too. Labels: "Cena w sklepie,
  brutto" with "Klient płaci tę kwotę brutto; to też nasza cena zakupu (z VAT 23%)", "Cena sprzedaży netto (VAT 8%)".
- ✅ analog dialog of 7370: 288.98 → "Cena sprzedaży netto (VAT 8%) 267.57", "Klient zobaczy 288.98 z VAT 8%".
  `shop-price.test.ts` updated; position-approval + purchase-planner vitest 391 green; `tsc` clean.

## Round 8 (2026-12-07)

Screen URL: `https://dev.foremen.eu/projects/32/positionApprovals?position=37` (material card + row action), and every
table, quick set and card that draws position actions.

Dev data of position 37: `ACCEPTED`, AGREED, in purchase request 1 (created by hand on 2026-12-03), on the DRAFT
proforma 2 together with positions 39–41 (same state). The click answered 400 `error.proforma.dueDate.invalid`
(dev backend log, `POST /api/client-payments/2/issue`).

- [x] 28. A position already in a purchase request shows "Wystaw proformę"; it errors, and it should not be there
  - Triage: `derivePurchasesAction` (row, card) returns `issueProforma` for every `ACCEPTED` row with any
    `chain.proformaId`; it checks neither the proforma status (only DRAFT can be issued) nor the purchase request.
    The runner issues at once, so a draft without a valid due date answers 400 instead of opening the issue dialog.
    Layer: frontend (+ the issue runner). Suspect: `delivery-chain/lib/rowAction.ts`, `PurchasesActionRunners.tsx`.
  - _Requirements: R5.6, R15.6_
  - _Depends on: none_
- [x] 29. Audit: action buttons of all tables, quick sets and open cards must match the status
  - Triage (rule review of `derivePurchasesAction`, `deriveRowAction` (board), `cardActionsOf` + `createFromActionsOf`,
    `approvalMenuItems` (server `allowedActions`)). Mismatches found:
    - a. `issueProforma`: also for a non-DRAFT proforma and for a position in a request (#28).
    - b. Board `deriveRowAction`: `ACCEPTED` → `addToProforma` even when the position is already on a draft
      proforma (the table and the card offer `issueProforma` there) — the two tables disagree.
    - c. Analog (row ghost button and card): offered for `ACCEPTED` positions already in a purchase request.
    - d. Approval menu "Wybierz materiał": offered whenever the material is empty, also on a `PROPOSED` model
      choice, where the backend accepts it only on `PLANNED`.
    - e. Card create-from "Zbuduj dostawę" (request): offered to ADMIN / BUYER for unpaid `ACCEPTED` positions in a
      request (dev positions 37, 39–41).
    The approval menu itself follows the server stage matrix and is consistent.
  - _Requirements: R5.6, R15.6, R17.1_
  - _Depends on: 28_
- [x] 30. The status flow must follow the user's stage chain, left to right only
  - User's chain (2026-12-07): estimate position → material chosen → material agreed → in proforma → proforma paid →
    ready for the buyer's request → in the buyer's request → supplier invoice on the request → invoice paid →
    delivery formed → carrier added → delivered and received. Cancel / replace are not implemented yet.
  - Mapping to the code: PLANNED (slot) → PLANNED (material) → PROPOSED → ACCEPTED → IN_PROFORMA (on issue; a DRAFT
    proforma keeps ACCEPTED) → CLIENT_PAID → WITH_BUYER (release) → WITH_BUYER + request (no status) → ORDERED
    (supply sent for payment) → SUPPLIER_PAID → IN_DELIVERY (shipment created) → IN_DELIVERY + carrier (no status)
    → RECEIVED.
  - Contradictions found in the code:
    - a. Request before payment: `PurchaseRequestService` attaches a position in any non-cancelled status
      (PLANNED / PROPOSED / ACCEPTED included) and detaches only in those. Dev positions 37, 39–41 are ACCEPTED in
      request 1. Expected: attach only from WITH_BUYER (ready for the request).
    - b. Supply without a request: `ExternalOrderService` / `QuickPurchaseService` take any WITH_BUYER position; the
      request is optional on the supply and its lines are not checked against it. The request stage can be skipped
      (row action "Do dostawy" on AT_BUYER, card "Zbuduj dostawę").
    - c. "Delivery formed" and "carrier added" are one status: a shipment moves positions to IN_DELIVERY on
      creation, and the chain shows "W drodze" also while the shipment is CREATED without a carrier.
    - d. Backward moves exist although cancel / replace are not implemented: analog on ACCEPTED (ACCEPTED →
      PROPOSED), proforma cancel (IN_PROFORMA → ACCEPTED), supply cancel (ORDERED → WITH_BUYER, SUPPLIER_PAID →
      ORDERED), shipment cancel (IN_DELIVERY → SUPPLIER_PAID), manual cancel from any stage and reopen.
    - e. Shortcuts that skip stages by design: buyer-added extras (PLANNED → WITH_BUYER, proforma after delivery,
      FOR-11-06), PACKAGE (PLANNED → WITH_BUYER manual), CLIENT_OWN (PLANNED → IN_DELIVERY).
    - f. Row / card actions not tied to the stage (see #29 a–e).
  - _Requirements: FOR-11-00 R5 (lifecycle), R5.6, R15.6, R17.1_
  - _Depends on: none_
- [x] V8. Validate Round 8 in the browser (dev project 32 data reproduced locally)
  - _Depends on: 28, 29, 30_

## Parallel execution plan (waves) — Round 8

- **Wave 1:** 28 — the shared rule file.
- **Wave 2 (parallel):** 29 — the other rule files (after 28); 30 — backend guards (request / supply services).
- **Wave 3:** V8.

### Round 8 — user decisions (2026-12-07)
- a: correct. b: the materials of a paid proforma form requests; a paid request goes to "ready for delivery";
  the delivery is tracked once the carrier data is added. c: the board has the "Czeka na przewoźnika" column.
  d: backward moves stay as they are. e: correct (extras, PACKAGE, CLIENT_OWN shortcuts stay).
- Proposals 1–3 and 5 accepted; 4 — keep the reversals; 6 — unlink the dev positions without a new Liquibase script.

### Round 8 — fixes
- Backend: `PurchaseRequestService.attachPositions` accepts only WITH_BUYER positions (409
  `error.purchaseRequest.position.notReady`); detach also allows WITH_BUYER but not with a live supply line.
  `ExternalOrderService` lines and `QuickPurchaseService` require the position to be in a request unless it is a
  buyer-added extra (409 `error.externalOrder.position.notInRequest`; another request than the supply's →
  `otherRequest`); a quick purchase sets the supply's request when its positions share one. `PlannerSummaryService`
  counts IN_DELIVERY with a CREATED shipment without a carrier as WAITING_CARRIER. Messages PL + RU.
- Frontend rules: `issueProforma` only on a DRAFT proforma and not for a position in a request, and it opens the
  draft drawer (due date) instead of issuing at once; ACCEPTED in a request → no action; MANAGER on a paid position
  without a request → "Utwórz zlecenie" (creates the request from the position and opens it); BUYER "Do dostawy"
  only in a request or for an extra; board `deriveRowAction` mirrors that and no "add to proforma" when already on a
  proforma; chain status / board column: IN_DELIVERY with a CREATED shipment without a carrier → "Czeka na
  przewoźnika" (BUYER: "Otwórz dostawę" to enter the carrier); analog not in a request; card "Zbuduj dostawę" and
  "Utwórz zlecenie" (create-from) only for WITH_BUYER positions; approval menu "Wybierz materiał" only on PLANNED.
- Dev data: positions 37, 39–41 (ACCEPTED, project 32) detached from request 1 by a one-off SQL update (request id and
  the synced planned delivery date cleared, as detach does); request 1 is now empty.

### Round 8 — validation results (2026-12-07, local stack rebuilt)
- ADMIN card of WITH_BUYER 7371 (paid, no request): "Utwórz zlecenie"; IN_DELIVERY 5229: "Kontakt" only (no request
  action any more); BUYER card of 7371: no action; BUYER card of the extra 7416: "Otwórz dostawę".
- API: `POST /api/purchase-requests/from-positions` with an ACCEPTED position → 409 "… nie jest gotowa do zlecenia …";
  `POST /api/external-orders/from-positions` with a paid position without a request → 409 "… nie jest w zleceniu …".
- Tests: 14 backend classes green (request, request-from-positions, quick purchase, external orders, ledger links,
  proforma / external-order flows, planner summary, parity…; the "PLN only" assertions removed — R1 #7 converts a
  foreign line at the NBP rate); frontend delivery-chain / purchase-planner / position-approval vitest 614 green,
  `tsc` clean.


## Round 9 (2026-12-08)

Screen URL: http://localhost:3000/

- [x] 1. Rename the sidebar item "Tablica dostawcy" / "Доска доставщика" to "Доска Закупщика" (PL translated accordingly)
  - Triage: observed RU `nav.deliveryBoard` = "Доска доставщика", PL = "Tablica dostawcy"; expected RU "Доска Закупщика", PL the matching "buyer/purchaser" wording ("Tablica zaopatrzeniowca"; PL wording to be confirmed by the user). Layer: frontend (i18n only). Suspect: `foremen-frontend/src/locales/{ru,pl}.json` key `nav.deliveryBoard`; check `locale-parity.for1107.test.ts` and any test or spec text that asserts the old label. The board page's own title (`deliveryBoard.*`) is checked for the same old wording and aligned if it repeats it.
  - _Requirements: FOR-11-07 menu item "buyer board"_
  - _Depends on: none_
- [x] V9. Validate Round 9 in browser
  - Bring up the local stack, open the sidebar, confirm the new label in RU and PL.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 9

- **Wave 1:** 1
- **Wave 2:** V9

### Round 9 — validation results (2026-12-08)
- `nav.deliveryBoard`: RU "Доска Закупщика", PL "Tablica zaopatrzeniowca". The PL sidebar in the browser shows "Tablica zaopatrzeniowca".

## Round 10 (2026-12-08)

Screen URL: http://localhost:3000/deliveries (viewport Mobile 390x844)

- [x] 1. Mobile: too little vertical room for cards after scrolling; hide the top part and keep only the filters, so at least 2-3 cards fit
  - Triage: observed: the project selector, section tabs, action buttons and the planner header stay on screen, so under one card fits in 844px. Expected: on mobile, scrolling down collapses everything above the filters (the layout top bar and the page header) and leaves only the filters, giving room for 2-3 cards. Layer: frontend. Suspect: `features/delivery-chain/components/DeliveriesLayout.tsx` (`deliveries-top-bar`), `features/purchase-planner/PurchasePlannerPage.tsx` and its filter bar, the app shell top bar. Decided with the user: on scroll down everything except the Filters button is hidden. Originally open: which elements count as "the top part" (shell top bar, project selector, tabs, action slot) and whether it reappears on scroll up will be decided from the live screen and stated at validation.
  - _Requirements: FOR-11-07b R2 (deliveries screen v8 layout)_
  - _Depends on: none_
- [x] 2. Mobile card: replace the row labels with icons, show the label on hover (on tap on mobile)
  - Triage: observed: `DataTableCards` renders a `dt` label column (min 6rem) beside each value, taking a third of a 390px card. Expected: an icon per field instead of the text label; the label shows as a tooltip on hover and on tap. Layer: frontend. Suspect: `components/data-table/DataTableCards.tsx` and `ColumnConfig` (needs an icon per column, with a fallback for columns that have none). Note: `DataTableCards` is shared by every `DataTable` (and `BankDataTable`). To limit the blast radius I propose enabling the icon mode only for the deliveries/planner cards through an opt-in prop; confirm if you want it for all tables instead. The card on `/deliveries` may be a different component from `DataTableCards`; confirm at implementation.
  - _Requirements: FOR-11-07b R2 (deliveries screen v8 layout)_
  - _Depends on: none_
- [x] 3. Section nav `deliveries-section-nav`: remove the vertical scroll
  - Triage: observed: the nav is `h-9 overflow-x-auto`; with `overflow-x` set, `overflow-y` computes to `auto`, so the 36px bar scrolls vertically on mobile. Expected: only horizontal scroll if the tabs overflow, no vertical scroll. Layer: frontend. Suspect: `app/pages/DeliveriesSectionNav.tsx` (set `overflow-y-hidden`, or let the bar size to its content).
  - _Requirements: FOR-11-07b R2.3_
  - _Depends on: none_
- [x] V10. Validate Round 10 in browser at 390x844
  - Bring up the local stack, open `/deliveries` at 390x844, scroll down, confirm 2-3 cards fit with only filters visible, card labels are icons with a tap/hover label, and the nav has no vertical scroll.
  - _Depends on: 1, 2, 3_

The API calls attached to the report (`POST /api/definitely-missing` → 401) are a deliberate probe of a missing endpoint and are unrelated to these three UI items. No backend change.

## Parallel execution plan (waves) — Round 10

- **Wave 1 (parallel):** 2, 3 — different files.
- **Wave 2:** 1 — edits the layout and the page header; serialized so the layout work does not collide with the nav fix in the same top bar.
- **Wave 3:** V10

### Round 10 — validation results (2026-12-08, frontend rebuilt, viewport 390x844)

Fixes: `DataTable` got two opt-in props, `collapseTopOnScroll` and `mobileCardIcons`, enabled only in `PurchasesTab`. The new `useScrollCollapse` hook sets `data-scroll-collapsed` on `<html>`; `index.css` hides `[data-collapsible-top]` (app `TopBar`, `deliveries-top-bar`, toolbar/search/quick sets, applied summary, KPI strip) on mobile. Scrolling up reveals them again. `ColumnConfig.icon` was added and each purchases column got a lucide icon. `DeliveriesSectionNav` got `overflow-y-hidden`.

| # | Bug | Verified | Evidence |
|---|-----|----------|----------|
| 1 | Hide everything except Filters on scroll | ✅ Fixed | After scrolling the list: `data-scroll-collapsed` set, `deliveries-top-bar` is `display:none`, only the "Filtry" button is above the cards. With the second card at the top, 2 cards are fully visible. |
| 2 | Icons instead of labels | ✅ Fixed | Cards show icons; tapping the icon shows its label (`Materiał`); hover uses `title` and a tooltip. |
| 3 | Nav vertical scroll | ✅ Fixed | `deliveries-section-nav` scrollHeight 36 = clientHeight 36. |

Tests: data-table, purchase-planner, app, delivery-chain vitest 744/744, `tsc -b` clean. Cards are still tall (about 370px), so 3 cards do not fit at once; 2 do.

## Round 11 (2026-12-08)

Screen URL: http://localhost:3000/deliveries (viewport Mobile 390x844). Follow-up to Round 10 #1.

- [x] 1. Mobile: the inner scroller, the empty space below it and the jump when it grows are gone; pin the Filters button to the top and add an "up" button to its right that scrolls to the very top
  - Triage: observed: Round 10 #1 kept a `max-h` inner scroller, so a short scroll box showed with empty space below and snapped to full height once the top part collapsed; the Filters row was not pinned. Expected: one page scroll, the Filters row stuck to the top of the screen, and a button right of it that returns to the top. Layer: frontend. Fix: `DataTable` with `collapseTopOnScroll` no longer uses the inner scroller, and the header region is `display: contents`, so the Filters row (`sticky top-0`) sticks against the page. The `useScrollCollapse` hook and the `data-collapsible-top` hiding from Round 10 were removed (page scroll now hides the top part naturally). `PurchasePlannerPage` had `overflow-x-hidden`, which made it a scroll container and blocked `sticky`; it is now `overflow-x-clip`. New "up" button `datatable-scroll-top` (`ArrowUp`), i18n key `dataTable.scrollToTop` (RU "Наверх", PL "Do góry").
  - _Requirements: FOR-11-07b R2 (deliveries screen v8 layout)_
  - _Depends on: none_
- [x] V11. Validate Round 11 in browser at 390x844
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 11

- **Wave 1:** 1
- **Wave 2:** V11

### Round 11 — validation results (2026-12-08, frontend rebuilt)
- Page scrolled to y=800 / 1500 / 3000: the Filters bar top = 0 each time (at y=300 it is still in flow at 28). No inner scroller on the page.
- Tapping `datatable-scroll-top` scrolls the page to y=0.
- Tests: data-table, purchase-planner, locales vitest 516/516, `tsc -b` clean.
- Round 10 #1 result stands as outcome, but its mechanism (hook-based collapse) is replaced by the one above.

## Round 12 (2026-12-08)

Screen URLs: http://localhost:3000/deliveries/proformas, /deliveries/requests, /deliveries/external-orders, /deliveries/shipments (viewport Mobile 390x844). Request: apply the `/deliveries` mobile behaviour of Rounds 10-11 to these four tabs.

- [x] 1. Mobile: icon labels in cards, sticky Filters row with an "up" button, no inner scroller on the four sibling tabs
  - Triage: layer frontend. `ProformasTab`, `RequestsPage`, `SuppliesTab`, `DeliveriesTab` now pass `mobileCardIcons` and `collapseTopOnScroll` to `DataTable`. Their columns carry no `icon`, so the new `components/data-table/cardIcons.ts` maps the last segment of the `deliveryTable.col.*` header key to an icon (`DataTableCards` uses `col.icon` first, then this map; unmapped keys keep the text label). The section-nav vertical scroll fix from Round 10 is shared by all tabs.
  - _Requirements: FOR-11-07b R2 (deliveries screen v8 layout)_
  - _Depends on: none_
- [x] V12. Validate Round 12 in browser at 390x844
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 12

- **Wave 1:** 1
- **Wave 2:** V12

### Round 12 — validation results (2026-12-08, frontend rebuilt)

| Tab | Result |
|---|---|
| proformas | Filters bar top = 0 at scroll 600 and 1200; icons on all fields, 0 text labels; "up" returns to 0; nav 36/36 |
| external-orders | Same: bar top = 0, 91 icons, 0 text labels, "up" returns to 0 |
| shipments | Same: bar top = 0, 64 icons, 0 text labels, "up" returns to 0 |
| requests | The local DB has no requests, so the list is empty (page height = viewport). The Filters bar renders (`datatable-mobile-filters-bar`) with no scrolling ancestors; sticky and icons not observable here, same component as the other tabs. |

Tests: data-table, client-payments, shipments, external-orders, purchase-planner vitest green earlier in the session; `tsc -b` clean.

## Round 13 (2026-12-09)

Screen URL: http://localhost:3000/deliveries (all five tabs: purchases, proformas, requests, supplies, deliveries; all screen sizes). Request: two list switches next to the section tabs.

- [ ] 1. Add two switches next to the section tabs: "show only active projects" (default ON) and "hide finished documents" (default ON, removes documents whose status is final for that tab's document type). Compact on mobile, in the button row where there is room. Short label or an icon with a hover hint.
  - Triage: feature-sized small change, layer frontend (no backend change planned). Observed: no such switches; `DeliveriesLayout` has the project selector, `DeliveriesSectionNav` and the actions slot only. Expected: both switches in `[data-testid="deliveries-top-tabs"]` area, state shared by all five tabs and remembered per user (localStorage, same pattern as `useDeliveryProject` / `usePersistedHideDelivered`).
  - Plan: new hook `useDeliveryListFilters` (two booleans, default true, per-user storage key `foremen:ui:delivery-filters:{userId}`) plus a `DeliveriesListSwitches` component (compact icon toggle with `Tooltip`; text label from `sm`, icon-only on mobile, placed in the existing top bar row). Each tab's fetch pipeline applies the filters:
    - Active projects: ACTIVE project status only (`ProjectStatus.ACTIVE`; `ProcurementProjectLookupService` already treats ACTIVE as the working set). Purchases: planner filter / rows by project status; Proformas, Supplies, Requests, Deliveries: filter by project id set (active projects list) or `project.status==ACTIVE` in the query where the server DSL supports it, otherwise client-side on the loaded rows. When an explicit project is chosen in the selector, that project is still shown even if it is not active.
    - Hide finished (final status per type): Purchases = position DELIVERED / CANCELLED; Proformas = PAID / CANCELLED; Requests = COMPLETED / CANCELLED; Supplies = CANCELLED, plus PAID with its shipment delivered; Deliveries = DELIVERED / CANCELLED (`ShipmentStatus.isTerminal`). If the user picks a quick set or status filter that targets a final status (e.g. "Paid", "Delivered"), that explicit choice wins over the switch.
    - i18n keys in `pl.json` and `ru.json`; tests for the hook, the switches and the per-tab predicates.
  - Open questions for approval: (a) "active" = project status ACTIVE only, or also ON_HOLD? (b) final status for Supplies as listed above? (c) summary strips / KPI counts: keep them unfiltered (planned) or follow the switches?
  - Suspect: `features/delivery-chain/components/DeliveriesLayout.tsx`, new `features/delivery-chain/hooks/useDeliveryListFilters.ts`, `ProformasTab.tsx`, `RequestsPage.tsx`, `SuppliesTab.tsx`, `DeliveriesTab.tsx`, `PurchasesTab.tsx` and their `lib/*Fetch.ts`.
  - _Requirements: FOR-11-07b R2 (deliveries screen v8 layout)_
  - _Depends on: none_
- [ ] V13. Validate Round 13 in browser (desktop, tablet 820x1180, mobile 390x844)
  - Both switches default ON on each tab; toggling changes the rows; setting persists after reload; compact in the mobile button row; hover hint visible on desktop.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 13

- **Wave 1:** 1
- **Wave 2:** V13

## Round 14 (2026-12-10)

Screen URL: `http://localhost:3000/deliveries` (material card, Desktop 2021x1146).

- [ ] 1. Material card photo answers 404 ("again a problem with pictures")
  - Triage: observed `<img data-testid="material-card-photo" src={m.photo}>` requests a URL that returns 404; expected the
    photo renders (or the placeholder shows when the file is missing). Layer: both. Suspect: how `m.photo` is built
    (storage key vs signed URL / `/api/...` file proxy, same family as earlier picture fixes), `CardHeader.tsx`, the
    material DTO mapper; add an `onError` fallback to `material-card-photo-placeholder`. Check the dev storage
    (GCS credentials were expired in earlier rounds) before blaming the code.
  - _Requirements: FOR-11-07 R16 (material card)_
  - _Depends on: none_
- [ ] 2. The material card must show the analogs found earlier ("Nie szukano zamienników" is shown although analogs exist;
  they are visible after pressing "propose analog")
  - Triage: observed `AnalogHistory` gets an empty `variants` list in the card; expected it lists the previously found
    analogs. Layer: frontend (maybe backend DTO). Suspect: where the card feeds `variants` (position variants vs the
    analog-search results stored by the AI search), `AnalogHistory.tsx`, `MaterialCard/*`, the card query.
  - _Requirements: FOR-11-07b material card, FOR-11-02 analog flow_
  - _Depends on: none_
- [ ] V14. Validate Round 14 in the browser
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 14

- **Wave 1 (parallel):** 1, 2 — different components (`CardHeader` vs `AnalogHistory`); if both need the same DTO, serialize.
- **Wave 2:** V14.

## Round 14 — fixes (2026-12-10)

- #1: the planner row, the board card and the variant history returned the raw bucket key
  (`finishing-materials/<uuid>.jpg`), which the browser resolved against `/deliveries` → 404. They now return
  `ImageStorage.readableUrl` (signed URL, else CDN), like the slot catalog (`PlannerQueryService`, `BoardService`,
  `PositionVariantService`). Tests: `PlannerQueryServiceIntegrationTest` green.
- #2: the card also reads `GET /api/project-materials/ai/last-search?positionId=` (the hits the "Propose analog"
  window shows) and lists them above the variant history ("Znalezione ostatnim wyszukiwaniem"); the empty state shows
  only when both are empty. `MaterialCard.test.tsx` green (new case).
- Not browser-checked yet (local Docker file sharing hung, see V14).

## Round 15 (2026-12-24)
Decisions from the user (2026-12-24): BZK = purchase net + project (or position) VAT. The delivery cost booked in the proforma is split over the purchased materials either equally or in proportion (user choice), and the margin is on the purchase net everywhere (builder, board, planner, proforma). When forming an additional purchase the user explicitly chooses the main position it belongs to; several additional purchases may hang on one main position.
Screen URLs: `https://dev.foremen.eu/deliveries/board` and `https://dev.foremen.eu/deliveries` (purchaser board: "+ Supply" opens the supply builder; purchases tab). Items 1-4 come from the client call ("purchaser board"); numbers follow the call list.
- [x] 1. When forming a purchase, show the purchase limit as BZK (client purchase gross = purchase net + project VAT) and the delivery cost separately
  - Triage: observed, `LinesPane.tsx` shows "limit {saleLimit}" per line and the footer `summary-limit` shows `summary.saleNet`; both are the position's sale net x (1 + sale VAT) per unit x quantity (`supplyBuilder.ts` `saleLimit`, `summarize`). The delivery is only a separate "Delivery" total and a "+share" next to the line cost; the limit chip (`line-ceiling-*`) compares the line purchase net with that limit. Expected, the limit is labelled and computed as BZK (client purchase gross = purchase net + the project VAT) and the delivery cost is shown next to it as its own figure, not folded into the line check. Layer: frontend (labels, `summarize`, `LinesPane`, `SupplyBuilderDialog` footer); backend only if the BZK basis differs from the sale gross that `CeilingCheck.exceeds(unit, salePrice, saleVat)` uses (it compares purchase net with sale net x (1 + sale VAT)).
  - Open question (blocks coding): "purchase net + project VAT" is not the same number as the position's sale gross used today. Confirm whether BZK is (a) the sale gross already used (rename the label only), or (b) the purchase net grossed up with the project's VAT rate, which would change `CeilingCheck` and the over/within-limit chip.
  - i18n: PL + RU for `supplyBuilder.limit`, `supplyBuilder.saleLimit` (rename to BZK with a tooltip) and a new `supplyBuilder.deliverySeparate` caption in `foremen-frontend/src/locales/pl.json` and `ru.json`. Notifications: none.
  - Fix plan: define one `bzkOf(line)` in `supplyBuilder.ts`; show it in `LinesPane` (per line) and in the footer; keep delivery as its own footer figure and the line "+share" only as information; update the tests in `delivery-chain/components/__tests__/supply-builder.test.tsx` and `lib/__tests__`.
  - _Requirements: FOR-11-07b R11.3, R11.4, R11.7; FOR-11-03 R12.4, R13_
  - _Depends on: none_
- [x] 2. Margin is computed only on the purchase net
  - Triage: observed, `summarize()` returns `marginAfterDelivery = saleNet - linesCost` and `marginPct = 1 - linesCost / saleNet` where `linesCost = linesPurchaseNet + delivery shares`, so the margin shown in `summary-margin` (`SupplyBuilderDialog.tsx`) is reduced by the delivery. The board and planner margin (`PositionMoneyMath`, `PlannerSummaryService`, FOR-11-01 R4) have their own rules. Expected, the margin in the builder is limit minus purchase net only (delivery excluded; it is shown separately per item 1). Layer: frontend (builder preview); check that the server-side margin (`PositionMoneyMath`, `ExternalOrderMath`) uses the same basis so the builder and the saved order do not disagree.
  - Open question: should the board / planner / proforma margin (FOR-11-01 R4, `deliveryCostShare` "goes into the goods' cost") also drop the delivery, or only the builder preview? Default: builder preview only, and the rest is reported back before changing it.
  - i18n: label `supplyBuilder.margin` text "on purchase net" in PL + RU. Notifications: none.
  - Fix plan: in `summarize` compute `marginAfterDelivery`/`marginPct` from `linesPurchaseNet` (no shares); rename the field (`marginOnPurchaseNet`); keep the per-line delivery share display unchanged; update `supply-builder.test.tsx`.
  - _Requirements: FOR-11-07b R11.4, R11.7; FOR-11-01 R4_
  - _Depends on: 1_
- [x] 3. In additional purchases allow importing by link (like in materials)
  - Triage: observed, the block "+ Extra purchases - new client proforma" (`delivery-chain/components/SupplyBuilder/ExtrasBlock.tsx`) offers `MaterialPicker` and `ProjectMaterialQuickCreate` only. The import-by-link flow of materials is `position-approval/components/MaterialAiSearch.tsx` -> `POST /api/project-materials/ai/import` (`MaterialAiController.importForStaff`, `ProjectMaterialAiService.importUrl`; also `/import-file`, `/import-page`). Expected, an extra row gets an "Import by link" action that creates (or finds) the project material from the URL and fills the row (material, seller, photo, price when known). Layer: both. Backend: `importForStaff` is guarded by `POSITION_APPROVALS` UPDATE, and `235-seed-position-approvals-resource.xml` gives BUYER only READ, so the buyer would get 403; either grant BUYER the needed operation by a new seed changeset (no new entity, so no new resource) or expose the import under the buyer's own resource. Frontend: `ExtrasBlock.tsx`, reuse the import part of `MaterialAiSearch` or `ProjectMaterialQuickCreate`.
  - i18n: PL + RU for the new button/hint, `supplyBuilder.extras.importByLink*`. Notifications: none.
  - Fix plan: add an import-by-link control to each extras row that calls the existing import and sets `plannedMaterialId`, seller and `purchaseNet` on the row; grant/route the permission; test in `delivery-chain/components/__tests__/supply-builder.test.tsx` (new case) and a backend permission test.
  - _Requirements: FOR-11-07b R11.6; FOR-11-07 R6.5_
  - _Depends on: none_
- [x] 4. Additional purchases must be shown in the purchases list, for us and for the client, as linked to the main position
  - Triage: observed, an extra row becomes a buyer-added position (`POST /api/purchase-positions/buyer-added`, `BuyerAddedPositionController`, `origin = BUYER`, `clientUnpaid = true`; `PurchasePositionEntity` has no field that points to another position). The purchases tab (`purchase-planner/components/PurchasesTab.tsx`, `purchasesColumns.tsx`) shows it as a loose row with the "Extra purchase" badge (`BoardCard`, `markers.extraPurchase`). Expected, in the purchases list for staff and for the client, the extra appears next to the main position it belongs to (visibly linked: "extra to: <main position>" with a link). Layer: both, feature-sized (new link column + migration + DTO + client view). Backend: `purchase_positions.parent_position_id` (nullable FK to the same table) via a new changeset (next free number at edit time, last in `changelog.xml`; latest at writing is 440), `BuyerAddedPositionRequest.parentPositionId`, the planner and client DTOs (`PositionPriceVisibility` stays: the client sees the extra's client price only). Frontend: `ExtrasBlock` (choose the main position, default the first line of the supply), `purchasesColumns.tsx` / `PurchasesTab.tsx` grouping, the client purchases view. No new managed resource, so the entity-creation checklist (`.kiro/steering/entity-creation-rules.md`) needs only step 5: confirm the purchase-positions dataset exposes `parentPositionId` as a non-sensitive field (`SensitiveFieldGuardTest`).
  - Done (2026-12-24, second pass): staff list ("Dodatkowy do: <main>" is a link that opens the main position's card) and the client list. `ClientApprovalPositionDto` has `parentPositionId` + `parentPositionLabel` (material and producer only, no purchase-side value); `ApprovalQueryService.VISIBLE` lists an additional purchase once it is past PLANNED and not CANCELLED; `ClientApprovalsView` puts the extras right after their main position, indented, and `ClientPositionCard` shows "Dodatkowy do: <main>" as a scroll link.
  - Split suggestion: bug-sized slice first (link column + "extra to ..." mark in the list); a client-facing grouped view as a second slice if the client list needs its own layout.
  - Open questions: what is the "main position" when the extra is added in the supply builder (one chosen line of the supply, or a position chosen per extra)? Is "additional purchases" the builder's extras (as assumed) or the over-package extras of FOR-11-08?
  - i18n: PL + RU for the "extra to {{position}}" caption and the picker label. Notifications: the existing extras notification to the manager stays; none new.
  - _Requirements: FOR-11-07b R5 (purchases tab), R11.6; FOR-11-06 R10 (buyer-added position)_
  - _Depends on: 3_
- [x] V15. Validate Round 15 in the browser
  - Open `/deliveries/board`, "+ Supply": check the BZK limit and the separate delivery figure (1), the margin on purchase net (2), "Import by link" in an extra row as BUYER (3), then the created extra in `/deliveries` for staff and for a client login, linked to its main position (4).
  - _Depends on: 1, 2, 3, 4_
## Parallel execution plan (waves) — Round 15
- **Wave 1 (parallel):** 1, 3 — builder money labels versus the extras row; different components.
- **Wave 2 (parallel):** 2, 4 — 2 needs 1's `summarize` change; 4 needs 3's extras row and adds the migration.
- **Wave 3:** V15.
## Round 15 - validation results (2026-12-24)
Local Docker stack. BUYER `qa.bf.buyer@example.com` (project 2 member, board filter "Wszyscy"), MANAGER `qa.bf.manager@example.com`, CLIENT `qa.bf.client@example.com`. Project 2 (VAT 8%).
- 1: PASS. `/deliveries/board` -> "+ Dostawa towaru" -> project 2. Lines show "BZK" in the picker and per line (net 800 -> BZK 864,00 = 800 x 1,08). Footer: "BZK (zakup netto + VAT)" 972,00 for net 900; "Dostawa (osobno)" 100,00 is its own figure; "Do zapłaty brutto" 1 095,00 = 972 + 100 x 1,23.
- 2: PASS (builder, browser). "Marża od zakupu netto" 3% = (limit net 929,18 - purchase net 900) / 929,18, unchanged when the delivery split changes (proportional 88,89 / 11,11, equal 50 / 50). Server side: `PositionMarginCalculator` ignores `deliveryCostShare` (code read only; board/planner margin not opened in the browser).
- 3: PASS. As BUYER an extra row has "Import z linku"; `POST /api/project-materials/ai/import` returned 200 (material 3561 "Produkty - IKEA", seller IKEA, price null because the shop hides it, so the net is typed by hand). A shop that answers 403 shows "Sklep nie udostępnił strony produktu (kod 403)..." in the row. No 403 for the buyer.
- 4: PARTIAL. Each extra has "Dodatkowy do (pozycja główna)" (default first line, any line selectable). Two extras on one main position (7372): `POST /api/purchase-positions/buyer-added` 201 twice, DB `parent_position_id = 7372` for 7654 and 7655. The staff Purchases tab (project 2, page 3) shows both rows with "Dodatkowy do: Oltens Ribe miska WC ... (Oltens)" and the "Zakup dodatkowy" badge (plain text, not a link). The client list does not contain the extras (`/api/position-approvals/client/projects/2` has no 7654 and no parent field), so the client part is not done.
- V15: stays open until the client view of leaf 4 exists. (Closed in the second pass below.)
- Side note, not changed: BUYER gets 403 on `/api/expenses/options` and `/api/procurement-documents` when `/deliveries/external-orders/725` opens.
- Test data left in the local DB: supply 725, positions 7654 and 7655, the IKEA material 3561.
- **Second pass (2026-12-24, backend and frontend rebuilt): 4 PASS, V15 closed.** As CLIENT `qa.bf.client@example.com` (OTP), `/projects/2/positionApprovals`: `GET /api/position-approvals/client/projects/2` now returns 7654 and 7655 with `parentPositionId` 7372 and `parentPositionLabel` "Oltens Ribe miska WC z deską wolnoopadającą 42011000 (Oltens)" (7372 itself has null). Filter "Wszystkie": the card order is 7371, 7372, 7654*, 7655*, 7373 (`*` = indented under its main position) and two `client-extra-to` lines read "Dodatkowy do: Oltens Ribe miska WC ..."; the link scrolls to the main card. As MANAGER on `/deliveries?project=2` (after "Resetuj widok") rows 7654 and 7655 have `extra-parent-link-*`; a click opens the material card of 7372 (`?position=7372`). Tests: `ApprovalQueryServiceIntegrationTest` (8, new case for the extra), `ClientDtoLeakGuardTest` (5), `ClientViewAssemblerPricesTest` (3) green.

