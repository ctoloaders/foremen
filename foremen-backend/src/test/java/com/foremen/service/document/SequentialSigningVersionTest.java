package com.foremen.service.document;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.config.image.ImageStorageProperties;
import com.foremen.dao.DocumentSignatureDao;
import com.foremen.dao.DocumentVersionDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.SignableDocumentDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.DocumentMediaKind;
import com.foremen.dao.model.DocumentSignatureEntity;
import com.foremen.dao.model.DocumentStatus;
import com.foremen.dao.model.DocumentVersionEntity;
import com.foremen.dao.model.DocumentVersionKind;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.SignableDocumentTypeEntity;
import com.foremen.dao.model.SignatureLevel;
import com.foremen.dao.model.SignatureMethod;
import com.foremen.dao.model.SignatureStatus;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.document.mapper.DocumentDtoMapper;
import com.foremen.service.image.ImageStorage;
import com.foremen.service.signing.SigningAuthorizationGuard;
import com.foremen.service.signing.SigningProgressCalculator;
import com.foremen.service.signing.provider.SignatureProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * FOR-05-08 Round 11 item 5: signers sign one after another, and the file to sign on is only the
 * previous version (the original for the first signer, the last uploaded signed copy for each next
 * one). The original keeps its own checksum.
 */
class SequentialSigningVersionTest {

    private static final Long DOCUMENT_ID = 900L;
    private static final Long PROJECT_ID = 5L;
    private static final Long FIRST = 11L;
    private static final Long SECOND = 12L;
    private static final String ORIGINAL_KEY = "signable-documents/original.pdf";
    private static final String ORIGINAL_HASH = "a".repeat(64);

    private SignableDocumentDao documentDao;
    private DocumentMediaService mediaService;
    private SignableDocumentService documentService;
    private ImageStorage storage;
    private InMemoryVersions versions;
    private DocumentVersionService versionService;
    private SignatureService service;
    private SignableDocumentEntity doc;

