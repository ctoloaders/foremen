# Bug report: FOR-11-07-delivery-management-improvements

Screen URL: proformas (client payments) → "Zapłacono gotówką" on an issued materials proforma; `/company/bank-transactions`.

## Round 1 (2026-12-07)

- [~] 1. Marking a proforma "paid in cash" must create the cash (bank ledger) transaction automatically and link it
  to the proforma
  - Triage: observed `ProformaCashPaymentService.add` stores a `ClientProformaCashPaymentEntity` that counts in the
    paid amount (Σ links + Σ cash) but never appears in the bank ledger. Expected: the mark creates a cash income in
    the cash ledger (`CashLedgerService`) with the project's client as payer and the receiver (FOR-07-04 Round 5 #1),
    and links it to the proforma, so the paid amount comes from the link and the cash stays visible in the ledger;
    voiding the cash payment removes / voids that entry and its link. Layer: backend (+ the mark dialog for the
    receiver). Existing cash payment rows need a decision: migrate them into ledger entries + links, or keep them as
    they are. Suspect: `ProformaCashPaymentService`, `CashLedgerService`, `BankLinkService`, the proforma cash dialog.
  - _Requirements: FOR-11-07 R4.3, R4.4, R4.5_
  - _Depends on: FOR-07-04 Round 5 #1 (payer / receiver on a cash entry)_
- [~] V1. Validate Round 1 in the browser
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — after FOR-07-04 Round 5 #1.
- **Wave 2:** V1.

### Round 1 — user decisions (2026-12-07)
- The cash dialog gets a cash-account choice; existing cash payments stay as they are.

### Round 1 — fixes
- `SystemSource.PROFORMA_CASH` (changeset 402 widens the CHECK). `ProformaCashPaymentService.add` writes, in the same
  transaction, a SYSTEM cash income (chosen account, else the default PLN one; payer = the project's client member;
  receiver; title = proforma number) linked `PROFORMA_PAYMENT` to the proforma. Such a payment is flagged
  `ledger_linked` and counted through its link only (the cash sum skips it), so it is never counted twice; void
  deletes the SYSTEM entry with its link. Old payments (`ledger_linked = false`) are untouched.
- Proforma payment dialog: "Kasa" select (cash accounts; the default when the user cannot list them).

### Round 1 — validation (2026-12-07)
- [~] `ClientPaymentCashPaymentIT` (5, real PostgreSQL): 50 cash → PARTIALLY_PAID with paid 50 (not 100), one SYSTEM
  PROFORMA_CASH income with a 50 link to the proforma; void → ISSUED, paid 0, the ledger entry removed; 80 + 120 →
  PAID with one release. `ProformaCashPaymentServiceTest` (13) green.
- Not browser-checked: the local database has no ISSUED proforma (all 7 are PAID), and issuing one would move real
  positions to IN_PROFORMA. Remaining: one browser pass on an issued proforma.

## Round 2 (2026-12-10)

Screen URLs: `http://localhost:3000/deliveries/board` (board, supply builder dialog), `http://localhost:3000/deliveries/proformas` (Desktop 2021x1146).

- [x] 1. Supply builder: "do zapłaty brutto" to the supplier must include 23% VAT (`cost-summary` shows net only: "Zakup netto 200.00 ... Koszt własny 200.00")
  - Triage: observed the cost summary lacks a supplier gross payable line with VAT 23%; expected gross = purchase net + VAT
    (rate of each line / delivery VAT rate), shown as the amount to pay the supplier. Layer: frontend (check the server
    total agrees). Suspect: `SupplyBuilderDialog.tsx` cost summary, shared VAT helper.
  - _Requirements: FOR-11-07 R6_
  - _Depends on: none_
