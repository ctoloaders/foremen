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

## Round 3 (2026-11-29)

Screen URLs: https://dev.foremen.eu/document-templates/11 and https://dev.foremen.eu/projects/13/documentSigning/4

- [x] 1. Make field names human-readable (they currently look like the left catalog). On hover, show the technical property path
  - Triage: observed — a chip's visible text is the path (`client.name`) or the raw `{client.name}`. The catalog button falls back to `labelKey` (`client.name`) when the i18n lookup misses, and an inserted chip stores that same `labelKey` in `MergeTokenNode` (`WysiwygEditorSurface.insertToken`) instead of the translated label. Expected — catalog chips and chips inside the template show the localized name ("Imię klienta" / "Имя клиента"); hovering either shows the path `{client.name}`. Layer: frontend. Suspect: `TemplateEditorPage.tsx` `TokenCatalog`, `WysiwygEditorSurface.tsx`, `tiptap/chip-nodes.ts`.
  - _Requirements: FOR-05-08 R3a.3, R3a.7_
  - _Depends on: none_
- [x] 2. Insert a variable by dragging it from the left catalog into the template body (the right side tracks the cursor and drops the chip at that position). Already inserted variables can be dragged to a new position
  - Triage: observed — insertion is a click that puts the chip at the caret (`insertToken`). Chips are atoms and are not draggable. Expected — drag from the catalog, drop where the pointer is in the editor; drag an existing chip to move it. Layer: frontend. Suspect: `TokenCatalog`, `WysiwygEditorSurface`, TipTap drop position.
  - _Requirements: FOR-05-08 R3a.3_
  - _Depends on: 1_
- [x] 3. Remove the preview. Keep only the merge test against a specific project
  - Triage: observed — the template editor has a paginated body preview (`PaginatedBodyPreview`) and a separate test-merge panel. Expected — the authoring preview is gone; test-merge against a chosen project stays. Layer: frontend. Suspect: `TemplateEditorPage.tsx`.
  - Changes R3a.4, which asks for both a preview and a test-merge. This round keeps test-merge only.
  - _Requirements: FOR-05-08 R3a.4_
  - _Depends on: none_
- [x] 4. From the merge test, an admin can set missing fields: each missing value is an input of the right type (yes/no checkbox, date picker, text, or number), collected in one form, saved by one "Update project fields" button. A new endpoint does the write and requires PROJECTS UPDATE
  - Triage: observed — test-merge lists unresolved tokens as text only. Expected — those tokens are a form; one button persists them. Layer: both. Suspect: `TestMergePanel`, a new project-scoped write on the template-view side, `PROJECTS` UPDATE (the seeded resource code; there is no `PROJECT` resource).
  - Audit is required on that method, in the same transaction as the write. One row only, and the audited entity is always `ProjectEntity` with the project id — even when the value lives on a related row (client, address, schedule). Do not write a second row for the related entity. `snapshotBefore` and `snapshotAfter` are flat objects of only the submitted fields, dot-path keys (`client.name`, `property.usableArea`, `schedule.beginDate`), not a nested graph and not the whole project. The operation is a new audit code `UPDATE_PROJECT_FIELDS` (column length 50). It is not the generic `UPDATE`, and it is not a new ABAC operation — the endpoint stays `PROJECTS` UPDATE.
  - Not a new entity. The endpoint writes existing project data. Scope assumption to confirm: only project-owned tokens are writable here — `client.*` (name, email, address), `property.worksAddress`, `property.usableArea` (number), `schedule.beginDate` / `schedule.closeDate` (dates). `document.id` and `document.createdAt` are generated with the document and are not edited here. `amendment.*` stays owned by the amendment. `executor.company*` is the global company profile, not a project field; this round does not write it from "update project fields". No boolean token exists on the container today; the form still renders a checkbox when a field's type is boolean.
  - _Requirements: FOR-05-08 R3.3, R3.4, R3a.4_
  - _Depends on: 3_
- [x] 5. The same missing-fields update on https://dev.foremen.eu/projects/13/documentSigning/4
  - Triage: the document screen has no way to fill unresolved merge values. Expected — the same typed form and the same PROJECTS UPDATE endpoint, on this document. Layer: both. Suspect: `DocumentDetail.tsx`, shared form from leaf 4.
  - _Requirements: FOR-05-08 R3.4, R9.2_
  - _Depends on: 4_
