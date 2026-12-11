# Bug report: FOR-07-04-bank-ledger

Screen URL: https://dev.foremen.eu/bank/connections

## Round 1 (2026-11-04)

- [x] 1. The "Add bank" popup does not fit all the text (screenshot)
  - Triage: observed: content of the Add bank dialog overflows / is clipped; expected: every label,
    bank name and capability chip is readable inside the dialog at desktop and mobile widths.
    Layer: frontend. Suspect: `foremen-frontend/src/features/bank/connections/BankPicker.tsx`
    (option row: `flex-1 truncate` name without `min-w-0`, so the name cannot shrink and the
    `SupportedBankCapabilities` chips push the row wider than the `sm:max-w-lg` dialog; long chips
    such as "requires own keys" never wrap) and `AddBankDialog.tsx` (dialog width / long hint).
    Fix: `min-w-0` + 2-line clamp for the name, chips `flex-none` and wrapping under the name on
    narrow widths, dialog `sm:max-w-xl` with `max-h-[90vh] overflow-y-auto`.
  - _Requirements: 19.4, 23.1_
  - Verified on dev 2026-11-04 (frontend 198cc29): Salt Edge, 70 banks; 1280px dialog 576px wide, 375px
    full width, no element overflows, names + chips wrap, footer visible.
  - _Depends on: none_
