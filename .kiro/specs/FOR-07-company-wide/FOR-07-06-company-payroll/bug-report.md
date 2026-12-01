# Bug report: FOR-07-06-company-payroll

Screen URLs:
- `https://dev.foremen.eu/company/payroll` (company payroll overview)
- `https://dev.foremen.eu/company/payroll/{workerId}?from=&to=` (worker payroll card)

## Round 1 (2026-11-05)

Source: meeting notes. Four items (E, F, G, H). Decisions agreed with the user: planning mode is the
**default** (always show all workers) + a summary status column; month grouping on the worker card;
a month quick-select; and previous-month payment hints with quick-add.

Background (grounded in code):
- `PayrollReadModelService.companyTable(from, to, workerIds)` loads every WORKER in the unfiltered
  branch but then **drops zero-activity workers**: `if (!filtered && !activity) continue;`. "Planned"
  and "reported" are already costed in `load(...)` from APPROVED report lines (`line.getQuantity()` →
  reported, `line.getPlanQuantity()` → planned), but a worker with no lines/payouts/additional lines
  has `activity=false` and is removed. The frontend (`CompanyPayrollTable.tsx`) is a pass-through.
- `workerCard(...)` already builds one `PayrollMonthDto` per month in `[from,to]`
  (`MonthAttribution.monthsBetween`), with earned/additional/payouts/balances per month — so BUG F is
  largely present; the visible-symptom is a single-month default range (ties to G).
- The list filter bar (`PayrollFilterBar.tsx`) has only `MONTH`/`YEAR` presets + prev/next; the
  worker card (`WorkerPayrollCard.tsx`) has only prev/next + raw date inputs. No month picker.
  `lib/dateRange.ts` already exposes `monthOf`/`currentMonth`/`presetRange`/`shift`.
- Payment creation (`CreatePayoutDialog.tsx`) builds lines only from the live
  `usePayoutSuggestion(...)` → `PayoutSuggestionService`. The existing previous-month "hints" machinery
  (`PayrollHintSelector`, the `hints` endpoint) is for **additional free-text lines only** — there is
  no previous-month payout-line hint.

### E — Planning mode: show ALL workers by default + a payment status summary column

- [x] 1. Company payroll lists every worker by default (zero-activity included)
  - Triage: observed — unfiltered `companyTable` drops workers with no activity in the period
    (`if (!filtered && !activity) continue;`), so only workers with records appear. Expected — by
    **default** every WORKER is listed, including those with 0 planned/reported/approved work (their
    sums are 0 and `projects` empty, `balanceAtTo` from the opening balance). Layer: **backend**.
    - Remove the zero-activity drop for the default view (the activity gate becomes unconditional
      "keep"), preserving the explicit-`workerIds` behavior. Emit a zeroed `PayrollSumsDto` + empty
      `projects` for no-activity workers.
    - This revises **Requirement 10.2** (currently "one row per WORKER that HAS … any report line,
      payout, or additional line") — amend the acceptance criterion to "all workers (planning mode,
      default)". Update `requirements.md`/`design.md` accordingly.
  - _Requirements: 10.2 (amended)_
  - _Depends on: none_
- [x] 2. Add a per-worker payment status summary column
  - Triage: expected — a summary column classifying each worker, e.g. **fully paid** (balance settled,
    nothing outstanding), **has debt** (negative balance / unpaid approved work), **unreported works**
    (planned > reported), etc. Layer: **both** (backend derives the status; frontend renders a
    badge).
    - Backend: derive a per-row status enum on `CompanyPayrollRowDto` from the already-computed
      figures (reported / planned / paid / `balanceAtTo`) — e.g. `FULLY_PAID` | `HAS_DEBT` |
      `UNREPORTED_WORK` | `NO_ACTIVITY` (define precedence in design). No new query needed.
    - Frontend: render the status as a localized badge column in `CompanyPayrollTable.tsx`.
    - i18n: status labels + column header in `pl.json` + `ru.json`.
  - _Requirements: 10.x (new status-column requirement)_
  - _Depends on: 1_
- [x] 3. Create-payment affordance from the company list row
  - Triage: expected — a worker can be paid directly from the overview row (today the create dialog
    lives only on the worker card). Layer: **frontend**.
    - Add a `CreatePayoutDialog` trigger per row in `CompanyPayrollTable.tsx`, gated on
      `PAYROLL`/CREATE via `usePermission`, reusing the existing dialog.
  - _Requirements: (new create-from-list requirement)_
  - _Depends on: 1_

### F — Worker payroll grouped by month (verify; likely surfaced by G)

- [x] 4. Ensure the worker card shows all planned/reported/approved works grouped by month
  - Triage: observed — `workerCard` already groups by month, but the default single-month range
    hides multi-month grouping. Expected — the card shows the worker's planned/reported/approved
    works grouped by month across the selected range. Layer: **frontend** (range) — confirm no
    backend grouping regression first.
    - Verify in the browser whether grouping is genuinely missing or just a narrow default range. If
      only the range, the fix is G (month/longer range quick-select). If a real gap, fix the month
      iteration in `workerCard`/`PayrollMonthBlock`. Ensure planned + reported + approved all appear
      per month block.
  - _Requirements: 11.x_
  - _Depends on: 6_
- [x] V1a. Validate E + F in browser
  - Rebuild; on `/company/payroll` confirm all workers show (incl. zero-work) with the status column
    and a per-row create-payment control; open a worker and confirm planned/reported/approved works
    grouped by month.
  - _Requirements: 10.2, 10.x, 11.x_
  - _Depends on: 1, 2, 3, 4_

### G — Month quick-selection (list + worker card)

- [x] 5. Month quick-select on the company payroll filter bar
  - Triage: expected — a control to set `from`/`to` to a whole chosen month (first..last day),
    setting the preset to MONTH. Layer: **frontend**.
    - Add a month picker (e.g. `<input type="month">` or a recent-months dropdown) to
      `PayrollFilterBar.tsx`, wired to `setRange` using `monthOf(...)` from `lib/dateRange.ts`.
    - i18n: picker label in `pl.json` + `ru.json`.
  - _Requirements: 15.2 (extended)_
  - _Depends on: none_
- [x] 6. Month quick-select on the worker payroll card
  - Triage: expected — the same month quick-select on the worker card's period bar (today only
    prev/next + raw dates), so multi-month data (BUG F) is reachable. Layer: **frontend**.
    - Add the month picker to `WorkerPayrollCard.tsx`'s `periodBar`, wired to `applyRange(monthOf(...))`.
  - _Requirements: 15.2 (extended)_
  - _Depends on: 5_

