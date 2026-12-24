package com.foremen.service.document;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import com.foremen.dao.ClientProfileDao;
import com.foremen.dao.CompanyProfileDao;
import com.foremen.dao.OfferDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.model.CompanyProfileEntity;
import com.foremen.dao.model.OfferEntity;
import com.foremen.dao.model.OfferStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.signing.merge.MergeContext;
import com.foremen.service.signing.merge.MergeFormats;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-08: the single assembler of a {@link MergeContext} from a project (and optionally the
 * document being generated). Reused by both the document-generation path
 * ({@code SignableDocumentService.generate}) and the project template-view preview
 * ({@code ProjectTemplateViewService}) so the two can never resolve a token differently.
 *
 * <p>It resolves, best-effort (a missing source leaves the field {@code null}/empty so the token is
 * reported unresolved rather than silently blank, R3.3/R3.4):
 * <ul>
 *   <li>the project CLIENT member(s) → {@code clientMembers} (first = primary client);</li>
 *   <li>the first MANAGER/FOREMAN member → {@code representative};</li>
 *   <li>the singleton {@code CompanyProfile} → {@code companyProfile};</li>
 *   <li>the project rooms → {@code rooms} (usable-area fallback);</li>
 *   <li>the project's APPROVED offer {@code totalNet} → {@code approvedOfferNetTotal}
 *       ({@code {TotalBeforeTax}}) — wired HERE (previously left unset).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class MergeContextFactory {

    private static final String CLIENT_ROLE = "CLIENT";
    private static final String MANAGER_ROLE = "MANAGER";
    private static final String FOREMAN_ROLE = "FOREMAN";

    private final ProjectMemberDao projectMemberDao;
    private final RoomDao roomDao;
    private final CompanyProfileDao companyProfileDao;
    private final OfferDao offerDao;
    private final ClientProfileDao clientProfileDao;

    /**
     * Builds the merge context for a project. The {@code document} is optional: pass the document
     * being generated (so {@code {Id}} / {@code {DocumentCreateTime}} resolve); pass a transient
     * placeholder document (bound to no project data) for a pure project preview.
     *
     * @param project  the owning project; may be {@code null} (every project-backed token unresolved)
     * @param document the document being generated / previewed; must not be {@code null} (the context
     *                 requires one — callers with no real document pass a transient instance)
     * @return the assembled, immutable context
     */
    public MergeContext build(ProjectEntity project, SignableDocumentEntity document) {
        Long projectId = project != null ? project.getId() : null;

        List<ProjectMemberEntity> members = projectId == null
                ? List.of()
                : projectMemberDao.findByProjectIdWithUserAndRole(projectId);

        List<UserEntity> clientMembers = new ArrayList<>();
        UserEntity representative = null;
        UserEntity chosenRepresentative = null;
        Long chosenRepresentativeId = idOf(document.getDataRepresentativeUser());
        for (ProjectMemberEntity member : members) {
            String roleCode = projectRoleCode(member);
            if (member.getUser() == null) {
                continue;
            }
            if (CLIENT_ROLE.equals(roleCode)) {
                clientMembers.add(member.getUser());
            } else if (MANAGER_ROLE.equals(roleCode) || FOREMAN_ROLE.equals(roleCode)) {
                if (representative == null) {
                    representative = member.getUser();
                }
                if (chosenRepresentative == null && chosenRepresentativeId != null
                        && chosenRepresentativeId.equals(member.getUser().getId())) {
                    chosenRepresentative = member.getUser();
                }
            }
        }
        // Round 11 item 3: the author's explicit choice wins; otherwise the first candidate.
        if (chosenRepresentative != null) {
            representative = chosenRepresentative;
        }
        Long chosenClientId = idOf(document.getDataClientUser());
        if (chosenClientId != null) {
            for (int i = 0; i < clientMembers.size(); i++) {
                if (chosenClientId.equals(clientMembers.get(i).getId())) {
                    clientMembers.add(0, clientMembers.remove(i));
                    break;
                }
            }
        }

        List<RoomEntity> rooms = projectId == null ? List.of() : roomDao.findByProjectId(projectId);
        CompanyProfileEntity companyProfile = singleCompanyProfile();
        String approvedOfferNetTotal = approvedOfferNetTotal(projectId, document.getTemplateLocale());

        return MergeContext.builder()
                .document(document)
                .project(project)
                .clientMembers(clientMembers)
                .rooms(rooms)
                .representative(representative)
                .companyProfile(companyProfile)
                // FOR-05-14 R1.6: executor name, address and NIP come from the project's work executor.
                .workExecutor(project != null ? project.getWorkExecutor() : null)
                // FOR-05-14 R2.5: client.* tokens read the primary client's profile.
                .clientProfile(clientMembers.isEmpty() || clientMembers.get(0).getId() == null
                        ? null
                        : clientProfileDao.findByUserId(clientMembers.get(0).getId()).orElse(null))
                .approvedOfferNetTotal(approvedOfferNetTotal)
                .build();
    }

    /**
     * The project's APPROVED offer net total ({@code {TotalBeforeTax}}), formatted plainly, or
     * {@code null} when the project has no APPROVED offer. A project should have at most one APPROVED
     * offer; when several exist (data anomaly) the lowest-id one wins (findByProjectIdOrderByIdAsc).
     */
    private String approvedOfferNetTotal(Long projectId, String templateLocale) {
        if (projectId == null) {
            return null;
        }
        for (OfferEntity offer : offerDao.findByProjectIdOrderByIdAsc(projectId)) {
            if (offer != null && offer.getStatus() == OfferStatus.APPROVED) {
                BigDecimal net = offer.getTotalNet();
                return MergeFormats.money(net, templateLocale);
            }
        }
        return null;
    }

    /** The single admin-managed {@code CompanyProfile} row, or {@code null} when none is configured. */
    private CompanyProfileEntity singleCompanyProfile() {
        for (CompanyProfileEntity profile : companyProfileDao.findAll()) {
            return profile;
        }
        return null;
    }

    /**
     * The people the document data can come from: every CLIENT member and every MANAGER / FOREMAN
     * member of the project, in membership query order (the first of each list is the default).
     */
    public Candidates candidates(Long projectId) {
        List<ProjectMemberEntity> members = projectId == null
                ? List.of()
                : projectMemberDao.findByProjectIdWithUserAndRole(projectId);
        List<UserEntity> clients = new ArrayList<>();
        List<UserEntity> representatives = new ArrayList<>();
        for (ProjectMemberEntity member : members) {
            if (member.getUser() == null) {
                continue;
            }
            String roleCode = projectRoleCode(member);
            if (CLIENT_ROLE.equals(roleCode)) {
                clients.add(member.getUser());
            } else if (MANAGER_ROLE.equals(roleCode) || FOREMAN_ROLE.equals(roleCode)) {
                representatives.add(member.getUser());
            }
        }
        return new Candidates(clients, representatives);
    }

    /** The CLIENT members and the MANAGER / FOREMAN members of a project. */
    public record Candidates(List<UserEntity> clients, List<UserEntity> representatives) {
    }

    private static Long idOf(UserEntity user) {
        return user == null ? null : user.getId();
    }

    private static String projectRoleCode(ProjectMemberEntity member) {
        if (member == null || member.getProjectRole() == null) {
            return null;
        }
        return member.getProjectRole().getCode();
    }
}
