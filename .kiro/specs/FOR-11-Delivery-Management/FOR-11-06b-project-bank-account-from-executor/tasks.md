# Implementation Plan: FOR-11-06b — Project bank account resolved from the work executor

## Overview

Mini-spec (tasks only). It amends FOR-11-06 (R4, the project payee bank account) and FOR-05-14 (R1.4, who may
link a work executor). The project keeps its bank account in the project profile (`projects.bank_account`), so
every existing reader (client payments, proformas, documents, bank ledger) is unchanged. What changes is how the
value gets there:

1. The account is no longer typed by hand. It is picked from the bank accounts of the project's work executor.
2. A work executor must be chosen first. Without one no account can be set.
3. When the executor has exactly one account it is selected automatically. When it has several, the user must
   choose one explicitly. Nothing is guessed.
4. Only an ADMIN may change the work executor or re-select the account. Everyone else sees both read-only.

Implementation language: Java (backend, Spring Boot) and TypeScript / React (frontend).

- **Reuse:** `ProjectBankAccountService`, `ProjectWorkExecutorService`, `ProjectController`
  (`PUT /{id}/bank-account`, `PUT /{id}/work-executor`), `WorkExecutorBankAccountEntity`, `IbanValidator`,
  `BankLedgerAudit`, frontend `features/projects` (`ProjectFormSheet.tsx`, `iban.ts`).
- **Spans two git repos:** backend, specs and infrastructure commit from the workspace root; all
  `foremen-frontend/` changes commit from inside `foremen-frontend/` (set the tool `cwd` to `foremen-frontend`).
  Stage specific files, never force-push, commit only when asked. Check `git status` in both repos before
  reporting done.
- **Migration:** changeset **396**, registered last in `changelog.xml`. Take the next free number at edit time.
  Never edit an applied changeset.
- **Test-run policy (workspace rule):** run only the affected classes with `--tests`, redirect output to a temp
  log, read the JUnit XML. Never run the full suite unless asked. Example:
  `./gradlew test --tests "com.foremen.service.ProjectBankAccountServiceTest" > /tmp/for-11-06b-test.log 2>&1; echo "EXIT=$?"`.
- **Notifications:** none. The feature changes who may edit two project fields and how one is chosen; it emits
  no user-facing notification.
- **i18n:** no new persisted field needs RU/PL variants (account number and bank name are stored as entered).
  Only UI texts and error messages need keys in `pl.json` / `ru.json` (task 2.3) and the backend message
  bundles (task 1.6).
- **Spec language:** English. Test cases (task 4) are written in Russian per the workspace standard.

## Tasks

