# Implementation Plan: Gdrive import PROJECT section latency and cancel (FOR-05-04d)

## Background

On dev the PROJECT section of a Google Drive import stayed in PARSING for more than 12 minutes while the
job had `cancel_requested = true`. `StatusSignalReader` (FOR-05-04c task 22.1) reads every parse group one
after another, and a failing seeded script makes `ScriptCatalogRunner` generate new scripts with the AI
(1-2 minutes each). The cancel flag is never checked inside that loop.

## Tasks

- [x] 1. Status detection without AI and with cancellation
  - [x] 1.1 Detection-only parse path in `StatusSignalReader`
    - Status detection must not trigger AI script generation or the AI re-parse. Use the active catalogue
      scripts only (or the job's cached `ParseOutcome`); a group whose script fails is "not read" (no signal,
      not in `groupsRead`). The writing sections keep the full AI path unchanged.
    - Unit test: a failing seeded script during detection never calls the generator or the AI.
    - _Requirements: 27 (project status detection), 22 (script catalogue)_
  - [x] 1.2 Honour `cancel_requested` in the parse loops
    - Check the job's cancel flag between groups in `StatusSignalReader` and between generation attempts in
      `ScriptCatalogRunner` (and between AI re-parse steps in `SheetParseOrchestrator` when simple). On cancel
      stop promptly and end the section through the existing mechanism, with no new status.
    - Unit test: cancel before or between groups stops the reader and the runner without further generator calls.
    - _Requirements: 8 (job cancellation)_
- [x] 2. Author test-cases.md
  - Create `test-cases.md` in the spec folder following the `.kiro/steering/test-cases.md` standard (feature
    grouping, step-by-step scenarios, repeatability via generator/clean-up, regression group, MD report
    template). API scenarios against the Dockerized app: import start, cancel while the PROJECT section runs,
    detection with a non-matching workbook.
  - _Requirements: 1.1, 1.2_

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1"] },
    { "id": 1, "tasks": ["1.2"] },
    { "id": 2, "tasks": ["2"] }
  ]
}
```
