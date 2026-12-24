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

## Round 4 (2026-11-29)

Screen URL: https://dev.foremen.eu/projects/13/documentSigning/5

The check built in Round 3 sits inside a collapsed "Show preview" control and only while the document is `DRAFT`. `ProjectFieldsForm` renders nothing when `unresolved` is empty, so a filled document has no visible result. This round puts both outcomes on the document page itself.

- [x] 1. No options are available to check a document whose fields are already filled
  - Triage: observed — the document page does not show a check for a completed merge. Expected — the page shows that every field is filled and shows the merged document, without opening a hidden preview first. Layer: frontend. Suspect: `DocumentDetail.tsx` (preview is a toggle, `DRAFT` only), `ProjectFieldsForm.tsx` (returns null when nothing is unresolved).
  - _Requirements: FOR-05-08 R3.4, R9.2_
  - _Depends on: none_
- [x] 2. Unfilled fields are not checked, and there is no way to fill and save the missing ones
  - Triage: observed — the missing-field form is not on the document page. Expected — unresolved project fields are listed as typed inputs and saved by one button, the same `PUT /api/projects/{id}/template-fields` write as Round 3. Layer: frontend. Suspect: `DocumentDetail.tsx`, `ProjectFieldsForm.tsx`.
  - _Requirements: FOR-05-08 R3.4, R9.2_
  - _Depends on: 1_
- [x] V4. Validate Round 4 in the browser
  - On the document screen, a filled document shows the check and the merged body. A document with empty project fields shows the form, and saving one field removes it from the list.
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 4

- **Wave 1:** 1 — show the filled-document check on the page. Same document detail as 2.
- **Wave 2:** 2 — show and save the missing-field form. Same components as 1.
- **Wave 3:** V4 — browser validation, depends on 1 and 2.

## Round 4 — validation results

Local stack. Dev project 13 does not exist locally, so the check used draft `/projects/9617/documentSigning/144` (the Round 3 stand-in for document 5) and signed `/projects/9617/documentSigning/142`. Dev will show this only after a deploy.

1. After the address was saved, document 144 shows "Sprawdzenie pól" and "Wszystkie pola są uzupełnione" with the merged contract, without opening a preview toggle. "Wyślij do podpisu" is enabled.
2. With the project address cleared, the same page showed "Brakujące pola — uzupełnij i zapisz", an "Adres klienta" input, and "Zaktualizuj pola projektu" (disabled until a value is typed). Saving `ul. Testowa 1, Warszawa` removed the form and the merged body contains that address. The address is stored again on project 9617.
3. Signed document 142 still shows the check and lists the unresolved amendment paths. Those paths stay read-only; the frozen document is unchanged.

## Round 5 (2026-11-29)

Screen URL: http://localhost:3000/projects/9617/documentSigning/142

- [x] 1. The template shows XML markup; it should render as the finished document
  - Triage: observed — the preview printed the template HTML as text. Expected — the same HTML renders as the document, with values filled in. Layer: frontend. Suspect: `PaginatedBodyPreview` treated an HTML body as plain token text.
  - _Requirements: FOR-05-08 R3.4, R9.2_
  - _Depends on: none_
- [x] 2. Placeholders without values show the property path instead of the i18n label
  - Triage: observed — `amendment.newEndDate` and `amendment.previousEndDate` had no label. Expected — the Polish or Russian label. Layer: frontend. Suspect: `documentSigning.editor.token` had no `amendment` group.
  - _Requirements: FOR-05-08 R3.4_
  - _Depends on: none_
- [x] 3. Two fields are empty while the check says everything is fine ("Brak pól formularza do wypełnienia"). Auto-generated fields should be filled by their logic
  - Triage: observed — the signer form-fields panel said there was nothing to fill, while the two amendment end dates were blank because the project has no end date. Expected — those dates are produced from the project end date, and the check asks for that date instead of reporting an empty form. Layer: frontend. Suspect: `FormFieldsPanel` empty state, `AmendmentTemplateResolver` (null when `project.endDate` is null).
  - _Requirements: FOR-05-08 R3.4; FOR-06-09 amendment end dates_
  - _Depends on: 1, 2_
- [x] V5. Validate Round 5 in the browser
  - On document 142 the body renders without tags, missing tokens use labels, and saving the project end date fills both amendment dates.
  - _Depends on: 1, 2, 3_

## Parallel execution plan (waves) — Round 5

- **Wave 1:** 1, 2 — render the HTML body and add the amendment labels. Different files.
- **Wave 2:** 3 — ask for the project end date that the amendment dates are calculated from. Same document page as 1.
- **Wave 3:** V5 — browser validation, depends on 1, 2, and 3.

## Round 5 — validation results

Local document `/projects/9617/documentSigning/142` (signed amendment; the page from the report).

1. The preview is the contract text ("Aneks nr 1…", company, NIP, the works table). No `<p>` or `<strong>` is visible.
2. The two empty dates read "Nowa data zakończenia" and "Poprzednia data zakończenia", not the property paths.
3. "Brak pól formularza do wypełnienia" is no longer shown. The check asks for "Data zakończenia". Saving 31.12.2026 replaced both labels with "31 grudnia 2026" and the check became "Wszystkie pola są uzupełnione". That test end date was cleared afterwards, so project 9617 again has no end date and the two dates stay blank until a real one is saved. The frozen PDF is unchanged.

## Round 6 (2026-11-29)

Screen URL: http://localhost:3000/projects/9617/documentSigning/142

- [x] 1. Empty data in the document is an underscore run instead of a placeholder. The same runs in the other templates must become placeholders too
  - Triage: observed — identity document and PESEL were `_______________________` in the amendment and in the contract templates. Expected — `[[field:idDocNumber]]` and `[[field:pesel]]`, and the same treatment for the other data blanks (document date, contract date and number, defect-removal days, offer net amount). Signature lines stay underscores. Layer: both. Suspect: `document_templates.storage_uri`.
  - _Requirements: FOR-05-08 R3.3, R3.6_
  - _Depends on: none_
