# Implementation Plan: FOR-05-14-estimate-rooms-directories

## Tasks

- [ ] 1. Work executor (parent: FOR-05-08-document-signing)
  - [x] 1.1 Backend: entities, changesets, resource seed + ADMIN grant, CRUD, NIP validation, dataset exclusion
    - _Requirements: 1.1, 1.2, 1.3, 1.8_
  - [x] 1.4 Backend: bank account link (normalization, linker on executor and bank account changes), dataset guard check
    - _Requirements: 1.8, 1.9, 1.10_
  - [x] 1.2 Backend: project `workExecutorId`, signing gate, `ProjectPrintDTO` `executor.*` mapping
    - _Requirements: 1.4, 1.5, 1.6, 1.7_
  - [x] 1.3 Frontend: executor directory page, bank accounts, project selector, i18n PL/RU
    - _Requirements: 1.1, 1.4, 1.5_

- [ ] 2. Client data (parent: FOR-05-08-document-signing)
  - [x] 2.1 Backend: `ClientProfile`, changesets with backfill, auto-create, resource seed, own and staff endpoints, audit
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.8, 2.9_
  - [x] 2.2 Backend: `ProjectPrintDTO` `client.*` mapping, signing write-back, notifications (two types)
    - _Requirements: 2.5, 2.6, 2.7_
  - [x] 2.3 Frontend: cabinet page, staff edit form, i18n PL/RU, notification texts
    - _Requirements: 2.3, 2.7_

- [ ] 3. Single room import (parent: FOR-05-02-rooms-autoimport)
  - [x] 3.1 Backend: single-room recognition endpoint reusing the import pipeline, optional prompt, AI config element
    - _Requirements: 3.2, 3.3, 3.4, 3.6_
  - [x] 3.2 Frontend: "Import room" action and dialog with prompt, i18n PL/RU
    - _Requirements: 3.1, 3.5, 3.6_
  - [x] 3.3 Backend: re-import draft, apply with per-field choice, estimate change preview, whole-plan import adds rooms to the draft after approval
    - _Requirements: 3.7, 3.8, 3.9, 3.10, 3.11_
  - [x] 3.4 Frontend: "Re-import" in the room editor, before/after comparison with per-field choice, confirm flow, i18n PL/RU
    - _Requirements: 3.7, 3.8, 3.9, 3.10_

- [ ] 4. AI mode selection (parent: FOR-05-04-estimate-AI)
  - [x] 4.1 Backend: `AiRunMode` in request, job steps by mode, server-side rooms check
    - _Requirements: 4.3, 4.4, 4.5_
  - [x] 4.2 Frontend: mode selector, disabled estimate-only, i18n PL/RU
    - _Requirements: 4.1, 4.2_

- [ ] 5. Excluded works after room change (parent: FOR-05-03-estimate-core)
  - [x] 5.1 Backend: exclusions table, recalculation skip, change flag
    - _Requirements: 5.1, 5.3, 5.5_
  - [x] 5.2 Frontend: marks, remove and undo in the estimate matrix, i18n PL/RU
    - _Requirements: 5.2, 5.4_

- [ ] 6. Material quantity overrides (parent: FOR-05-05b-list-of-materials)
  - [x] 6.1 Backend: `manualQuantity` flag, change and delete on work-room level (room-wide delete), restore, recalculation skips manual values
    - _Requirements: 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.9, 6.10_
  - [x] 6.2 Frontend: cell dialog (change, delete, restore), confirmation, manual marker, also in estimate, i18n PL/RU
    - _Requirements: 6.1, 6.2, 6.3, 6.6, 6.8_

- [ ] 7. Procurement matching (parent: FOR-07-03-company-procurement)
  - [x] 7.1 Backend: candidates read for company screen, reuse matching save
    - _Requirements: 7.2, 7.3, 7.5_
  - [x] 7.2 Frontend: "Match" action and dialog in the positions table, i18n PL/RU
    - _Requirements: 7.1, 7.3, 7.4_

- [x] 8. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group, MD report template). API scenarios run against the Dockerized app; UI scenarios use the browser engine. Result artifacts are MD reports with tables.
  - _Requirements: 1 to 7_

- [x] 9. Checkpoint: build the stack and run affected tests
  - Run only affected backend test classes and frontend tests; verify migrations applied in the local stack.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "2.1", "3.1", "4.1", "5.1", "6.1", "7.1"] },
    { "id": 1, "tasks": ["1.2", "1.4", "2.2", "3.2", "3.3", "4.2", "5.2", "6.2", "7.2"] },
    { "id": 2, "tasks": ["1.3", "2.3", "3.4"] },
    { "id": 3, "tasks": ["8"] },
    { "id": 4, "tasks": ["9"] }
  ]
}
```
