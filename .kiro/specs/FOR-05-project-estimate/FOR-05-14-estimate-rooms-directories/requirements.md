# Requirements Document

## Introduction

**FOR-05-14-estimate-rooms-directories** bundles seven feature-sized items that came out of the
2026-12-01 bugfix session (project 32 review) and were too large for a bug-report round. Each
requirement extends an existing spec, named in its `Parent spec` line. The bug-report rounds of those
parent specs keep a pointer to this spec.

Scope summary:

1. Work executor directory (parent: FOR-05-08-document-signing)
2. Client data directory (parent: FOR-05-08-document-signing)
3. Import of a single room and re-import of an existing room (parent: FOR-05-02-rooms-autoimport)
4. AI mode selection: rooms only, estimate only, or both (parent: FOR-05-04-estimate-AI)
5. Removal of works that appear after a room change (parent: FOR-05-03-estimate-core)
6. Correction of material quantities on the work and room level (parent: FOR-05-05b-list-of-materials)
7. Matching of procurement positions on the company procurement screen (parent: FOR-07-03-company-procurement)

### Internationalization (confirmed)

- No new backend entity has fields with RU/PL variants. Work executor name and address, and all client
  data fields, are single-value legal data and are not translated.
- All new user-facing UI text (labels, buttons, placeholders, errors, menu items) needs keys in both
  `foremen-frontend/src/locales/pl.json` and `ru.json`. Hard-coded UI text is not allowed.

### Notifications (confirmed)

This spec only emits notifications through the generic notification service. It does not implement
delivery.

| Type (i18n key) | Recipient | Trigger | Deep link |
|---|---|---|---|
| `notification.clientData.filled` | Project manager(s) of every project of the client | The client saves their own client data | Project workspace of the client's project |
| `notification.clientData.filledByStaff` | The client user | A manager, sales person or admin saves the client's data | Client cabinet data page |

Requirements 1 and 3 to 7 emit no notifications: they edit data without changing a project status.

## Glossary

- **Work executor**: the legal entity that performs the works and is a party to the contract.
- **Client data**: legal and contact data of a client user used in contract documents.
- **ProjectPrintDTO**: the backend object that supplies values to document templates.
- **Placeholder / merge token**: a template field such as `executor.name` or `client.name`.

## Requirements

### Requirement 1: Work executor directory

**Parent spec:** FOR-05-08-document-signing

**User Story:** As a manager, I want a directory of work executors that I can link to a project before
contract signing, so that the executor's details appear in the contract documents.

#### Acceptance Criteria

1. THE system SHALL provide a managed entity `WorkExecutor` with: legal entity name, display name, NIP, address, and one or more bank accounts (account number, bank name, currency, default flag).
2. THE system SHALL expose CRUD for work executors through the admin panel and API, guarded by a new resource `WORK_EXECUTORS` following the entity-creation checklist (seed changeset, ADMIN grant, `@PermissionResource`).
3. THE system SHALL validate NIP format (10 digits, checksum) and that a bank account number is not empty; IBAN-style values SHALL be stored as entered after whitespace normalization.
4. THE project SHALL hold an optional reference to exactly one work executor, selectable on the project before contract signing.
   > Amended (bugfix round 2 and FOR-11-06b): only an ADMIN links, changes or clears the executor. Changing it clears the project payee account; an executor with exactly one bank account selects it automatically.