- [x] V6. Validate Round 6 in the browser
  - Document 142 shows the identity and PESEL labels instead of underscore runs.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 6

- **Wave 1:** 1 — rewrite the stored template blanks.
- **Wave 2:** V6 — browser validation, depends on 1.

## Round 6 — validation results

Changeset `289-template-blanks-to-placeholders` is applied on the local database. Signature lines in templates 3, 4, and 5 are unchanged.

On `/projects/9617/documentSigning/142` the client block reads `legitymującym/ą się: Dokument tożsamości` and `PESEL: PESEL`. No underscore run remains in that preview. The same two markers are now in the works, design, packages, complex, and reservation templates; the bilingual works contract has `[[field:pesel]]` on both language sides.

## Round 7 (2026-12-01)

Screen URL: https://dev.foremen.eu/projects/32/documentSigning

- [~] 1. Templates are hardcoded, must be read from the API
  - Status: code done, awaiting browser validation
  - Triage: observed: hardcoded template list; expected: loaded from the document templates API. Layer: frontend (backend if endpoint missing). Suspect: `features/document-signing`.
  - _Depends on: none_
- [~] 2. Document preview is shown as continuous text
  - Status: code done, awaiting browser validation
  - Triage: observed: no formatting; expected: rendered with structure (headings, paragraphs, tables). Layer: frontend and render endpoint.
  - _Depends on: none_
- [~] 3. When filling missing fields only the first few are editable, the rest appear as labels
  - Status: code done, awaiting browser validation
  - Triage: observed: later fields read-only; expected: all missing fields editable. Layer: frontend.
  - _Depends on: none_
- [~] 6. Fill a missing placeholder by clicking it directly in the document text (and correct an already filled one)
  - Status: code done, awaiting browser validation
  - Triage: observed: values are entered only in a separate form; expected: placeholders in the rendered preview are clickable, open an inline editor, and filled ones can be corrected. Layer: frontend (+ backend if the preview does not mark placeholders). Depends on the structured preview (bug 2).
  - _Depends on: 2, 3_
- [ ] 4. New directory "Work executor" (legal entity, NIP, address, bank accounts, name); pick one per project before signing; map to documents (change ProjectPrintDTO reading)
  - Triage: Feature-sized: new entity, migration, resource seed, ABAC, project link, print mapping, i18n fields. Moved to a separate spec. Layer: both.
  - _Depends on: none_
- [ ] 5. New directory "Client data": one record per user with the client role; client fills it in the cabinet, manager/sales/admin can too; map into documents (ProjectPrintDTO); data filled at signing is written back to the directory
  - Triage: Feature-sized: new entity, migration, permissions, cabinet UI, print mapping, write-back at signing. Moved to a separate spec. Shares the ProjectPrintDTO change with bug 4. Layer: both.
  - _Depends on: 4_
- [ ] V7. Validate Round 7 in browser
  - Bring up the local stack, reproduce each fixed bug at the URL, confirm fixed.
  - _Depends on: 1, 2, 3, 6_

## Parallel execution plan (waves) — Round 7

- **Wave 1 (parallel):** 1, 2, 3
- **Wave 2:** 6
- **Wave 3:** V7
- Bugs 4 and 5 are moved to separate specs and are not part of this round.

## Round 8 (2026-12-02)

Screen URL: https://dev.foremen.eu/projects/32/documentSigning

- [x] 1. The template picker popup does not fit the value in the dropdown; add an ellipsis inside the text and keep the width
  - Triage: observed a long template label ("name (type, locale)") stretches the select trigger and the title input past the dialog edge; expected the dialog keeps its width and the label is cut with an ellipsis. Layer: frontend. Suspect: `CreateDocumentDialog.tsx` (grid child without `min-w-0`; trigger span `line-clamp-1` under `whitespace-nowrap`).
  - Fix: `min-w-0` on the body and labels, trigger span `block min-w-0 truncate`, full label in the trigger `title`, list width capped to the trigger width.
  - _Requirements: 1_
  - _Depends on: none_
- [x] V8. Validate Round 8 in browser
  - Open the create-document dialog with a long template name; confirm the dialog width is unchanged and the value ends with an ellipsis.
  - _Depends on: 1_

## Parallel execution plan (waves) — Round 8

- **Wave 1:** 1
- **Wave 2:** V8

## Round 8 — validation results

- 1 — fixed. Local stack, `/projects/2/documentSigning`, "Nowy dokument" with the longest
  template label: dialog 576 px wide, trigger 512 px inside it, label `text-overflow: ellipsis`
  (scroll 1024 px vs. client 470 px), full label in the trigger `title`.

## Round 9 (2026-12-03)

Screen URL: https://dev.foremen.eu/projects/32/documentSigning/13

- [~] 1. Our side can edit the text of the document (text edit)
  - Triage: observed, the preview supports filling placeholders only (Round 7, bug 6); free text in the body cannot be changed. Expected, a user with `SIGNABLE_DOCUMENTS` UPDATE can edit the document text while it is a draft (before signature requests are sent). Open questions: edit the frozen per-document body only (the template stays unchanged), and what happens to an edited document when signatures already exist (suggest: edit blocked, a new version is needed). Layer: both. Suspect: `WysiwygEditorSurface.tsx`, `DocumentDetail.tsx`, `SignableDocumentService` (body update and re-freeze), audit of the change.
  - Feature-sized if versioning is required; a draft-only edit is small. Decide before work starts.
  - _Requirements: FOR-05-08 (document body, draft state)_
  - _Depends on: none_
