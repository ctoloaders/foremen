# Bug report: FOR-02-06a-audit-comparison-view

Screen URL: https://dev.foremen.eu/audit

## Round 1 (2026-12-22)

Screen URL: https://dev.foremen.eu/audit

- [ ] 35. The changes column is collapsed to two rows by default, with a button to expand the whole list (item 35)
  - Triage: observed, the "Wszystkie pola / Pole / Było / Stało się" cell of a row lists every changed field, so one audit row can be very tall. Expected, collapsed by default to the height of two field rows, with a "Pokaż wszystkie (N)" / "Zwiń" toggle button per row (only when there are more than two fields); expanded state is not persisted. Layer: frontend. Suspect: the audit comparison cell in `components/data-table` (`AuditModal` / the audit page column renderer).
  - _Requirements: FOR-02-06a (audit comparison)_
  - _Depends on: none_
- [ ] V1. Validate Round 1 in the browser
  - _Depends on: 35_

## Parallel execution plan (waves) - Round 1

- **Wave 1:** 35.
- **Wave 2:** V1.

Note: the recorded 401s are an expired session and the gdrive 404s are the normal "no import" answer; they are not part of these items.
