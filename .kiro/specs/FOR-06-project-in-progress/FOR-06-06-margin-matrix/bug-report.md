# Bug report: FOR-06-06-margin-matrix

Screen URL: https://dev.foremen.eu/projects/5/marginMatrix

## Round 1 (2026-11-29)

- [x] 1. A purchased material linked to a work group, or to a work group and a work, enters the margin as the receipt net of the receipt VAT, against the client price net of the project VAT
  - Triage: observed — `Linked_Material_Cost` is the sum of `ProcurementLine.lineTotal` for lines matched to a planned material. A line linked only to a work category or a work item is not in that sum, and the receipt total is not reduced by the VAT printed on the receipt. Expected — for such a line, the cost is the receipt amount minus the VAT on that receipt (example: 23 percent). The client sale price is the gross price. Its net is that gross divided by the project's VAT (example: 8 percent). The margin takes the difference of those two nets. Layer: both. Suspect: `Margin` material-cost assembly, the margin overall row.
  - Worked example to confirm at approval: receipt gross 123, receipt VAT 23 percent → cost net 100. Client gross 108, project VAT 8 percent → sale net 100. Margin on that line is sale net minus cost net. The receipt VAT is the rate on the document, not the project rate. Planned-material lines keep the current linked-cost rule unless this example is meant to cover them too.
  - _Requirements: FOR-06-06 R3_
  - _Depends on: none_ (needs the FOR-06-04 work-group link before such a line exists)
- [x] V1. Validate Round 1 in the browser
  - A purchase linked to a work category, with a known receipt VAT and a client gross price, changes the margin overall by sale-net minus receipt-net, using the project VAT for the sale net and the receipt VAT for the cost. The row is visible in the margin explanation, not only inside an indirect-expense bucket.
  - _Depends on: 1_
  - Checked locally: receipt 123 at 23% and client 108 at the project 8% show as "Zakup do grupy robót (marża)" 0.00, which is sale net 100 minus cost net 100.

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — margin math for a work-group purchase. Starts after the FOR-06-04 link is saved.
- **Wave 2:** V1 — browser validation, depends on 1.