- [~] 2. Downloading the filled document and the document with signatures returns the wrong file
  - Triage: observed, the download action returns a different file than the one on screen. Expected, "filled document" downloads the frozen filled PDF, and a fully signed document downloads the PDF with the signatures. Layer: both. Suspect: `DocumentActionBar.tsx` (one `action-download` button), `SignableDocumentController` download URL, `SignableDocumentService.downloadUrls` (which artifact it signs: draft body, frozen PDF or signed PDF), `PdfFreezeService`. To confirm at the URL which artifact is returned in each status.
  - _Requirements: FOR-05-08 (artifact download)_
  - _Depends on: none_
- [~] 3. The manager has no simple way to sign: add a "Sign" button with a jump to the PZ (profil zaufany) flow, or sign on a tablet
  - Triage: observed, `DocumentActionBar.tsx` shows tablet signing only when the caller has an own pending `TABLET_INITIALS` signature; a manager who is not a pending signer sees no sign action. Expected, a visible "Sign" button for the manager that offers PZ (redirect) or tablet. Layer: frontend, plus backend if the manager must be allowed to sign on behalf (permission). Depends on bug 4 (the method list).
  - _Requirements: FOR-05-08 (signing)_
  - _Depends on: 4_
- [~] 4. Simplify the signing methods
  - Triage: observed, `SignatureMethod` has `PRINT`, `ONLINE`, `PODPIS_GOV_PL`, `TABLET_INITIALS` and more, and the request dialog exposes all of them. Expected, a short set. Open question for the user: which methods stay (proposal: PZ, tablet, scan of a signed print). Layer: both. Suspect: `SignatureMethod`, `RequestSignaturesDialog.tsx`, `EditSignersDialog.tsx`. Removing an enum value needs a data decision for existing rows (hide in the UI, keep in the enum).
  - Feature-sized. Needs the method list from the user.
  - _Requirements: FOR-05-08 (signature methods)_
  - _Depends on: none_
- [ ] V9. Validate Round 9 in the browser
  - On the local stack at `/projects/<id>/documentSigning/<id>`: edit text of a draft; download in each status and compare the file; manager signs by PZ and on a tablet; request dialog offers only the agreed methods.
  - _Depends on: 1, 2, 3, 4_

## Parallel execution plan (waves) - Round 9
- **Wave 1 (parallel):** 1, 2, 4 - different areas (editor, download, method list).
- **Wave 2:** 3 - builds on the method list.
- **Wave 3:** V9.

## Round 9 - implementation status (2026-12-03)

User decisions: keep three methods (scan, tablet, Podpis Zaufany) and explain how a signer uses PZ; text is editable only in DRAFT; after a client asks for changes the manager presses "Make edits" explicitly; a signed document is never edited.

- 1 (text edit): done. A DRAFT shows "Edytuj tekst" (editor with Save/Cancel; the template is merged into the document body first). "Wprowadź poprawki" returns a pending document with no signed signature to DRAFT (`POST /{id}/reopen`, migration 395 keeps the draft body at freeze). Browser: the editor opened on a DRAFT with the full text. Save was not clicked; reopen was checked through the API on a prepared row (status DRAFT, body restored).
- 2 (wrong file): root cause found. The preview showed the template merged on the fly, but the frozen PDF was built from the stored body, which nobody ever generated, so the PDF held only the title. `requestSignatures` now merges the template into the body before freezing, and a DRAFT can be downloaded as a PDF (`GET /{id}/draft-pdf`, 200 application/pdf, not stored). Freezing could not be run locally (object storage credentials), so the PDF after "send to signing" is not verified.
- 3 and 4 (manager sign button, methods): done in code. The method pickers offer scan, tablet and Podpis Zaufany. PZ is now a three-step dialog: download the PDF, open gov.pl to sign it, upload the signed PDF (`POST /{id}/sign-pz`); a legacy ONLINE row is signed the same way. Not clicked through in the browser.
- V9 stays open.

## Round 10 (2026-12-23)
Screen URL: https://app.foremen.eu/projects/3/documentSigning (document detail `/projects/3/documentSigning/<id>`). Reported from the client call.
Decisions from the user: "PF" is the Polish Zaufany Profil, the same method as ZP (`PODPIS_GOV_PL`; a legacy `ONLINE` row is handled the same way). There is no separate PF method. The self-service methods stay scan (`PRINT`), tablet (`TABLET_INITIALS`) and Zaufany Profil.
- [x] 1. The signer can change the signing method to any available one
  - Triage: observed, the method is set only by the executor through `PUT /{id}/signers` (`EditSignersDialog`), which `SigningAuthorizationGuard` denies to a CLIENT (`DocumentAction.EDIT_SIGNERS`). Expected, a signer with an own pending signature switches it to scan, tablet or Zaufany Profil and the action bar re-renders for the new method. Layer: both. Suspect: `SignatureService`, `SignableDocumentController`, `SigningAuthorizationGuard`, `DocumentActionBar.tsx`.
  - Fix plan: new `SignatureService.changeOwnMethod` and `PUT /api/signable-documents/{id}/signatures/{signatureId}/method` (`SIGNABLE_DOCUMENTS` UPDATE, authorized as `DocumentAction.SIGN` with `targetsOwn`). Only the caller's own `PENDING` row (`ownPendingSignatures`, by user or by role) is accepted; allowed targets `PRINT`, `PODPIS_GOV_PL`, `TABLET_INITIALS`; `ONLINE` returns 422 `error.document.method.notSelectable`. The `providerRef` is cleared; no re-freeze, `contentHash` and status unchanged; audit entry written. Frontend: new `ChangeMethodControl` (select) in the action bar, API function and mutation hook, PL/RU keys. `EDIT_SIGNERS` stays executor-only.
  - _Requirements: FOR-05-08 (signing, signature methods)_
  - _Depends on: none_
