package com.foremen.service.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;

@ExtendWith(MockitoExtension.class)
class ProjectTemplateFieldsServiceTest {

    private static final Long PROJECT_ID = 13L;

    @Mock
    private ProjectDao projectDao;
    @Mock
    private ProjectMemberDao projectMemberDao;
    @Mock
    private UserDao userDao;
    @Mock
    private AuditLogDao auditLogDao;
    @Mock
    private ProjectTemplateViewService templateViewService;
    @Mock
    private com.foremen.service.client.ClientProfileService clientProfileService;

    private ProjectTemplateFieldsService service;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = new ProjectTemplateFieldsService(
                projectDao, projectMemberDao, userDao, auditLogDao, templateViewService, clientProfileService);
    }

    @Test
    void writesOneProjectAuditEvenWhenTheClientNameChanges() throws Exception {
        ProjectEntity project = new ProjectEntity();
        project.setId(PROJECT_ID);
        project.setAddress("old street");
        UserEntity client = new UserEntity();
        client.setId(7L);
        client.setName("Jan Kowalski");
        client.setEmail("jan@example.com");
        when(projectDao.findById(PROJECT_ID)).thenReturn(Optional.of(project));
        when(projectMemberDao.findByProjectIdWithUserAndRole(PROJECT_ID)).thenReturn(List.of(member(client)));
        when(userDao.findByEmailIgnoreCase("anna@example.com")).thenReturn(Optional.empty());
        when(templateViewService.getView(PROJECT_ID)).thenReturn(null);

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("client.name", "Anna Nowak");
        fields.put("client.email", "anna@example.com");
        fields.put("schedule.beginDate", "2026-03-01");

        service.update(PROJECT_ID, fields);

        assertThat(client.getName()).isEqualTo("Anna Nowak");
        assertThat(client.getEmail()).isEqualTo("anna@example.com");
        assertThat(project.getStartDate()).isEqualTo(LocalDate.of(2026, 3, 1));
        // R2.6: name and e-mail are written back to the client profile; the address was not entered.
        verify(clientProfileService).writeBack(client, "Anna Nowak", "anna@example.com", null);

        ArgumentCaptor<AuditLogEntity> captor = ArgumentCaptor.forClass(AuditLogEntity.class);
        verify(auditLogDao).save(captor.capture());
        AuditLogEntity row = captor.getValue();
        assertThat(row.getEntityClass()).isEqualTo("ProjectEntity");
        assertThat(row.getEntityId()).isEqualTo(PROJECT_ID);
        assertThat(row.getOperation()).isEqualTo(ProjectTemplateFieldsService.OPERATION);
        assertThat(json.readTree(row.getSnapshotBefore()).isObject()).isTrue();
        assertThat(json.readTree(row.getSnapshotBefore()).get("client.name").asText()).isEqualTo("Jan Kowalski");
        assertThat(json.readTree(row.getSnapshotBefore()).get("schedule.beginDate").isNull()).isTrue();
        assertThat(json.readTree(row.getSnapshotAfter()).get("client.name").asText()).isEqualTo("Anna Nowak");
        assertThat(json.readTree(row.getSnapshotAfter()).get("client.email").asText()).isEqualTo("anna@example.com");
        assertThat(json.readTree(row.getSnapshotAfter()).get("schedule.beginDate").asText()).isEqualTo("2026-03-01");
        assertThat(json.readTree(row.getSnapshotAfter()).size()).isEqualTo(3);
    }

    @Test
    void unknownFieldWritesNoAudit() {
        Map<String, Object> fields = Map.of("executor.companyName", "FOREMEN");
        assertThatThrownBy(() -> service.update(PROJECT_ID, fields))
                .isInstanceOf(ForemenApiException.class);
        verify(auditLogDao, never()).save(any());
    }

    @Test
    void clientFieldWithoutAClientWritesNoAudit() {
        ProjectEntity project = new ProjectEntity();
        project.setId(PROJECT_ID);
        when(projectDao.findById(PROJECT_ID)).thenReturn(Optional.of(project));
        when(projectMemberDao.findByProjectIdWithUserAndRole(PROJECT_ID)).thenReturn(List.of());
        assertThatThrownBy(() -> service.update(PROJECT_ID, Map.of("client.name", "Anna")))
                .isInstanceOf(ForemenApiException.class);
        verify(auditLogDao, never()).save(any());
    }

    private static ProjectMemberEntity member(UserEntity user) {
        RoleEntity role = new RoleEntity();
        role.setCode("CLIENT");
        ProjectMemberEntity member = new ProjectMemberEntity();
        member.setUser(user);
        member.setProjectRole(role);
        return member;
    }
}
