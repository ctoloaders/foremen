# Bug report: FOR-05-04-estimate-packages-changes

Screen URL: https://dev.foremen.eu/projects/5/estimate (reproduce locally at `http://localhost:3000/projects/{id}/estimate`).

## Round 1 (2026-11-19)

- [ ] 1. Package application becomes a separate flag on the project; with a package the total is package price per m2 x apartment area + extra works beyond the package at the price list; without a package, price list only
  - **Feature-sized**; moved to `additional-tasks.md` in this folder and executed separately.
  - _Depends on: none_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 (see `additional-tasks.md`).

## Round 2 (2026-11-30)

Screen: the estimate after a package is applied (`/projects/{id}/estimate`). Source: the client call.

- [ ] 1. Applying a package prices only the quantity inside each package limit; the rest is extra work
  - Triage: feature-sized, and the call asked for a separate pass on the package rules. The rule stated on the call is enough to record: the estimate is built first as a full work list; applying a package compares that list with the package. Quantity within the package limit for that work is priced as the package (zł/m²). Quantity above the limit (for example 10 doors when the package includes 5) stays as additional work at the price list and is what the client sees in the annex. This replaces "the package replaces the estimate".
  - _Requirements: package zł/m² versus works outside the package (Round 1)_
  - _Depends on: none_
- [ ] V2. Validate Round 2 in the browser
  - On a project whose estimate has more of a packaged work than the package limit, applying the package prices the limit as the package and leaves the excess as extra work.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — package limit versus excess. Do not start until the limit table from the client is confirmed.
- **Wave 2:** V2 — browser validation.