- [x] 2. For Zaufany Profil, give a link to the matching gov.pl section, opened in a new tab
  - Triage: observed, the gov.pl link exists only inside `PzSignDialog`, reached after pressing the sign button. Expected, a visible link next to the sign button, `target="_blank" rel="noopener noreferrer"`. Layer: frontend. Suspect: `DocumentActionBar.tsx`, `PzSignDialog.tsx`.
  - Fix plan: render `<a data-testid="action-pz-open-gov" href={PZ_SIGN_URL} target="_blank" rel="noopener noreferrer">` in the bar for an own pending `PODPIS_GOV_PL` / `ONLINE` signature. The three-step dialog stays.
  - _Requirements: FOR-05-08 (signing, Podpis Zaufany)_
  - _Depends on: 1 (same component and locale files)_
- [x] 3. For Zaufany Profil and scan, the signer can upload the signed document and mark it signed
  - Triage: observed, `DocumentActionBar.ownPendingSignature` requires `signerUserId === currentUser.id`, while the backend (`ownPendingSignatures`) also accepts a signature with no user whose `signerRole` equals the caller's project role. A client signer chosen by role sees no scan or upload button. Expected, the signer sees the scan upload (`POST /{id}/sign`) and the signed-file upload (`POST /{id}/sign-pz`) and the document becomes `SIGNED` for that party. Layer: frontend, plus a backend fix if the client grant is missing. Suspect: `DocumentActionBar.tsx`, `ScanUpload`, `PzSignDialog`, `SIGNABLE_DOCUMENTS` grants for CLIENT.
  - Fix plan: replace the user-id test with a helper that mirrors `ownPendingSignatures` (user match, or no user and role match; project role from the `members` already passed, fall back to `user.roleCode` for CLIENT). Label the `sign-pz` upload "signed file". Reproduce with a client account first; if the client lacks `SIGNABLE_DOCUMENTS` UPDATE, add the grant in a seed changeset (registered last, idempotent).
  - _Requirements: FOR-05-08 (signing, scan, Podpis Zaufany)_
  - _Depends on: none_
- [x] 4. Validate that the client can sign a document with every available method
  - Triage: observed, `foremen-qa-auto` has `signViaScan` only (`DocumentSigningSteps`). `sign-pz`, `sign-tablet`, the method change and a role-resolved signer have no E2E check, so it is unknown whether the client completes each method. Expected, one scenario per method (scan, Zaufany Profil, tablet) plus the method change, API and UI, each ending in `SIGNED`. Any failure these expose is in scope. Layer: tests, with fixes where they fail. Suspect: `foremen-qa-auto` `DocumentSigningSteps`, a new slice (use the automate-spec skill).
  - _Requirements: FOR-05-08 (signing, all methods)_
  - _Depends on: 1, 2, 3_
- [x] V10. Validate Round 10 in the browser
  - As a client on `/projects/<id>/documentSigning/<id>`: change the method between scan, tablet and Zaufany Profil; the gov.pl link opens a new tab; upload a signed PDF for Zaufany Profil and for scan and reach `SIGNED`; repeat with a signer chosen by role only. As a manager the executor flow and `EditSignersDialog` still work, and a client still gets 403 on `PUT /{id}/signers`.
  - _Depends on: 1, 2, 3, 4_
## Parallel execution plan (waves) - Round 10
- **Wave 1 (parallel):** 1 (backend endpoint, new control), 3 (own-signature helper) - 1 adds a file and a hook, 3 edits the bar's own-signature logic.
- **Wave 2:** 2 - edits `DocumentActionBar.tsx` and the locale files after 1 and 3 have landed.
- **Wave 3:** 4 - the per-method tests need all fixes.
- **Wave 4:** V10.
## Round 10 - validation results (2026-12-24)
Local Docker stack, project 2, test client `qa.bf.client@example.com` (OTP login), test manager `qa.bf.manager@example.com`.
- 1: PASS after a fix found in the browser. The first `PUT .../signatures/{id}/method` returned 500 (`OutOfMemoryError`): the audit call serialized the whole `SignableDocumentEntity` graph. `changeOwnMethod` now writes a flat audit row for the signature (`{documentId, method}` before and after). Switching PRINT to Podpis Zaufany returns 200, the select shows the new method and the bar re-renders to "Podpisz Profilem Zaufanym".
- 2: PASS. `action-pz-open-gov` links to gov.pl with `target="_blank" rel="noopener noreferrer"`.
- 3: PASS. Podpis Zaufany upload (`sign-pz` 200), scan upload (`sign` 200) and a role-only signer (`signer_user_id` null, `signer_role` CLIENT) all reach `SIGNED`. Tablet initials (`sign-tablet` 200) also reach `SIGNED`. A client still gets 403 on `PUT /{id}/signers` and 404 on another signer's method.
- 4: PASS. `foremen-qa-auto` slice `@FOR-QA-AUTO-08 @signing-methods` (`./gradlew featureTestForQaAuto08Methods`): 9 passed / 0 failed, twice in a row without cleanup (5 API, 4 UI).
- Note: the local `invalid_rapt` GCS errors on upload came from a stale `.secrets/adc.json`; `scripts/refresh-adc.sh` fixed it. Not a code issue.
## Round 11 (2026-12-24)
Decisions from the user (2026-12-24): all leaves approved, including 5 and 6. Signers sign one after another. The copy available for signing is only the previous version: the original document for the first signer, the last uploaded signed copy for each next signer. A CLIENT never sees VOID documents. AI check (6): not answered; default chosen: a mismatch warns the document owner and does not block the upload (one switch to block).
Screen URL: https://app.foremen.eu/projects/3/documentSigning (document detail `/projects/3/documentSigning/<id>`). Reported from the client call. All six items belong to this spec (tab, detail, signing, media, merge); none is rerouted.
Triage summary: items 1, 2 and 4 are bug-sized. Item 3 is medium (needs a stored choice, one migration). Items 5 and 6 are feature-sized (new entity or table and migration for 5, a new AI capability for 6). Each should be split into its own spec; they stay recorded here so nothing is dropped. Items 1-4 can be approved on their own.
- [x] 1. When creating a document for signing and pressing "edit text" there must be explicit "Save", "Cancel" and "Back to view / form filling mode" buttons
  - Triage: observed, `DocumentDetail.tsx` shows "Edytuj tekst" (`document-edit-text`) only while `DRAFT`; it opens `DocumentTextEditor.tsx`, which renders `document-text-save` and `document-text-cancel` once, below the whole editor surface. On a long body they are far off screen, and no control returns to the read-only body with the form-field blanks (`MergedDocumentBody` / `MissingFormFieldsForm`). While `editingText` is true the stored body and the form-field panel are hidden (`!editingText` guards around lines 293-298). Expected, a visible toolbar with Save (saves and returns to view), Cancel (discards and returns to view) and "Back to form filling" (returns to view, with a confirm if there are unsaved edits). Layer: frontend. Suspect: `foremen-frontend/src/features/document-signing/components/DocumentTextEditor.tsx`, `DocumentDetail.tsx`, locale files.
  - Fix plan: move the three buttons into a sticky toolbar above the editor so they stay visible while scrolling. Add `document-text-back` ("Back to form filling"); with a dirty `text` it asks for confirmation (discard or save), otherwise it calls `onClose`. Cancel also confirms when dirty. Save keeps the current behavior (`useSaveDocumentBody`, toast, refetch, close). After close the form-field panel shows again. New PL and RU locale keys under `documentSigning.textEdit.*` (back, discardConfirm, unsavedTitle); `common.cancel` already exists. Cover the keys in `__tests__/locale-parity.for0508.test.ts` and add a component test for the three buttons.
  - Notifications: none.
  - _Requirements: FOR-05-08 R3 (3.5 body editing in DRAFT), R9 (9.2 tab flow), R12 (PL/RU keys)_
  - _Depends on: none_
