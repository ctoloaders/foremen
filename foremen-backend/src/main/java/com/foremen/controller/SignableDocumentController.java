package com.foremen.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.service.document.CreateDocumentRequest;
import com.foremen.service.document.DeclineRequest;
import com.foremen.service.document.EditSignersInput;
import com.foremen.service.document.DocumentBodyInput;
import com.foremen.service.document.DocumentMediaService;
import com.foremen.service.document.DocumentMediaSummaryDto;
import com.foremen.service.document.FormFieldValuesInput;
import com.foremen.service.document.RequestSignaturesInput;
import com.foremen.service.document.SignRequest;
import com.foremen.service.document.SignableDocumentDto;
import com.foremen.service.document.SignableDocumentService;
import com.foremen.service.document.SignatureService;
import com.foremen.service.document.SigningProgressDto;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-08 (Requirements 8.1, 8.2, 8.6, 9.2, 13.1, 13.2; design §Backend controllers): the
 * project-scoped {@code /api/signable-documents} controller — the single HTTP surface for the
 * document + signing lifecycle of Requirement 13.1. It is a thin delegator: every lifecycle decision
 * lives in {@link SignableDocumentService} (create / generate / saveBody / requestSignatures /
 * fillFormFields / voidDocument / progress), every per-method signature completion / decline in
 * {@link SignatureService}, and all media handling in {@link DocumentMediaService}.
 *
 * <h2>ABAC guarding (R8.1, R8.2, R8.6, per {@code entity-creation-rules} step 3)</h2>
 * The class carries {@link PermissionResource @PermissionResource("SIGNABLE_DOCUMENTS")}; every
 * handler carries a method-level {@link RequiresPermission @RequiresPermission} mapping to the
 * standard CRUD operations of the seeded {@code SIGNABLE_DOCUMENTS} resource (changeset 145), so the
 * controller is <b>fully annotated</b> and {@code PermissionAnnotationValidator} classifies it
 * COMPLETE at startup (R8.6). The mapping uses only standard CRUD — <b>no new ABAC operation</b> is
 * introduced for signing (R8.2):
 * <ul>
 *   <li>reads ({@code list}, {@code read}, {@code document} download, {@code media} list,
 *       {@code progress}) &rarr; {@code READ};</li>
 *   <li>{@code create} &rarr; {@code CREATE};</li>
 *   <li>every mutation / signing action ({@code generate}, {@code body}, {@code request-signatures},
 *       {@code form-fields}, {@code sign}, {@code sign-tablet}, {@code sign-provider}, {@code decline},
 *       {@code media} upload) &rarr; {@code UPDATE} — a signer completing / declining their own
 *       signature is an {@code UPDATE} of the document (R8.2);</li>
 *   <li>destructive actions ({@code void}, {@code media} delete) &rarr; {@code DELETE}.</li>
 * </ul>
 *
 * <p>The coarse CRUD grant is further narrowed server-side: {@link SignableDocumentService} and
 * {@link SignatureService} run {@code SigningAuthorizationGuard} so a CLIENT may only sign / decline /
 * fill their own fields and never create / generate / request / void (R8.4), and
 * {@link SignableDocumentService}'s {@code ProjectScopedService} project filtering restricts every
 * by-id read / mutation to the caller's accessible projects (R1.8). Client-reachable responses are
 * the confidentiality-safe {@link SignableDocumentDto} graph that never carries a cost / estimate /
 * margin field (R9.6, R13.3).
 */
@RestController
@RequestMapping("/api/signable-documents")
@RequiredArgsConstructor
@PermissionResource("SIGNABLE_DOCUMENTS")
public class SignableDocumentController {

    private static final String RESOURCE = "SIGNABLE_DOCUMENTS";
    private static final String READ = "READ";
    private static final String CREATE = "CREATE";
    private static final String UPDATE = "UPDATE";
    private static final String DELETE = "DELETE";

    private final SignableDocumentService documentService;
    private final SignatureService signatureService;
    private final DocumentMediaService mediaService;

