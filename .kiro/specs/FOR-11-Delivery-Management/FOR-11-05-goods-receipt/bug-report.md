# Bug report: FOR-11-05-goods-receipt

Screen URL: http://localhost:3000/deliveries/receipt

## Round 1 (2026-11-16)

Source: e2e run of `foremen-qa-auto/e2e/tests/for11/05-goods-receipt` (82 passed, 2 skipped as bugs,
5 environment skips: image storage token expired). Evidence: `tests/for11/05-goods-receipt/FINDINGS.md`.

- [x] 1. The `?position=` deep link does not open the position history
  - Triage: observed: the card is highlighted, but the "Do odbioru" tab stays active and no history is shown; expected: scroll, highlight and open the history of the position. Layer: frontend. Suspect: `features/goods-receipt/components/GoodsReceiptPage.tsx` (fixed tab, `position` only used for highlight), `PositionReceiptCard.tsx`, `ReceiptHistory` (already takes `positionId`).
  - _Requirements: R10.6_
  - _Depends on: none_
- [x] 2. A server 409 on Save shows only a generic error and the card is not refreshed
  - Triage: observed: "Nie udało się zapisać odbioru. Spróbuj ponownie." and the old ledger; expected: the localized `exceedsInFlight` message and the card reloaded. Layer: frontend. Suspect: `ReceiveSheet.tsx` (`onSave` bare `catch`), `confirmAcceptAll` in `GoodsReceiptPage.tsx`/`AcceptAllDialog.tsx`, `hooks/useReceiptMutations.ts` (invalidate on error).
  - _Requirements: R10.5_
  - _Depends on: 1_ (`GoodsReceiptPage.tsx`)
- [x] V1. Validate Round 1
  - Rebuild, remove `.skip` from the BUG tests, run `npx e2e run tests/for11/05-goods-receipt`.
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1
- **Wave 2:** 2
- **Wave 3:** V1

## Round 1 — fixes and validation results (2026-11-16)

| Bug | Fix | Files |
|-----|-----|-------|
| 1 | The highlighted card shows its "Historia odbioru". A linked position that is not on "Do odbioru" opens the History tab filtered by it, but only when it has receipt events; an unknown id keeps "Do odbioru" (found during validation: the first version switched to an empty history for any unknown id). | `components/GoodsReceiptPage.tsx`, `ToReceiveList.tsx`, `PositionReceiptCard.tsx` |
| 2 | Save / accept-all show the server's localized message (`lib/serverMessage.ts`), queries reload on error too, the sheet uses the refreshed item; when the refreshed data already shows the same local validation message, the server text is not repeated. | `ReceiveSheet.tsx`, `AcceptAllDialog.tsx`, `GoodsReceiptPage.tsx`, `hooks/useReceiptMutations.ts`, `lib/serverMessage.ts` |

Tests: vitest `goods-receipt` (145 tests; new deep-link, unknown-id and server-refusal tests).
Validation: former BUG tests of `tests/for11/05-goods-receipt` unskipped and pass; TC-B4-01 now waits for the
history rows before reading their order. Full `tests/for10 tests/for11` run green. Environment skips remain
(GCS credentials expired: photo upload / PDF).

## Round 2 (2026-12-10)

Screen URL: `http://localhost:3000/deliveries/upcoming` ("Przyjmij dostawę" -> `/deliveries/receipt?position=<id>`).

- [x] 1. Clicking "Przyjmij dostawę" opens an empty page with "wybierz projekt"
  - Triage: observed `DeliveryCard` links to `/deliveries/receipt?position=7373` without a project; the receipt page needs
    a project and shows the project picker with nothing loaded. Expected the receipt screen for that position opens
    directly. Layer: frontend (maybe backend lookup of project by position). Suspect:
    `upcoming-deliveries/DeliveryCard.tsx` (add `project=`), the receipt page's project resolution from `position`.
  - _Requirements: FOR-11-05 receipt screen_
  - _Depends on: none_
- [x] V1. Validate Round 2 in the browser
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1.
- **Wave 2:** V1.