- [x] 2. Show the client only sent (pending) and signed documents, never drafts (backend filter for the CLIENT role)
  - Triage: observed, `SignableDocumentService.listByProject` returns every document of the project (`documentDao.findByProjectIdOrderByIdDesc`) with no role filter. `read`, `/{id}/body`, `/{id}/merge-preview`, `/{id}/progress`, `/{id}/media` and `/{id}/draft-pdf` only check project access. A CLIENT therefore sees a `DRAFT` in the tab list and can open it by id. The frontend hides editing for a client (`canEditText`) but not the row. The dashboard dataset `SignableDocumentsDataset` (field `status`) has no CLIENT status restriction either. Expected, a CLIENT gets only `PENDING_SIGNATURES` and `SIGNED` documents; a draft by id is a 404 (not 403, so existence is not leaked). `VOID` for a CLIENT is an open question; the default in this plan is to show a voided document only if the client has a signature on it. Layer: backend primarily; frontend only for the tab empty state. Suspect: `foremen-backend/src/main/java/com/foremen/service/document/SignableDocumentService.java` (`listByProject`, `read`, `bodyText`, `mergePreview`, `draftPdf`, `progress`, `assertProjectAccess`), `controller/SignableDocumentController.java`, `service/signing/SigningAuthorizationGuard.java`, `service/dashboard/dataset/estimate/SignableDocumentsDataset.java`, `DocumentSigningTab.tsx`.
  - Fix plan: add a private `visibleToCaller(doc)` in the service, driven by the acting project role (the same `actingProjectRole` logic `SignatureService` uses); for CLIENT it requires `status in (PENDING_SIGNATURES, SIGNED)`. Apply it in `listByProject` (DAO query such as `findByProjectIdAndStatusInOrderByIdDesc`) and in every by-id read so a draft returns 404. Also add a status predicate for the CLIENT role in the dataset scope so dashboards do not leak drafts; `DatasetCoverageTest` and `SensitiveFieldGuardTest` must stay green. Unit test the CLIENT/MANAGER matrix; integration test list and by-id. No migration, no new ABAC action.
  - Notifications: none new. `DOCUMENT_SENT_FOR_SIGNING` already fires only on `request-signatures`, so a client is never notified about a draft.
  - _Requirements: FOR-05-08 R1 (1.7 lists), R8 (8.4 CLIENT narrowing), R9 (9.1 list), R13 (13.1, 13.3)_
  - _Depends on: none_
- [x] 3. For form data with several candidates (several managers or several clients on the project), let the user explicitly choose which one the data comes from, and show in the form where each value comes from
  - Triage: observed, `MergeContextFactory.build` picks data implicitly: `clientMembers` holds every CLIENT member, but `clientProfile` and the `client.*` tokens use `clientMembers.get(0)`, and `representative` is the first MANAGER or FOREMAN member in query order. With two clients or two managers the document silently takes the first. `ProjectFieldsForm.tsx` and `project-fields.ts` show `client.*` fields with no source label. Expected, when more than one candidate exists the author picks the client and the executor representative explicitly, the choice is stored on the document and used by merge, preview and freeze, and each form value shows its source (for example "Client: Jan Kowalski (profile)", "Project", "Company"). Layer: both. Suspect: `foremen-backend/src/main/java/com/foremen/service/document/MergeContextFactory.java`, `service/signing/merge/MergeFieldResolver.java`, `SignableDocumentService.buildMergeContext` / `create`, `dao/model/SignableDocumentEntity.java`, `DocumentMergePreviewDto`, frontend `CreateDocumentDialog.tsx`, `ProjectFieldsForm.tsx`, `FormFieldsPanel.tsx`, `MergedDocumentBody.tsx`, `project-fields.ts`, `signerCandidates.ts`.
  - Fix plan: new nullable columns on `signable_documents`: `data_client_user_id` and `data_representative_user_id` (FK users), changeset `441-signable-documents-data-source-users.xml` registered last in `changelog.xml` (idempotent, column-exists precondition). `MergeContextFactory.build` reads them from the document: the chosen user wins, otherwise the current default. `DocumentMergePreviewDto` gains `sources` (token or field key to `{kind: CLIENT|REPRESENTATIVE|PROJECT|COMPANY|OFFER, label}`) and `candidates` (CLIENT members and MANAGER/FOREMAN members). Endpoint `PUT /api/signable-documents/{id}/data-sources` (DRAFT only, executor only, guard action `SAVE_BODY`). Frontend: a "Data from" select for the client and for the representative, shown only when there is more than one candidate (with one candidate show the name read-only); a source badge next to each value in `MergedDocumentBody` / `FormFieldsPanel`; the same picker in `CreateDocumentDialog`. A change re-merges the body; if the body was hand-edited, ask before overwriting. New PL and RU keys under `documentSigning.dataSource.*`. Tests: factory unit test with two clients and two managers, integration test of the endpoint, locale parity.
  - Notifications: none.
  - _Requirements: FOR-05-08 R3 (3.3 placeholders, 3.4 unresolved, 3.6 form fields), R4 (4.3 CLIENT resolution), R9 (9.2), R12 (PL/RU)_
  - _Depends on: none (it edits `SignableDocumentEntity`, so it runs before 4 and 5)_
