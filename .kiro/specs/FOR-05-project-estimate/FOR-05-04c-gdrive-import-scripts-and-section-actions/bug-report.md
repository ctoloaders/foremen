# Bug report: FOR-05-04c-gdrive-import-scripts-and-section-actions

Screen URL: https://dev.foremen.eu/projects/32/positionApprovals (project workspace tab bar)

## Round 1 (2026-12-16)

Source: Foremen DevTools report, session item 15.

- [x] 15. The Google Drive import tab: correct i18n label; shown only for an imported project; never shown to the client (item 15)
  - Triage: observed, the tab label renders the raw key `workspace.tab.gdriveImport` (the key is missing under `workspace.tab` in `pl.json` / `ru.json`; the only "Import z Google Drive" string sits under another block). The tab is listed for every project (it requires only `PROJECTS` READ), so a project that was never imported shows it and calls `GET /api/projects/32/import/gdrive/current` (404 `error.gdriveImport.notFound` on every open). A CLIENT also holds `PROJECTS` READ, so the client sees the tab.
  - Expected: (a) label "Import z Google Drive" / "Импорт из Google Drive" under `workspace.tab.gdriveImport`; (b) the tab is shown only when the project was imported (`projects.source_file_id` is set by the import, FOR-05-04c R11.1); (c) the tab is never shown to the CLIENT role.
  - Layer: both. Backend: expose an `imported` flag (source file present) on the project read DTO. Frontend: `project-workspace/workspaceTabs.ts` gets a per-tab visibility predicate (project + role) used by `resolveWorkspaceTabs`; the gdrive tab uses `project.imported && role !== CLIENT`; PL + RU keys; property tests of the tab resolver updated. Open question: should staff be able to start a first import from this tab on a project that was created by hand? Today the import of a new project starts elsewhere; default is "no, hide the tab".
  - _Requirements: FOR-05-04c R11 (import provenance), FOR-05-01 workspace tabs_
  - _Depends on: none_
- [~] V1. Validate Round 1 in the browser
  - Imported project: tab visible with the PL label; hand-made project (32): no tab and no `import/gdrive/current` call; CLIENT login: no tab.
  - _Depends on: 15_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 15.
- **Wave 2:** V1.

Note: the recorded 401s (`/api/auth/me`, planner) are an expired session, not part of this item.

## Round 1 — fixes and validation (2026-12-16)

- #15: `ProjectReadDto.imported` (true when `projects.source_file_id` is set; always false for a CLIENT caller) — `ProjectServiceProjectionTest` covers staff / client / not imported. `WorkspaceTab.visibleFor` added; the gdrive tab uses `project.imported === true`. `workspace.tab.gdriveImport` added in PL ("Import z Google Drive") and RU ("Импорт из Google Drive"). Tab resolver property test extended with the `imported` flag.
- Browser (local, ADMIN): project 1096 marked imported for the check → tab "Import z Google Drive" shown; project 2 (not imported) → no tab. Test marker reverted afterwards.
- V1 `[~]`: the CLIENT view was not checked in the browser (no client password locally); covered by the unit test (the server returns `imported=false` to a client).
- Not changed: the import banner still asks `GET .../import/gdrive/current` on every project page (the 404 means "no import" and is handled as such).