- [~] 2. "Utwórz dostawę towaru" fails with "position 7372 is not in the request" although the material is already in a request
  - Triage: observed `POST /api/external-orders/from-positions` -> 409 `error.externalOrder.position.notInRequest`
    for 7372 (the only position with no `purchaseNetByPosition` entry). Expected creation succeeds, or the builder
    clearly marks such a position before submit. Layer: both. Suspect: `ExternalOrderService` POSITION_NOT_IN_REQUEST
    check (what "in request" means vs the purchase request the user sees), the builder's position selection.
  - _Requirements: FOR-11-07 R6, FOR-11-03 R11-R12_
  - _Depends on: 1 (same dialog file)_
- [ ] 3. Make the proforma more visible on the board (e.g. a border) — group `purchase-group-2|` "Bez dostawcy"
  - Triage: expected a proforma-bearing card/group has a clear frame. Layer: frontend. Suspect: `BoardTab.tsx`,
    `SupplyBoardColumn.tsx`. Needs a short style decision (border colour); use the existing proforma colour token.
  - _Requirements: FOR-11-07 R9_
  - _Depends on: none_
- [ ] 4. Rename column PARTLY_RECEIVED "Częściowo odebrane" to "Częściowo przyjęte / reklamacje / zwroty" (RU: "Частично принятые / рекламации / возвраты")
  - Triage: expected new label on the board column header. Layer: frontend i18n (`pl.json`, `ru.json` key near line 8651,
    check every other place using the same key). Only the label, not the status semantics.
  - _Requirements: FOR-11-07 R9_
  - _Depends on: 3 (same board files, avoid conflicts)_
- [ ] 5. Mark a proforma as paid before the bank line arrives (client sent proof of payment today, the line shows next bank day)
  - Triage: **feature-sized** (new transaction status + import dedup). Expected: manual "paid" creates a ledger
    transaction in a special status (e.g. `PENDING_BANK`) linked to the proforma, the proforma becomes paid; the next bank
    import first matches PENDING_BANK entries (amount, counterparty, date window) and merges into them instead of creating
    duplicates. Layer: both + migration (status value, maybe a column). Touches FOR-07-04 ingest and FOR-11-07 R4.3-R4.5
    (cash payment already creates a SYSTEM ledger entry, reuse that pattern). Offer to split into its own spec;
    recorded here so it is not lost. Suspect: `ProformaCashPaymentService`, bank sync ingest (`BankTransactionIngest`),
    proformas table actions.
  - _Requirements: FOR-11-07 R4.3-R4.5, FOR-07-04 R6_
  - _Depends on: none_
- [ ] V2. Validate Round 2 in the browser
  - _Depends on: 1, 2, 3, 4, 5_

## Parallel execution plan (waves) — Round 2

- **Wave 1 (parallel):** 1, 3, 5 — different files (builder dialog / board / proforma + bank backend).
- **Wave 2 (parallel):** 2, 4 — 2 after 1 (same dialog), 4 after 3 (same board area).
- **Wave 3:** V2.

## Round 2 — fixes (2026-12-10)

- #1: goods lines are bought at 23 % VAT: the builder preview takes the 23 % rate for lines and extras;
  `ExternalOrderService.resolvePurchaseVatRate` falls back to the position's purchase rate, then 23 % (the 8 % material
  default of 07b R1 #11 is dropped; the delivery stays 23 %); `BuyerAddedPositionService` no longer forces 8 %.
- #2: positions 7372..7391 were WITH_BUYER with no purchase request (the local DB has no requests at all), so the
  server refusal was correct. The builder now marks such a line "Brak zlecenia" and blocks "Utwórz" with
  "Część pozycji nie jest w zleceniu zakupowcy. Najpierw dodaj je do zlecenia" instead of a 409 after submit.
- #3: a "Do zakupu" group whose cards carry a proforma is framed (`border-2 border-primary`) and headed
  "Proforma <numbers>".