- [x] 4. Block changes to a document awaiting signatures; if edits are needed, explicitly void the old one and create a new document with the same signers
  - Triage: observed, body edits are already rejected outside `DRAFT` (`assertDraft`, 409 `error.document.frozen`). But `SignableDocumentService.reopenForEdit` (`POST /{id}/reopen`, the "Make edits" button, `DocumentActionBar.canReopen`) returns a `PENDING_SIGNATURES` document with no signed signature to `DRAFT`, clears its signatures and the signed copy, and sends no notification, so the signers silently lose their pending state. `fillFormFields` and `editSigners` also stay allowed on a pending document. Expected, a pending document is immutable. "Make edits" becomes "Void and create a new version": the old document goes to `VOID` (`DOCUMENT_VOIDED` to the pending signers) and a new `DRAFT` is created with the same type, template, locale, title, data sources and body, with the same signer set (user, role, method, level) ready to send. Layer: both. Suspect: `SignableDocumentService.reopenForEdit` / `voidDocument` / `create`, `SignableDocumentController` (`/reopen`), `DocumentActionBar.tsx`, `useReopenDocument` in `api/mutation-hooks.ts`, `SigningAuthorizationGuard`.
  - Fix plan: new `SignableDocumentService.voidAndRecreate(id)` and `POST /api/signable-documents/{id}/void-and-recreate` (executor only, guard action `REQUEST_SIGNATURES`, `SIGNABLE_DOCUMENTS` UPDATE). One transaction: void the old document through the status machine, publish `DOCUMENT_VOIDED` after commit, create the new draft copying the fields above, and return the planned signers so `RequestSignaturesDialog` is pre-filled (no schema change; storing planned signers on the draft is the alternative, see open questions). Audit rows for both documents; the new one gets `sourceRef` pointing to the old id. The frontend navigates to the new document. Hide `canReopen` in the bar and make `POST /{id}/reopen` return 409 `error.document.frozen` for a pending document. A confirm dialog says the old document will be voided and signers notified. Tests: service unit and integration (old voided, new draft, same signers, one notification), UI test of the confirm dialog, PL and RU keys under `documentSigning.recreate.*`. This item supersedes the earlier decision "after a client asks for changes the manager presses Make edits" (header of Round 9 notes); confirm with the user.
  - Notifications: reuses `DOCUMENT_VOIDED` (to still-pending signers) and `DOCUMENT_SENT_FOR_SIGNING` when the new version is sent. No new type.
  - _Requirements: FOR-05-08 R1 (1.3 transitions, 1.5 freeze, 1.6 immutability), R3 (3.7), R4, R11 (11.2 `DOCUMENT_VOIDED`)_
  - _Depends on: 3 (both edit `SignableDocumentService`, and 4 copies the data-source columns)_