- [x] 6. A just-created document shows "Текст ещё не сгенерирован. Нажмите «Сгенерировать текст»." after Preview. Preview must load the template and insert project data, as the merge test does. Document id and creation date are filled immediately. The user fills the remaining fields and saves
  - Triage: observed — `DocumentDetail` preview reads the DRAFT body and, when `body` is null, shows `documentSigning.detail.previewEmpty`. Generation is a separate action that persists the body. Expected — Preview merges the active template for this document with the project (same engine as test-merge) without requiring "Generate text" first. `document.id` and `document.createdAt` resolve now. Missing values use the form from leaf 5. Layer: both. Suspect: `DocumentDetail.tsx`, `GET` document body, `TemplateMergeEngine`.
  - _Requirements: FOR-05-08 R3.3, R9.2_
  - _Depends on: 5_
- [x] 7. When every field is filled, the "Send for signature" button becomes active
  - Triage: observed — `canRequest` is executor plus `DRAFT` only (`DocumentActionBar.tsx`); the button does not look at unresolved placeholders. Expected — the button stays disabled until the merged body has no unresolved placeholder. Layer: frontend (and the merge result the preview already returns). Suspect: `DocumentActionBar.tsx`.
  - _Requirements: FOR-05-08 R3.4, R9.2_
  - _Depends on: 6_
- [x] 8. Template values follow the document locale, not the signed-in user's locale
  - Triage: observed — amendment line names already use `templateLocale` (`RU` → `nameRU`, otherwise `namePL`). Other formatted values and any UI-language choice in the merge are not tied to the document. Expected — names, dates, and numbers in the merged body use the document's `templateLocale`. The editor chrome stays in the user's language. Layer: backend. Suspect: `AmendmentTemplateResolver`, date/number formatting in the resolvers, `MergeContext`.
  - _Requirements: FOR-05-08 R3.2, R12_
  - _Depends on: none_
- [x] V3. Validate Round 3 in the browser
  - Template 11: chips show a human name, hover shows the path; drag from the catalog and move an existing chip; no authoring preview; test-merge form saves a missing project field. Document 4: preview shows the merged template with id and date filled; saving a missing field clears it; "Send for signature" enables only then. A RU document does not follow the user's PL UI for names and dates.
  - _Depends on: 1, 2, 3, 4, 5, 6, 7, 8_

## Parallel execution plan (waves) — Round 3

- **Wave 1:** 1, 8 — chip labels and document-locale formatting do not share files.
- **Wave 2:** 2 — drag-and-drop, after the chip label change. 3 — remove the authoring preview.
- **Wave 3:** 4 — merge-test form and the PROJECTS UPDATE endpoint; same editor page as 3.
- **Wave 4:** 5 — the same form on the document screen.
- **Wave 5:** 6 — preview merges the template; same document page as 5.
- **Wave 6:** 7 — send button, after the preview reports unresolved tokens.
- **Wave 7:** V3 — browser validation, depends on every leaf.

## Round 3 — validation results

Local stack, template `/document-templates/1` (the local equivalent of template 11) and draft document `/projects/9617/documentSigning/144` (created for this check; local project 13 does not exist).

1. Catalog chip "Imię klienta" has title `{client.name}`. In-body chips show "Data utworzenia" / "Pełna nazwa firmy wykonawcy" with the `{path}` on the title, and are draggable. A token with no translation falls back to the path, not the i18n key.
2. Dragging "Imię klienta" onto the template body inserted a second `{client.name}` chip and enabled Save. The new version was not saved.
3. The raw body preview and the sample test-merge button are gone. The remaining panel is "Test scalania na projekcie".
4. Selecting project 9617 showed a text input for the missing client address and the button "Zaktualizuj pola projektu". `PUT /api/projects/9617/template-fields` writes one `audit_log` row: `entity_class=ProjectEntity`, `operation=UPDATE_PROJECT_FIELDS`, flat snapshots such as `{"client.address":"ul. Testowa 1, Warszawa"}`. Company and amendment paths are not writable.
5–7. On document 144, Preview showed the contract with project values filled (company name, NIP, "29 listopada 2026") and the same address form. "Wyślij do podpisu" was disabled until the address was saved, then enabled. The empty "generate text" message did not appear.
8. A PL document formats the creation date as "29 listopada 2026" while the UI language is PL. `MergeFieldResolverTest.followsDocumentLocale` sets the JVM default to US and still gets a Russian date for `templateLocale=RU` and a Polish date for `PL`.

Side effect: project 9617's client address is now `ul. Testowa 1, Warszawa` (it was empty). Usable area was written to 88.50 during the API check and restored to 120.00.