### H — Payment hints from previous month's lines + quick add

- [x] 7. Previous-month payout-line hints with quick-add in the create-payment dialog
  - Triage: observed — the create dialog builds lines only from the live suggestion; there is no
    "suggest the line items paid/reported last month and quick-add them." Expected — when creating a
    payment, surface suggested line items from the **previous month** and let the user quick-add
    them. Layer: **both**.
    - Backend: add a hints endpoint returning the worker's previous-month payout/report lines
      (previous-month `WorkerPayoutAllocation`s or previous-month APPROVED report lines), analogous to
      the existing `PayrollHintSelector` pattern but for payout lines. Project-scoped / PAYROLL-read.
    - Frontend: extend `CreatePayoutDialog.tsx` (and/or `PayoutBreakdownTable.tsx`) to show the
      previous-month line hints with a quick-add that pre-fills them; `lib/period.ts`'s
      `PREVIOUS_MONTH` resolves the window to seed the query.
    - i18n: hint labels + quick-add action in `pl.json` + `ru.json`.
  - _Requirements: 8.x (new payout-line-hints requirement; R8 today covers additional-line hints only)_
  - _Depends on: none_
- [x] V1b. Validate G + H in browser
  - Rebuild; confirm the month quick-select sets a whole-month range on both the list and the worker
    card, and that creating a payment surfaces previous-month line hints with working quick-add.
  - _Requirements: 15.2, 8.x_
  - _Depends on: 5, 6, 7_

- [x] 8. Update requirements.md/design.md + author test-cases.md
  - Amend R10.2 (planning default), add the status-column, create-from-list, month quick-select, and
    payout-line-hints requirements; author/refresh `test-cases.md` (API tests against the Dockerized
    app for the company-table-all-workers, the status derivation, and the new hints endpoint; browser
    scenarios for the status column, create-from-list, month picker, and quick-add) per the
    test-cases standard.
  - _Requirements: all of Round 1_
  - _Depends on: 1, 2, 3, 5, 6, 7_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 1 (backend all-workers), 5 (list month picker), 7 (payout-line hints) —
  independent across backend list / FE filter bar / hints endpoint.
- **Wave 2 (parallel):** 2 (status column, depends on 1), 3 (create-from-list, depends on 1),
  6 (card month picker, depends on 5).
- **Wave 3:** 4 (month grouping verify, depends on 6).
- **Wave 4:** 8 (requirements + test-cases, depends on 1, 2, 3, 5, 6, 7).
- **Wave 5:** V1a (depends on 1, 2, 3, 4) and V1b (depends on 5, 6, 7) — browser validation.