5. WHILE the project has no work executor, THE document signing tab SHALL show that the executor is required and SHALL block moving a contract document to signing.
6. WHEN a document is merged, THE system SHALL read executor values for `executor.*` tokens from the project's linked work executor through `ProjectPrintDTO`.
7. WHEN the executor is changed after documents were frozen, THE system SHALL NOT change frozen documents.
8. THE dashboard dataset coverage SHALL list `WORK_EXECUTORS` as a reference directory in the exclusion list with a one-line justification, and bank account numbers SHALL NOT be exposed by any dataset. The stored link to a bank account (criterion 9) SHALL NOT be exposed by any dataset either; `SensitiveFieldGuardTest` SHALL cover it. The existing `BANK_ACCOUNTS` dataset already omits IBAN and account number and SHALL stay that way.
9. THE system SHALL link an executor bank account to a bank-integration account (`BankAccountEntity`, FOR-07-04 / FOR-07-04a) by storing a reference. The link is made when the normalized number of the executor account equals the normalized `iban` or `accountNumber` of an integration account. Normalization: remove all whitespace and the leading country prefix (for example `PL`). WHEN several integration accounts match, THE system SHALL link the first one found; there is no manual choice.
10. THE system SHALL recompute the link when an executor account number changes, when an integration account is created or its number changes, and when integration accounts are synchronized. WHEN no integration account matches, THE link SHALL be empty. THE executor form SHALL show the linked bank account (name, bank) read-only, and the bank account screen SHALL show the linked executor.

### Requirement 2: Client data directory

**Parent spec:** FOR-05-08-document-signing

**User Story:** As a client, I want to keep my legal and contact data in my cabinet, and as staff I want
to fill it on the client's behalf, so that contract documents are prefilled.

#### Acceptance Criteria

1. THE system SHALL keep exactly one `ClientProfile` per user with the CLIENT role, created automatically when the user is created or receives the role.
2. THE client profile SHALL hold: full name or company name, client type (person or company), NIP (company only), address, phone, and e-mail for documents.
3. THE client SHALL view and edit their own profile in their cabinet. A MANAGER, SALES and ADMIN user SHALL view and edit the profile of any client they can access.
4. THE system SHALL expose the profile through a new resource `CLIENT_PROFILES` following the entity-creation checklist. A client SHALL only reach their own profile.
5. WHEN a document is merged, THE system SHALL read client values for `client.*` tokens from the profile of the project's client through `ProjectPrintDTO`.
6. WHEN missing client values are entered during document signing, THE system SHALL write them back to the client's profile.
7. WHEN the client saves their profile, THE system SHALL emit `notification.clientData.filled` to the manager(s) of the client's projects. WHEN staff saves it, THE system SHALL emit `notification.clientData.filledByStaff` to the client. Both carry a deep link.
8. THE client profile fields (phone, e-mail, NIP, address) SHALL NOT be exposed through dashboard datasets or the AI assistant.
9. THE audit log SHALL record profile changes.

### Requirement 3: Import of a single room and re-import of an existing room

**Parent spec:** FOR-05-02-rooms-autoimport

**User Story:** As an estimator, I want to import one room from a plan or a crop, and to re-import an
existing room from inside the room editor, so that I do not have to re-import the whole plan.

#### Acceptance Criteria

1. THE rooms screen SHALL offer an "Import room" action next to the whole-plan import.
2. WHEN the user uploads an image or PDF page (or picks a region of an already uploaded plan), THE system SHALL recognize exactly one room from it and create it in the project.
3. IF the recognition finds no room or more than one, THEN THE system SHALL show a message and SHALL NOT create rooms.
4. THE created room SHALL carry the same media (source crop) and dimension fields as a room created by whole-plan import.
5. THE action SHALL be available only to users who can create rooms in the project.
6. THE single-room import dialog SHALL accept an optional free-text prompt, which THE system SHALL append to the recognition instruction. THE prompt SHALL be limited only by the model's input limits. The base instruction SHALL stay in `AiRuntimeConfig`, and the prompt field SHALL be a new element of the system AI config (AI settings screen), not a hard-coded text. The whole-plan import already has a prompt and is not changed.
7. THE room editor SHALL offer a "Re-import" action that runs recognition for the existing room from its source plan or from a newly uploaded file, with the same optional prompt.
8. WHEN re-import finishes, THE system SHALL keep the result as a pending draft and SHALL show a before/after comparison of all recognized fields and the geometry. THE user SHALL choose, per field and for the geometry, whether to keep the current value or take the new one.
9. THE existing room SHALL change only after the user explicitly confirms saving. WHEN the user cancels, THE pending draft SHALL be discarded and the room SHALL stay unchanged.
10. WHEN the user confirms a re-import, THE system SHALL show the resulting estimate changes (the same flow as requirement 5) before the save is applied, and the new dimensions SHALL influence the estimate as in any room save.
11. WHEN the whole-plan import (rooms screen) creates new rooms, THE system SHALL add them to the draft after the user's approval, and the new dimensions SHALL influence the estimate through the normal save process.