- [x] 1. Backend

  - [x] 1.1 Migration: link the project to the chosen executor account
    - Changeset `396-add-project-executor-bank-account.xml`: add `projects.work_executor_bank_account_id`
      (BIGINT, nullable, FK to the executor bank account table, `ON DELETE SET NULL`), guarded with
      `columnExists` and `MARK_RAN`. Register it last in `changelog.xml`.
    - Data step (SQL in the same changeset): for every project that has both `work_executor_id` and
      `bank_account`, set the new column to the executor account whose normalized number equals the project's
      normalized `bank_account` (strip whitespace and the leading country prefix, as FOR-05-14 R1.9 does).
      Projects with no match keep the text value and a null link (shown as "legacy account, re-select" in the
      UI). Projects with an account but no executor are left unchanged. The step must be idempotent.
    - _Depends on: none_

  - [x] 1.2 Entity and read model
    - `ProjectEntity`: add the nullable association `workExecutorBankAccount`. `bank_account` stays and always
      holds the normalized IBAN of the selected account (or the legacy text until re-selected).
    - Project read DTO: add `workExecutorBankAccountId`, `bankAccountResolved` (true when the link is set), and
      `executorBankAccounts` (id, masked number, bank name, currency, default flag) of the project's executor,
      so the form needs no second call. Account numbers follow the existing visibility rules of the project
      read model.
    - Keep `SensitiveFieldGuardTest` green: no dataset may expose the new link or the account list.
    - _Depends on: 1.1_

  - [x] 1.3 Service: choose the account from the executor
    - Rework `ProjectBankAccountService.set` to take `workExecutorBankAccountId` (nullable to clear).
      Rules, in this order:
      1. Project missing: 404.
      2. Caller is not ADMIN: 403 `error.project.bankAccount.forbidden` (the ACTIVE-MANAGER path is removed).
      3. Account id given and the project has no work executor: 409 `error.project.bankAccount.executorRequired`.
      4. Account id given and it does not belong to the project's executor: 400
         `error.project.bankAccount.notOfExecutor`.
      5. Otherwise store the link and copy the account's normalized number into `projects.bank_account`.
      6. `null` clears both the link and `bank_account`.
    - Write one audit row per change with the account masked to its last four characters (as today).
    - _Depends on: 1.2_

  - [x] 1.4 Service: executor change is ADMIN-only and resets the account
    - `ProjectWorkExecutorService`: only ADMIN may link, change, or clear the executor (403
      `error.project.workExecutor.forbidden` for everyone else, including a project MANAGER). This amends
      FOR-05-14 R1.4.
    - On every executor change, clear the account link and `bank_account`. Then, when the new executor has
      exactly one bank account, select it automatically (same copy as task 1.3). When it has several or none,
      leave the account empty; the project then has `bankAccountResolved = false` until an ADMIN chooses.
    - Clearing the executor clears the account too.
    - _Depends on: 1.3_

  - [x] 1.5 Keep the project value in sync with the executor's accounts
    - When an executor bank account number is edited, the projects linked to it get the new normalized number in
      `projects.bank_account`. When a linked account is deleted, the FK sets the link to null and the service
      clears `bank_account`, so a payee that no longer exists is never printed on a document. Both changes write
      the audit row of task 1.3.
    - _Depends on: 1.3_

  - [x] 1.6 Controller, error codes and messages
    - `PUT /api/projects/{id}/bank-account`: body `{ workExecutorBankAccountId }` (replaces the free-text IBAN
      body). `PROJECTS` UPDATE plus the service check. Return `{ projectId, bankAccount,
      workExecutorBankAccountId }`.
    - Error codes with PL and RU text in `messages.properties` / `messages_ru.properties`:
      `error.project.bankAccount.executorRequired`, `error.project.bankAccount.notOfExecutor`; the existing
      `error.project.bankAccount.forbidden` and `error.project.workExecutor.forbidden` texts change to say that
      only an administrator may do this.
    - Update the OpenAPI toolset file if it lists the old body.
    - _Depends on: 1.3_

  - [x]* 1.7 Backend tests
    - `ProjectBankAccountServiceTest`: ADMIN sets an account of the executor; a MANAGER gets 403; no executor
      gives 409; an account of another executor gives 400; clearing works; the audit row is masked.
    - `ProjectWorkExecutorServiceTest`: a MANAGER gets 403; changing the executor clears the account; an
      executor with one account auto-selects it; with several leaves it empty; clearing the executor clears the
      account.
    - Executor account edit and delete keep `projects.bank_account` in sync (task 1.5).
    - A Testcontainers or SQL test of the data step in changeset 396: a matching number is linked, a non-matching
      one keeps the text with a null link, re-running changes nothing.
    - Run only these classes (workspace test rule).
    - _Depends on: 1.4, 1.5, 1.6_