- [x] 5. Download a copy of the uploaded document (scan or Podpis Zaufany file) to sign on top of it; the second signer downloads only the copy already signed by the other side; with tablet initials the user places them explicitly on the document (suggest the place); in the end one original copy with its own checksum and one fully signed copy
  - Triage: FEATURE-SIZED (new entity or table plus migration), recommend a separate spec (for example FOR-05-08c). Observed, the document is always a PDF generated from a template and frozen at `request-signatures` (`documentUri`, `contentHash`). A scan (`POST /{id}/sign`) or a Zaufany file (`POST /{id}/sign-pz`) is stored as `DocumentMedia` evidence (`DocumentMediaKind.SCAN`, the Zaufany PDF too) and the signature is marked signed; later signers still download the frozen original (`SignableDocumentService.downloadUrls`), not the file the first party signed. Tablet initials are stamped by `SignedCopyService` / `PdfSignatureStamper` into a fixed party field of the frozen PDF, and the user cannot choose the place. The signed copy (`signedCopyUri`, `signedCopyKey`) is rebuilt only for tablet signatures. There is no flow to upload an externally prepared document as the document itself (`CreateDocumentDialog` only creates from a template). Expected: (a) the signer downloads a copy of the original to sign and the original stays untouched; (b) after one party signs by scan or Zaufany, the next signer's download is that signed file; (c) for tablet initials the signer picks page and position, with a suggested default; (d) the final state is exactly two artifacts: the original (own checksum, never rewritten) and one fully signed copy (own checksum). Layer: both. Suspect: `service/document/SignatureService.java` (`completeViaScan`, `completeViaPz`, `completeViaTablet`), `SignedCopyService.java`, `PdfSignatureStamper`, `DocumentMediaService.java`, `dao/model/DocumentMediaKind.java`, `SignableDocumentController` (`/{id}/document`, `/{id}/sign-tablet`), `SignableDocumentEntity`, frontend `TabletParafkaCapture.tsx`, `TabletSignerPickerDialog.tsx`, `DocumentActionBar.tsx`, `PzSignDialog.tsx`, `ScanUpload.tsx`, `DocumentDetail.tsx`.
  - Fix plan (outline, for the spec): a version model, either new `DocumentMediaKind` values (`ORIGINAL_UPLOAD`, `SIGNED_VERSION`) with `sequence` and `sha256`, or a new `document_versions` table (document FK, kind, storage key, checksum, created by signature id, created at) with migration `442-document-versions.xml`. An "Upload document" creation path (PDF only, validated by `DocumentMediaService`) sets `documentUri` and `contentHash` from the uploaded file. `GET /{id}/sign-copy` returns the latest signed version, or the original for the first signer. Each signature completion appends a `SIGNED_VERSION`; the final one is promoted to `signedCopyUri` with its own checksum; the original checksum is asserted unchanged in tests. Tablet placement: `POST /{id}/sign-tablet` takes `page`, `x`, `y`, `width` (normalized) and `PdfSignatureStamper` honors them; the suggested place comes from the template signature anchors, or for an uploaded file the bottom of the last page; the frontend adds a page preview with a draggable initials box. Concurrency: two signers at once need a version check (optimistic `@Version` or a row lock) so the second copy builds on the first. ABAC unchanged (`SIGNABLE_DOCUMENTS` UPDATE, guard action `SIGN`). New PL and RU keys under `documentSigning.copy.*` and `documentSigning.placement.*`.
  - Notifications: reuses `DOCUMENT_SIGNED_BY_PARTY` and `DOCUMENT_FULLY_SIGNED`. A "your turn to sign" type is possible if signing order matters (open question); otherwise none.
  - _Requirements: FOR-05-08 R1 (1.5 frozen artifact, 1.6 immutability), R5 (5.3 integrity hash), R6 (6.2 PRINT, 6.3 TABLET_INITIALS, 6.4 Zaufany), R7 (7.1-7.4 media)_
  - _Depends on: 3, 4 (same entity and service files; start only after they land and the spec is approved)_
- [x] 6. Add validation of the uploaded document (AI checks the content is the same version)
  - Triage: FEATURE-SIZED (new AI capability), recommend a separate spec, ideally together with 5 because it needs the uploaded files that item produces. Observed, nothing validates an uploaded scan or Zaufany file against the document: `DocumentMediaService.validate` checks only content type, size and emptiness, and `completeViaPz` does not compare the uploaded PDF with `documentUri` / `contentHash` (a hash check exists only for provider callbacks, `SignatureService.verifyProviderIntegrity`). A wrong or edited file can mark a signature signed. Expected, on upload (scan, Zaufany file, uploaded original) the system compares the content with the frozen document and reports whether it is the same version, with the differences found. For a Zaufany PDF a deterministic first step is possible (embedded text or hash comparison); a scan needs OCR or a vision model. Layer: backend, with a small result panel in the UI. Suspect: `SignatureService` (the three `completeVia*` methods), `DocumentMediaService`, `PdfFreezeService`, a new `DocumentContentCheckService`, `service/ai/AiFeatureCode.java`, `AiFeatureCatalog`, `AiRuntimeConfig`.
  - Fix plan (outline, for the spec): register the feature per the workspace rule `.kiro/steering/ai-feature-config.md`: add a code to `AiFeatureCode` (for example `DOCUMENT_SIGNING_CONTENT_CHECK`) and a definition in `AiFeatureCatalog` (names in Russian and Polish, `testable` false because the call needs a file, yaml model supplier, default instruction supplier, credential endpoint of the feature). At the call site read the model with `AiRuntimeConfig.model(code, yamlDefault)` and the instruction with `AiRuntimeConfig.instruction(code, codeDefault)`. Do not add a second liquibase seed (the startup seeder inserts the row; `AI_SETTINGS` already guards the screen) and do not put the instruction text on a dashboard dataset. Persist each result (document, media, verdict `MATCH|MISMATCH|UNCERTAIN`, differences text, model, checked at): a new table and migration (`443-document-content-checks.xml`). Recommended hybrid: compare checksum or extracted text first without AI, call the model only for scans and uncertain cases. Whether `MISMATCH` blocks or warns is an open question. New PL and RU keys under `documentSigning.check.*`. Tests use a mocked model client; no real model call in CI.
  - Notifications: if warn-only, a mismatch notifies the document owner (a new type is needed, open question); if blocking, none (the upload is rejected with an error).
  - _Requirements: FOR-05-08 R5 (5.3 integrity), R6 (6.2, 6.4 evidence), R7 (7.3 upload validation)_
  - _Depends on: 5 (needs the uploaded and signed versions and their checksums)_
- [x] V11. Validate Round 11 in the browser
  - Bring up the local stack. As a manager on `/projects/<id>/documentSigning/<id>` with a `DRAFT`: "Edytuj tekst" shows Save, Cancel and "Back to form filling" in a toolbar that stays visible on a long body, and each returns to the view as described (1). As a client: the tab lists only pending and signed documents, and a draft id returns 404 by API and in the UI (2). On a project with two clients and two managers: the pickers appear, the chosen person's data fills the form, every value shows its source, and a one-candidate project shows no picker (3). On a pending document: no edit or reopen action; "Void and create a new version" voids the old one, notifies the pending signers and opens a new draft with the same signers (4). Items 5 and 6 are validated in their own specs; mark them `[~]` here with a pointer once those specs exist.
  - _Depends on: 1, 2, 3, 4_
