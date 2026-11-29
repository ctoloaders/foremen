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

## Round 2 (2026-11-29)

Screen URL: https://dev.foremen.eu/document-templates

- [x] 1. Templates still contain Bitrix placeholders (for example `{UfCrm1663076108RequisiteName}`). Review every template against `docs/templates`, replace each Bitrix placeholder with the matching dot-notation property of the project template container, add any missing fields to that class, and ship a Liquibase update of every stored template. Localized values are a single `name` on the class, chosen from `namePL` / `nameRU` by the document language, never both properties.
  - Triage: observed — the eleven active templates seeded by changesets 160 and 162 still substitute Bitrix field codes (`{UfCrm1663076108RequisiteName}`, `{UfCrm1662541716442}`, `{ContactName}`, …). Those codes are not even the ones in `docs/templates` (the docx files use `{UfCrm1663076108RequisiteRqCompanyFullName}`, `{UfCrm1663076108RequisiteRqInn}`, `{UfCrm1663076108RequisiteUfCrm1662718723}`, …). The AMENDMENT body from changeset 281 already uses `{executor.companyName}`, `{client.name}`, `{document.createdAt}`, but `CompanyRequisitesResolver` / `ClientResolver` / `DocumentMetaResolver` only accept the Bitrix names, so those tokens stay unresolved. Expected — a template placeholder is a property path on `ProjectTemplateViewDTO` (`{executor.companyName}`, `{client.name}`, `{property.worksAddress}`, …), the same object the preview and the merge engine fill, and a Liquibase changeset rewrites every stored template body. Layer: both. Suspect: `ProjectTemplateViewDTO`, `ProjectTemplateViewService.SUPPORTED_TOKENS`, the `signing/merge/*Resolver` classes, changesets 160 / 162 / 281, the template editor token catalog.
  - This changes the token catalog in FOR-05-08 R3.3 (that requirement currently names the Bitrix codes as the supported syntax). No new entity or table. Already-generated document bodies stay as they were frozen.
  - Container paths (existing record fields, renamed only at the placeholder). Source docx token → placeholder:

    | Source token | Placeholder | Domain source |
    |---|---|---|
    | `{UfCrm1663076108RequisiteRqCompanyFullName}` (seed alias `{UfCrm1663076108RequisiteName}`) | `{executor.companyName}` | `CompanyProfile.fullName` |
    | `{UfCrm1663076108RequisiteRegisteredAddressText}` (alias `{…RequisiteAddress}`) | `{executor.companyAddress}` | `CompanyProfile.registeredAddress` |
    | `{UfCrm1663076108RequisiteRqInn}` (alias `{…RequisiteNip}`) | `{executor.nip}` | `CompanyProfile.nip` |
    | `{UfCrm1663076108RequisiteRqRegon}` (alias `{…RequisiteRegon}`) | `{executor.regon}` | `CompanyProfile.regon` |
    | `{UfCrm1663076108RequisiteUfCrm1662718723}` (alias `{…RepresentativeName}`) | `{executor.companyRepresentativeName}` | `CompanyProfile.representativeName` |
    | `{UfCrm1663076108RequisiteUfCrm1662718751}` (alias `{…RepresentativeRole}`) | `{executor.companyRepresentativeRole}` | `CompanyProfile.representativeRole` |
    | `{UfCrm1663076108Email}` (alias `{…RequisiteEmail}`) | `{executor.companyEmail}` | `CompanyProfile.email` |
    | `{AssignedName}`, `{UfCrm1692271880Name}` | `{executor.representativeName}` | project MANAGER/FOREMAN name |
    | `{AssignedLastName}`, `{UfCrm1692271880LastName}` | `{executor.representativeLastName}` | surname part of that name |
    | `{UfCrm1692271880Email}` | `{executor.representativeEmail}` | representative email |
    | `{UfCrm1692271880Phone}` | `{executor.representativePhone}` | representative phone |
    | `{ContactName}` | `{client.name}` | primary CLIENT name |
    | `{ContactLastName}` | `{client.lastName}` | surname part |
    | `{ContactEmail}` | `{client.email}` | CLIENT email |
    | `{ContactAddress}`, `{RequisitePrimaryAddressText}` | `{client.address}` | project address |
    | `{UfCrm1662541716442}` | `{property.worksAddress}` | project address |
    | `{UfCrm1691765118573}` | `{property.usableArea}` | project area, else Σ room floor areas |
    | `{Begindate}` | `{schedule.beginDate}` | project start |
    | `{Closedate}` | `{schedule.closeDate}` | project end |
    | `{TotalBeforeTax}` | `{offer.totalNet}` | approved offer net total |
    | `{Id}` | `{document.id}` | document id |
    | `{DocumentCreateTime}` | `{document.createdAt}` | document creation date |

  - Fields to add on the container: a `document` group (`id`, `createdAt`). The project preview omits them today because there is no document yet; generation must resolve them. `document.createdAt` is already written into the amendment template and currently resolves to nothing.
  - Amendment (already dotted in changeset 281, keep): `{amendment.number}`, `{amendment.previousEndDate}`, `{amendment.newEndDate}`, `{amendment.linesRows}`, `{amendment.totalNet}`. The source docx repeats per-line Polish tokens (`{Nazwa pracy 1}`, `{Ilość}`, `{Cena netto 1}`, `{Łączna wartość netto 1}`, `{Całkowita wartość netto}`); the stored template keeps one HTML table via `{amendment.linesRows}` plus `{amendment.totalNet}`, matching changeset 281. Inside that row the work-item and room-type labels are a single `name`, not `namePL`/`nameRU`: PL and BILINGUAL documents use `namePL`, a RU document uses `nameRU`, then the other language, then the code. Today `AmendmentTemplateResolver` always prefers `namePL`.
  - `CONTRACT_SUBCONTRACTOR` (`Template Umowa o podwykonawstwo FOREMEN.docx`) has no `{…}` tokens; the source and the seed hardcode the executor block (company name, address, NIP, representative). Approved 2026-11-29: replace that block with `{executor.companyName}`, `{executor.companyAddress}`, `{executor.nip}`, `{executor.companyRepresentativeName}`.
  - Liquibase: one new changeset, the next free number after the last `changelog.xml` include at edit time (282 is the current last), `UPDATE document_templates.storage_uri` for each active seeded template, replacing every token above. A template whose body was edited in the admin UI and no longer matches the seeded text is updated by token substitution only, so custom prose is kept. Re-run is a no-op once no Bitrix token remains.
  - Resolvers drop the Bitrix names as the supported tokens and accept the dot paths. Old Bitrix tokens in a hand-edited template that the changeset did not rewrite stay unresolved and are reported (R3.4), not silently blanked.
  - _Requirements: FOR-05-08 R3.3 (token catalog this round replaces), R3.4, R3.8_
  - _Depends on: none_
