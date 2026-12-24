package com.foremen.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.DocumentSignatureDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.SignableDocumentDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.DocumentSignatureEntity;
import com.foremen.dao.model.DocumentStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.SignatureMethod;
import com.foremen.dao.model.SignatureStatus;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.document.mapper.DocumentDtoMapper;
import com.foremen.service.signing.SigningAuthorizationGuard;
import com.foremen.service.signing.SigningProgressCalculator;
import com.foremen.service.signing.provider.SignatureProvider;

/** FOR-05-08 Round 10: {@link SignatureService#changeOwnMethod}. */
class SignatureChangeOwnMethodTest {

    private static final Long DOC_ID = 5L;
    private static final Long SIG_ID = 50L;
    private static final Long USER_ID = 11L;

    private SignableDocumentDao documentDao;
    private DocumentSignatureDao signatureDao;
    private UserDao userDao;
    private SignatureService service;
    private DocumentDtoMapper dtoMapper;

    @BeforeEach
    void setUp() {
        documentDao = mock(SignableDocumentDao.class);
        signatureDao = mock(DocumentSignatureDao.class);
        userDao = mock(UserDao.class);
        dtoMapper = mock(DocumentDtoMapper.class);
        lenient().when(dtoMapper.toDto(any(SignableDocumentEntity.class))).thenReturn(new SignableDocumentDto(
                DOC_ID, 1L, "CONTRACT_MAIN", DocumentStatus.PENDING_SIGNATURES,
                null, null, null, null, null, null, java.time.LocalDateTime.now(),
                List.of(), List.of(), List.of(), null));
        SignableDocumentService docService = mock(SignableDocumentService.class);
        lenient().when(docService.getAuditLogDao()).thenReturn(mock(com.foremen.service.audit.AuditLogDao.class));
        service = new SignatureService(
                documentDao, signatureDao, mock(ProjectMemberDao.class), userDao,
                mock(DocumentMediaService.class), mock(SignatureProvider.class),
                docService, new SigningAuthorizationGuard(),
                new SigningProgressCalculator(), dtoMapper,
                mock(org.springframework.context.ApplicationEventPublisher.class));
        UserEntity user = new UserEntity();
        user.setId(USER_ID);
        RoleEntity role = new RoleEntity();
        role.setCode("CLIENT");
        user.setRole(role);
        lenient().when(userDao.findById(USER_ID)).thenReturn(Optional.of(user));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                String.valueOf(USER_ID), "n/a", List.of(new SimpleGrantedAuthority("ROLE_CLIENT"))));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private DocumentSignatureEntity pending(UserEntity signerUser, String role) {
        DocumentSignatureEntity s = new DocumentSignatureEntity();
        s.setId(SIG_ID);
        s.setStatus(SignatureStatus.PENDING);
        s.setMethod(SignatureMethod.PRINT);
        s.setSignerUser(signerUser);
        s.setSignerRole(role);
        s.setProviderRef("ref");
        ProjectEntity project = new ProjectEntity();
        project.setId(1L);
        SignableDocumentEntity doc = new SignableDocumentEntity();
        doc.setId(DOC_ID);
        doc.setProject(project);
        doc.setStatus(DocumentStatus.PENDING_SIGNATURES);
        List<DocumentSignatureEntity> list = new ArrayList<>();
        list.add(s);
        doc.setSignatures(list);
        s.setDocument(doc);
        lenient().when(documentDao.findById(DOC_ID)).thenReturn(Optional.of(doc));
        lenient().when(signatureDao.save(any(DocumentSignatureEntity.class)))
                .thenAnswer(i -> i.getArgument(0));
        return s;
    }

    private UserEntity caller() {
        UserEntity u = new UserEntity();
        u.setId(USER_ID);
        return u;
    }

    @Test
    void ownSignatureSwitchesToPzAndClearsProviderRef() {
        DocumentSignatureEntity s = pending(caller(), "CLIENT");
        service.changeOwnMethod(DOC_ID, SIG_ID, SignatureMethod.PODPIS_GOV_PL);
        assertThat(s.getMethod()).isEqualTo(SignatureMethod.PODPIS_GOV_PL);
        assertThat(s.getProviderRef()).isNull();
        assertThat(s.getStatus()).isEqualTo(SignatureStatus.PENDING);
    }

    @Test
    void roleResolvedSignatureCanBeChangedByRoleMember() {
        DocumentSignatureEntity s = pending(null, "CLIENT");
        service.changeOwnMethod(DOC_ID, SIG_ID, SignatureMethod.TABLET_INITIALS);
        assertThat(s.getMethod()).isEqualTo(SignatureMethod.TABLET_INITIALS);
    }

    @Test
    void onlineTargetIsRejectedWith422() {
        pending(caller(), "CLIENT");
        assertThatThrownBy(() -> service.changeOwnMethod(DOC_ID, SIG_ID, SignatureMethod.ONLINE))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(e.getMessageCode()).isEqualTo("error.document.method.notSelectable");
                });
    }

    @Test
    void someoneElsesSignatureIsNotFound() {
        UserEntity other = new UserEntity();
        other.setId(99L);
        DocumentSignatureEntity s = pending(other, "MANAGER");
        assertThatThrownBy(() -> service.changeOwnMethod(DOC_ID, SIG_ID, SignatureMethod.PRINT))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(s.getMethod()).isEqualTo(SignatureMethod.PRINT);
    }
}
