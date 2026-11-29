# Bug report: FOR-06-09-amendment-signing

Screen URL: `https://dev.foremen.eu/projects/5/amendments` (send for signing, signing progress; backend
`AmendmentSigningService`, document generation `SignableDocumentService.generate`).

## Round 1 (2026-11-28)

- [x] 1. The annex PDF preview shows an empty document with a plain title; it must be the full document from the template
  - Triage: `AmendmentSigningService.sendForSigning` (~140-170) stores a plain-text body from `renderBody`
    (~296-330: "Amendment #N — note" + raw lines) and never calls the template path
    (`SignableDocumentService.generate` → `document_templates` AMENDMENT + `MergeContextFactory` +
    `DefaultTemplateMergeEngine`); it also passes `templateLocale = null`. The seeded AMENDMENT/PL template
    (changeset 160) is a stripped text with empty numbered rows. Expected the document from
    `docs/templates/Template Aneks do Umowy o wykonanie prac wykończeniowych.docx`, with the Bitrix fields replaced
    by the fields of the print DTO (`ProjectTemplateViewDTO`, `GET /api/projects/{id}/template-view`, same resolvers
    as generation) and the extra works in the table. Layer: backend (+ template data).
  - Field mapping (docx → source):
    | Docx field | Source |
    |---|---|
    | `{DocumentCreateTime}` | `DocumentMetaResolver` (exists) |
    | `{ContactName}`, `{ContactLastName}`, `{RequisitePrimaryAddressText}` | `ClientResolver` (exists) |
    | `{UfCrm1663076108RequisiteRqCompanyFullName}` / `…RegisteredAddressText` / `…RqInn` / `…UfCrm1662718723` / `…UfCrm1662718751` | executor requisites (`CompanyRequisitesResolver`: name / address / NIP / representative name / role) — renamed in the template to readable tokens |
    | `{Numer aneksu}` | amendment `seqNo` (new resolver) |
    | `{Data podpisania umowy}` | signing date of the project's signed contract document (new) |
    | `{Poprzednia data zakończenia prac}` / `{Nowa data zakończenia prac}` | project end date before / after the annex's net schedule delta (new) |
    | `{Nazwa pracy 1}`, `{Ilość}`, `{Cena netto 1}`, `{Łączna wartość netto 1}` | one table row per amendment line: work, room, quantity, unit, unit net price, net value (new rows token) |
    | `{Całkowita wartość netto}` | sum of the line values (new) |
  - Fix plan: a new `AmendmentMergeResolver` (amendment passed into the merge context) for the tokens above and the
    rows token; `sendForSigning` sets the PL template locale and calls `generate` instead of `renderBody`
    (`renderBody` kept only as a fallback when no active template exists); a data changeset
    `NNN-update-amendment-template.xml` (registered last; precondition on the seeded body, so an edited template is
    not overwritten) with the docx wording, readable tokens, the work / room / qty / unit / price / value table and
    without the duplicated free-text line. The merge engine is plain `{Token}` substitution, so the table rows need
    an HTML-safe rendering path in the body → XHTML conversion (to be confirmed in `PdfFreezeService`).
  - User decision: `{Data podpisania umowy}` is the document creation date (`{document.createdAt}`).
  - Fix: `AmendmentSigningService.sendForSigning` sets `templateLocale = "PL"` and calls
    `SignableDocumentService.generate`; when no active AMENDMENT template exists (404) it falls back to the old
    `renderBody`. New resolver `service/signing/merge/AmendmentTemplateResolver` (the bean name
    `AmendmentMergeResolver` is taken by `execution.amendment`) finds the amendment through `doc.sourceRef` and
    supplies `amendment.number`, `amendment.previousEndDate`, `amendment.newEndDate`, `amendment.linesRows`
    (one `<tr>` per line: work, room, quantity, unit, unit net price, net value) and `amendment.totalNet`.
    `TemplateViewTokens` maps readable print-DTO tokens (`client.name`, `executor.nip`, `document.createdAt`, ...)
    to the existing resolver tokens; `DefaultTemplateMergeEngine.resolve` uses `TemplateViewTokens.canonical`.
    `PdfFreezeService.bodyToXhtml` renders the HTML body (with table CSS) instead of the title only. Changeset
    `281-update-amendment-template-pl.xml` replaces the AMENDMENT/PL body with the docx wording, only where the
    body is still the seeded `Aneks nr _____ do Umowy%` text.
  - _Requirements: FOR-06-09 document generation; FOR-05-08 templates_
  - _Depends on: FOR-06-08 Round 1 #2 (per-room lines)_
- [x] 2. After creating the annex and choosing the signing method there are no visible signing controls
  - Triage: the amendment signatures are created with a signer role (CLIENT / MANAGER) but `signerUserId = null`
    (`AmendmentSigningService.amendmentSigners` ~330-340). The document action bar treats a signature as the
    caller's own only when `signature.signerUserId === currentUser.id` (`DocumentActionBar.tsx` ~103-123), so no
    one gets sign / scan actions; with the default PRINT method nothing is shown. Also, after sending, the
    amendments tab does not open the document or select the amendment, and its progress box has only a link.
    Layer: both.
  - Fix plan: bind the real signer user ids when the document is sent (CLIENT → the project's active CLIENT member;
    MANAGER → the project manager / the sender), so the existing action bar shows the controls; keep the role for
    display. After a successful send, the panel selects the amendment and offers "Open document" (sign / download)
    directly. No changeset; new i18n keys only if a new button label is needed.
  - Fix: `AmendmentSigningService.amendmentSigners(projectId)` binds the signers at send time: every ACTIVE CLIENT
    member of the project, and the sending user as MANAGER. After a successful send `SendForSigningDialog` returns
    the sent amendment and `AmendmentsPanel` navigates to `/projects/{id}/documentSigning/{docId}`, where the
    existing `DocumentActionBar` shows sign / scan to the bound signer. No changeset, no new i18n keys.
  - _Requirements: FOR-06-09 signing ceremony_
  - _Depends on: none_
- [x] V1. Validate Round 1 in browser
  - Create an annex with works in several rooms, send for signing (PRINT and electronic): the preview is the full
    template document with the client / executor data, annex number, dates and a row per work / room; the signer
    sees the sign / scan controls and can complete signing; after signing the amendment is EFFECTIVE.
  - Results (2026-11-29):
    | # | Check | Result |
    |---|---|---|
    | 1 | Dev, project 5: annex sent for signing → document 3 | AMENDMENT/PL template, `template_locale = PL`; the MANAGER signed it on the tablet from the document screen (signing controls visible) ✅ |
    | 2 | Local, amendment 19 (5 lines) → document 142 | Full template: executor requisites, client, annex number, contract date = creation date, works table with one row per work / room / qty / unit / price / value, total 5 919,20 PLN ✅ |
    | 3 | Signers of document 142 | MANAGER bound to the sender (user 11), CLIENT bound to the project's client member (user 23906); both signed, amendment EFFECTIVE ✅ |
  - Not covered: `{Poprzednia / Nowa data zakończenia}` print `«___»` on project 9617 because it has no end date
    (expected for that project).
  - _Depends on: 1, 2_

## Parallel execution plan (waves) — Round 1

- **Wave 1 (parallel):** 2 — signer binding / UI; 1 — template document (after FOR-06-08 Round 1 #2 lands).
- **Wave 2:** V1.
