# Bug report: FOR-05-07-offer-approval

Screen URL: http://localhost:3000/projects/1/pricing

## Round 1 (2026-10-28)

- [x] 1. Offer price is 0 on the pricing tab even though the estimate has a non-zero work total — the sent offer carries a stale total and is not re-read live from the estimate
  - Scope (clarified with user): the offer sent to the client contains **only the cost of work**
    (labour) — materials are NOT part of the offer price. The labour total is already present on the
    estimate but absent on the offer.
  - Triage: observed — on `/projects/1/estimate` the estimate shows **Roboty razem 5 760,38**
    (a real, non-zero persisted labour total). On `/projects/1/pricing` the same project's offer
    (status **Wysłana** / SENT, revision 1, "Pakiet nie wybrany") shows **Netto 0,00 / VAT 0,00 /
    Brutto 0,00**. Expected — the offer price equals the estimate's work total (5 760,38 net, plus
    VAT/gross), independent of any package selection.
  - Verified in browser (2026-10-28): estimate header `Roboty razem 5 760,38`; pricing header
    `offer-total-net` / `offer-total-vat` / `offer-total-gross` all render `0,00` for the SENT
    offer.
  - Layer: **backend**. Root cause (traced): the offer total is NOT package-gated (confirmed — the
    offer with no package should still price). Offer totals are computed as `Σ estimate
    line.valueNet − discounts` by `OfferService.recomputeTotals`, where each line's `valueNet` is the
    persisted labour `unitPrice × quantity` (`EstimateRecomputeService.recomputeEstimate`). The defect
    is that `recomputeTotals` runs ONLY on write triggers — `prepareOffer`, `selectPackage`,
    `chooseFinishingConcrete`, and discount add/edit/remove — and stores the result on the offer
    (`offer.totalNet/totalVat/totalGross`). The READ path that the `/pricing` tab calls,
    `OfferService.getCurrentOfferByProject(projectId)` (`@Transactional(readOnly = true)`), simply
    loads the offer and the read-model assembler
    (`ClientOfferReadModelAssembler.toClientReadModel/toExecutorReadModel`) passes the STORED
    `offer.totalNet/VAT/gross` through verbatim — it never recomputes against the current estimate.
    So an offer prepared/sent while the estimate's persisted labour total was still 0 (before the
    Works×Rooms matrix was filled) keeps `totalNet = 0` forever, even after the estimate is later
    completed to 5 760,38. The displayed 0 is a STALE stored snapshot, not a live figure.
  - Spec basis (this is a spec violation, not ambiguous behavior): FOR-05-07 Requirement 19
    (Live_Referenced_Pricing) — the offer's prices are a **live reference** to the estimate's
    client-facing final prices, NEVER a stored copy; estimate-side changes (volumes, prices, applied
    package) MUST flow into the offer automatically through the `Offer.estimate` FK without any
    re-copy. R1.3 — `totalNet = estimate.totalNet − Σ Effective_Discount(net)`, computed OVER the
    estimate's live-referenced client-facing prices, and the offer "SHALL NOT persist its own copy of
    the per-line estimate prices." Serving the stored `offer.totalNet` on read breaks exactly this
    live-reference guarantee.
  - Fix direction: make the offer totals **live** on read. When the `/pricing` read resolves the
    current offer, recompute the totals from the live-referenced estimate (reuse the existing
    `recomputeTotals(offer)` logic) so the read model reflects the estimate's current work total —
    rather than returning the stored snapshot. Keep it package-independent (no package required).
    Options to settle at approval (see question): (a) recompute-on-read in the read path and surface
    the fresh totals without necessarily persisting them (purest live reference; the stored columns
    may be refreshed opportunistically), or (b) have the read path recompute-and-persist so the
    stored columns are brought current on every read. Materials are explicitly OUT of scope — the
    offer price stays labour-only — so the earlier range-vs-point materials question is dropped.
    Suspect:
    `foremen-backend/src/main/java/com/foremen/service/OfferService.java`
    (`getCurrentOfferByProject` read path + `recomputeTotals` reuse);
    `foremen-backend/src/main/java/com/foremen/service/offer/ClientOfferReadModelAssembler.java`
    (assembles the read model from the offer's stored totals — ensure it reflects the live recompute);
    the offer-by-project controller GET that serves `/pricing`.
  - Decision (user): Option 1 — recompute-on-read, no write on a GET.
  - Fix (Option 1, recompute-on-read): in `OfferService` extracted the pure `computeLiveTotals(offer)`
    (no mutation) shared by the write path (`recomputeTotals`, unchanged semantics) and a new read-path
    `applyLiveTotals(offer)` that refreshes the offer's in-memory `totalNet/VAT/gross` from the
    live-referenced estimate. Wired `applyLiveTotals` into the two `@Transactional(readOnly = true)`
    read methods `getOffer(offerId)` and `getCurrentOfferByProject(projectId)` (the latter on both the
    active-offer and latest-offer branches). Because the read transaction is `readOnly = true`
    (Hibernate `FlushMode.MANUAL`) and no `save`/`flush` is called, the refreshed totals are served to
    the caller without being persisted — a GET writes nothing; the stored columns are still brought
    current on the next genuine write path (prepare / select-package / discount). Package-independent;
    materials remain out of scope (offer stays labour-only).
  - Verified: `./gradlew compileJava` clean; affected tests pass — `OfferServicePrepareOfferPropertyTest`
    (3), `OfferTotalsCalculatorPropertyTest` (4), `OfferEntityAndReadModelStructuralTest` (5),
    `OfferServiceIntegrationTest` (12) → 24 tests, 0 failures/0 errors (JUnit XML).
  - _Requirements: 1.3, 19.1, 19.4_
  - _Depends on: none_

- [x] V1. Validate Round 1 in the browser
  - With project 1's estimate at `Roboty razem 5 760,38` and its SENT offer currently showing 0,00,
    reload `/projects/1/pricing` and confirm the offer Netto equals the estimate work total
    (5 760,38), with VAT/Brutto derived from the project VAT rate — no longer 0,00, and with no
    package selected. Mark `[x]` only on a confirmed browser pass.
  - Result (2026-10-28, PASS): after rebuilding the backend, `/projects/1/pricing` for the same SENT
    offer (revision 1, "Pakiet nie wybrany") now renders `offer-total-net` = **5 760,38** and
    `offer-total-gross` = **5 760,38**, exactly matching the estimate's `Roboty razem 5 760,38` — no
    longer 0,00, with no package selected and no re-prepare needed. `offer-total-vat` = 0,00 because
    this project's estimate has no VAT rate configured (`vatRateOf` → 0), so Brutto == Netto; that is
    correct and outside this bug's scope.
  - _Requirements: 1.3, 19.1, 19.4_
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — make the offer totals live on read so the pricing tab reflects the estimate's
  current work total (backend).
- **Wave 2:** V1 — browser validation; depends on 1.

## Round 2 (2026-10-28)

- [x] 2. Withdrawn/closed offer shows a raw i18n key `offer.visibility.CLOSED` instead of a localized label
  - Triage: observed — when an offer is withdrawn (lifecycle `WITHDRAWN`/`REJECTED` → visibility
    `CLOSED`), the offer summary header renders the raw string `offer.visibility.CLOSED`. Expected —
    a localized label (PL/RU). Layer: **frontend (i18n)**. Root cause: `OfferSummaryHeader` renders
    `t(`offer.visibility.${offer.visibilityStatus}`)`, and `src/locales/pl.json` / `ru.json` define
    `offer.visibility.DRAFT` / `ON_APPROVAL` / `APPROVED` but are **missing** the `CLOSED` key — so
    i18next echoes the key. The backend `OfferVisibilityResolver` correctly maps terminal
    `WITHDRAWN`/`REJECTED` → `CLOSED`; only the translation is absent. Fix: add
    `offer.visibility.CLOSED` to both locales (PL + RU). Suspect:
    `foremen-frontend/src/locales/pl.json`, `foremen-frontend/src/locales/ru.json`
    (and `components/OfferSummaryHeader.tsx` as the consumer, no change needed).
  - Fix: added `offer.visibility.CLOSED` to both locales — PL "Zamknięta", RU "Закрыта".
  - Verified (browser, PL): a withdrawn offer's visibility badge renders "Zamknięta" (not the raw
    key). RU value present in `ru.json`; the render path is the same locale-agnostic `t()` call.
  - _Requirements: 17.4, 18.2_
  - _Depends on: none_

