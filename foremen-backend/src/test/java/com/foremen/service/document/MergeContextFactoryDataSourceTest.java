package com.foremen.service.document;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.ClientProfileDao;
import com.foremen.dao.CompanyProfileDao;
import com.foremen.dao.OfferDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.signing.merge.MergeContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * FOR-05-08 Round 11 item 3: with two clients and two managers on a project, the document's stored
 * choice decides whose data fills the merge; without a choice the first candidate is used. The
 * source labeler names the person each value came from.
 */
class MergeContextFactoryDataSourceTest {

    private static final Long PROJECT_ID = 4L;

    private ProjectMemberDao projectMemberDao;
    private ClientProfileDao clientProfileDao;
    private MergeContextFactory factory;
    private ProjectEntity project;
    private UserEntity clientA;
    private UserEntity clientB;
    private UserEntity managerA;
    private UserEntity managerB;

    @BeforeEach
    void setUp() {
        projectMemberDao = mock(ProjectMemberDao.class);
        clientProfileDao = mock(ClientProfileDao.class);
        RoomDao roomDao = mock(RoomDao.class);
        CompanyProfileDao companyProfileDao = mock(CompanyProfileDao.class);
        OfferDao offerDao = mock(OfferDao.class);
        when(roomDao.findByProjectId(anyLong())).thenReturn(List.of());
        when(companyProfileDao.findAll()).thenReturn(List.of());
        when(offerDao.findByProjectIdOrderByIdAsc(anyLong())).thenReturn(List.of());
        when(clientProfileDao.findByUserId(anyLong())).thenReturn(Optional.empty());
        factory = new MergeContextFactory(projectMemberDao, roomDao, companyProfileDao, offerDao, clientProfileDao);

        project = new ProjectEntity();
        project.setId(PROJECT_ID);
        project.setName("Taylora 15");
        clientA = user(1L, "Anna Client");
        clientB = user(2L, "Boris Client");
        managerA = user(3L, "Marek Manager");
        managerB = user(4L, "Olga Manager");
        when(projectMemberDao.findByProjectIdWithUserAndRole(PROJECT_ID)).thenReturn(List.of(
                member(clientA, "CLIENT"), member(managerA, "MANAGER"),
                member(clientB, "CLIENT"), member(managerB, "FOREMAN")));
    }

    @Test
    @DisplayName("without a choice the first client and the first manager are used")
    void defaults() {
        MergeContext ctx = factory.build(project, new SignableDocumentEntity());
        assertThat(ctx.primaryClient()).isSameAs(clientA);
        assertThat(ctx.representative()).isSameAs(managerA);
    }

    @Test
    @DisplayName("the stored choice wins for the client and the representative")
    void chosenPeopleWin() {
        SignableDocumentEntity doc = new SignableDocumentEntity();
        doc.setDataClientUser(user(2L, null));
        doc.setDataRepresentativeUser(user(4L, null));

        MergeContext ctx = factory.build(project, doc);

        assertThat(ctx.primaryClient()).isSameAs(clientB);
        assertThat(ctx.clientMembers()).containsExactly(clientB, clientA);
        assertThat(ctx.representative()).isSameAs(managerB);
    }

    @Test
    @DisplayName("a choice that is no longer a project member falls back to the default")
    void staleChoiceFallsBack() {
        SignableDocumentEntity doc = new SignableDocumentEntity();
        doc.setDataClientUser(user(99L, null));
        doc.setDataRepresentativeUser(user(98L, null));
        MergeContext ctx = factory.build(project, doc);
        assertThat(ctx.primaryClient()).isSameAs(clientA);
        assertThat(ctx.representative()).isSameAs(managerA);
    }

    @Test
    @DisplayName("candidates lists every client and every manager or foreman")
    void candidates() {
        MergeContextFactory.Candidates c = factory.candidates(PROJECT_ID);
        assertThat(c.clients()).containsExactly(clientA, clientB);
        assertThat(c.representatives()).containsExactly(managerA, managerB);
    }

    @Test
    @DisplayName("each value names its source")
    void sources() {
        SignableDocumentEntity doc = new SignableDocumentEntity();
        doc.setDataClientUser(user(2L, null));
        doc.setDataRepresentativeUser(user(4L, null));
        MergeContext ctx = factory.build(project, doc);

        Map<String, DocumentMergePreviewDto.Source> sources = MergeSourceLabeler.sources(
                List.of("client.name", "client.address", "executor.representativeName", "offer.totalNet",
                        "property.worksAddress"), ctx);

        assertThat(sources.get("client.name")).isEqualTo(new DocumentMergePreviewDto.Source("CLIENT", "Boris Client"));
        // No client profile address: the value comes from the project.
        assertThat(sources.get("client.address").kind()).isEqualTo("PROJECT");
        assertThat(sources.get("executor.representativeName"))
                .isEqualTo(new DocumentMergePreviewDto.Source("REPRESENTATIVE", "Olga Manager"));
        assertThat(sources.get("offer.totalNet").kind()).isEqualTo("OFFER");
        assertThat(sources.get("property.worksAddress"))
                .isEqualTo(new DocumentMergePreviewDto.Source("PROJECT", "Taylora 15"));
    }

    private static UserEntity user(Long id, String name) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setName(name);
        return u;
    }

    private static ProjectMemberEntity member(UserEntity user, String role) {
        ProjectMemberEntity m = new ProjectMemberEntity();
        m.setUser(user);
        RoleEntity r = new RoleEntity();
        r.setCode(role);
        m.setProjectRole(r);
        return m;
    }
}
