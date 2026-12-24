package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import com.foremen.dao.model.AwaitingParty;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.PositionOrigin;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.procurement.approval.ApprovalFilter;
import com.foremen.service.procurement.approval.ClientApprovalData;
import com.foremen.service.procurement.approval.ApprovalQueryService;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService.ApplyCommand;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService.Mode;
import com.foremen.service.procurement.approval.ClientPositionSource;
import com.foremen.service.procurement.approval.PositionApprovalService;
import com.foremen.service.procurement.approval.PositionApprovalService.Decider;
import com.foremen.service.procurement.approval.StaffApprovalData;
import com.foremen.service.procurement.approval.StaffApprovalFilter;
import com.foremen.service.procurement.approval.StaffApprovalQueryService;
import com.foremen.service.procurement.approval.StaffPositionSource;

/**
 * FOR-11-02 Round 7 (#2, #3): a client's addition is {@code PROPOSED} and awaits the manager; the manager sees it in
 * a DRAFT, an OFFERED and an ACTIVE project; confirm / decline / send again move {@code awaiting_party}.
 *
 * <p>Repeatability: unique per-run data inside a rolled-back transaction.
 */
class ClientAdditionConfirmationIntegrationTest extends ProcurementIntegrationTestBase {

    @Autowired
    private ClientMaterialChoiceService choiceService;
    @Autowired
    private PositionApprovalService approvalService;
    @Autowired
    private StaffApprovalQueryService staffQuery;
    @Autowired
    private ApprovalQueryService clientQuery;

    private UserEntity client;
    private Decider clientDecider;

    private ProjectEntity projectWithClient(ProjectStatus status) {
        ProjectEntity project = project(status);
        client = user("CLIENT");
        ProjectMemberEntity pm = new ProjectMemberEntity();
        pm.setUser(client);
        pm.setProjectId(project.getId());
        pm.setProjectRole(role("CLIENT"));
        em.persist(pm);
        em.flush();
        projectAccessCache.invalidate(client.getId());
        clientDecider = Decider.client(client.getId());
        return project;
    }

    private PurchasePositionEntity clientAdds(ProjectEntity project) {
        FinishingMaterialEntity m = material(project);
        Long id = choiceService.apply(m.getId(), new ApplyCommand(Mode.ADD, null, BigDecimal.ONE)).targetId();
        em.flush();
        em.clear();
        return em.find(PurchasePositionEntity.class, id);
    }

    private PurchasePositionEntity reload(PurchasePositionEntity p) {
        em.flush();
        em.clear();
        return em.find(PurchasePositionEntity.class, p.getId());
    }

    private List<Long> staffIds(ProjectEntity project, StaffApprovalFilter filter) {
        return staffQuery.loadStaffData(project.getId(), filter).positions().stream()
                .map(StaffPositionSource::positionId).toList();
    }


    @Test
    @DisplayName("a client addition is PROPOSED, awaits the manager and is listed for staff in DRAFT, OFFERED and ACTIVE")
    void additionAwaitsManagerAndIsVisibleInEveryStage() {
        for (ProjectStatus status : List.of(ProjectStatus.DRAFT, ProjectStatus.OFFERED, ProjectStatus.ACTIVE)) {
            ProjectEntity project = projectWithClient(status);
            PurchasePositionEntity p = clientAdds(project);

            assertThat(p.getStatus()).as(status.name()).isEqualTo(PositionStatus.PROPOSED);
            assertThat(p.getOrigin()).isEqualTo(PositionOrigin.CLIENT_AI);
            assertThat(p.getAwaitingParty()).isEqualTo(AwaitingParty.MANAGER);

            assertThat(staffIds(project, StaffApprovalFilter.none())).as("staff list " + status).contains(p.getId());
            StaffPositionSource row = staffQuery.loadStaffData(project.getId(), StaffApprovalFilter.none())
                    .positions().stream().filter(s -> s.positionId().equals(p.getId())).findFirst().orElseThrow();
            assertThat(row.origin()).isEqualTo(PositionOrigin.CLIENT_AI);
            assertThat(row.awaitingParty()).isEqualTo(AwaitingParty.MANAGER);
            assertThat(staffIds(project, new StaffApprovalFilter(null, false, null, null, true)))
                    .as("awaitingConfirmation " + status).containsExactly(p.getId());

            ClientApprovalData data = clientQuery.loadClientData(project.getId(), ApprovalFilter.none());
            assertThat(data.positions()).extracting(ClientPositionSource::positionId).contains(p.getId());
        }
    }

    @Test
    @DisplayName("confirm moves PROPOSED to ACCEPTED and clears awaiting_party; a second confirm is a 409")
    void confirmAccepts() {
        ProjectEntity project = projectWithClient(ProjectStatus.ACTIVE);
        PurchasePositionEntity p = clientAdds(project);

        approvalService.confirmClientAddition(p.getId());

        PurchasePositionEntity after = reload(p);
        assertThat(after.getStatus()).isEqualTo(PositionStatus.ACCEPTED);
        assertThat(after.getAwaitingParty()).isNull();
        assertThatThrownBy(() -> approvalService.confirmClientAddition(p.getId()))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessageCode()).isEqualTo(PositionApprovalService.ERROR_NOT_AWAITING_MANAGER);
                });
    }

    @Test
    @DisplayName("decline keeps PROPOSED, awaits the client with the reason; send again returns it to the manager, repeatedly")
    void declineAndSendAgain() {
        ProjectEntity project = projectWithClient(ProjectStatus.ACTIVE);
        PurchasePositionEntity p = clientAdds(project);

        assertThatThrownBy(() -> approvalService.declineClientAddition(p.getId(), " "))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        // the client cannot send a position nobody returned
        assertThatThrownBy(() -> approvalService.resendToManager(p.getId(), clientDecider))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessageCode()).isEqualTo(PositionApprovalService.ERROR_NOT_AWAITING_CLIENT);
                });

        for (int i = 0; i < 2; i++) {
            approvalService.declineClientAddition(p.getId(), "wrong shop " + i);
            PurchasePositionEntity declined = reload(p);
            assertThat(declined.getStatus()).isEqualTo(PositionStatus.PROPOSED);
            assertThat(declined.getAwaitingParty()).isEqualTo(AwaitingParty.CLIENT);
            assertThat(declined.getAwaitingNote()).isEqualTo("wrong shop " + i);
            // a declined position cannot be confirmed or declined again
            assertThatThrownBy(() -> approvalService.confirmClientAddition(p.getId()))
                    .isInstanceOf(ForemenApiException.class);
            ClientPositionSource seen = clientQuery.loadClientData(project.getId(), ApprovalFilter.none())
                    .positions().stream().filter(s -> s.positionId().equals(p.getId())).findFirst().orElseThrow();
            assertThat(seen.awaitingParty()).isEqualTo(AwaitingParty.CLIENT);
            assertThat(seen.awaitingNote()).isEqualTo("wrong shop " + i);

            approvalService.resendToManager(p.getId(), clientDecider);
            PurchasePositionEntity resent = reload(p);
            assertThat(resent.getStatus()).isEqualTo(PositionStatus.PROPOSED);
            assertThat(resent.getAwaitingParty()).isEqualTo(AwaitingParty.MANAGER);
            assertThat(resent.getAwaitingNote()).isNull();
        }

        approvalService.confirmClientAddition(p.getId());
        assertThat(reload(p).getStatus()).isEqualTo(PositionStatus.ACCEPTED);
    }
}