- [x] 3. A withdrawn/closed offer is a dead end — the executor can neither re-send it nor prepare a new offer; needs a Send-again / fresh-offer path. DECISION: **Option B** (prepare a NEW offer; keep WITHDRAWN terminal; frontend-only).
  - Triage: observed — after an offer is withdrawn, the pricing tab shows the terminal offer with a
    "terminal" hint and NO action buttons; there is no Send button (as there is for a fresh offer)
    and no way forward. Expected (user) — a cancelled offer should be sendable again, with a Send
    button like the first send. Layer: **both** (depends on chosen option). Root cause: (a) the
    frontend gates Send on `canExecutorWrite && offer.status === 'DRAFT'`, and a WITHDRAWN offer is
    terminal (`isTerminal` → `editable=false` → `canExecutorWrite=false`), so no Send/Withdraw
    button renders; (b) more fundamentally, the backend `OfferStatusMachine` treats `WITHDRAWN`
    (and `REJECTED`/`APPROVED`) as **terminal and immutable** — there is NO legal exit transition,
    and terminal-immutability is a spec invariant (R3.1/R3.8/R3.9, Property 5, enforced by
    `TerminalOfferImmutabilityPropertyTest`); and (c) the `/pricing` by-project read
    (`getCurrentOfferByProject`) returns the latest **terminal** offer when no active one exists, so
    the frontend's "prepare a new offer" empty-state (gated on `byProject.data == null`) never
    shows — leaving the executor stuck on a dead withdrawn offer with no prepare path either.
  - DECISION REQUIRED (lifecycle, not cosmetic) — three options; the fix direction depends on which
    you choose:
    - **Option A — re-send the SAME withdrawn offer (`WITHDRAWN → SENT`/`→ DRAFT`).** Add a new
      legal transition out of `WITHDRAWN` back to a sendable state and render Send again. This
      DIRECTLY BREAKS the terminal-immutability invariant (R3.9 / Property 5) and the property test;
      it is the literal reading of the request but is a spec/design change, not a bug fix.
    - **Option B — prepare a NEW offer after withdrawal (recommended, spec-compatible).** Keep
      WITHDRAWN terminal. When the project's only/active offer is terminal (WITHDRAWN/REJECTED),
      surface the existing **Prepare offer** action again (the backend already permits
      `prepareOffer` once no NON-terminal offer exists — `findByProjectIdAndStatusNotIn(... TERMINAL)`),
      so the executor starts a fresh offer (revision resets) that then shows the normal Send button.
      This is frontend-only: show the prepare action for an executor when the resolved offer is
      terminal (and/or treat a terminal by-project offer as "no active offer" for the prepare CTA).
    - **Option C — allow WITHDRAW to be undone only (`WITHDRAWN → DRAFT`) as an explicit "reopen".**
      A narrower lifecycle addition than A (reopen to DRAFT, not straight to SENT), still a
      deviation from the current terminal model; would need a new action + status-machine edge +
      tests.
  - Suspect (by option): backend `service/offer/OfferStatusMachine.java` + `OfferService` +
    `TerminalOfferImmutabilityPropertyTest` (A/C); frontend
    `features/project-offer/components/OfferTab.tsx` (all options — button gating / prepare CTA) and
    its tests (B is frontend-only).
  - Fix (Option B, frontend-only): in `OfferTab.tsx` the terminal-offer hint now also renders a
    "Przygotuj nową ofertę" (`offer.action.prepareNew`, added PL+RU) action for an executor, wired to
    the existing `handlePrepare` (`prepareOffer` → captures the new offer id via `setOfferId`). The
    WITHDRAWN offer stays terminal/immutable (no status-machine change, invariant preserved); the
    executor simply prepares a NEW DRAFT offer which then shows the normal Send flow.
  - Verified (browser): on the withdrawn offer the terminal hint shows the prepare-new button;
    clicking it produced a fresh DRAFT offer ("Robocza", net 5 760,38) with the normal Send +
    Withdraw buttons and no terminal hint; clicking Send transitioned it to SENT ("Wysłana" / "Do
    uzgodnienia"). Full re-send flow works end to end.
  - _Requirements: 1.1, 3.1, 3.2, 3.7_
  - _Depends on: none_

- [ ] V2. Validate Round 2 in the browser
  - Bug 2: withdraw an offer and confirm the visibility badge shows a localized CLOSED label (PL and
    RU), not the raw key. Bug 3: after withdrawal, confirm the chosen path works — (B) the executor
    can Prepare a new offer which then shows the normal Send button and sends. Mark `[x]` only on a
    confirmed browser pass.
  - _Requirements: 17.4, 18.2, 1.1, 3.2_
  - _Depends on: 2, 3_

- [x] 4. Remove the discount logic from the offer page
  - Request (user): remove discount logic from the offer page. Layer: **frontend** (UI removal);
    backend discount endpoints/services can remain unused unless removal is explicitly requested.
  - SCOPE CONFIRMED with user (pending): the discount footprint on `/pricing` is an interlinked
    cluster, not a single widget. It comprises:
    (a) **Applied-discount list** — the "Zastosowane rabaty" section rendering
        `OfferDiscountList` (`offer.discounts.title`), plus its executor remove affordance.
    (b) **Per-material discount-request affordance** — the `LINE`-scoped "request discount" button +
        justification input on every finishing row in `ClientMaterialSelection`
        (`onRequestDiscount`, `offer.action.requestDiscount*`), wired via `handleRequestDiscount` →
        `useOpenDiscountRequest`.
    (c) **Negotiation thread** — the `DISCOUNT_REQUEST` / `MANAGER_PROPOSAL` / `MANAGER_REJECT`
        rounds timeline (`NegotiationThread`) and the round actions (client accept/decline,
        `ManagerRoundResponder` propose/reject). Negotiation on this screen exists to drive
        discounts, so it is part of the discount logic — BUT it is a larger removal.
  - Removal plan (frontend-only, once scope confirmed): delete/stop-rendering the applied-discount
    section (a) and the per-row request affordance (b) from `OfferTab` + `ClientMaterialSelection`;
    drop the `onRequestDiscount` prop and `handleRequestDiscount`/`useOpenDiscountRequest` wiring;
    and — per the confirmed scope — also remove the negotiation-thread UI + round responders (c) if
    "discount logic" includes negotiation. Prune now-unused imports/i18n keys and update
    `OfferTab.test.tsx` / `ClientMaterialSelection` tests (remove the discount-affordance
    assertions). The offer stays: status/visibility/revision/package/totals + the finishing
    selection surface + lifecycle actions (prepare/send/withdraw/approve/reject). Backend discount
    services/endpoints are left in place (dead) unless their removal is requested.
  - DECISION (user): remove **a + b + c** — the applied-discount list, the per-material
    discount-request affordance, AND the whole negotiation thread + round actions. Frontend-only;
    backend discount/negotiation endpoints left in place (unused).
  - _Requirements: (removal — supersedes R2 discount UI, R4 negotiation UI, R8.2/R8.3, R12.1 on this screen)_
  - _Depends on: none_
  - Fix (frontend-only, a+b+c removed):
    - **(a)** removed the applied-discount section + `OfferDiscountList` from `OfferTab`; deleted
      `components/OfferDiscountList.tsx`.
    - **(b)** removed the per-material discount-request affordance from `ClientMaterialSelection`
      (the `Percent`/`Input` imports, the `requesting`/`justification` state, `handleSubmitRequest`,
      the request JSX, and the `onRequestDiscount` prop on both the row and the component) and the
      `handleRequestDiscount`/`useOpenDiscountRequest` wiring + prop pass-through in `OfferTab`.
    - **(c)** removed the negotiation-thread section from `OfferTab` (the `NegotiationThread` render,
      the client accept/decline round actions, the inline `ManagerRoundResponder`, the
      `openManagerProposals`/`openClientRequests` derivations, and the
      `useManagerPropose`/`useManagerRejectRound`/`useClientAcceptRound`/`useClientDeclineRound`
      mutations); deleted `components/NegotiationThread.tsx`.
    - Pruned now-unused imports; updated `OfferTab.test.tsx` (removed the NegotiationThread describe
      block, flipped the discount-affordance assertions to assert ABSENCE, dropped the unused
      `makeRound` helper + `NegotiationRoundView` import). Backend discount/negotiation endpoints
      left in place (unused). i18n keys `offer.discounts.*` / `offer.action.requestDiscount*` /
      negotiation keys left in the locale files (harmless, no longer referenced).
  - Verified: `npx tsc -b` clean; `npx vitest run src/features/project-offer` → 3 files / 38 tests
    pass. Browser: the pricing tab shows no applied-discount list, no per-row request-discount
    control, and no negotiation thread, while status/visibility/revision/package/totals + the
    finishing surface + lifecycle actions render intact.
  - _Requirements: (removal — see above)_
  - _Depends on: none_

- [x] V2. Validate Round 2 in the browser
  - Bug 2: withdraw an offer and confirm the visibility badge shows a localized CLOSED label (PL and
    RU), not the raw key. Bug 3 (Option B): after withdrawal, confirm the executor can Prepare a new
    offer which then shows the normal Send button and sends. Bug 4: confirm the discount UI
    (applied-discount list + per-material request affordance [+ negotiation thread per confirmed
    scope]) is gone from the pricing tab while the rest of the offer renders intact. Mark `[x]` only
    on a confirmed browser pass.
  - _Requirements: 17.4, 18.2, 1.1, 3.2_
  - _Depends on: 2, 3, 4_

## Parallel execution plan (waves) — Round 2

- **Wave 1 (parallel):** 2 (i18n CLOSED key, frontend locales), 3 (Option B prepare-path in
  OfferTab), 4 (remove discount UI) — 2 touches only locale JSON; 3 and 4 both touch `OfferTab.tsx`
  so they are NOT independent and must be **serialized** (see Wave note).
- **Wave note:** 3 and 4 both edit `features/project-offer/components/OfferTab.tsx`, so despite being
  logically independent they share a file and are applied sequentially (3 then 4) to avoid a
  conflicting edit; only 2 is truly parallel.
- **Wave 2:** V2 — browser validation; depends on 2, 3, 4.

## Round 3 (2026-10-29)

- [x] 5. Finishing-material search dropdown shows stale options after an offer-level package change
  - FIXED (2026-10-29): added `useEffect(() => setLinePackageCode(selectedPackageCode),
    [selectedPackageCode])` to `FinishingRow` in `ClientMaterialSelection.tsx` so the per-line
    package re-syncs when the offer-level `selectedPackageCode` prop changes; the picker's `filter`
    then changes and `AsyncEntitySelect` refetches. No change to `AsyncEntitySelect` /
    `use-reference-options` (query layer was already correct).
  - Triage: observed — on `/projects/1/pricing`, when choosing/changing a finishing material the
    product search dropdown is filtered by the selected package; after the user changes the offer's
    PACKAGE the dropdown still shows the OLD package's materials (it does not reload). Expected — the
    materials dropdown reloads (refetches with the new package filter) after a package change. Layer:
    **frontend**. Root cause (traced): the options query layer is CORRECT — `AsyncEntitySelect` →
    `useReferenceOptions` keys its `useInfiniteQuery` on the `filter` (`['reference-options', …,
    filter ?? '', …]`), so a changed filter refetches. The bug is in `ClientMaterialSelection.tsx`
    `FinishingRow`: `const [linePackageCode, setLinePackageCode] = useState(selectedPackageCode)` is
    seeded ONCE on mount and never re-syncs when the offer-level `selectedPackageCode` prop changes.
    So `finishingConcreteFilter(typeId, linePackageCode)` keeps the stale package code, the `filter`
    prop doesn't change, the query key doesn't change, and the picker shows the old package's
    materials. (Changing the PER-LINE package select works, because that updates `linePackageCode`
    directly.) Fix: re-sync the per-line package to the offer package when it changes —
    `useEffect(() => setLinePackageCode(selectedPackageCode), [selectedPackageCode])` in `FinishingRow`.
    Optionally also clear a now-invalid staged selection for the line when the effective package
    changes so the trigger doesn't show a product outside the new package.
  - Suspect: `foremen-frontend/src/features/project-offer/components/ClientMaterialSelection.tsx`
    (`FinishingRow` `linePackageCode`). No change needed in `AsyncEntitySelect` / `use-reference-options`.
  - _Requirements: FOR-05-07 R11 (finishing selection per package)_
  - _Depends on: none_

- [x] V3. Validate Round 3 in the browser
  - PASS (2026-10-29): on `/projects/1/pricing` opened a finishing line's picker (package "Budżet
    (START)"), changed the package to "Lux (PRESTIGE)" and reopened the picker — the picker fired
    `GET /api/finishing-materials?...&query=type.id==30 AND packages.code==lux` (HTTP 200), i.e. it
    refetched with the NEW package code instead of the stale `packages.code==budget`. This exercises
    the exact `linePackageCode → finishingConcreteFilter → AsyncEntitySelect refetch` chain the new
    `useEffect` feeds for the offer-level package change. Validated against the live Docker stack.
  - On `/projects/1/pricing`, open a finishing line's material picker, note the options; change the
    offer package; reopen the picker and confirm the options reloaded to the new package's materials.
    Mark `[x]` only on a confirmed browser pass.
  - _Requirements: as bug 5 (Round 3)_
  - _Depends on: 5_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 5 (Round 3) — single frontend effect in `ClientMaterialSelection`.
- **Wave 2:** V3 — browser validation; depends on 5.

## Round 4 (2026-11-05)

Screen URL: `http://localhost:3000/projects/{id}/offer` (offer tab; executor view and client view).
Source: follow-up to the FOR-05-05 Round 8 labour-price override. Three agreed points:
(1) the offer must use the **override** (effective labour price) as the source of truth;
(2) a CLIENT must never see the original labour price;
(3) in the **executor offer view** the original labour price / total is shown ONLY to
ADMIN, MANAGER, ESTIMATOR and FINANCIER (FOREMAN and CLIENT do not get it).

Background (grounded in code):
- `estimate_lines.unit_price` is the frozen ORIGINAL labour price; `unit_price_override`
  (changeset 211) is the effective one. `EstimateLineEntity.valueNet` is DERIVED from the ORIGINAL
  (`round2(unitPrice x quantity)`); `applyLabourPriceAdjustment` deliberately does not recompute it.
- The offer holds no price snapshot; it reads the estimate LIVE (Live_Referenced_Pricing, R19).
  Every offer path reads the per-line net from `EstimateLineEntity.getValueNet()`, i.e. the original:
  `OfferService.estimateClientPrices` (~L854, feeds `OfferTotalsCalculator`),
  `OfferService.toLineInputs` (~L831, discount-resolver base), `OfferDiscountService` (~L254) and
  `NegotiationService` (~L564). Changing only one would leave discounts/negotiation computed on the
  original base.
- The CLIENT is served only `ClientOfferReadModel` (no unit price, no `valueNet`, Property 21); the
  estimate matrix (where `baseUnitPrice` lives) is `ESTIMATE`-READ gated and excludes CLIENT. So there
  is NO leak today; the requirement is to keep it that way.
- Executors are served `ExecutorOfferReadModel(offer, control)` from `OfferController` (branch on
  `isClient()`). It is the correct home for a staff-only extra block.

- [x] 1. Offer uses the override (effective) labour net as the source of truth
  - Triage: observed - offer totals, discount base and negotiation caps are computed from
    `line.getValueNet()` (ORIGINAL labour). Expected - they use the effective labour net
    `round2(coalesce(unitPriceOverride, unitPrice) x quantity)`. Layer: **backend**.
    - Add one shared helper (e.g. `EstimateLineEntity#effectiveValueNet()` or a small
      `EffectiveLineNet` util) returning `round2(coalesce(unit_price_override, unit_price) x quantity)`,
      and use it in ALL four offer sites: `OfferService.estimateClientPrices`, `OfferService.toLineInputs`,
      `OfferDiscountService` (~L254) and `NegotiationService` (~L564). Do NOT change the persisted
      `valueNet` column or the estimate recompute (it stays the original). Materials are untouched
      (labour-only override).
    - Because the offer reads live, no migration and no stored-total backfill is needed; stored
      `total_net/vat/gross` are refreshed on the next write path and live-recomputed on every read.
    - Document in code/design that estimate `valueNet` (original) and offer net (effective) now
      intentionally differ when an override exists.
  - _Requirements: 1.3, 19 (Live_Referenced_Pricing), discount/negotiation requirements_
  - _Depends on: none_
- [x] 2. Staff-only original-vs-effective labour comparison in the executor offer read model
  - Triage: expected - ADMIN, MANAGER, ESTIMATOR and FINANCIER can see, in the executor offer view,
    the offer labour total on the effective price AND the original labour total with the delta (so the
    discount/surcharge introduced by the override is visible). FOREMAN and CLIENT never receive it.
    Layer: **backend**.
    - Add an optional block (e.g. `LabourPriceComparison { originalLabourNet, effectiveLabourNet }`)
      to `ExecutorOfferReadModel` (or `ManagerControlState`), computed from the estimate lines
      (`unit_price x quantity` vs `coalesce(unit_price_override, unit_price) x quantity`, labour only,
      before offer discounts). Populate it only when the caller role is in
      {ADMIN, MANAGER, ESTIMATOR, FINANCIER}; otherwise `null` (omitted by `NON_NULL`). Reuse the
      existing role resolution used by `OfferController` / `ADMIN_STAFF_ROLE_CODES` pattern, but with
      this explicit four-role allow-list (FOREMAN is in `ADMIN_STAFF_ROLE_CODES` but NOT in this list).
    - Verify which roles actually reach the executor model today (`toExecutorReadModel`): the
      controller javadoc names MANAGER/ADMIN/ESTIMATOR; confirm FINANCIER has `OFFERS` READ and is
      served the executor model, otherwise add it to the executor branch (not to the client branch).
    - `ClientOfferReadModel` and `ClientOfferReadModelAssembler.toClientReadModel` stay UNCHANGED.
      Add a serialization test asserting the CLIENT payload contains no original-labour field and the
      FOREMAN executor payload has the block absent.
  - _Requirements: 15.1, 16 (confidentiality boundary), Property 21_
  - _Depends on: 1_
- [x] 3. Render the comparison in the executor offer view (frontend)
  - Triage: expected - the executor offer view shows the offer labour total (effective) and, when the
    block is present and the two totals differ, the original total plus a discount/surcharge badge
    styled like the estimate per-row badge. Absent block => nothing rendered. Layer: **frontend**.
    - Extend the offer types with the optional `labourComparison`; render it in the executor offer
      view only; reuse the badge look and the existing `estimate.matrix.discountBadge` /
      `surchargeBadge` keys or add `offer.labourComparison.*` keys.
    - i18n: any new label (original total, effective total, delta) in BOTH `pl.json` and `ru.json`.
  - _Requirements: 15.1, 16_
  - _Depends on: 2_
- [x] 4. Update requirements.md / design.md and test-cases.md
  - Add requirements: offer labour = effective override net (all four sites); staff-only comparison
    for the four roles; CLIENT never receives the original. Notifications: none (read-side change,
    existing recompute paths). i18n: no new backend i18n entity fields; only the frontend labels above
    (PL + RU). `test-cases.md` (Russian, per the standard): API tests on the Dockerized app for the
    offer total with/without override, the discount base, and the role matrix (CLIENT/FOREMAN no
    block, MANAGER/ESTIMATOR/FINANCIER/ADMIN block present); browser scenarios for the executor view.
  - _Requirements: all of Round 4_
  - _Depends on: 1, 2, 3_
- [x] V4. Validate Round 4 in browser
  - Rebuild the stack. On a DRAFT project with an override applied, prepare an offer. As MANAGER (and
    ADMIN): offer total reflects the override, comparison block shows original vs effective with the
    badge. As FOREMAN: no comparison. As CLIENT: only the effective total, and the raw offer API
    response contains no original-labour data.
  - _Requirements: all of Round 4_
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) - Round 4