    @BeforeEach
    void setUp() {
        documentDao = mock(SignableDocumentDao.class);
        DocumentSignatureDao signatureDao = mock(DocumentSignatureDao.class);
        mediaService = mock(DocumentMediaService.class);
        documentService = mock(SignableDocumentService.class);
        DocumentDtoMapper dtoMapper = mock(DocumentDtoMapper.class);
        storage = mock(ImageStorage.class);
        versions = new InMemoryVersions();
        versionService = new DocumentVersionService(versions.dao,
                storage, new ImageStorageProperties(null, null, null, null, null, null, 600L));
        service = new SignatureService(documentDao, signatureDao, mock(ProjectMemberDao.class), mock(UserDao.class),
                mediaService, mock(SignatureProvider.class), documentService, new SigningAuthorizationGuard(),
                new SigningProgressCalculator(), dtoMapper, mock(ApplicationEventPublisher.class));
        service.setVersionService(versionService);

        doc = new SignableDocumentEntity();
        doc.setId(DOCUMENT_ID);
        ProjectEntity project = new ProjectEntity();
        project.setId(PROJECT_ID);
        doc.setProject(project);
        SignableDocumentTypeEntity type = new SignableDocumentTypeEntity();
        type.setCode("CONTRACT_WORKS");
        doc.setDocumentType(type);
        doc.setStatus(DocumentStatus.PENDING_SIGNATURES);
        doc.setDocumentUri(ORIGINAL_KEY);
        doc.setContentHash(ORIGINAL_HASH);
        doc.setSignatures(new ArrayList<>(List.of(
                signature(1L, FIRST), signature(2L, SECOND))));

        when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(doc));
        lenient().when(documentDao.save(any(SignableDocumentEntity.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(signatureDao.save(any(DocumentSignatureEntity.class))).thenAnswer(i -> i.getArgument(0));
        lenient().when(dtoMapper.toDto(any(SignableDocumentEntity.class))).thenReturn(new SignableDocumentDto(
                DOCUMENT_ID, PROJECT_ID, "CONTRACT_WORKS", DocumentStatus.PENDING_SIGNATURES, null, null, null,
                null, null, null, null, List.of(), List.of(), List.of(), null));
        lenient().when(storage.signedDownloadUrl(anyString(), anyLong()))
                .thenAnswer(i -> "https://signed/" + i.getArgument(0));
        lenient().when(mediaService.upload(eq(DOCUMENT_ID), any(), eq(DocumentMediaKind.SCAN)))
                .thenAnswer(i -> new DocumentMediaSummaryDto(77L, "scan.pdf", "application/pdf", 4L,
                        "document-media/scan-by-" + currentUser() + ".pdf", DocumentMediaKind.SCAN));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("the first signer downloads the original; after a scan the next signer downloads that scan")
    void copyToSignIsThePreviousVersion() {
        DocumentVersionService.SignCopy first = versionService.signCopy(doc);
        assertThat(first.kind()).isEqualTo(DocumentVersionKind.ORIGINAL);
        assertThat(first.url()).isEqualTo("https://signed/" + ORIGINAL_KEY);
        assertThat(first.sha256()).isEqualTo(ORIGINAL_HASH);

        authenticate(FIRST);
        service.completeViaScan(DOCUMENT_ID, pdf("first signed"));

        DocumentVersionService.SignCopy second = versionService.signCopy(doc);
        assertThat(second.kind()).isEqualTo(DocumentVersionKind.SIGNED_VERSION);
        assertThat(second.sequence()).isEqualTo(1);
        assertThat(second.url()).isEqualTo("https://signed/document-media/scan-by-11.pdf");
        assertThat(second.sha256()).isEqualTo(DocumentVersionService.sha256Hex("first signed".getBytes()));

        // The original is never rewritten.
        assertThat(doc.getDocumentUri()).isEqualTo(ORIGINAL_KEY);
        assertThat(doc.getContentHash()).isEqualTo(ORIGINAL_HASH);
        assertThat(versions.rows.get(0).getSha256()).isEqualTo(ORIGINAL_HASH);
    }

    @Test
    @DisplayName("the second signer cannot sign before the first one (409), and can after")
    void signersSignInOrder() {
        authenticate(SECOND);
        assertThatThrownBy(() -> service.completeViaScan(DOCUMENT_ID, pdf("too early")))
                .isInstanceOf(ForemenApiException.class)
                .satisfies(e -> {
                    assertThat(((ForemenApiException) e).getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(((ForemenApiException) e).getMessageCode())
                            .isEqualTo("error.document.signing.notYourTurn");
                });
        verify(mediaService, never()).upload(anyLong(), any(), any());
        assertThat(doc.getSignatures().get(1).getStatus()).isEqualTo(SignatureStatus.PENDING);

        authenticate(FIRST);
        service.completeViaScan(DOCUMENT_ID, pdf("first"));
        authenticate(SECOND);
        service.completeViaScan(DOCUMENT_ID, pdf("second"));

        assertThat(doc.getSignatures()).allMatch(s -> s.getStatus() == SignatureStatus.SIGNED);
        assertThat(versions.rows).extracting(DocumentVersionEntity::getSequence).containsExactly(0, 1, 2);
        assertThat(versions.rows.get(2).getSha256()).isEqualTo(DocumentVersionService.sha256Hex("second".getBytes()));
    }

    @Test
    @DisplayName("a declined earlier signer does not hold the line")
    void declinedEarlierSignerDoesNotBlock() {
        doc.getSignatures().get(0).setStatus(SignatureStatus.DECLINED);
        authenticate(SECOND);
        service.completeViaScan(DOCUMENT_ID, pdf("second"));
        assertThat(doc.getSignatures().get(1).getStatus()).isEqualTo(SignatureStatus.SIGNED);
    }

    @Test
    @DisplayName("nothing to sign on while DRAFT")
    void noCopyWhileDraft() {
        doc.setStatus(DocumentStatus.DRAFT);
        assertThat(versionService.signCopy(doc)).isNull();
    }

    // --- helpers -------------------------------------------------------------------------------

    private DocumentSignatureEntity signature(Long id, Long userId) {
        DocumentSignatureEntity s = new DocumentSignatureEntity();
        s.setId(id);
        s.setDocument(doc);
        UserEntity u = new UserEntity();
        u.setId(userId);
        s.setSignerUser(u);
        s.setMethod(SignatureMethod.PRINT);
        s.setLevel(SignatureLevel.AdES);
        s.setStatus(SignatureStatus.PENDING);
        return s;
    }

    private static MockMultipartFile pdf(String content) {
        return new MockMultipartFile("file", "scan.pdf", "application/pdf", content.getBytes());
    }

    private static void authenticate(Long userId) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                String.valueOf(userId), "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private static String currentUser() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }

    /** A {@link DocumentVersionDao} backed by a list, with the unique (document, sequence) rule. */
    private static final class InMemoryVersions {
        final List<DocumentVersionEntity> rows = new ArrayList<>();
        final DocumentVersionDao dao = mock(DocumentVersionDao.class);

        InMemoryVersions() {
            lenient().when(dao.findByDocumentIdOrderBySequenceAsc(anyLong())).thenAnswer(i -> List.copyOf(rows));
            lenient().when(dao.findFirstByDocumentIdOrderBySequenceDesc(anyLong()))
                    .thenAnswer(i -> rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(rows.size() - 1)));
            lenient().when(dao.save(any(DocumentVersionEntity.class))).thenAnswer(i -> add(i.getArgument(0)));
            lenient().when(dao.saveAndFlush(any(DocumentVersionEntity.class))).thenAnswer(i -> add(i.getArgument(0)));
        }

        private DocumentVersionEntity add(DocumentVersionEntity v) {
            for (DocumentVersionEntity r : rows) {
                if (r.getSequence() == v.getSequence()) {
                    throw new org.springframework.dao.DataIntegrityViolationException("uq_document_versions_sequence");
                }
            }
            v.setId((long) rows.size() + 1);
            v.setCreatedDate(LocalDateTime.now());
            rows.add(v);
            return v;
        }
    }
}