- #4: column label → PL "Częściowo przyjęte / reklamacje / zwroty", RU "Частично принятые / рекламации / возвраты".
- #5: new tab "Zapłacono (czeka na bank)" in the proforma payment dialog → `POST /api/client-payments/{id}/
  expected-bank-payments` writes an `EXPECTED` bank-ledger line (BANK account, origin SYSTEM, source
  `PROFORMA_BANK_EXPECTED`) linked to the proforma, so it is paid at once. `BankTransactionIngestService.ingest`, before
  inserting a new POSTED line, adopts an EXPECTED line of the same account with the same amount and an operation date
  −7…+30 days around it (same row and links, becomes BANK_FEED with the bank's external id). Void removes the line.
  Account: chosen in the dialog, else the BANK account whose IBAN equals the proforma payee account. Changeset 411.
  Ledger shows an "Czeka na księgowanie z banku" badge. Tests: `ClientPaymentExpectedBankIT` (4),
  `ClientPaymentCashPaymentIT` (5), `BankTransactionIngestServiceIntegrationTest` (5), `ExternalOrderServiceTest`,
  `BuyerAddedPositionServiceTest`, frontend vitest (client-payments, delivery-chain, purchase-planner,
  bank-transactions) green.
- Not browser-checked yet (local Docker file sharing hung, see V2).

## Round 3 (2026-12-10)

Screen URL: `http://localhost:3000/deliveries/board` (supply builder "Utwórz dostawę towaru"; Desktop 2021x1146).
Follow-up of Round 2 #2 (reported item 6), rejected in the browser.

- [x] 1. The first board column "Do zakupu" already is the manager's request to the buyer: every position in it may go
  into a supplier order (dostawa towaru)
  - Triage: Round 2 #2 kept the server rule of FOR-11-07b R8 #30b ("a supply is made on a request") and only made the
    builder block such lines earlier ("Brak zlecenia"). The product owner says this rule is wrong: a WITH_BUYER
    position in "Do zakupu" is purchasable without a `purchase_request`. Expected: `POST
    /api/external-orders/from-positions` (and the quick purchase) accept a WITH_BUYER position with no request;
    the builder drops the "Brak zlecenia" badge and the `notInRequest` block. The other-request check
    (`POSITION_OTHER_REQUEST`, an order bound to request A cannot take a position of request B) stays. Layer: both.
    Suspect: `ExternalOrderService.applyLines` (POSITION_NOT_IN_REQUEST), `QuickPurchaseService` (same check),
    `delivery-chain/lib/supplyBuilder.ts` (`noRequest`, `notInRequest`), `LinesPane.tsx`, PL/RU keys added in Round 2;
    backend tests that assert the 409.
  - _Requirements: FOR-11-07 R6, R9_
  - _Depends on: none_
- [x] V3. Validate Round 3 in the browser
  - On the board pick positions of "Do zakupu" without a request (e.g. 7372, 7374) → "Utwórz dostawę towaru" creates
    the supply; the positions move to "Dostawa w przygotowaniu".
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 1.
- **Wave 2:** V3.

## Round 3 — fixes and validation (2026-12-10)

- #1: dropped the "position must be in a purchase request" rule (FOR-11-07b R8 #30b) from
  `ExternalOrderService.applyLines` and `QuickPurchaseService`; `POSITION_OTHER_REQUEST` stays. Builder: removed the
  Round 2 "Brak zlecenia" badge and the `notInRequest` block (and their PL / RU keys). Round 2 #2 is superseded by this
  leaf (kept `[~]` for history). Tests: `ExternalOrderServiceTest` (13, the old 409 case now asserts acceptance),
  `QuickPurchaseServiceTest` (16), `DeliveryScreenV8MessagesParityTest`, `supply-builder.test.tsx` green.
- ✅ `/deliveries/board` → group "OBI" of "Do zakupu" → "Dostawa" → "Utwórz dostawę towaru" for position 5237 (no
  purchase request): supply 723 created, redirect to `/deliveries/external-orders/723`, no error. Round 2 #1 seen at
  the same time: "Zakup netto 3 560,00 · Do zapłaty brutto 4 378,80" (= ×1,23). The test supply (DRAFT) was deleted
  afterwards (`DELETE /api/external-orders/723` → 204; position 5237 back without lines).
- Round 2 #3, #4, #5 are still not browser-checked.