## Round 1 — validation results (2026-11-05)

Stack: local Docker rebuilt (backend :8080, frontend :3000, admin `cto+1@loaders.dev`). Screens:
`/company/payroll` and `/company/payroll/2645?from=2026-09-01&to=2026-11-30`.

- **E — all workers by default — ✅ FIXED.** The overview lists **14** worker rows including
  zero-activity workers (status `Нет активности` / NO_ACTIVITY), confirming the activity-drop is
  gone (default planning mode).
- **E — status column — ✅ FIXED.** New `Статус` column with derived per-worker statuses
  (`Нет активности` / NO_ACTIVITY, `Задолженность` / HAS_DEBT, etc.), testid
  `company-payroll-status-<id>`.
- **E — create-payment from the list — ✅ FIXED.** Each row has a create-payment control (14
  triggers in the `Действия` column).
- **F — worker card month grouping — ✅ FIXED.** Worker 2645 over Sep–Nov renders distinct month
  blocks (`payroll-month-2026-09`, `payroll-month-2026-10`, …) with per-month total/paid/balance.
- **G — month quick-select — ✅ FIXED.** A month picker is present on both the overview filter bar
  (`company-payroll-month`, `type=month`) and the worker card (`payroll-card-month`).
- **H — previous-month payment hints + quick-add — ✅ FIXED.** Opening the create-payment dialog
  shows a previous-month payout-line hints section (`payroll-payout-hints`) with individual line
  hints (`payroll-payout-hint-139`) and a quick-add-all control (`payroll-payout-hints-add-all`).

Backend: affected tests green (`PayrollReadModelServiceTest` 8/8, `CompanyPaymentStatusTest` 8/8,
`PayoutLineHintServiceTest` 3/3, `PayrollControllerTest` 7/7); `compileJava/compileTestJava` green.
Frontend: 151 company-payroll tests green; `tsc -b` clean. No new migrations; no new notifications.

Result: E, F, G, H all fixed / 0 failed.

## Round 2 (2026-11-27)

Screen: not yet identified ("salary section" as seen by a WORKER, mobile).

- [x] 1. A worker must see only their own work in the salary section; other workers must not be visible
  - Triage: a WORKER that can read payroll (the role holds `PAYROLL` READ on the affected environment) sees every
    worker. Expected: a WORKER sees only the rows where `worker = current user`, enforced in the backend.
    Layer: backend. Screen not pinned down; the fix covers every payroll read.
  - Fix (as decided by the user): `WorkerPayoutService` overrides `addRequiredQuery()`: for the WORKER role it
    adds the mandatory condition `worker.id = current user` (no extra condition for other roles), and the payout
    list (`GET /api/payroll/payouts`) combines its filter with `addRequiredQuery()`. The other payroll reads are
    narrowed the same way for a WORKER: the company table (`GET /api/payroll/company`) is limited to the
    caller's own row, and the worker card / hints / payout hints / payout suggest return 404 for any other
    worker id. A shared `CallerContext` helper resolves the caller id and role. No schema change, no i18n.
  - Tests: unit tests for the `addRequiredQuery()` override (WORKER: own-only predicate; MANAGER: none) and the
    worker-id guard.
  - _Requirements: FOR-07-06 payroll access (R14)_
  - _Depends on: none_
- [x] V2. Validate Round 2
  - As a WORKER on the reported screen: only the caller's own rows; the API refuses other workers' data.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 (after the screen is confirmed).
- **Wave 2:** V2.

## Round 2 — validation results (2026-11-28)

Local stack (rebuilt backend and frontend), WORKER `info+valera@foremen.eu`, MANAGER `katarzyna@loaders.dev`, SALESMAN `probe.salesman@example.com`. Locally the WORKER role has no `PAYROLL` grant, so READ was granted temporarily for the check and revoked
afterwards.

| Check | WORKER (1249) | MANAGER |
|---|---|---|
| `GET /api/payroll/company` (2026) | only worker 1249 ✅ | 70 workers |
| `GET /api/worker-payouts` | 0 payouts (none of their own) ✅ | 18 payouts, 17 workers |
| `GET /api/payroll/workers/1249/card` | 200 (own) ✅ | 200 |
| `GET /api/payroll/workers/1248/card` | 404 ✅ | 200 |

Tests: `WorkerPriceAndPayrollScopeTest` (addRequiredQuery override, worker-id guard), `PayrollReadModelServiceTest`,
`PayrollControllerTest`, `WorkerPayoutControllerTest` pass. V2 stays open: on dev confirm on the reported screen.