    /** Content checks of uploaded signed files (Round 11 item 6); optional so hand-built tests need no change. */
    private com.foremen.service.document.check.DocumentContentCheckService contentCheckService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setContentCheckService(com.foremen.service.document.check.DocumentContentCheckService service) {
        this.contentCheckService = service;
    }

    // --- reads (R13.1, R13.2 → READ) ---

    /**
     * Lists the signing documents of a project (R9.1, R13.1). Project membership is enforced by
     * {@link SignableDocumentService}'s {@code ProjectScopedService} filtering, so a caller only ever
     * sees documents of projects they may access.
     *
     * @param projectId the project whose documents to list
     * @return the project's documents as client-reachable DTOs
     */
    @GetMapping
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<List<SignableDocumentDto>> list(@RequestParam Long projectId) {
        return ResponseEntity.ok(documentService.listByProject(projectId));
    }

    /**
     * Reads one document by id with its signatures, media, form fields, and derived progress (R9.2,
     * R13.1).
     *
     * @param id the document id
     * @return the document DTO
     */
    @GetMapping("/{id}")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<SignableDocumentDto> read(@PathVariable Long id) {
        return ResponseEntity.ok(documentService.read(id));
    }

    /**
     * The aggregate signing progress of a document — signed / total counts + the outstanding signer
     * list (R4.5, R9.4).
     *
     * @param id the document id
     * @return the signing-progress DTO
     */
    @GetMapping("/{id}/progress")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<SigningProgressDto> progress(@PathVariable Long id) {
        return ResponseEntity.ok(documentService.progress(id));
    }

    /**
     * The downloadable document artifact reference — the DRAFT body / frozen PDF object-storage uri
     * and content hash (R13.1). The bytes live in object storage (FOR-12); this returns the stored
     * reference the client resolves/streams, consistent with the object-key storage model.
     *
     * @param id the document id
     * @return the document's artifact reference
     */
    /**
     * The current DRAFT body token-text for the pre-send preview (the same content the template
     * editor renders). Returns {@code { body: null }} once the document leaves {@code DRAFT} — a
     * frozen document is previewed/downloaded via the signed artifact URL, not as text. READ.
     *
     * @param id the document id
     * @return the DRAFT body token-text, or {@code null}
     */
    @GetMapping("/{id}/body")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<DocumentBodyRef> body(@PathVariable Long id) {
        return ResponseEntity.ok(new DocumentBodyRef(documentService.bodyText(id)));
    }

    /**
     * Merges the active template with the project for a DRAFT preview. Does not persist the body.
     * {@code SIGNABLE_DOCUMENTS} READ.
     */
    @GetMapping("/{id}/merge-preview")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<com.foremen.service.document.DocumentMergePreviewDto> mergePreview(
            @PathVariable Long id) {
        return ResponseEntity.ok(documentService.mergePreview(id));
    }

    @GetMapping("/{id}/document")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<DocumentArtifactRef> document(@PathVariable Long id) {
        SignableDocumentDto doc = documentService.read(id);
        // The stored `documentUri` is a PRIVATE object key; resolve it to a short-lived, one-time
        // signed download URL (keyless, via the IAM signBlob service). When storage is unconfigured
        // or there is no artifact yet, the signed URL is null and the client shows "no artifact".
        // FOR-05-08 bug-report Round 1: documentUri is the signed copy (tablet signatures stamped in)
        // when one exists; originalUri is then the unsigned frozen PDF. contentHash always anchors
        // the original frozen PDF.
        SignableDocumentService.DownloadUrls urls = documentService.downloadUrls(id);
        return ResponseEntity.ok(new DocumentArtifactRef(urls.documentUrl(), doc.contentHash(), urls.originalUrl()));
    }

    /**
     * Lists the evidence / attachment media of a document (R7.1, R9.2).
     *
     * @param id the document id
     * @return the document's media summaries
     */
    @GetMapping("/{id}/media")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<List<DocumentMediaSummaryDto>> listMedia(@PathVariable Long id) {
        // A CLIENT must not reach the media of a draft or voided document (Round 11 item 2).
        documentService.assertReadable(id);
        return ResponseEntity.ok(mediaService.list(id));
    }