## Round 2 — fixes (2026-12-10)

- #1: `DeliveryCard` links to `/deliveries/receipt?position=<id>&project=<projectId>`; `GoodsReceiptPage` takes
  `?project=` over the working project. `DeliveryCard.receive.test.tsx` updated and green. Not browser-checked yet.

## Round 3 (2026-12-10)

Screen URL: `http://localhost:3000/deliveries/upcoming` → "Przyjmij dostawę" → `/deliveries/receipt?position=<id>&project=<id>`
(Desktop 2021x1146). Follow-up of Round 2 #1 (reported item 8): the link works now.

- [x] 1. Positions to receive must be grouped by transport delivery (shipment), so that "Przyjmij wszystko" opens the
  acceptance window for all positions of that delivery
  - Triage: observed `ToReceiveList` is a flat list of position cards; each card repeats the chips of its shipments
    with an "accept all" button per chip, so the positions of one delivery are scattered and the user cannot see what
    the delivery contains. `AcceptAllDialog` itself already collects every unresolved line of the shipment. Expected:
    the list is grouped by shipment (header: shipment number, carrier / status, ETA, delegated chip, one
    "Przyjmij wszystko" button that opens the dialog with all its lines); positions without a shipment go to a last
    group; a position split over several shipments appears in each of them with that shipment's quantity. The
    deep link from "Upcoming deliveries" opens on the group of that card's shipment (`?shipment=` when the card has
    one, highlight the position). Layer: frontend. Suspect: `goods-receipt/components/ToReceiveList.tsx`,
    `PositionReceiptCard.tsx`, `GoodsReceiptPage.tsx`, `upcoming-deliveries/DeliveryCard.tsx`; PL + RU keys.
  - _Requirements: FOR-11-05 R10 (receipt screen), FOR-11-04 R19 (upcoming deliveries)_
  - _Depends on: none_
- [x] V3. Validate Round 3 in the browser
  - From `/deliveries/upcoming` click "Przyjmij dostawę" on a shipment with 2+ positions → the receipt screen shows
    that shipment as one group; "Przyjmij wszystko" lists every position of it.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 1.
- **Wave 2:** V3.

## Round 3 — fixes and validation (2026-12-10)

- Round 2 #1 confirmed by the reporter ("Teraz działa") and seen again below.
- #1: `groupByShipment` groups the "To receive" list by shipment (open shipments by ETA, then "Bez dostawy
  transportowej"); a split position is repeated in each of its shipments with "W tej dostawie: N". The group header
  carries the shipment number, status, ETA, carrier, delegation chip, "N poz." and the single "Przyjmij wszystko".
  The "Przyjmij dostawę" link of upcoming deliveries adds `&shipment=<id>`, so the page opens filtered to that
  shipment. Tests: `groupByShipment.test.ts` (2), goods-receipt / upcoming-deliveries vitest green.
- ✅ `/deliveries/upcoming` → link `/deliveries/receipt?position=7373&project=2&shipment=1139` → one group "Dostawa
  #1139 · Utworzona · ETA 13.12.2026 · Przewoźnik: DPD · 3 poz." with 3 positions; "Przyjmij wszystko" opened the
  dialog listing all 3 lines (Geberit Duofix, Hagser Beno, wfrew); cancelled without accepting.
- ✅ `/deliveries/receipt?project=2`: groups s977 (1), s978 (1), s1137 (2), s1138 (2), s1139 (3), s1140 (1).

## Round 4 (2026-12-15)

Screen URL: https://dev.foremen.eu/deliveries/receipt?position=47&project=32&shipment=1

- [x] 1. Receiving with "Brak" (missing) must reduce and close the source shipment line, and show was/remaining (item 9)
  - Triage: observed, choosing "Brak" creates the new (replacement) delivery correctly, but the original shipment keeps the same quantity and stays open. Expected, the original line's quantity is reduced by the missing amount and, when nothing is left to receive, the original shipment is closed; only the new delivery stays open. The "was / remaining" figures on `receipt-card-47` are updated accordingly. Layer: both. Suspect: the `MISSING` handling in the goods-receipt service (`GoodsReceiptController` -> accept), shipment line quantities, `PositionReceiptCard.tsx` was/remaining display. Open question: a partly received shipment line: keep it open with the remaining reduced, or close it with the received part only; default is to close the original with the received quantity.
  - _Requirements: FOR-11-05 R10_
  - _Depends on: none_
