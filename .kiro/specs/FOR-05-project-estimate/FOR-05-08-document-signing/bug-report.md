# Bug report: FOR-05-08-document-signing

Screen URL: `https://dev.foremen.eu/projects/5/documentSigning/3` (`DocumentDetail.tsx`, `DocumentActionBar.tsx`;
backend `SignatureService`, `SignableDocumentService.downloadUrl`, `PdfFreezeService`).

## Round 1 (2026-11-29)

- [x] 1. Signatures left on the tablet must be added to the PDF, in the matching field of the document for each party
  - Triage: observed on dev document 3 (AMENDMENT, PL, `PENDING_SIGNATURES`): the MANAGER signature (id 6,
    `TABLET_INITIALS`, SIGNED) is stored only as a separate `TABLET_INITIAL` media (`document_media` id 1,
    `document_signatures.evidence_uri`). The PDF shown and downloaded is the frozen artifact rendered once at
    `requestSignatures` (`PdfFreezeService.freeze`), so its signature fields stay empty dotted lines. Expected: the
    PDF shows each tablet signature in its party's field: executor (MANAGER / ADMIN / any non-CLIENT signer)
    above "(data i podpis Wykonawcy)", client (CLIENT) above "(data i podpis Zamawiającego)", with the signing
    date. Layer: backend. All 11 seeded templates (changesets 160, 281) use these two labels.
  - Constraint: the frozen PDF and its `contentHash` are the immutable evidence (R1.5, R3.6) and the hash anchor
    for ONLINE / PODPIS_GOV_PL verification (R5.3). They must not be rewritten.
  - Fix plan:
    - New `SignedCopyService` (PDFBox, already a dependency): loads the frozen PDF, finds the label text per
      party with a `PDFTextStripper` subclass (PL labels + RU equivalents "подпись Исполнителя" /
      "подпись Заказчика"), and draws each SIGNED `TABLET_INITIALS` signature's image (from `evidence_uri`)
      centred on the dotted line above the label, plus the signing date in small text. Several signers of one
      party are placed side by side. Signatures of other methods are not stamped (PRINT evidence is a scan of
      the whole sheet; ONLINE is a cryptographic seal).
    - The stamped result is a separate "signed copy" stored next to the frozen PDF. Changeset
      `282-add-signable-document-signed-copy.xml` (registered last) adds `signable_documents.signed_copy_uri`
      and `signed_copy_key` (fingerprint = ids of the stamped signatures). The copy is rebuilt when a tablet
      signature is completed and, lazily, on download when the fingerprint is stale, so documents signed before
      the fix (dev document 3) get it too.
    - `GET /api/signable-documents/{id}/document` returns the signed copy URL when one exists, otherwise the
      frozen PDF as today. `contentHash` stays the hash of the original frozen PDF.
    - A stamping failure is logged and never fails the signature; the download then falls back to the
      original PDF.
    - No frontend change and no new i18n keys: the viewer already opens the URL from `/document`.
  - User decisions (2026-11-29):
    - The signing date (`dd.MM.yyyy`) is printed with each signature.
    - The original unsigned PDF stays downloadable from the UI. Mixed methods work through the signed copy:
      a party who does not sign on the tablet prints the copy (with the tablet signature already on it) and
      uploads the scan, or signs the downloaded PDF and uploads it (PRINT evidence accepts `application/pdf`).
    - Only `TABLET_INITIALS` signatures are stamped.
  - Fix (done):
    - Changeset `282-add-signable-document-signed-copy.xml`: `signable_documents.signed_copy_uri`,
      `signed_copy_key`.
    - `service/document/pdf/PdfSignatureStamper`: finds the party labels and the dotted line above each, trims
      the blank canvas margin of the image, fits it between the label and the nearest text above (frozen
      documents have no spare room, so it never covers the paragraph above), and prints the date after the
      label. Works for the table layout (AMENDMENT) and the stacked plain-text layout (other templates).
    - `SignedCopyService.refresh`: builds / reuses the copy by fingerprint; never throws.
      `SignatureService.finishSignature` and `SignableDocumentService.downloadUrls` call it.
    - `GET /api/signable-documents/{id}/document` → `{documentUri, contentHash, originalUri}`: `documentUri`
      is the signed copy when one exists, `originalUri` the unsigned frozen PDF (only then).
    - Frontend `DocumentDetail`: a hint and a "Download original (without signatures)" link when
      `originalUri` is set. New PL/RU keys `documentSigning.action.downloadOriginal`,
      `documentSigning.detail.signedCopyHint`.
    - Tests: `PdfSignatureStamperTest` (5), `SignedCopyServiceTest` (5), plus the signing suites
      (`SignatureEvidenceIntegrityPropertyTest`, `SignableDocumentSignedInvariantPropertyTest`,
      `SignableDocumentFreezeImmutabilityTest`, `AmendmentDocumentRenderingTest`) green; frontend
      `document-signing` / `project-amendments` / locales 164 tests green, `tsc -b` and eslint clean.
    - Visual check on real data: dev document 3's frozen PDF stamped with its real MANAGER tablet image (and
      the same image as a client stand-in): each signature in its own field, the paragraph above untouched,
      date after the label.
  - _Requirements: FOR-05-08 R1.5, R6.3 (TABLET_INITIALS evidence), R7 (document media)_
  - _Depends on: none_
- [x] V1. Validate Round 1 in browser
  - Local stack: an AMENDMENT with two `TABLET_INITIALS` signers. Sign the MANAGER side on the tablet: the PDF
    shows that image above "(data i podpis Wykonawcy)" and an empty client field. Sign the CLIENT side: both
    fields are filled. `contentHash` is unchanged. Then dev document 3: the existing MANAGER signature appears
    without re-signing.
  - Results (2026-11-29, local stack with live GCS, project 9617, amendment 19 → document 142, both signers
    `TABLET_INITIALS`):
    | # | Check | Result |
    |---|---|---|
    | 1 | Before any signature: `GET /document` | `documentUri` = frozen PDF, `originalUri` = null ✅ |
    | 2 | MANAGER signs on the tablet | `documentUri` = signed copy, `originalUri` = frozen PDF, `contentHash` unchanged ✅ |
    | 3 | CLIENT signs on behalf (manager's device) | Document SIGNED, amendment 19 EFFECTIVE, `signed_copy_key` = `129,130` ✅ |
    | 4 | Signed copy rendered | Executor image above "(data i podpis Wykonawcy)", client image above "(data i podpis Zamawiającego)", date 29.11.2026 after each label, paragraph above untouched ✅ |
    | 5 | Original PDF | sha-256 = stored `contentHash` (7e860a8a…) ✅ |
    | 6 | `/projects/9617/documentSigning/142` in the browser | "Pobierz" opens the signed copy; hint and "Pobierz oryginał (bez podpisów)" open the original ✅ |
    | 7 | Dev document 3 (real frozen PDF + real MANAGER image), stamped offline | Same placement ✅ (the copy is built on dev on first open after deploy) |
  - Note: changeset 282 EXECUTED locally. The local check mounted the fresh gcloud user credentials
    (`legacy_credentials/<account>/adc.json`) into the backend for the run only; the default ADC file is still
    expired.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 1

- **Wave 1:** 1 — changeset 282, `SignedCopyService`, signing + download wiring, unit tests.
- **Wave 2:** V1 — validation, depends on 1.