    /**
     * The file to download and sign on: only the previous version (Round 11 item 5). The original for
     * the first signer, the last uploaded signed copy for each next one. {@code SIGNABLE_DOCUMENTS}
     * READ. The body is {@code null} while the document is a draft.
     */
    @GetMapping("/{id}/sign-copy")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<com.foremen.service.document.DocumentVersionService.SignCopy> signCopy(
            @PathVariable Long id) {
        return ResponseEntity.ok(documentService.signCopy(id));
    }

    /** The version chain of a document, oldest first: kind, checksum, file name. READ. */
    @GetMapping("/{id}/versions")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<List<com.foremen.service.document.DocumentVersionService.VersionDto>> versions(
            @PathVariable Long id) {
        return ResponseEntity.ok(documentService.versions(id));
    }

    /**
     * Suggested place of the caller's tablet initials on the document, as fractions of the page.
     * READ. {@code client=true} suggests the client field, otherwise the executor field.
     */
    @GetMapping("/{id}/sign-placement")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<com.foremen.service.document.pdf.PdfSignatureStamper.Placement> signPlacement(
            @PathVariable Long id, @RequestParam(name = "client", defaultValue = "false") boolean client) {
        return ResponseEntity.ok(documentService.suggestPlacement(id, client));
    }

    /** The stored content checks of the uploaded signed files, newest first. READ. */
    @GetMapping("/{id}/content-checks")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<List<com.foremen.service.document.check.DocumentContentCheckService.CheckDto>>
            contentChecks(@PathVariable Long id) {
        documentService.assertReadable(id);
        return ResponseEntity.ok(contentCheckService == null ? List.of() : contentCheckService.list(id));
    }

    // --- create (R1.1, R13.1 → CREATE) ---

    /**
     * Creates a {@code DRAFT} document bound to a project + type (R1.1, R13.1). A CLIENT caller is
     * rejected by the service-layer {@code SigningAuthorizationGuard} (R8.4).
     *
     * @param request the create payload
     * @return the created DRAFT document DTO
     */
    @PostMapping
    @RequiresPermission(resource = RESOURCE, operation = CREATE)
    public ResponseEntity<SignableDocumentDto> create(@RequestBody CreateDocumentRequest request) {
        return ResponseEntity.ok(documentService.create(request));
    }

    // --- mutations / signing actions (R8.2 → UPDATE) ---

    /**
     * Renders the active template body into the DRAFT body by merge (R3.5, R13.1); rejected once the
     * document leaves {@code DRAFT}. Signing is an {@code UPDATE} — no new operation (R8.2).
     *
     * @param id the DRAFT document id
     * @return the document DTO with the generated body
     */
    @PostMapping("/{id}/generate")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> generate(@PathVariable Long id) {
        return ResponseEntity.ok(documentService.generate(id));
    }

    /**
     * Saves an edited DRAFT body (the template-editor save path, R3.5, R13.1); rejected once the
     * document leaves {@code DRAFT}.
     *
     * @param id   the DRAFT document id
     * @param body the new DRAFT body text
     * @return the document DTO with the saved body
     */
    @PutMapping("/{id}/body")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> saveBody(
            @PathVariable Long id, @RequestBody DocumentBodyInput body) {
        return ResponseEntity.ok(documentService.saveBody(id, body));
    }