- [x] V4. Validate Round 4 in the browser
  - _Depends on: 1_

## Parallel execution plan (waves) - Round 4

- **Wave 1:** 1.
- **Wave 2:** V4.

## Round 4 - fixes (2026-12-15)

- #1: a MISSING receipt on a shipment now reduces that shipment line (removed at zero, shipment closed when it has no lines or all lines are resolved). Changeset 424 adds `goods_receipts.line_reduced`; the ledger adds reduced units back to the shipped total so its numbers do not change, and per-line "resolved" sums skip them. Void restores the line. `to-receive` returns `missingQuantity`; the card shows "Było X, zostało Y". Re-delivery keeps the order of the origin shipment.
- API check on local data (project 2, shipment 1138): MISSING 1 of 2 -> line 2 -> 1, re-delivery created, ledger unchanged; MISSING of the rest -> line removed; void -> line back, re-delivery cancelled, ledger consistent. Backend tests for receipts, shipments and approvals green. Browser (`/deliveries/receipt?project=2&shipment=1138`): the card of the reduced line shows "W tej dostawie: 1 szt." and "Było: 2 szt., zostało: 1 szt."; the re-delivery #1141 is a separate group.
- A shipment closed because its last line was resolved stays closed after a void (as before).

## Round 5 (2026-12-16)

Screen URL: https://dev.foremen.eu/deliveries/receipt?position=42&project=32&shipment=5

- [x] 14. See the receipt and all linked deliveries; show the receipt history in the delivery document (item 14)
  - Triage: observed, the history row ("Brak 1 szt. ...", `history-row-6`) is a flat list of events; the linked deliveries (the ones received fine, and the re-delivery planned automatically after a partial receipt) are not shown, and the delivery document (shipment drawer) has no receipt history. Expected: (a) in the receipt history, each event shows its delivery and, for a partial receipt, the automatically planned re-delivery with its status and ETA, both linked; (b) the shipment document lists the full receipt history of that delivery: every operation with kind, quantity, author, date, comment and photos. Layer: both. Backend: the receipt DTO needs `redeliveryShipmentIds` (shipments with `originReceiptId`), the shipment read needs its receipts (the list endpoint already filters by `shipmentId`). Frontend: `goods-receipt/components/ReceiptHistory.tsx`, the shipment drawer in `delivery-chain/components/drawers`. Feature-sized in part (new section in the delivery document); say if you want it split into a spec.
  - _Requirements: FOR-11-05 R9, R10_
  - _Depends on: none_
- [x] V5. Validate Round 5 in the browser
  - _Depends on: 14_

## Parallel execution plan (waves) - Round 5

- **Wave 1:** 14.
- **Wave 2:** V5.

## Round 5 - fixes and validation (2026-12-16)

- #14: `GoodsReceiptDto` carries `shipment` (the delivery of the event) and `redeliveries` (shipments created from it, one batch query `findByOriginReceiptIdIn`). The receipt history shows both as links that open the delivery document. The delivery document (`DeliveryDrawer`) has a "Historia odbioru" section with every event of that delivery (kind, quantity, author, date, comment, photos, voids, re-deliveries). The receipt page mounts the document drawer.
- Browser (local, project 2, position 5233): history rows show "Dostawa #1138 · Doręczona · ETA 10.12.2026" and "Ponowna dostawa (automatyczna) #1142 · Utworzona" (#1143 · Anulowana for the voided one); clicking the delivery opened its document with the receipt history listed.
- Side effect to know: on the receipt page the drawer uses the `shipment` URL parameter, which is also the page's shipment filter, so opening a delivery also filters the list to it.
