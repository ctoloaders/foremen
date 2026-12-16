# Bug report: FOR-02-06t-table-template

Screen URL: https://dev.foremen.eu/measurement-units (any screen built on the shared `DataTable`)

## Round 1 (2026-12-16)

Source: Foremen DevTools report, session item 16.

- [x] 16. A shared "Refresh" control for all tables: reloads only the table content with the current filters, sort and page (item 16)
  - Triage: observed, the table toolbar (search, active filter count, "clear all") has no refresh; the only way to reload is a page reload, which also resets the screen. Expected, a refresh icon button (lucide `RefreshCw`, spinning while fetching, tooltip "Odśwież") in the shared toolbar of every `DataTable`; a click refetches the current query (the query key already holds search, filters, sort, page and size), so nothing is reset. Disabled while a fetch is running.
  - Layer: frontend. Suspect: `components/data-table/DataTableToolbar.tsx` (button), `DataTable.tsx` (pass `query.refetch` / `query.isFetching`), `dataTable.*` keys in PL + RU. One change covers all ~35 screens that use `DataTable` (measurement units, users, roles, catalogs, purchases table, ...). Screens with their own tables (the buyer board, the receipt list) are not `DataTable` and are out of scope unless you want them too.
  - _Requirements: FOR-02-06t R1 (toolbar), R9 (state kept)_
  - _Depends on: none_
- [x] V1. Validate Round 1 in the browser
  - On `/measurement-units`: set a filter, sort and page 2, click refresh: one new list request with the same parameters, the view stays on the same filter / sort / page.
  - _Depends on: 16_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 16.
- **Wave 2:** V1.

## Round 1 — fixes and validation (2026-12-16)

- #16: `DataTableToolbar` has a refresh icon button (`RefreshCw`, tooltip / label "Odśwież" / "Обновить", spins and is disabled while fetching); `DataTable` wires it to `query.refetch()`, so search, filters, sort, page and size stay as they are. Every screen built on `DataTable` gets it. Test: `DataTable.test.tsx` checks the refetch uses the same parameters.
- Browser (local, `/measurement-units`): page 2 of 3 ("Wyświetlanie 11-20 z 24"), refresh → still page 2, same range.
