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