## Dev validation (2026-11-28)

Dev (after deploy of root `d29ccff`, frontend `ba22b13`): test users created through the app (MANAGER 20, WORKER 21, `test+qa2-*@example.com`) on test project 31 (set to ACTIVE for the checks, back to CANCELLED after; both users deactivated). On dev the WORKER role holds `PAYROLL` READ and `WORK_CATALOG` READ, but not `WORK_PRICES` or `ESTIMATE`.

| Check | WORKER 21 | MANAGER 20 |
|---|---|---|
| `GET /api/payroll/company` (2026) | only worker 21 ✅ | 6 workers |
| `GET /api/worker-payouts` | 0 (none of their own) ✅ | 1 payout (worker 9) |
| card of worker 6 | 404 ✅ | 200 |
| card of worker 21 | 200 (own) ✅ | 200 |
| Page `/company/payroll` (browser) | only the row "QA2 WORKER" ✅ | — |

Cause confirmed: on dev the WORKER role holds `PAYROLL` READ, so before the fix the page listed every worker.

## Round 3 (2026-11-30)

Screens:
- `http://localhost:3000/company/payroll`
- `http://localhost:3000/company/payroll/23914?from=2026-11-01&to=2026-11-30`

- [x] 1. Filter the worker list: all, only active, only unpaid, only paid
  - Triage: observed — `PayrollFilterBar` filters by period and worker only. The table lists every WORKER. Expected — four modes. **All** keeps today's list. **Only active** keeps workers who have a room assignment (`project_schedule_assignments`, or a category bar when the schedule is not adopted yet) whose planned window overlaps the selected period. **Only unpaid** is active and not settled (outstanding balance in the period). **Only paid** is workers settled for the period. Layer: both. Suspect: `PayrollReadModelService`, `PayrollFilterBar.tsx`, `CompanyPayrollPage.tsx`.
  - _Requirements: FOR-07-06 R10, R15_
  - _Depends on: none_
- [x] 2. A cash payout asks which cash account to use
  - Triage: observed — `CreatePayoutDialog` picks `BANK_TRANSFER` or `CASH`, and `PayoutCashHook` writes the cash entry to the default cash account of the currency. Expected — choosing cash shows the existing cash accounts and the payout stores the chosen one; the cash entry uses that account. A bank transfer does not ask. Layer: both. Suspect: `CreatePayoutDialog.tsx`, `WorkerPayoutEntity`, `PayoutCashHook`.
  - _Requirements: FOR-07-06 payout channel; FOR-07-04 cash accounts_
  - _Depends on: none_
- [x] 3. A payments tab lists each payout: date, worker, paid period, and the bank-link status
  - Triage: observed — payouts exist (`WorkerPayoutDto` already carries the period and `ledgerEntries`) but the company page has no list of them. Expected — a tab on `/company/payroll`. A row shows the payout date, the worker, and the paid period. Clicking it opens the existing worker card for that period (`/company/payroll/{workerId}?from=&to=`). A bank transfer shows whether a bank line is linked; cash does not. Layer: both. Suspect: `CompanyPayrollPage.tsx`, payout list read model.
  - _Requirements: FOR-07-06 R15; FOR-07-04 payout ledger links_
  - _Depends on: 1_
- [x] 4. The worker card can edit the worker type and the seniority bonus
  - Triage: observed — those fields are on the admin user form (`users.worker_type_id`, `users.seniority_pct`). The payroll card does not edit them. Expected — on the worker card, edit the same user-level worker type and seniority percent and save them through the user API. This is the company worker, not a per-project membership type. Layer: frontend, reusing the existing user write. Suspect: `WorkerPayrollCard.tsx`.
  - _Requirements: FOR-07-06 R2, R3_
  - _Depends on: none_
- [x] V3. Validate Round 3 in the browser
  - On `/company/payroll`, each filter mode changes the worker list. A cash payout cannot be saved without a cash account, and the cash entry lands on that account. The payments tab opens the worker card for the paid period and shows the bank-link status for a transfer. The worker card saves a new type and seniority percent.
  - _Depends on: 1, 2, 3, 4_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 1, 2, 4 — the list filter, the cash-account choice, and the card edit. Different files.
- **Wave 2:** 3 — the payments tab shares the company page with the filter.
- **Wave 3:** V3 — browser validation.

The seniority percent edited in leaf 4 is what a later report approval snapshots for the margin. That margin change is FOR-06-06 Round 2.

## Round 3 — validation results

Checked on `http://localhost:3000/company/payroll` for November 2026, signed in as the admin.

