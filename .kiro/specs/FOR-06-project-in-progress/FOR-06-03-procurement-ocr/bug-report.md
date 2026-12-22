# Bug report: FOR-06-03-procurement-ocr

Screen URL: https://dev.foremen.eu/projects/35/procurement (document image viewer)

## Round 1 (2026-12-17)

Source: Foremen DevTools report, session items 18 and 19.

Investigation (dev bucket `foremen-dev-media-42938`, read-only listing): project 35 is an imported project; its procurement documents were created by the Drive import (FOR-05-04c, `MaterialsSectionWriter`), which copies the Drive file to `procurement/imported/<job>/<uuid>.pdf` and stores the SAME key as both `raw_object_key` and `processed_object_key`. 117 of the 135 procurement objects are PDFs. The viewer (`DocumentImageViewer.tsx`) renders both renditions with `<img src=...>`, and a browser cannot show a PDF in `<img>`, hence two broken images.

- [~] 18. The original ("raw") document image is broken (item 18)
  - Result: PDF embedded in the viewer, tests pass; local storage cannot sign URLs, check on dev
  - Triage: observed, `procurement-image-raw-image` is a broken `<img>` for a PDF file. Expected, a PDF is shown inline as a PDF (`<object type="application/pdf">` / `<iframe>` with the signed URL) with a working "Pobierz" / "Otwórz w nowej karcie" link as fallback; images (jpg / png / webp) stay `<img>`. The type is taken from the object key extension, sent by the server as `rawContentType` / `processedContentType` on `GET /api/procurement-documents/{id}/images` (the signed URL carries a query string, so the client should not guess from it). Layer: both. Suspect: `ProcurementDocumentController.images`, `ProcurementDocumentImagesResponse`, `ProcurementReadFields`, `project-execution/procurement/components/DocumentImageViewer.tsx`.
  - _Requirements: FOR-06-03 R6.4 (image viewer)_
  - _Depends on: none_
- [~] 19. The processed document image is broken (item 19)
  - Result: processed == raw shown once with a note, tests pass; check on dev
  - Triage: observed, `procurement-image-processed-image` is broken for the same PDF (imported documents have processed = raw). Expected: when the processed key equals the raw key (nothing was processed, the file came from the import), the viewer shows the document once, with a note "Dokument z importu — bez przetwarzania" instead of a second, identical rendition; a real processed rendition (OCR page images) is shown as today, PDF-aware like #18. Layer: both: the images response gets `processedSameAsRaw`; the viewer hides the duplicate. The importer keeps writing both keys (other readers rely on `processed_object_key`); no data change.
  - _Requirements: FOR-06-03 R6.4, FOR-05-04c (imported procurement documents)_
  - _Depends on: 18_
- [ ] V1. Validate Round 1 in the browser
  - An imported PDF document: one inline PDF with the note, no broken image; an uploaded JPG receipt: both renditions as images.
  - _Depends on: 18, 19_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 18.
- **Wave 2:** 19 (same viewer and response).
- **Wave 3:** V1.

Note: the recorded 401 on `import/gdrive/current` is an expired session, not part of these items.