### Requirement 4: AI mode selection

**Parent spec:** FOR-05-04-estimate-AI

**User Story:** As an estimator, I want to choose what the AI does, so that I can import only rooms,
build only the estimate, or do both.

#### Acceptance Criteria

1. THE AI start dialog SHALL offer three modes: rooms import only, estimate only, rooms import and estimate.
2. WHILE the project has no rooms, THE "estimate only" mode SHALL be disabled with an explanation.
3. THE job request SHALL carry the selected mode, and THE job service SHALL run only the steps of that mode.
4. THE model and instruction of each AI step SHALL come from `AiRuntimeConfig` as required by the AI feature config rule; no new hard-coded prompt SHALL be added.
5. WHEN the mode is not given (older clients), THE system SHALL behave as "rooms import and estimate" as before.

### Requirement 5: Removal of works that appear after a room change

**Parent spec:** FOR-05-03-estimate-core

**User Story:** As an estimator, I want to review works that were added to the estimate because rooms
changed and remove the ones I do not need.

#### Acceptance Criteria

1. WHEN a room change adds works or quantities to the estimate, THE system SHALL mark the affected estimate lines as "changed by room update".
2. THE estimate tab SHALL show these marks and offer removal of a single work for a room, or of the whole line.
3. WHEN a work is removed this way, THE system SHALL store the exclusion, and later room changes SHALL NOT re-add that work for that room.
4. THE user SHALL be able to undo an exclusion.
5. THE exclusions SHALL be visible in the estimate audit trail.

### Requirement 6: Correction of material quantities

**Parent spec:** FOR-05-05b-list-of-materials

**User Story:** As an estimator, I want to correct material quantities, for example remove an item from a
room, so that the list matches reality.

#### Acceptance Criteria

1. WHEN the estimator clicks a material cell on the materials tab, THE system SHALL let them change the quantity or delete the material.
2. WHEN the estimator selects a whole room for a material, THE deletion SHALL remove that material from every work in that room that contains it. WHEN a single cell is selected, THE deletion SHALL affect only that work and room.
3. THE change SHALL be applied only after the estimator confirms it in a dialog. THE actor SHALL have the permission to edit the estimate; no other approver is required.
4. WHEN confirmed, THE system SHALL apply the change on the work item and room level (the estimate line's material for that room) by changing the quantity or removing the material. THE system SHALL NOT keep a separate override table, and no state SHALL be kept in the browser.
5. WHEN a quantity is changed, THE system SHALL set a "manual value" flag on that material of that work and room. Estimate recalculation SHALL NOT overwrite a value with this flag.
6. THE user SHALL be able to restore a deleted material and edit its quantity, both in the materials table and in the estimate.
7. THE user SHALL be able to clear the manual flag, which returns the value to the calculated one at the next recalculation.
8. THE materials list and totals SHALL be computed from the updated work item and room data, and rows with a manual value SHALL be visibly marked.
9. THE quantity SHALL be a non-negative number in the material's unit.
10. Exclusions in requirement 5 and manual values here SHALL survive recalculation in the same way.

### Requirement 7: Matching of procurement positions on the company procurement screen

**Parent spec:** FOR-07-03-company-procurement

**User Story:** As a purchaser, I want to match a procurement position to a purchase-plan material or to
a work or work group on the same screen.

#### Acceptance Criteria

1. THE positions table on `/company/procurement` SHALL offer an inline "Match" action per position.
2. THE match dialog SHALL let the user choose either a purchase-plan material of the position's project or a work or work group of that project.
3. WHEN the user confirms, THE system SHALL save the match through the existing matching API (or a new one if none exists) and the row SHALL show the result without leaving the screen.
4. THE user SHALL be able to change or clear an existing match.
5. THE action SHALL be guarded by the same permissions as matching on the project procurement screen.