    /**
     * The filled document of a DRAFT as a PDF, rendered on the fly for download. {@code READ}.
     */
    @GetMapping(value = "/{id}/draft-pdf", produces = "application/pdf")
    @RequiresPermission(resource = RESOURCE, operation = READ)
    public ResponseEntity<byte[]> draftPdf(@PathVariable Long id) {
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"document-" + id + ".pdf\"")
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                .body(documentService.draftPdf(id));
    }

    /**
     * "Make edits": returns a pending document with no signed signature to DRAFT so its text can be
     * changed. {@code SIGNABLE_DOCUMENTS} UPDATE.
     */
    @PostMapping("/{id}/reopen")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> reopen(@PathVariable Long id) {
        return ResponseEntity.ok(documentService.reopenForEdit(id));
    }

    /**
     * Voids a document that was sent for signing and creates a new draft copy with the same signer
     * set ready to send (Round 11 item 4). The pending signers are notified of the void.
     * {@code SIGNABLE_DOCUMENTS} UPDATE; the executor only (guard action REQUEST_SIGNATURES).
     */
    @PostMapping("/{id}/void-and-recreate")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<com.foremen.service.document.RecreatedDocumentDto> voidAndRecreate(
            @PathVariable Long id) {
        return ResponseEntity.ok(documentService.voidAndRecreate(id));
    }

    /**
     * Stores which client and which executor representative the document data comes from
     * (Round 11 item 3). DRAFT only. {@code SIGNABLE_DOCUMENTS} UPDATE.
     */
    @PutMapping("/{id}/data-sources")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> dataSources(
            @PathVariable Long id, @RequestBody com.foremen.service.document.DataSourcesInput input) {
        return ResponseEntity.ok(documentService.saveDataSources(id, input));
    }

    /**
     * Creates a DRAFT whose document is an uploaded PDF (Round 11 item 5): the file is the original,
     * with its own checksum, and is never rewritten. {@code SIGNABLE_DOCUMENTS} CREATE.
     */
    @PostMapping(value = "/upload", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequiresPermission(resource = RESOURCE, operation = CREATE)
    public ResponseEntity<SignableDocumentDto> upload(
            @RequestParam Long projectId, @RequestParam Long documentTypeId,
            @RequestParam(required = false) String title, @RequestPart("file") MultipartFile file) {
        return ResponseEntity.ok(documentService.createFromUpload(projectId, documentTypeId, title, file));
    }

    /**
     * A signer switches the method of their own pending signature (scan, tablet or Zaufany Profil).
     * {@code SIGNABLE_DOCUMENTS} UPDATE; authorized as a SIGN on the caller's own record.
     */
    @PutMapping("/{id}/signatures/{signatureId}/method")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> changeMethod(
            @PathVariable Long id, @PathVariable Long signatureId,
            @RequestBody ChangeMethodRequest request) {
        return ResponseEntity.ok(signatureService.changeOwnMethod(
                id, signatureId, request == null ? null : request.method()));
    }

    /** Body of {@code PUT /{id}/signatures/{signatureId}/method}. */
    public record ChangeMethodRequest(com.foremen.dao.model.SignatureMethod method) { }

    /**
     * Completes a Podpis Zaufany signature: the signer signs the document on gov.pl and uploads the
     * signed file (PDF) as evidence. {@code SIGNABLE_DOCUMENTS} UPDATE.
     */
    @PostMapping("/{id}/sign-pz")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> signPz(
            @PathVariable Long id, @RequestPart("file") MultipartFile file) {
        return ResponseEntity.ok(signatureService.completeViaPz(id, file));
    }

    /**
     * Requests signatures: freezes the immutable PDF, sets {@code contentHash}, creates one
     * {@code PENDING} signature per resolved signer ({@code >= 1}), and moves the document to
     * {@code PENDING_SIGNATURES} (R1.5, R4.2, R13.1). Each designated signer is notified
     * (best-effort) by the service's after-commit event.
     *
     * @param id    the DRAFT document id
     * @param input the signing method + optional level + signer set
     * @return the frozen, pending document DTO
     */
    @PostMapping("/{id}/request-signatures")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> requestSignatures(
            @PathVariable Long id, @RequestBody RequestSignaturesInput input) {
        return ResponseEntity.ok(documentService.requestSignatures(id, input));
    }

    /**
     * Edits the designated-signer set of a {@code PENDING_SIGNATURES} document (signer management):
     * adds new signers, removes still-{@code PENDING} signers (hard delete), and changes a pending
     * signer's signing method/level — all without re-freezing the artifact and staying
     * {@code PENDING_SIGNATURES} (R8.2 → {@code UPDATE}). Reserved for the executor by the
     * service-layer {@code SigningAuthorizationGuard} (MANAGER/ADMIN, FOREMAN for owned types; never
     * CLIENT). At least one pending signer must remain after the edit.
     *
     * @param id    the {@code PENDING_SIGNATURES} document id
     * @param input the signer edit (add / remove / change sections)
     * @return the document DTO with the edited signer set
     */
    @PutMapping("/{id}/signers")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> editSigners(
            @PathVariable Long id, @RequestBody EditSignersInput input) {
        return ResponseEntity.ok(documentService.editSigners(id, input));
    }

    /**
     * Fills the document's form-field values (R3.6, R13.1); permitted only while
     * {@code PENDING_SIGNATURES}. A CLIENT caller is limited server-side to their own fields (R8.4).
     *
     * @param id    the {@code PENDING_SIGNATURES} document id
     * @param input the form-field values to apply (by key)
     * @return the document DTO with the updated form fields
     */
    @PutMapping("/{id}/form-fields")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> fillFormFields(
            @PathVariable Long id, @RequestBody FormFieldValuesInput input) {
        return ResponseEntity.ok(documentService.fillFormFields(id, input));
    }

    /**
     * Completes the caller's {@code PRINT} signature by uploading the wet-ink scan as evidence (R6.2,
     * R13.1). The scan is stored first; only then is the signature marked {@code SIGNED} (Property 16).
     *
     * @param id   the {@code PENDING_SIGNATURES} document id
     * @param file the wet-ink scan evidence
     * @return the (possibly now-{@code SIGNED}) document DTO
     */
    @PostMapping("/{id}/sign")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> sign(
            @PathVariable Long id, @RequestPart("file") MultipartFile file) {
        return ResponseEntity.ok(signatureService.completeViaScan(id, file));
    }

    /**
     * Completes a {@code TABLET_INITIALS} signature by uploading the captured on-tablet
     * {@code parafka} image as evidence (R6.3, R13.1). The image is stored first; only then is the
     * signature marked {@code SIGNED} (Property 16).
     *
     * <p>When {@code signatureId} is omitted the caller completes their <b>own</b> pending
     * {@code TABLET_INITIALS} signature. When {@code signatureId} is supplied this is the on-site
     * manager-assisted flow — a MANAGER/ADMIN lets a designated signer (e.g. the CLIENT) paraph on
     * the manager's device, completing <b>that</b> signer's signature; the service authorizes the
     * caller as MANAGER/ADMIN (SIGN_ON_BEHALF) and validates the target is a PENDING
     * TABLET_INITIALS row of this document.
     *
     * @param id          the {@code PENDING_SIGNATURES} document id
     * @param file        the captured initial image evidence
     * @param signatureId the designated signer's signature to complete, or {@code null} for own
     * @return the (possibly now-{@code SIGNED}) document DTO
     */
    @PostMapping("/{id}/sign-tablet")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> signTablet(
            @PathVariable Long id,
            @RequestPart("file") MultipartFile file,
            @RequestParam(name = "signatureId", required = false) Long signatureId,
            @RequestParam(name = "page", required = false) Integer page,
            @RequestParam(name = "x", required = false) Double x,
            @RequestParam(name = "y", required = false) Double y,
            @RequestParam(name = "width", required = false) Double width) {
        // Round 11 item 5: the signer may place the initials; all four values or none.
        com.foremen.service.document.pdf.PdfSignatureStamper.Placement placement =
                page == null || x == null || y == null || width == null ? null
                        : new com.foremen.service.document.pdf.PdfSignatureStamper.Placement(page, x, y, width);
        return ResponseEntity.ok(signatureService.completeViaTablet(id, file, signatureId, placement));
    }

    /**
     * Initiates / advances the caller's {@code ONLINE} / {@code PODPIS_GOV_PL} provider ceremony
     * (R6.4, R13.1). The signature stays {@code PENDING} until the provider webhook
     * ({@code SignatureCallbackController}) arrives; the {@code SIGNED} transition is gated there by
     * the hash-integrity check against the frozen artifact.
     *
     * @param id      the {@code PENDING_SIGNATURES} document id
     * @param request the sign request (optional explicit signer)
     * @return the document DTO with the ceremony initiated (still pending)
     */
    @PostMapping("/{id}/sign-provider")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> signProvider(
            @PathVariable Long id, @RequestBody SignRequest request) {
        return ResponseEntity.ok(signatureService.completeViaProvider(id, request));
    }

    /**
     * Declines the caller's own signature with a reason (R4.4, R13.1); does NOT by itself void the
     * document. A decline is an {@code UPDATE} of the document (R8.2).
     *
     * @param id      the {@code PENDING_SIGNATURES} document id
     * @param request the decline payload carrying the reason
     * @return the document DTO with the caller's signature declined
     */
    @PostMapping("/{id}/decline")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> decline(
            @PathVariable Long id, @RequestBody DeclineRequest request) {
        return ResponseEntity.ok(signatureService.decline(id, request));
    }

    /**
     * Uploads an evidence / attachment media file to a document (R7.1, R13.1) — an additive mutation
     * of the document, so {@code UPDATE} (R8.2).
     *
     * @param id   the document id
     * @param file the media file to store
     * @return the updated document DTO
     */
    @PostMapping("/{id}/media")
    @RequiresPermission(resource = RESOURCE, operation = UPDATE)
    public ResponseEntity<SignableDocumentDto> uploadMedia(
            @PathVariable Long id, @RequestPart("file") MultipartFile file) {
        mediaService.upload(id, file, com.foremen.dao.model.DocumentMediaKind.ATTACHMENT);
        return ResponseEntity.ok(documentService.read(id));
    }

    // --- destructive actions (→ DELETE) ---

    /**
     * Voids a {@code DRAFT} / {@code PENDING_SIGNATURES} document (R1.3, R1.7, R13.1); a
     * {@code SIGNED} document is terminal and rejected. Still-pending signers are notified
     * (best-effort) by the service's after-commit event. A void is a destructive lifecycle action
     * &rarr; {@code DELETE}.
     *
     * @param id the document id to void
     * @return the voided document DTO
     */
    @PostMapping("/{id}/void")
    @RequiresPermission(resource = RESOURCE, operation = DELETE)
    public ResponseEntity<SignableDocumentDto> voidDocument(@PathVariable Long id) {
        return ResponseEntity.ok(documentService.voidDocument(id));
    }

    /**
     * Deletes an evidence / attachment media row (R7.4, R13.1); refused for media backing a
     * {@code SIGNED} signature. A media delete is destructive &rarr; {@code DELETE}.
     *
     * @param id      the owning document id (path scope)
     * @param mediaId the media id to delete
     * @return 204 No Content
     */
    @DeleteMapping("/{id}/media/{mediaId}")
    @RequiresPermission(resource = RESOURCE, operation = DELETE)
    public ResponseEntity<Void> deleteMedia(@PathVariable Long id, @PathVariable Long mediaId) {
        mediaService.delete(mediaId);
        return ResponseEntity.noContent().build();
    }

    /**
     * The downloadable artifact reference of a document — the object-storage uri + content hash of
     * the DRAFT body / frozen PDF (R13.1). Carries no cost / estimate / margin data (R9.6, R13.3).
     *
     * @param documentUri the DRAFT body / frozen PDF object-storage uri, or {@code null}
     * @param contentHash the sha-256 of the body / frozen PDF, or {@code null}
     */
    public record DocumentArtifactRef(String documentUri, String contentHash, String originalUri) {
    }

    /**
     * The DRAFT body token-text for the pre-send preview (R9.2). {@code null} once the document is
     * no longer {@code DRAFT}. Carries no cost/estimate/margin data (R9.6, R13.3).
     *
     * @param body the DRAFT body token-text, or {@code null}
     */
    public record DocumentBodyRef(String body) {
    }
}
