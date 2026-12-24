# Bug report: FOR-05-06-packages-margins
Screen URL: https://app.foremen.eu/projects/3 (project page design-stage tab strip and the design selector).

## Round 1 (2026-12-23)
Reported from the client call together with the FOR-06-06 Round 3 item.
- [x] 1. Temporarily disable the "Marża" design tab on the project page
  - Triage: observed, the design `margins` tab is an unconditional entry in `WORKSPACE_TABS` and also appears in the execution-stage design selector (`resolveDesignSelectorTabs`). Expected, hidden everywhere by the same single switch as the execution `marginMatrix` tab. Layer: frontend. Suspect: `features/project-workspace/workspaceTabs.ts`, `resolveDesignSelectorTabs.ts`.
  - Fix plan: set `featureFlag: 'projectMargin'` on `margins` and rely on the shared `isTabEnabled` predicate and `FEATURE_FLAGS.projectMargin` added by FOR-06-06 Round 3 leaf 1. Cross-spec dependency: land after that leaf. Keep `MarginsTab` and the package margin backend untouched.
  - _Requirements: FOR-05-06 (package margins UI)_
  - _Depends on: none within this spec (needs FOR-06-06 Round 3 #1 first)_
- [x] V1. Validate Round 1 in the browser
  - On a DRAFT project and on an execution-stage project: no "Marża" tab in the strip or the selector; `/projects/<id>/margins` opens the default tab; with the flag on, the tab returns.
  - _Depends on: 1_
## Parallel execution plan (waves) - Round 1
- **Wave 1:** 1 - after FOR-06-06 Round 3 #1.
- **Wave 2:** V1.
## Round 1 - validation results (2026-12-24)
- 1: PASS. DRAFT project 11721: no "Marża" tab; `/projects/11721/margins` opens the Rooms tab. ACTIVE project 2: no "Marża" entry in the "Projektowanie" selector.
