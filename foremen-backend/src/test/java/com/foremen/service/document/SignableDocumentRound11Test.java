package com.foremen.service.document;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.SignableDocumentDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.DocumentFormFieldEntity;
import com.foremen.dao.model.DocumentSignatureEntity;
import com.foremen.dao.model.DocumentStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.SignableDocumentTypeEntity;
import com.foremen.dao.model.SignatureLevel;
import com.foremen.dao.model.SignatureMethod;
import com.foremen.dao.model.SignatureStatus;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectAccessCache;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;
import com.foremen.service.document.mapper.DocumentDtoMapper;
import com.foremen.service.signing.DocumentStatusMachine;
import com.foremen.service.signing.SigningAuthorizationGuard;
import com.foremen.service.signing.SigningProgressCalculator;

import jakarta.persistence.EntityManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * FOR-05-08 Round 11: a CLIENT never sees a DRAFT or VOID document (item 2), a pending document is
 * immutable and is changed only by void-and-recreate (item 4), and the data-source choice is
 * validated and stored (item 3).
 */
@ExtendWith(MockitoExtension.class)
class SignableDocumentRound11Test {

    private static final Long DOCUMENT_ID = 500L;
    private static final Long PROJECT_ID = 42L;
    private static final Long CLIENT_ID = 7L;
    private static final Long MANAGER_ID = 8L;

    @Mock private SignableDocumentDao documentDao;
    @Mock private ProjectMemberDao projectMemberDao;
    @Mock private UserDao userDao;
    @Mock private MergeContextFactory mergeContextFactory;
    @Mock private DocumentDtoMapper dtoMapper;
    @Mock private ProjectAccessCache projectAccessCache;
    @Mock private AuditLogDao auditLogDao;
    @Mock private EntityManager entityManager;
    @Mock private ApplicationEventPublisher eventPublisher;

    private SignableDocumentService service;

    @BeforeEach
    void setUp() {
        service = new SignableDocumentService(
                documentDao, null, null, projectMemberDao, userDao, mergeContextFactory, null, dtoMapper,
                projectAccessCache, auditLogDao, entityManager, new DocumentStatusMachine(),
                new SigningProgressCalculator(), new SigningAuthorizationGuard(), null, null, null,
                eventPublisher, null, null);
        lenient().when(dtoMapper.toDto(any(SignableDocumentEntity.class))).thenAnswer(inv -> {
            SignableDocumentEntity d = inv.getArgument(0);
            return new SignableDocumentDto(d.getId(), PROJECT_ID, "CONTRACT_WORKS", d.getStatus(), null,
                    d.getTitle(), d.getSourceRef(), d.getTemplateLocale(), null, null, null,
                    List.of(), List.of(), List.of(), null);
        });
        lenient().when(projectAccessCache.get(anyLong())).thenReturn(Set.of(PROJECT_ID));
        lenient().when(documentDao.save(any(SignableDocumentEntity.class))).thenAnswer(inv -> {
            SignableDocumentEntity d = inv.getArgument(0);
            if (d.getId() == null) {
                d.setId(DOCUMENT_ID + 1);
            }
            return d;
        });
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // --- item 2: CLIENT visibility ---------------------------------------------------------

    @Test
    @DisplayName("CLIENT list asks only for PENDING_SIGNATURES and SIGNED documents")
    void clientListFiltersStatuses() {
        authenticate(CLIENT_ID, "CLIENT");
        member(CLIENT_ID, "CLIENT");
        when(documentDao.findByProjectIdAndStatusInOrderByIdDesc(eq(PROJECT_ID), anyCollection()))
                .thenReturn(List.of(document(DocumentStatus.PENDING_SIGNATURES)));

        List<SignableDocumentDto> list = service.listByProject(PROJECT_ID);

        assertThat(list).hasSize(1);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<DocumentStatus>> statuses = ArgumentCaptor.forClass(Collection.class);
        verify(documentDao).findByProjectIdAndStatusInOrderByIdDesc(eq(PROJECT_ID), statuses.capture());
        assertThat(statuses.getValue())
                .containsExactlyInAnyOrder(DocumentStatus.PENDING_SIGNATURES, DocumentStatus.SIGNED);
        verify(documentDao, never()).findByProjectIdOrderByIdDesc(anyLong());
    }

    @Test
    @DisplayName("MANAGER list returns every document, drafts included")
    void managerListIsUnfiltered() {
        authenticate(MANAGER_ID, "MANAGER");
        member(MANAGER_ID, "MANAGER");
        when(documentDao.findByProjectIdOrderByIdDesc(PROJECT_ID))
                .thenReturn(List.of(document(DocumentStatus.DRAFT), document(DocumentStatus.VOID)));

        assertThat(service.listByProject(PROJECT_ID)).hasSize(2);
        verify(documentDao, never()).findByProjectIdAndStatusInOrderByIdDesc(anyLong(), anyCollection());
    }

    @Test
    @DisplayName("CLIENT reading a DRAFT or VOID document by id gets 404, PENDING and SIGNED are readable")
    void clientByIdMatrix() {
        authenticate(CLIENT_ID, "CLIENT");
        member(CLIENT_ID, "CLIENT");
        for (DocumentStatus status : DocumentStatus.values()) {
            SignableDocumentEntity doc = document(status);
            when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(doc));
            boolean visible = status == DocumentStatus.PENDING_SIGNATURES || status == DocumentStatus.SIGNED;
            if (visible) {
                assertThat(service.progress(DOCUMENT_ID)).isNotNull();
            } else {
                assertApiError(() -> service.progress(DOCUMENT_ID), HttpStatus.NOT_FOUND, "error.entity.not.found");
                assertApiError(() -> service.bodyText(DOCUMENT_ID), HttpStatus.NOT_FOUND, "error.entity.not.found");
                assertApiError(() -> service.signCopy(DOCUMENT_ID), HttpStatus.NOT_FOUND, "error.entity.not.found");
            }
        }
    }