- [x] 2. Frontend (`foremen-frontend/`)

  - [x] 2.1 Types and API
    - `features/projects/types`: add `workExecutorBankAccountId`, `bankAccountResolved`, `executorBankAccounts`.
    - API and mutation hook: `PUT /api/projects/{id}/bank-account` with `{ workExecutorBankAccountId }`; the
      executor mutation invalidates the project query so the account state refreshes after an executor change.
    - _Depends on: 1.6_

  - [x] 2.2 Project edit sheet
    - `ProjectFormSheet.tsx`: remove the free-text IBAN input. Show, in order, the work executor and the bank
      account.
    - Executor: a select for an ADMIN; for everyone else a read-only value.
    - Bank account: a select listing the executor's accounts (masked number, bank, currency, default marker).
      Disabled with the hint "choose the executor first" while no executor is set. With one account the value is
      filled automatically and shown read-only to a non-admin. With several accounts and none chosen the select
      shows a required placeholder and the sheet marks the project as "account not chosen". For a non-admin the
      field is always read-only. A legacy value that has no link is shown with a "legacy account, re-select"
      note (ADMIN only can fix it).
    - Selecting a different executor asks for confirmation, because the account is cleared.
    - Show the server error texts for the codes of task 1.6.
    - _Depends on: 2.1_

  - [x] 2.3 i18n (`pl.json` and `ru.json`)
    - Keys under `projects.*`, with PL and RU text for each: `workExecutor.label`, `workExecutor.hint`
      (choose the executor first), `bankAccount.label`, `bankAccount.placeholder`, `bankAccount.default`
      (default account marker), `bankAccount.adminOnly` (set by an administrator), `bankAccount.legacy`
      (legacy account, re-select), `bankAccount.notChosen`, `workExecutor.changeConfirm` (the account will be
      cleared), and the error texts of task 1.6.
    - Keep the PL and RU key sets identical (the global key test covers it).
    - _Depends on: 2.1_

  - [x]* 2.4 Frontend tests
    - Account select disabled without an executor; auto-filled with one account; required with several; both
      fields read-only for a non-admin; executor change asks for confirmation; server errors show their text.
    - Run `tsc -b` and only the `features/projects` tests.
    - _Depends on: 2.2, 2.3_

- [x] 3. Align the existing specs
  - Add a short amendment note to FOR-11-06 (R4: the account is chosen from the executor, ADMIN only) and to
    FOR-05-14 (R1.4: only an ADMIN links or changes the executor), pointing to this spec. Do not rewrite their
    requirements beyond the note.
  - _Depends on: none_

- [x] 4. Author test-cases.md
  - Create `test-cases.md` in this spec folder following the `.kiro/steering/test-cases.md` standard (feature
    grouping, step-by-step scenarios, repeatability via generator or clean-up, regression group, MD report
    template). The spec has browser screens, so the scenarios are browser-engine scenarios, with API checks for
    the 403 and 409 cases. Written in Russian. Required scenarios: ADMIN picks executor then account; project
    with one account auto-selects; project with several accounts requires an explicit choice; MANAGER sees both
    read-only and gets 403 on a direct call; changing the executor clears the account; legacy project with an
    unmatched account shows the re-select note; editing an executor account updates the project value.
  - _Depends on: 1.6, 2.2_

- [~] 5. Checkpoint: browser validation
  - Bring up the local stack (`docker compose up -d --build backend frontend`), confirm changeset 396 applied,
    then run the scenarios of task 4 in the browser as ADMIN and as MANAGER. Mark only what was seen working.
  - Status: scenarios TC-01 to TC-04, TC-06, TC-07 and TC-08 were run (API and one browser pass as ADMIN, see
    "Результаты прогона" in `test-cases.md`). TC-05 (MANAGER read-only) was not run in the browser: no MANAGER
    login exists on the local stack; the 403 rule is covered by unit tests. The step stays `[~]` until it is run.
  - _Depends on: 1.7, 2.4, 3, 4_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "3"] },
    { "id": 1, "tasks": ["1.2"] },
    { "id": 2, "tasks": ["1.3"] },
    { "id": 3, "tasks": ["1.4", "1.5", "1.6"] },
    { "id": 4, "tasks": ["1.7", "2.1"] },
    { "id": 5, "tasks": ["2.2", "2.3"] },
    { "id": 6, "tasks": ["2.4", "4"] },
    { "id": 7, "tasks": ["5"] }
  ]
}
```