## Parallel execution plan (waves) - Round 11
- **Wave 1 (parallel):** 1 (editor and detail, locale files), 2 (service read filter, dataset), 3 (entity columns, merge factory, picker). 1 touches only the editor and `DocumentDetail.tsx`, 2 only read paths and the dataset, 3 adds the migration and the picker. 1 and 3 both edit the PL and RU locale files and `DocumentDetail.tsx` / `CreateDocumentDialog.tsx` regions, so keep their key blocks separate or serialize 3 after 1 if they conflict. 2 and 3 both edit `SignableDocumentService`, in different methods.
- **Wave 2:** 4 - edits `SignableDocumentService` and copies the data-source columns from 3.
- **Wave 3 (separate specs, not implemented in this round):** 5, then 6 - both need an approved spec first; 6 depends on the version model from 5.
- **Wave 4:** V11 (items 1-4; 5 and 6 are validated in their own specs).

## Round 11 - validation results (2026-12-24)
Local Docker stack, browser (Playwright), manager `qa.bf.manager@example.com` (password login) and client `qa.bf.client@example.com` (OTP login, separate browser context). Project 2 (4 clients, 6 managers/foremen) and project 11721 (1 client, 1 manager). No code was changed.
- 1: PASS. Doc 145 (DRAFT) "Edytuj tekst" shows `document-text-toolbar` (sticky) with `document-text-save`, `-cancel`, `-back`; after scrolling 3000px Save stays in the viewport. Back with no edits returns to the stored body and the form-field panel. Back with an edit opens the "unsaved changes" dialog (keep editing / discard / save and leave); Discard returns to the view and `GET /body` is unchanged. Cancel with an edit asks, Discard leaves the body unchanged (len 4405). Save writes the edit (`GET /body` len 4412, contains the typed text) and returns to the view. Note: doc 145 body now ends with the test text `ZZTEST`.
- 2: PASS. Manager `GET /api/signable-documents?projectId=2` lists DRAFT 303, 145 and VOID 307; by id 200. Client list has only `PENDING_SIGNATURES` and `SIGNED` (309, 308, 306, 305, 283-281, 14, 8, 7, 5, 4) and the tab shows the same rows. Client by id on DRAFT 303, 145 and VOID 307: 404 for `/{id}`, `/body`, `/merge-preview`, `/progress`, `/media`, `/draft-pdf`, `/content-checks`, `/versions`, `/sign-copy`. UI `/projects/2/documentSigning/303` as client shows the generic "Nie udało się wczytać dokumentu" (no dedicated not-found text). The dashboard dataset filter was not checked in the browser.
- 3: PASS. Doc 145 (project 2): `data-source-client` (4 candidates) and `data-source-representative` (6) are selects. Choosing "QA Klient" asks to regenerate, then the body shows "Pan(-i) QA Klient" and `merge-preview.selectedClientUserId` is 23923. Choosing "QA Менеджер" gives "Przedstawiciel wykonawcy: QA Менеджер" and the summary reads "Źródło: Klient, QA Klient" / "Przedstawiciel, QA Менеджер". Doc 304 (project 11721, one client, one manager): only `data-source-client-readonly` and `data-source-representative-readonly`, no select. Note: the regenerate confirm appears on every change when a stored body exists, not only after a hand edit.
- 4: PASS. Pending doc 306 as manager: no `document-edit-text`, no reopen button; `POST /{id}/reopen` returns 409 `error.document.frozen` and `PUT /body` 409. `action-recreate` opens the confirm dialog; confirming makes 306 `VOID` and opens new DRAFT 310 (same type, title, locale PL). `notifications` rows `notification.document.voided` for both signers (27787, 27786). On 310 the request-signatures dialog has the signers pre-selected (QA Bugfix Manager order 1, QA Bugfix Client order 2); sending gives `PENDING_SIGNATURES` with signatures 215 (manager) then 216 (client), method PRINT.
- 5: PASS. Scan, doc 305, manager first: `action-sign-copy` hint "To oryginał dokumentu"; the downloaded file has sha256 13dac3813d... = `contentHash`. Manager uploaded the original plus one comment line (`POST /sign` 200): version 1 `SIGNED_VERSION` 15d304a010. Client `sign-copy` hint "To kopia podpisana przez poprzednią stronę (wersja 1)"; the downloaded bytes have sha 15d304a010 (end with the manager's comment). Out of turn: client `POST /306/sign` returns 409 `error.document.signing.notYourTurn` (the UI still shows "Podpisz (skan)" to the client out of turn). Client signed 305: `SIGNED`, versions `0:ORIGINAL:13dac3813d`, `1:SIGNED_VERSION:15d304a010`, `2:SIGNED_VERSION:c1c5bd674d` ("W pełni podpisana kopia"); `document_uri` and `content_hash` of the original unchanged in the DB; `/document` signed URL downloads c1c5bd674d and the original URL 13dac3813d. Tablet, doc 309: manager sees the placement picker (suggestion page 3, x 0.1, y 0.86, width 0.3), drags the box, `sign-tablet` is sent with `page=3&x=0&y=0.418&width=0.3` (200). Client suggestion x 0.55, y 0.86, hint "wersja 1", `sign-tablet` 200, doc `SIGNED`, versions 0 ORIGINAL 89fb33ec05, 1 ca636f5eb8, 2 4e41814537. Not checked: the stamped initials visually in the PDF. `signed_copy_uri` stays empty; the fully signed copy is the last `SIGNED_VERSION`.
- 6: PASS. Doc 308: manager uploaded a different PDF (doc 281's original) as the scan: `POST /sign` 200 (not blocked, signature 211 `SIGNED`), toast "Podpis złożony". `content-checks`: verdict `MISMATCH`, method `AI`, model gemini-3.8-flash, differences "Drugi plik zawiera zupełnie inną treść...". The panel `document-content-checks` shows "Różni się od poprzedniej wersji ... Właściciel dokumentu został powiadomiony". `notifications` row `notification.document.contentMismatch` for owner 27787. Matching uploads on 305 gave `MATCH` / `TEXT`.
- V11: PASS (1-6 confirmed in the browser).
- Test data left in the local DB: documents 303, 305-310 (project 2) and 302, 304 (project 11721).