- Filter: All lists every worker. Only active keeps Foremen Biuro and Valera (their adopted assignments on project 2 overlap November). Only unpaid keeps Foremen Biuro (`NO_ACTIVITY`). Only paid keeps Valera (`FULLY_PAID`) after the cash payout below.
- Cash: choosing Gotówka shows Kasa. Saving without a register stays disabled. Payout 20 (Valera, 1.00 PLN, 2026-11-01–2026-11-30) stored `cash_account_id` 1297. After mark-paid, bank transaction 1014 is −1.00 on account 1297 (`PAYROLL_PAYOUT`).
- Payments tab: columns date, worker, paid period, bank link. Valera shows Gotówka. Existing bank transfers show Niepowiązane. Clicking Valera opens `/company/payroll/1249?from=2026-11-01&to=2026-11-30`.
- Card: the type select and seniority percent save on the user. 21% stored as `0.2100`, then restored to the previous `0.2000`.

Local side effects left in place: cash account 1297 "Kasa glowna" (PLN) and paid payout 20.

## Round 4 (2026-11-30)

Screen: `http://localhost:3000/company/payroll/21039?from=2026-11-01&to=2026-11-30`

- [x] 1. A bank-transfer payout on the worker card can be linked to a bank line, and an existing link is visible
  - Triage: observed — worker 21039 has two `BANK_TRANSFER` payouts (1.00 on 24 Nov, 19.00 on 30 Nov), both `PLANNED`. The row shows the channel and "Oznacz jako wypłaconą" only. `PayoutLedgerLinks` renders nothing until `ledgerEntries` is non-empty, and there is no action that picks a bank line. Expected — from the payout row, choose an unlinked expense bank line and save a `WORKER_PAYOUT` link (the existing link effect marks a planned payout paid). A payout that already has a link shows that line (channel, date, account, amount) and opens `/company/bank-transactions?transactionId=`. Cash payouts already do the second half: payout 20 returns ledger entry 1014. Layer: both. Suspect: `PayrollMonthBlock.tsx`, a payout candidate query next to `BankLedgerQueryService.linkCandidates`, `BankLinkService`.
  - _Requirements: FOR-07-06 payout channel; FOR-07-04 R16.3, R17.1_
  - _Depends on: none_
- [x] V4. Validate Round 4 in the browser
  - On the worker 21039 card, link the 19.00 bank payout to an expense line, confirm the row shows the line and the payout becomes paid. Open a payout that is already linked and confirm the same line is shown.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 4

- **Wave 1:** 1 — the card action and the candidate query.
- **Wave 2:** V4 — browser validation.

## Round 4 — validation results

Checked on `http://localhost:3000/company/payroll/21039?from=2026-11-01&to=2026-11-30`.

- Both bank-transfer rows offered "Powiąż z operacją". The dialog listed unlinked bank expenses around the payout date (Uber, NFLX, and others). A line smaller than the payout (3.00 against 19.00) is refused with `error.bank.link.overAllocated`.
- Linking payout 19 to transaction 996 showed `Bank · 19/11/2026 · Plaid IRA (5555) · 19.00` on the row, the status became "Wypłacona", and the link button hid. The link was then removed so that bank line is unlinked again. Removing a payout link does not reverse payment, so payout 19 stays paid.

## Round 5 (2026-11-30)

Screen: `https://dev.foremen.eu/company/payroll` and the worker card, shown on the client call.

- [x] 1. A benefit the company pays for the worker increases what the worker owes
  - Triage: observed a 5 000 payout and a 200 Multisport line left a balance of −4 800 (the line was treated as earnings, so `balance = previous + earned + additional − paid`). Expected: the company paid the 200 for the worker, so he owes 5 200. The benefit is a deduction, not income. Layer: backend balance (`PayrollMonthDto.balance = previousBalance + total − paid`, `total` includes additional lines) and the line form so a company-paid benefit is entered as money the worker owes. Layer: both.
  - _Requirements: additional lines and the carried balance (FOR-07-06 worker card)_
  - _Depends on: none_
- [x] V5. Validate Round 5 in the browser
  - On a worker with no reported work, record a 5 000 payout and a 200 company-paid Multisport. The balance is −5 200.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 5

- **Wave 1:** 1 — benefit sign in the balance.
- **Wave 2:** V5 — browser validation.

### Round 5 — validation results

Worker card `http://localhost:3000/company/payroll/1249` for November 2026. Before: paid 1.00, balance −1.00. "Opłacone przez firmę" + Multisport 200 saved as −200.00 and the balance became −201.00. The line was then deleted; the balance returned to −1.00.