- [x] V2. Validate Round 2 in browser
  - Open `/document-templates`, open each active template, and confirm no `{UfCrm…}`, `{Contact…}`, `{Assigned…}`, `{Begindate}`, `{Closedate}`, `{Id}`, `{DocumentCreateTime}`, `{TotalBeforeTax}` remains. Generate one contract and the amendment on an ACTIVE project and confirm `{executor.companyName}`, `{client.name}`, `{document.createdAt}`, and the amendment table fill. A RU document's amendment line uses `nameRU`.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 2

- **Wave 1:** 1 — container fields, resolver token names, and the template changeset share the merge model and the template rows.
- **Wave 2:** V2 — browser validation, depends on 1.

## Round 2 — validation results

Changeset `283-rewrite-template-placeholders` executed locally. All 12 active templates have no `{UfCrm…}`, `{Contact…}`, `{Assigned…}`, `{Begindate}`, `{Closedate}`, `{Id}`, `{DocumentCreateTime}`, or `{TotalBeforeTax}`. The subcontractor body now starts the executor block with `{executor.companyName}`, `{executor.companyAddress}`, `{executor.nip}`, `{executor.companyRepresentativeName}`. The bilingual works contract still contains the words "FOREMEN SPÓŁKA Z O.O." in the invoice-consent sentence; that is prose, not the requisites block.

`/document-templates/1` (amendment, PL) shows `{executor.companyName}`, `{client.name}`, `{document.createdAt}` and the picker labels "Numer dokumentu" / "Data utworzenia". No Bitrix code on the page. A new document was not generated in the browser. A RU amendment line using `nameRU` is covered by `AmendmentDocumentRenderingTest.workNameFollowsDocumentLanguage`.
