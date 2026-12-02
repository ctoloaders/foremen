# Bug report: FOR-05-14-estimate-rooms-directories

Screen URL: https://dev.foremen.eu/work-executors (local: http://localhost:3000/work-executors)

## Round 1 (2026-12-02)

- [~] 1. Work executors: add address verification like in other places
  - Triage: observed the executor form's address is a plain text input (`we-address` in `WorkExecutorFormSheet.tsx`), so any free text is accepted and no place is resolved; expected the same Google Places check as the project form (`GoogleAddressAutocomplete` over `/api/addresses/*`): the user picks a suggestion, and `googlePlaceId`, `formattedAddress`, `latitude`, `longitude` are stored. Layer: both. Suspect: `WorkExecutorFormSheet.tsx`, `work-executor-schema.ts`, `work-executors/types`, `WorkExecutorEntity`, `WorkExecutorService`, the executor DTOs/mapper, a new changeset adding nullable columns `google_place_id`, `formatted_address`, `latitude`, `longitude` to `work_executors`, `GoogleAddressAutocomplete` (reused as is; today it lives und  - Triage: observed the eonents`), pl.json/ru.json for any new text.
  - Propos  - Propos  - Propos  - Propos  - Propos  - Propos  - Propos  - Propos  - Propos  - Propos  s the resolved values; editing  - Propos  - Propos  - Propos  - Propos  - Propos  - Propos  - Propo then "unverified", as in the project form); the backend resolves details from `googlePlaceId` when only the id is sent, like `ProjectService.create`. No block on saving an unverified address, same as projects.
  - _Requirements: 1.1_
  - _Depends on: none_
- [ ] V1. Validate Round 1 in browser
  - Bring up the local stack, open `/work-executors`, create and edit an executor with a suggested address, confirm the place values persist after reload and are cleared after a manual edit.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — single bug (backend changeset + DTOs and frontend form are one change set).
- **Wave 2:** V1 — validation, depends on the fix.

## Round 2 (2026-12-02)

Screen URL: https://dev.foremen.eu/projects/32/documentSigning/12 (document detail, missing fields block)

Root cause: the block shows every unresolved token that is not on the project-writable list as a
disabled "locked" input. After FOR-05-14, `executor.companyName`, `executor.companyAddress` and
`executor.nip` resolve only from the linked work executor, so a project without one shows them
locked. `executor.regon`, `executor.companyEmail` and `executor.companyRepresentativeName/Role`
come from the company profile and are locked too. `client.nip` and `client.phone` are not
writable. The `[[field:...]]` blanks are editable only after the document is sent.

- [x] 2. Work executor carries every `executor.*` contract value
  - Triage: add `regon`, `email`, `representativeName`, `representativeRole` to `WorkExecutor`
    (changeset, entity, DTOs, form, i18n). `CompanyRequisitesResolver` reads all
    `executor.company*`, `executor.nip` and `executor.regon` from the linked executor only, with no
    company-profile fallback (executors can be different legal entities). `executor.representative*` stays
    the project MANAGER/FOREMAN member. Layer: both.
  - _Requirements: 1.1, 1.6_
  - _Depends on: none_
- [x] 3. Client profile carries every `client.*` contract value
  - Triage: add `pesel` and `idDocument` to `ClientProfile` (changeset with backfill from the
    user row, entity, DTO, form, i18n). `ClientResolver` reads the profile first, the user row
    second. Layer: both.
  - _Requirements: 2.2, 2.5_
  - _Depends on: none_
- [x] 4. Missing fields can be filled from the document
  - Triage: `executor.company*`, `executor.nip`, `executor.regon` become writable and go to the
    linked work executor; without one, the block shows the executor selector instead of locked
    inputs. `client.nip`, `client.phone`, `client.pesel`, `client.idDocument` go to the client
    profile. `client.address` stops overwriting the project works address. Executor writes need
    `WORK_EXECUTORS UPDATE`; without it the inputs stay read-only with the reason. Layer: both.
    Suspect: `ProjectTemplateFieldsService`, `project-fields.ts`, `ProjectFieldsForm.tsx`.
  - _Requirements: 1.4, 1.6, 2.5, 2.6_
  - _Depends on: 2, 3_
- [x] 5. Document blanks (`[[field:...]]`) can be filled while the document is a draft
  - Triage: `MissingFormFieldsForm` is editable only in `PENDING_SIGNATURES`. Expected: also in
    `DRAFT`, with the values merged into the PDF on send. Layer: both. Suspect:
    `DocumentDetail.tsx`, `SignableDocumentSe    `DocumentDetail.tsx`,uard    `DocumentDetail.tsx`, `SignableDocumentSe    `Doc none_
- [~] 6. Only ADMIN changes the project's work executor, after a warning
  - Triage: today ADMIN or an active MANAGER of the project can change it. Expected: only ADMIN;
    others see the executor read-only. Before saving a new executor the UI asks for confirmation
    (the contract parties change). Layer: both. Suspect: `ProjectWorkExecutorService.set`,
    `ProjectExecutorSelector.tsx`, pl/ru.
  - _Requirements: 1.4_
  - _Depends on: none_
- [~] V2. Validate Round 2 in browser
  - Local stack: a contract document on a project without an executor and on one with an
    executor; fill executor, client and blank values from the document; confirm the tokens
    resolve and the values land in the executor and the client profile.
  - _Depends on: 2, 3, 4, 5, 6_

## Parallel execution plan (waves) — Round 2

- **Wave 1 (parallel):** 2, 3, 5, 6 — different entities and files; 2 and 3 take separate changesets.
- **Wave 2:** 4 — needs the fields from 2 and 3.
- **Wave 3:** V2

## Round 1 — validation results

- 1 — partly verified. The address field is the Google autocomplete in both forms and saving a
  typed address works. Picking a suggestion was not checked: Google Places is disabled on the
  local stack (`/api/addresses/autocomplete` returns `[]`). Remaining: check a suggestion pick
  on dev.

## Round 2 — validation results

Local stack (changesets 390 and 391 applied), ADMIN, project 2.

- 2 — fixed. Executor form shows REGON, company e-mail, representative and role; values persist
  and resolve in the document body. Also fixed here: the MapStruct mapper stripped spaces from
  every executor string (`stripWhitespace` applied to all properties); it is now `@Named`.
- 3 — fixed. The staff client form shows PESEL and identity document; values persist.
- 4 — fixed. Document 9 without an executor shows the executor selector inside the missing
  fields block; after linking, empty `executor.regon` and `executor.companyRepresentativeRole`
  are editable, saved to the executor, and resolve. Client NIP, phone, PESEL and address saved
  through `PUT /api/projects/2/template-fields` land on the client profile (NIP marks the client
  as a company); the project works address is unchanged.
- 5 — fixed. A new DRAFT "Protokół odbioru" document: `contractDate` and `defectRemovalDays` are
  editable and show in the body after saving. The value written into the PDF at send was not
  checked in the browser.
- 6 — partly verified. As ADMIN, changing the executor opens the confirmation and saves only
  after "Zmień". The non-admin path (read-only selector, 403 from the API) is covered by unit
  tests only; no MANAGER login was available locally.