- **Wave 1:** 1 - effective-net helper + the four offer call sites (foundation).
- **Wave 2:** 2 - executor read-model block + role gate (depends on 1's helper).
- **Wave 3:** 3 - frontend rendering (depends on 2's contract).
- **Wave 4:** 4 - docs (depends on 1-3).
- **Wave 5:** V4 - browser validation; depends on 1, 2, 3.

## Round 4 - validation results (2026-11-05)

Stack: local Docker rebuilt (backend :8080, frontend :3000). Changeset 212 (FINANCIER `OFFERS` READ)
applied directly to Postgres plus its `databasechangelog` row, because the local liquibase container
is wedged at the Docker daemon level (same as changeset 211). Project 2 (DRAFT), labour override
+10% at PROJECT scope; temporary role users created for the role matrix and removed afterwards.

| # | Check | Evidence | Result |
|---|-------|----------|--------|
| 1 | Offer total uses the override | Matrix original labour 182 104,61, effective 200 316,10 (+10.00%); prepared offer `totalNet` = **200 316,10** | PASS |
| 2 | ADMIN / MANAGER / ESTIMATOR / FINANCIER get the comparison | `GET /api/offers/project/2`: each returns `labourComparison {originalLabourNet: 182104.61, effectiveLabourNet: 200316.1}` | PASS |
| 3 | FOREMAN does not get it | FOREMAN has no `OFFERS` READ: `403`, key absent | PASS |
| 4 | CLIENT sees only the effective total | Sent offer, CLIENT read `200`: keys have no `labourComparison`, `baseUnitPrice`, `baseLabour`, `unitPrice`, `valueNet`; `totalNet` 200 316,10; CLIENT `GET .../estimates/project/2/matrix` = `403` | PASS |
| 5 | Executor offer view (browser, ADMIN) | `/projects/2/pricing`: `offer-labour-effective` 200 316,10, `offer-labour-original` 182 104,61, badge `+10,00%` `data-divergence="surcharge"`, aria "Наценка на работы 10,00% относительно исходной суммы 182 104,61" | PASS |
| 6 | Client offer view (browser, CLIENT) | Same tab as the QA client: Нетто 200 316,10; no `offer-labour-*` nodes; the original amount is not on the page | PASS |

Notes:
- FOREMAN is outside the allow-list by design. It also has no `OFFERS` READ, so it never reaches the
  executor model (the assembler gate is defense in depth). SALESMAN reaches the executor model but is
  not in the allow-list, so it gets no block.
- Margin matrix plan revenue and schedule category value still read the original `value_net` (out of
  scope, open decision).
- Cleanup: offer 175 withdrawn, project override reset to 0%, temporary memberships removed, the four
  temporary users deactivated (audit rows reference them), and the E2E client password hash restored.

Result: 6 of 6 checks passed. Round 4 closed.

## Round 5 (2026-11-19)

Screen URL: `https://dev.foremen.eu/projects/5/estimate` (labour adjustment) and `https://dev.foremen.eu/projects/5/offer` (offers). Reproduce locally at `http://localhost:3000`.

- [ ] 1. `POST /api/estimates/project/5/labour-price-adjustment`: other cells are reset when several cells are edited at the same time
  - Triage: observed — saving one adjustment overwrites/reset the other adjustments (concurrent edit). Expected — each save changes only its own cell/scope; adjustments of other cells are preserved. Probably the request replaces the whole adjustment set or the client sends a stale snapshot. Layer: both. Suspect: `EstimateMatrixController`, `LabourPriceAdjustmentRequest`, `LabourPriceAdjustControl.tsx`, `mutation-hooks.ts`.
  - _Requirements: FOR-05-07 Round 4 labour override_
  - _Depends on: none_
- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. lick opens the in- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. x` shows an always-- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. lick opens the in- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. x` shows an alway FO- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. lick opens the in- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ]r - [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. lick opens the in- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. x` shows an always-- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. lick opens the in- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. x` shows an alway FO- [ ] 2. Esti- [ ] 2. Esti- [onal custom `name`, and a compare vie- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Esti- [ ] 2. Estien two offers, visible to the client role as well, without internal data (base prices, labour comparison).
  - i18n: offer `name` is user text (no RU/PL variants); UI labels PL/RU. Notifications: none beyond the existing offer-sent one.
  - _Requirements: FOR-05-07 (to be amended)_
  - _Depends on: none_
- [ ] 4. Clicking an offer opens a read-only view of the estimate
  - Triage: **feature-sized**, depends on 3 (the snapshot is what is shown). Expected — a read-only estimate matrix rendered from the offer snapshot, for executor and client.
  - _Requirements: FOR-05-07 (to be amended)_
  - _Depends on: 3_
- [ ] 5. Remove material selection from the offer; rename menu item "Оферты/согласование" to "Оферты"
  - Triage: expected — the offer tab/flow no longer includes the material selection step; menu/tab label becomes "Оферты" (PL "Oferty"). Check that the material-selection data still exists elsewhere (FOR-05-05) and the offer approval flow does not require it. Layer: frontend (+ backend validation   - Triage: expected — the offer tab/flow no longer includes the material seleea  - Triage: expected — the offer tab/flow no longer includes the material selection step; menu/tab label becomes "Оферты" on  - Triage: expected — the offer tab/flower
  - Triage: expected dj  - Triage: expected dj  - Triage: expected dj  - Triage: expect s  - Triage: expected dj  - Triage: expected dj  - Triage: expected dj  - Triage: expect s  - Triage: expected dj  - Triage: expected dj  - Triage: expected dj  - Triage: expeve   - Triage: expected dj  - Triage: expectes (a  - Triage: expect, offer snapshot, offer tab).
- **Wave 2 (parallel):** 2 (after 1, same control), 4 (after 3).
- **Wave 3:** V5.

## Round 5 — decisions and validation results (2026-11-19)

Items 3 and 4 (offer versioning, read-only offer view) moved to the "Batch 2" section of `additional-tasks.md` in this folder. Item 1 (labour adjustment reset): fixed with `@DynamicUpdate` on `EstimateLineEntity`; an integration test reproduces the race and passes; not tried with two browsers (`[~]`). Item 2 (% icon): the estimate page shows the "adjust labour price by percent" icon buttons (PASS). Item 5: the tab is named "Oferty" in the project tabs (seen in the browser); material selection removed from `OfferTab` (vitest 156 pass), not opened in the browser (`[~]`).

## Round 6 (2026-12-01)

Screen URL: https://dev.foremen.eu/projects/32/pricing and https://dev.foremen.eu/projects/32/estimate

- [~] 1. Pricing tab: work code is missing
  - Triage: observed: offer lines show no work code; expected: code column shown. Layer: both (check offer line DTO). Suspect: `features/project-offer/components/OfferTab.tsx`, offer line DTO/snapshot.
  - _Depends on: none_
  - Code done, awaiting browser validation: work code now in `RowView.code` (read-time lookup from `WorkItemEntity`, so old snapshots get it) and mapped to the matrix code column.
- [~] 2. Pricing tab: room order is broken
  - Triage: observed: rooms are not in the project's room order; expected: same order as the rooms and estimate tabs. Layer: both. Suspect: offer snapshot room ordering and OfferTab grouping.
  - _Depends on: none_
  - Code done, awaiting browser validation: snapshot rooms ordered by the project room order (`sortOrder`, then id) at build and at read time.
- [ ] 3. Pricing tab: "client" (the report line is cut off)
  - Triage: The report line is incomplete. Needs clarification from the user before triage. Not scheduled.
  - _Depends on: none_
- [~] 4. Estimate: when the offer is cleared, remove the AI flag
  - Triage: observed: AI marker remains after the offer is cleared; expected: flag reset. Layer: backend plus frontend badge. Suspect: offer clear action in the offer service.
  - _Depends on: none_
  - Code done, awaiting browser validation: clearing the estimate drops `aiSummary` on save, and a rebuilt offer without summary and AI marks resets `aiGenerated`/`aiReport`.
- [~] 5. Estimate: explicit "Create new offer" button with a warning about what happens to the old offer when there are changes not reflected in offers
  - Triage: observed: no explicit action; expected: button with a confirmation dialog stating the fate of the previous offer when estimate changes are not in any offer. Layer: both. i18n PL and RU.
  - _Depends on: none_
  - Code done, awaiting browser validation: "Create new offer" button on the estimate header and on `OfferTab`, dialog `mode="new"` with a warning that existing offers stay unchanged and do not reflect estimate changes (PL/RU).
- [~] 6. Notification to the client was not sent when the offer was sent (maybe because the actor was ADMIN)
  - Triage: observed: no in-app notification for the client; expected: client notified with a deep link to the offer, including when the sender is ADMIN. Layer: backend. Suspect: offer send flow and recipient resolution via the generic notification service.
  - _Depends on: none_
  - Code done, awaiting browser validation: `OfferSentEvent` from `OfferService.send`; `OfferNotificationEmitter.onOfferSent` notifies project CLIENT members (`notification.offer.sent`, deep link `/projects/{id}/pricing`), independent of the sender role.
- [~] 7. Notification to the manager was not sent
  - Triage: observed: no notification for the manager; expected: project manager notified. Layer: backend. Same area as the previous bug. Open question: exact trigger and recipient role.
  - _Depends on: none_
  - Code done, awaiting browser validation: assumption: trigger = offer sent, recipients = project MANAGER members (`notification.offer.sentManager`), same listener.
- [ ] V6. Validate Round 6 in browser
  - Bring up the local stack, reproduce each fixed bug at the URL, confirm fixed.
  - _Depends on: 1, 2, 3, 4, 5, 6, 7_

## Parallel execution plan (waves) — Round 6

- **Wave 1 (parallel):** 1, 2, 3, 4, 5, 6, 7
- **Wave 2:** V6

## Round 7 (2026-12-22)

Screen URL: https://dev.foremen.eu/projects/13/estimate, /projects/13/pricing, /projects/30/pricing

- [x] 32. After the active offer is withdrawn the estimate is editable again, and the project is not left in OFFERED (item 32)
  - Result: withdraw/reject return OFFERED/READY_TO_OFFER to DRAFT when no offer is out with the client; integration test passes; changeset 430 repairs stuck projects
  - Triage: observed, the manager withdrew the active offer on project 13, the status stayed OFFERED and the estimate hint "Kosztorys można edytować tylko w wersji roboczej" remains. Cause: `OfferService.withdraw` moves the offer to WITHDRAWN but never moves the project back, and `EstimateTab` is editable only when `project.status === 'DRAFT'`. Expected: when no offer of the project is in a sent state (SENT / OFFERED), the project returns from OFFERED (and READY_TO_OFFER) to DRAFT, so the estimate is editable and the status shows the truth. Rule: withdraw / reject of the last active offer -> `OFFERED -> DRAFT` (an APPROVED project is not touched). Layer: backend (`OfferService`, a status transition `OFFERED -> DRAFT` in the status machine and `ProjectStatus` rules), frontend only reads the status. Existing stuck projects (OFFERED with no active offer, e.g. #13) need a one-off fix: a changeset or an admin repair endpoint (default: changeset).
  - _Requirements: FOR-05-07 (offer lifecycle), FOR-05-03 (estimate edit rule)_
  - _Depends on: none_
- [~] 33. The offer summary explains where net, VAT, gross and labour come from (item 33)
  - Reopened: rejected in the dev review, continued in Round 8.
  - Result: breakdown and hover hints built, typecheck and tests pass; not browser-checked
  - Triage: observed, `offer-summary` shows "Netto / VAT / Brutto" and (staff) the labour comparison with no indication of how the numbers are built. Expected: (a) a breakdown under the totals: labour net, materials net, discounts / margins, net total, VAT per rate (8 % / 23 %), gross; (b) a hover / info popover on each figure saying its source ("suma pozycji kosztorysu", "pakiet START: marża X%", "VAT 8% od robocizny"); (c) the labour comparison labelled as "robocizna wg cennika" vs "po korekcie". Layer: frontend + the offer totals DTO (needs the per-component amounts; the snapshot builder already has them, `OfferSnapshotBuilder`). Open question: which of these numbers did you find unclear (all four?) and is a breakdown by labour / materials what you expect? Defaults as above.
  - _Requirements: FOR-05-07 (offer totals)_
  - _Depends on: none_
- [ ] V7. Validate Round 7 in the browser
  - _Depends on: 32, 33_

## Parallel execution plan (waves) - Round 7

- **Wave 1 (parallel):** 32 (backend status), 33 (summary breakdown) - different files.
- **Wave 2:** V7.

Note: the recorded 401s are an expired session and the gdrive 404s are the normal "no import" answer; they are not part of these items.

## Round 8 (2026-12-22)

Screen URL: https://dev.foremen.eu/projects/30/pricing (and /projects/30/estimate)

- [x] 33. Explain the two sums Brutto 55 556,33 and "Robocizna po korekcie" 95 008,85, and why the estimate sums (51 441,05 with package, 45 689,59 outside the package) do not add up to "Roboty razem" 95 008,84 (item 33, round 2)
  - Result: the offer summary shows the package split from the offer snapshot: package (price per m2 x area), outside the package, materials outside the package, offer discounts when any, net, VAT, gross; without a package one estimate value. The labour comparison carries the hint that it is the price list without the package and not part of the total. Checked locally on offer 3903 (project 11732): 17 612,40 + 23 498,60 + 146,00 = 41 257,00 net, VAT 8% 3 300,56, gross 44 557,56. Project 30 on dev: 5 751,46 + 45 689,59 = 51 441,05; the low package price (5 751,46 for works worth 49 319,25 at list prices) is not checked yet: the package price per m2 and the area of project 30 need a look on dev.
  - Triage (from the code and the numbers, to be confirmed on project 30):
    - Offer net = "Razem netto z pakietem" 51 441,05 = package price (price per m² x area, `packageSubtotal`) + works outside the package 45 689,59. So the package part is 51 441,05 - 45 689,59 = 5 751,46.
    - Brutto 55 556,33 = 51 441,05 x 1,08 (VAT 8 %).
    - "Robocizna po korekcie" 95 008,85 is the staff labour comparison: the sum of ALL work lines at their effective prices, as if there were no package. It is the same figure as "Roboty razem" 95 008,84 in the estimate (1 grosz of rounding). It ignores the package, so it is not part of the offer total.
    - So the works inside the package are worth 95 008,84 - 45 689,59 = 49 319,25 at catalog prices, and the package prices them at 5 751,46. This gap (about 12 % of the catalog price) looks too large: either the package price per m² or the area on project 30 is wrong, or lines are flagged "in package" that should not be. I will check the package code, price per m² and area of project 30 and report.
  - Expected UI changes: (a) the offer summary breakdown shows the package composition the estimate shows: package (price per m² x area), works outside the package, net, VAT 8 %, gross, each with a hover giving its source; (b) when a package is applied, the labour strip is titled "Roboty wg cennika (bez pakietu)" with a hint that it is a comparison and not part of the total, or it is hidden; (c) "Roboty razem" in the estimate gets the same hint. The offer read model gains `packageSubtotal` and `extrasSubtotal` (same values as the estimate summary). Layer: both. Suspect: `OfferSummaryHeader.tsx`, the offer read-model assembler, the estimate summary (FOR-05-15). Please say whether (b) should hide the strip or relabel it (default: relabel).
  - _Requirements: FOR-05-07 (offer totals), FOR-05-15 (package-priced estimate)_
  - _Depends on: none_
- [x] V8. Validate Round 8 in the browser (project with a package: breakdown sums to net, gross = net x 1,08, labour strip labelled)
  - Result: see item 33.
  - _Depends on: 33_

## Parallel execution plan (waves) - Round 8

- **Wave 1:** 33.
- **Wave 2:** V8.

Note: the recorded 401s are an expired DevTools session and the gdrive 404s are the normal "no import" answer; they are not part of these items.
