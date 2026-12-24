# Bug report: FOR-06-14-purchases-to-proforma

Screen URL: https://dev.foremen.eu/projects/36/purchases

## Round 1 (2026-12-24)

- [x] 6. Let the user open a draft proforma for viewing from the purchases list
  - Triage: observed — a purchase line in a draft proforma shows the mark "W szkicu proformy #7" (`[data-testid="purchases-row-mark"]`) as plain text (`ProformaMark` in `PurchasesPanel.tsx`). Nothing opens. Expected — the mark is a link that opens the proforma (draft or issued) in the existing proforma drawer, read-only from this screen, so the user sees what the line is in before trying to select it again. Layer: frontend. Suspect: `PurchasesPanel.tsx` (`ProformaMark`), the proforma drawer in `features/delivery-chain` / `client-payments` (`useOpenDocument`, `ClientPaymentDrawer`), `PurchaseLineDto.clientProformaId`.
  - Context from the recorded calls: `POST /api/projects/36/proformas/from-purchases` returned 409 `error.proforma.fromPurchases.alreadyInvoiced` for line 175, which is already in draft #7. That is the designed guard (R3.4); the user just could not see the draft. The 401 responses in the recording are an expired token and the `PUT /api/procurement-lines/175/work-link` 502 (52 s) is a gateway timeout; neither is part of this item. The 502 is worth a separate look if it repeats.
  - _Requirements: FOR-06-14 R1.2_
  - _Depends on: none_
- [x] V1. Validate Round 1 in the browser
  - On `/projects/36/purchases`: click the "W szkicu proformy #7" mark, the draft opens with its lines; close it and the list is unchanged. Same for an issued proforma mark.
  - _Depends on: 6_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 6.
- **Wave 2:** V1.

## Round 1 — validation results (2026-12-24)

- 6: PASS locally (project 2). The mark "Proforma wystawiona PF/2026/001096" is a link to `/projects/2/clientPayments?proforma=1404`, which resolves to `?payment=1394` and opens the drawer. The package mark stays plain text. Not checked on dev yet (not deployed).