    @Test
    @DisplayName("MANAGER reads a DRAFT document by id")
    void managerReadsDraft() {
        authenticate(MANAGER_ID, "MANAGER");
        member(MANAGER_ID, "MANAGER");
        when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(document(DocumentStatus.DRAFT)));
        assertThat(service.progress(DOCUMENT_ID)).isNotNull();
    }

    // --- item 4: pending is immutable; void and recreate --------------------------------------

    @Test
    @DisplayName("reopen of a pending document is rejected 409 and leaves the signatures alone")
    void reopenRejected() {
        authenticate(MANAGER_ID, "MANAGER");
        member(MANAGER_ID, "MANAGER");
        SignableDocumentEntity doc = document(DocumentStatus.PENDING_SIGNATURES);
        doc.getSignatures().add(signature(doc, 1L, CLIENT_ID, SignatureStatus.PENDING));
        when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(doc));

        assertApiError(() -> service.reopenForEdit(DOCUMENT_ID), HttpStatus.CONFLICT, "error.document.frozen");
        assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PENDING_SIGNATURES);
        assertThat(doc.getSignatures()).hasSize(1);
    }

    @Test
    @DisplayName("void-and-recreate: old VOID, new DRAFT with the same fields and signers, one DOCUMENT_VOIDED")
    void voidAndRecreate() {
        authenticate(MANAGER_ID, "MANAGER");
        member(MANAGER_ID, "MANAGER");
        UserEntity manager = user(MANAGER_ID);
        when(userDao.findById(MANAGER_ID)).thenReturn(Optional.of(manager));
        SignableDocumentEntity old = document(DocumentStatus.PENDING_SIGNATURES);
        old.setTitle("Umowa");
        old.setSourceRef("12");
        old.setTemplateLocale("PL");
        old.setSignatureLevel(SignatureLevel.AdES);
        old.setDraftBody("Body {client.name}");
        old.setDataClientUser(user(CLIENT_ID));
        old.setDataRepresentativeUser(manager);
        DocumentFormFieldEntity field = new DocumentFormFieldEntity();
        field.setKey("room");
        field.setValue("A1");
        old.getFormFields().add(field);
        old.getSignatures().add(signature(old, 1L, MANAGER_ID, SignatureStatus.SIGNED));
        old.getSignatures().add(signature(old, 2L, CLIENT_ID, SignatureStatus.PENDING));
        when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(old));

        RecreatedDocumentDto result = service.voidAndRecreate(DOCUMENT_ID);

        assertThat(old.getStatus()).isEqualTo(DocumentStatus.VOID);
        ArgumentCaptor<SignableDocumentEntity> saved = ArgumentCaptor.forClass(SignableDocumentEntity.class);
        verify(documentDao, times(2)).save(saved.capture());
        SignableDocumentEntity copy = saved.getAllValues().get(1);
        assertThat(copy).isNotSameAs(old);
        assertThat(copy.getStatus()).isEqualTo(DocumentStatus.DRAFT);
        assertThat(copy.getTitle()).isEqualTo("Umowa");
        assertThat(copy.getSourceRef()).isEqualTo("12");
        assertThat(copy.getTemplateLocale()).isEqualTo("PL");
        assertThat(copy.getDocumentUri()).isEqualTo("Body {client.name}");
        assertThat(copy.getDataClientUser().getId()).isEqualTo(CLIENT_ID);
        assertThat(copy.getDataRepresentativeUser().getId()).isEqualTo(MANAGER_ID);
        assertThat(copy.getFormFields()).extracting(DocumentFormFieldEntity::getKey).containsExactly("room");
        assertThat(copy.getSignatures()).isEmpty();

        assertThat(result.voidedDocumentId()).isEqualTo(DOCUMENT_ID);
        assertThat(result.signers()).extracting(RecreatedDocumentDto.PlannedSigner::signerUserId)
                .containsExactly(MANAGER_ID, CLIENT_ID);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher, times(1)).publishEvent(events.capture());
        DocumentNotificationEvent event = (DocumentNotificationEvent) events.getValue();
        assertThat(event.trigger()).isEqualTo(DocumentNotificationEvent.Trigger.DOCUMENT_VOIDED);
        assertThat(event.recipientUserIds()).containsExactly(CLIENT_ID); // only the still-pending signer
        verify(auditLogDao, times(2)).save(any(AuditLogEntity.class));
    }

    @Test
    @DisplayName("void-and-recreate of a DRAFT is rejected 409, and a CLIENT may not do it at all")
    void voidAndRecreateGuards() {
        authenticate(MANAGER_ID, "MANAGER");
        member(MANAGER_ID, "MANAGER");
        when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(document(DocumentStatus.DRAFT)));
        assertApiError(() -> service.voidAndRecreate(DOCUMENT_ID), HttpStatus.CONFLICT,
                "error.document.not.pending");

        SecurityContextHolder.clearContext();
        authenticate(CLIENT_ID, "CLIENT");
        member(CLIENT_ID, "CLIENT");
        when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(document(DocumentStatus.PENDING_SIGNATURES)));
        assertApiError(() -> service.voidAndRecreate(DOCUMENT_ID), HttpStatus.FORBIDDEN,
                "error.document.operation.forbidden");
    }

    // --- item 3: data-source choice ------------------------------------------------------------

    @Test
    @DisplayName("data sources: a project candidate is stored, a stranger is rejected 422, null resets")
    void dataSources() {
        authenticate(MANAGER_ID, "MANAGER");
        member(MANAGER_ID, "MANAGER");
        SignableDocumentEntity doc = document(DocumentStatus.DRAFT);
        when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(doc));
        UserEntity clientA = user(CLIENT_ID);
        UserEntity clientB = user(70L);
        UserEntity manager = user(MANAGER_ID);
        when(mergeContextFactory.candidates(PROJECT_ID)).thenReturn(
                new MergeContextFactory.Candidates(List.of(clientA, clientB), List.of(manager)));

        service.saveDataSources(DOCUMENT_ID, new DataSourcesInput(70L, MANAGER_ID, false));
        assertThat(doc.getDataClientUser()).isSameAs(clientB);
        assertThat(doc.getDataRepresentativeUser()).isSameAs(manager);

        assertApiError(() -> service.saveDataSources(DOCUMENT_ID, new DataSourcesInput(999L, null, false)),
                HttpStatus.UNPROCESSABLE_ENTITY, "error.document.datasource.invalid");

        service.saveDataSources(DOCUMENT_ID, new DataSourcesInput(null, null, false));
        assertThat(doc.getDataClientUser()).isNull();
        assertThat(doc.getDataRepresentativeUser()).isNull();
    }

    @Test
    @DisplayName("data sources: rejected once the document is sent (409)")
    void dataSourcesFrozen() {
        authenticate(MANAGER_ID, "MANAGER");
        member(MANAGER_ID, "MANAGER");
        when(documentDao.findById(DOCUMENT_ID)).thenReturn(Optional.of(document(DocumentStatus.PENDING_SIGNATURES)));
        assertApiError(() -> service.saveDataSources(DOCUMENT_ID, new DataSourcesInput(null, null, false)),
                HttpStatus.CONFLICT, "error.document.frozen");
    }

    // --- helpers -------------------------------------------------------------------------------

    private SignableDocumentEntity document(DocumentStatus status) {
        SignableDocumentEntity doc = new SignableDocumentEntity();
        doc.setId(DOCUMENT_ID);
        ProjectEntity project = new ProjectEntity();
        project.setId(PROJECT_ID);
        doc.setProject(project);
        SignableDocumentTypeEntity type = new SignableDocumentTypeEntity();
        type.setId(3L);
        type.setCode("CONTRACT_WORKS");
        doc.setDocumentType(type);
        doc.setStatus(status);
        doc.setSignatures(new ArrayList<>());
        doc.setFormFields(new ArrayList<>());
        return doc;
    }

    private static DocumentSignatureEntity signature(SignableDocumentEntity doc, Long id, Long userId,
                                                     SignatureStatus status) {
        DocumentSignatureEntity s = new DocumentSignatureEntity();
        s.setId(id);
        s.setDocument(doc);
        s.setSignerUser(user(userId));
        s.setMethod(SignatureMethod.PRINT);
        s.setLevel(SignatureLevel.AdES);
        s.setStatus(status);
        return s;
    }

    private static UserEntity user(Long id) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setName("User " + id);
        return u;
    }

    private void member(Long userId, String roleCode) {
        ProjectMemberEntity m = new ProjectMemberEntity();
        m.setUser(user(userId));
        RoleEntity role = new RoleEntity();
        role.setCode(roleCode);
        m.setProjectRole(role);
        lenient().when(projectMemberDao.findByUserIdAndProjectId(userId, PROJECT_ID)).thenReturn(Optional.of(m));
        lenient().when(projectMemberDao.findByProjectId(PROJECT_ID)).thenReturn(List.of(m));
    }

    private static void authenticate(Long userId, String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                String.valueOf(userId), "n/a", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static void assertApiError(Runnable action, HttpStatus status, String code) {
        assertThatThrownBy(action::run)
                .isInstanceOf(ForemenApiException.class)
                .satisfies(ex -> {
                    ForemenApiException api = (ForemenApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(status);
                    assertThat(api.getMessageCode()).isEqualTo(code);
                });
    }
}
