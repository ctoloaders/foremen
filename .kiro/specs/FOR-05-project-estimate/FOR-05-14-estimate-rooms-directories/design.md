# Design Document

## Overview

Seven independent changes in one spec. Each section names its parent spec and the main touch points.
Exact class names are confirmed during implementation against the current code.

## 1. Work executor (parent: FOR-05-08-document-signing)

- Entities: `WorkExecutor` (legal name, display name, nip, address) and `WorkExecutorBankAccount`
  (executorId, accountNumber, bankName, currency, isDefault). Liquibase changesets registered last
  in `changelog.xml`, next free numbers.
- `work_executor_bank_accounts.bank_account_id` nullable FK to `BankAccountEntity`, set by a linker:
  normalized number (whitespace and leading country prefix removed) compared with the normalized
  `iban` and `accountNumber`; first match wins. The linker runs on executor account save, and on
  bank account create/update/sync (event listener). Read-only link shown on both screens. No dataset
  exposes the link (verified by `SensitiveFieldGuardTest`); `BANK_ACCOUNTS` dataset already omits IBAN
  and account number.
- `projects.work_executor_id` nullable FK. Project API gets `workExecutorId`.
- Standard CRUD controller/service/DAO/mapper per FOR-01. Resource `WORK_EXECUTORS` via seed changeset
  with ADMIN grant. Not project-scoped (no `getProjectIdPath`). Dataset coverage exclusion entry.
- `ProjectPrintDTO` reads `executor.*` from the linked executor; no executor means tokens stay missing.
- Frontend: admin directory page (list, form, bank accounts sub-table), executor selector on the
  project (document signing tab), required-executor gate before moving a contract to signing.

## 2. Client data (parent: FOR-05-08-document-signing)

- Entity `ClientProfile` (userId unique, clientType, name, nip, address, phone, documentEmail).
  Created by a hook on client user creation or role assignment, plus a backfill changeset for
  existing client users.
- Resource `CLIENT_PROFILES`. Own-profile endpoints `GET/PUT /api/client-profile/me` for CLIENT;
  staff endpoints by user id guarded by permissions and project access.
- `ProjectPrintDTO` reads `client.*` from the profile of the project's client.
- Signing write-back: when missing client values are entered at signing, the service updates the
  profile in the same transaction.
- Notifications are emitted after commit through the generic notification service:
  `notification.clientData.filled` and `notification.clientData.filledByStaff`, both with deep links.
- Sensitive fields are kept out of datasets and the AI assistant (`SensitiveFieldGuardTest`).

## 3. Single room import (parent: FOR-05-02-rooms-autoimport)

- Reuse `RoomsImportPipeline` recognition and `RoomCropper`, with an input of one image or one
  region. Output must contain exactly one room, otherwise the request fails with a message.
- New endpoint next to the whole-plan import. Frontend: "Import room" button and dialog in the rooms tab.
- Optional prompt: new field on the single-room import request, appended to the base instruction read
  through `AiRuntimeConfig.instruction(code, default)`. The prompt is a new element of the system AI
  config (AI settings), limited only by model input limits. Whole-plan import is unchanged.
- Re-import in the editor: recognition result is stored as a pending draft (`room_reimport_drafts`:
  roomId, recognized fields, geometry, createdBy). The editor shows a before/after comparison with a
  per-field and geometry choice. Confirm applies the chosen values and runs the normal room save with
  the estimate-change preview of requirement 5; cancel deletes the draft.
- Whole-plan import: new rooms are added to the draft after approval and affect the estimate through
  the normal save process.

## 4. AI mode (parent: FOR-05-04-estimate-AI)

- Enum `AiRunMode { ROOMS, ESTIMATE, BOTH }` added to the job request DTO, default `BOTH`.
- Job service runs steps by mode; `ESTIMATE` requires at least one room (validated server side).
- Models and instructions via `AiRuntimeConfig`; no new `AiFeatureCode` unless a new Gemini call is added.
- Frontend: mode selector in the AI start dialog; estimate-only disabled without rooms.

## 5. Excluded works after room change (parent: FOR-05-03-estimate-core)

- Table `estimate_line_room_exclusions` (estimateLineId, roomId, createdBy, createdAt).
- The room-to-estimate recalculation skips excluded pairs and flags lines it changed
  (`changedByRoomUpdate`, cleared when the user acknowledges).
- Frontend: marks and a remove/undo action in the estimate matrix.

## 6. Material quantity correction (parent: FOR-05-05b-list-of-materials)

- No override table. A correction is applied directly to the estimate line's material for the room
  (work item x room): change quantity, or remove the material. A whole-room selection removes the
  material from every work of that room that contains it.
- New flag `manualQuantity` on the estimate line material (changeset, next free number). The
  recalculation skips rows with the flag. A "clear manual value" action unsets it.
- Restore of a deleted material and quantity edits are available both in the materials table and in
  the estimate. Nothing is stored in the browser.
- Permission: the same as editing the estimate; confirmation happens in a dialog.
- Frontend: click on a material cell opens the dialog (change quantity, delete, restore), manual-value
  marker.

## 7. Procurement matching (parent: FOR-07-03-company-procurement)

- Reuse the existing matching service of project procurement; add a company-level read of candidates
  (purchase-plan materials and works or groups of the position's project).
- Frontend: "Match" action and dialog in the positions table of `features/company-procurement`.

## i18n

New keys are added to `pl.json` and `ru.json` for every UI element listed in the requirements.
Backend notification types `notification.clientData.filled` and `notification.clientData.filledByStaff`
get titles from i18n keys, following the existing offer-notification pattern.

## Testing

Affected backend classes only (`--tests`), JUnit XML as source of truth. Frontend vitest for touched
components. API and browser scenarios are in `test-cases.md`.