- [x] 2. `POST /api/bank/connections` returns 409 "Provider connection limit reached"
  - Triage: observed: `409 error.bank.provider.connectionLimit` (backend log 14:23:10,
    `code=error.bank.provider.connectionLimit, status=409`; the reported "429" is the same request,
    the body status is 409). Salt Edge refused the connect session with
    `FakeConnectionsLimitReached` / `ConnectionLimitReached`: the Salt Edge client is still in
    Pending/Test status and its fake-connection slots are used up by the 9 connections created on
    2026-11-03 by `scripts/saltedge-fake-connections.sh` (8 active). The backend behaves as designed:
    the new local connection is rolled back (`bank_connections` on dev is empty, no orphan).
    Expected: a new bank can be added. Layer: environment (Salt Edge account) + small backend/
    frontend UX fix.
    Fix: (a) environment: delete the old fake connections at Salt Edge (`DELETE /connections/{id}`
    for the script's test customer) to free the slots, as in rollout-runbook step "free fake-connection
    slots"; add a `delete` command to `scripts/saltedge-fa    slots"; add a `delete` command to `scripts/saltedge-fa    slots"; add a `delete` ns of the provider are used up: delete old test
    connections in Salt Edge or switch the account to Live"), shown inline in the dialog instead of
    a toast only.
  - _Requirements: 8.3, 12.1, 19.4_
  - Verified on dev 2026-11-04: 9 fake connections deleted (`delete all`, status 0); "Add bank" →
    Fake Bank Simple → redirected to saltedge.com/connect, connection 2 `PENDING_AUTH`, no
    `connectionLimit` in the backend log.
  - _Depends on: none_
- [x] V1. Validate Round 1 in browser
  - Local stack (`docker compose up -d --build frontend backend`) for bug 1 (STUB provider, narrow
    and wide viewports, PL + RU); dev (https://dev.foremen.eu/bank/connections) for bug 2 after the
    Salt Edge slots are freed: "Add bank" → Salt Edge → `fakebank_simple_xf` → redirect to Salt Edge
    Connect without 409.
  - Verified on dev (no local stack: the local liquibase hung on the Docker Desktop bind mount).
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — dialog / picker layout.
- **Wave 2:** 2 — free the Salt Edge slots, helper script, message keys, inline dialog error. Serialized
  after 1 because both edit `AddBankDialog.tsx`.
- **Wave 3:** V1 — validation, depends on all fixes.

## Round 2 (2026-11-29)

Screen URL: http://localhost:3000/company/bank-transactions?transactionId=997

The link table already allows several links on one line (Requirement 13.4, added one at a time by
Requirement 17.1). This round is the manual multi-select and an explicit limit on auto-detection.
No new entity. Kinds added by FOR-11-03 (`PROFORMA_PAYMENT`, `EXTERNAL_ORDER_PAYMENT`) are in scope
because the drawer lives here.

- [x] 1. Manual linking must accept several documents on one transaction, and the save row must show their sum against the transaction amount
  - Triage: observed — `LinkEditor` keeps a single `primary` target and one amount. A split is a second save. Expected — one save can attach several documents. Income example: two proformas and one planned project payment. Expense example: two worker payouts, or several invoices of one seller. The save row shows the sum of the selected documents and whether it matches the incoming or outgoing amount. Layer: frontend, and the backend create path if one request must persist the set. Suspect: `LinkEditor.tsx`, `lib/link-editor.ts`, `BankLinkService`.
  - _Requirements: 13.4, 16, 17.1, 17.2_
  - _Depends on: none_
- [x] 3. A transaction that is already linked can be linked again by hand, from scratch
  - Triage: observed — the manual action is hidden once the remainder is zero (`drawerActions.link` requires `remaining > 0`); only a single link can be replaced. Expected — "Link again" removes the unlocked links and saves a new set. A locked client-payment link stays. Layer: frontend and backend. Suspect: `drawerActions` in `lib/link-editor.ts`, `TransactionDrawer.tsx`, `BankLinkService`.
  - _Requirements: 17.1_
  - _Depends on: 1_
- [x] 2. Auto-linking must not try to resolve a payment that covers several documents
  - Triage: observed — the rule matcher scores one candidate (one tranche, one payout, one document) and auto-applies only a clear single winner (Requirement 14.7). Expected — that stays the rule. A transfer whose amount is the sum of several open documents is left for the manual multi-select. Do not add a combination search to the matcher or the AI classifier. Layer: backend. Suspect: the rule matcher under `service/bank`.
  - _Requirements: 14.7, 15.5_
  - _Depends on: none_
- [x] V2. Validate Round 2 in the browser
  - On `/company/bank-transactions?transactionId=997`, select several income documents and several expense documents, confirm the sum next to save, and confirm auto-detection still proposes only a single document.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 2 — keep auto-detection single-document. The matcher, not the editor.
- **Wave 2:** 1 — multi-select editor and the sum next to save.
- **Wave 3:** 3 — link an already linked line again. Same editor and the link create path as 1.
- **Wave 4:** V2 — browser validation, depends on 1, 2, and 3.

## Round 2 — validation results

Checked on `http://localhost:3000/company/bank-transactions?transactionId=997` (income 1 200 USD, unlinked) and `?transactionId=1013` (expense 6.33 USD).

- 1. "Powiąż ręcznie" opens "Dokumenty". Income lists proformas and planned payments together; expense lists payouts, invoices and external orders. Two income documents summed to 871.55 against 1 200.00 ("Mniej o 328.45"), and save stayed enabled. Adding a third made 1 973.15 ("Więcej o 773.15") and disabled save.
- 2. Re-running detection on 997 auto-linked nothing (`autoLinked: 0`, status stayed UNLINKED). A project reference without an equal document amount is now a suggestion, covered by `RuleMatcherTest`.
- 3. After a full link, the split action was gone and "Powiąż od nowa" opened the same document list in relink mode against the whole 1 200.00. The temporary other-income link used for that check was removed; 997 is unlinked again.

## Round 3 (2026-11-29)

Screen URL: http://localhost:3000/company/bank-transactions?transactionId=997

The sum row labels every selected remainder with the bank-line currency. Targets already carry their own `currency`. There is no exchange-rate table in the product. This round uses a public mid rate for the booking date (NBP table A, PLN as the cross) and converts only the comparison and the amounts written onto the links. It does not add a stored rate entity. A missing rate is shown as unknown and does not pretend the currencies match.

- [x] 1. The document sum must be converted into the bank-line currency on the booking date
  - Triage: observed — documents in PLN selected against a USD line produce `Suma dokumentów: 1328,39 USD · Kwota operacji: 1200,00 USD · Więcej o 128,39 USD`. The editor adds `target.remaining` and formats the total with the line currency. Expected — each document amount is converted approximately into the line currency using the rate on the transaction booking date, and the comment compares those converted amounts with the line. The saved link amounts are the converted figures in the line currency, so the line is not over-allocated by a foreign-currency face value. Same currency stays as-is. Layer: frontend and a small backend rate lookup. Suspect: `lib/link-editor.ts` `amountMatch` / `targetAmount`, `LinkEditor.tsx` sum row, a new rate endpoint next to the bank ledger.
  - _Requirements: 13.4, 17.2_
  - _Depends on: none_
- [x] 2. Several documents can be selected inside the other link kinds, not only under "Dokumenty"
  - Triage: observed — multi-select runs only when the kind is `DOCUMENTS`. Choosing "Proforma", "Wypłata", "Faktura", "Płatność klienta" or "Zamówienie zewnętrzne" keeps a single target and an amount field. Expected — those kinds accept several rows of that kind, with the same converted sum against the line. Category, project and account stay single. Layer: frontend. Suspect: `LinkEditor.tsx` (`multi` is `kind === 'DOCUMENTS'`), `lib/link-editor.ts`.
  - _Requirements: 17.1_
  - _Depends on: 1_
- [x] V3. Validate Round 3 in the browser
  - On transaction 997, select several PLN documents, confirm the sum is an approximate USD figure for the booking date, then open a single kind (proforma or payout) and select more than one row.
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 1 — rate lookup and the converted sum. The editor and a new rate call.
- **Wave 2:** 2 — multi-select inside a single document kind. Same editor as 1.
- **Wave 3:** V3 — browser validation, depends on 1 and 2.

## Round 3 — validation results

Checked on `http://localhost:3000/company/bank-transactions?transactionId=997` (income 1 200 USD, booking date 2026-11-19). NBP table A for that day: 1 USD = 4.0176 PLN.

- 1. Two PLN proformas (226.79 and 1 101.60) sum to **330.64 USD**, not 1 328.39 USD. The row reads "Mniej o 869,36 USD" and "kurs NBP z 19.11.2026". Save stays enabled because the converted sum is under the line. Nothing was saved.
- 2. "Płatność za proformę" lists only those two proformas and accepts both at once, with the same converted sum and no single amount field. Category, project and account stay single.

## Round 4 (2026-11-30) — withdrawn

Screen: `http://localhost:3000/company/bank-transactions?transactionId=1014`

- [x] 1. A deep-linked cash payroll line stays out of the list when the saved status filter excludes it
  - Withdrawn before any code change. Transaction 1014 is a linked cash expense, and the saved list filter was status `UNLINKED`, so the empty table was that filter. The drawer on the URL already showed the line. The list behaviour stays.
  - _Requirements: FOR-07-04 R20.3_
  - _Depends on: none_
- [x] V4. Validate Round 4 in the browser
  - No list change to validate.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 4

- **Wave 1:** 1 — withdrawn.
- **Wave 2:** V4 — no validation.

## Round 5 (2026-12-07)

Screen URL: `http://localhost:3000/company/bank-transactions` ("cash entry" dialog).

- [x] 1. A cash income must be linkable to the project's client as the payer, and must record who received the cash
  - Triage: observed `CashEntryDialog` (account, direction, amount, date, optional document link) and
    `CashEntryRequest` carry no payer and no receiver; the ledger row has only `counterpartyName` / IBAN. Expected:
    for an income, pick the payer from the project's client members (stored on the entry, shown as the counterparty)
    and the receiver from the company users (default: the current user). Layer: both (new columns + migration).
    Suspect: `CashEntryDialog.tsx`, `CashEntryRequest`, `CashLedgerService`, `BankTransactionEntity`.
  - _Requirements: FOR-07-04 (cash ledger)_
  - _Depends on: none_
- [x] V5. Validate Round 5 in the browser
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 5

- **Wave 1:** 1.
- **Wave 2:** V5.

## Round 5 — fixes and validation (2026-12-07)

- User decision: the payer is an optional dropdown with a search over clients.
- Fix: changeset 402 adds `bank_transactions.payer_user_id` / `received_by_user_id`; `CashEntryRequest` carries them
  (edit: 0 clears, null keeps); a blank counterparty takes the payer's name; the ledger detail returns payer /
  receiver names. Dialog: "Płatnik (klient)" (incomes, search over `role.code==CLIENT`) and "Kto przyjął" / "Kto
  wydał" (default: the current user); the drawer shows both. PL + RU.
- ✅ `/company/bank-transactions` → "Dodaj wpis gotówkowy" → Wpływ: payer search listed clients, picking "Client F
  1795803401" filled the counterparty; receiver "Robert Jankowski"; after save the drawer shows "Płatnik (klient)" and
  "Kto przyjął". The test entry (1016) was deleted afterwards.
- Tests: `CashLedgerServiceIntegrationTest` (7), `BankLedgerQueryServiceIntegrationTest` (4), `CashEntryDialog`
  tests green.

## Round 6 (2026-12-10)

Screen URL: `http://localhost:3000/company/bank-transactions` (transaction drawer `[data-testid="transaction-drawer"]`, Desktop 2021x1146).

- [x] 1. An expense bank transaction can be linked to an expense document whose amount is higher than the transaction
  (example: transaction 349, document 500). Link partially; the document keeps the unlinked difference. (Linking one
  transaction to several documents when the amount is smaller stays as it is.)
  - Triage: observed the link is refused (or capped) when the document amount exceeds the transaction amount; expected a
    partial link of at most the transaction's free amount, with the document's open balance = amount - Σ links and the
    document staying partly paid. Layer: both. Suspect: `BankLinkService` (amount ceiling / validation on link),
    link effects on the linked domain (documents' paid amount, status PARTIALLY_PAID), the link dialog in
    `TransactionDrawer` / `drawer/*` (amount prefill = min(free transaction amount, document open balance)).
    Not feature-sized: no new entity, the link already carries an amount.
  - _Requirements: FOR-07-04 R13, R16, R17_
  - _Depends on: none_
- [x] V6. Validate Round 6 in the browser
  - Link a 349 expense transaction to a 500 expense document; check the link amount 349, document open balance 151,
    status partly paid; link a second transaction for the remainder; unlink restores the balance.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 6

- **Wave 1:** 1.
- **Wave 2:** V6.

## Round 6 — fixes (2026-12-10)

- #1: `LinkEditor` (documents mode): one document whose amount is above the free part of the line is linked with the
  free amount; a note shows "linked X, the document keeps Y unpaid". The backend already allowed a link below the
  document total (`BankLinkService.resolve` caps only above it). Several documents must still fit the line together.
  Tests: bank-transactions vitest green. Not browser-checked yet (local Docker file sharing hung, see V6).

## Round 7 (2026-12-10)

Screen URL: `http://localhost:3000/company/bank-transactions` (ledger table, column "Powiązanie"; Desktop 2021x1146).
Follow-up of Round 6 #1 (same reported item 1: partial link of an expense line to a larger document).

- [x] 1. In the ledger table, a line with many links must not grow until every link fits: cap the "Powiązanie" cell
  at about 2 links and let the user expand the rest
  - Triage: observed `LinkedEntityCell` renders every link as a list row, so a line split over many documents makes
    the table row very tall. Expected: the first 2 links are shown, then a "+N więcej" / "Pokaż wszystkie" toggle
    expands the cell in place (and "Zwiń" collapses it); the click must not open the drawer (stopPropagation, like
    the link anchors). Same cell in the desktop table and the mobile card list. Layer: frontend. Suspect:
    `bank-transactions/components/LinkedEntityCell.tsx`, `LedgerTable.tsx`; PL + RU keys.
  - Round 6 #1 (partial link) stays as fixed in code; it is re-checked in V7 together with this item.
  - _Requirements: FOR-07-04 R20 (ledger table)_
  - _Depends on: none_
- [x] V7. Validate Round 7 in the browser
  - A line with 3+ links shows 2 and a "+N" toggle; expand / collapse works without opening the drawer; Round 6 #1:
    a 349 expense linked to a 500 document links 349 and leaves 151 open.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 7

- **Wave 1:** 1.
- **Wave 2:** V7.

## Round 7 — fixes and validation (2026-12-10)

- #1: `LinkedEntityCell` shows the first 2 links (`VISIBLE_LINKS`) and a "Jeszcze N" / "Zwiń" toggle; the toggle
  stops the click and key events, so the row drawer does not open. PL + RU keys `bankTransactions.linkedMore` /
  `linkedCollapse`. Test: `LinkedEntityCell.collapse.test.tsx` (2).
- ✅ `/company/bank-transactions`: line 1015 (3 links) shows 2 links + "Jeszcze 1"; expand → 3, "Zwiń" → 2; the drawer
  stayed closed and the URL did not change.
- ✅ Round 6 #1 re-checked: line 960 (−3,00 USD) → "Powiąż ręcznie" → Dokumenty → document VAL-123 (123,00): note
  "Powiązanie częściowe: 3,00 USD do dokumentu, do zapłaty w dokumencie zostanie 120,00 USD", save enabled; saved
  link 738 = 3,00 on document 39. The test link was removed afterwards (`DELETE /api/bank/links/738` → 200).
