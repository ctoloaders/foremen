package com.foremen.service.procurement.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.EstimateLineRoomMaterialDao;
import com.foremen.dao.FinishingMaterialDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.VatRateDao;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomMaterialEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.MaterialTypeEntity;
import com.foremen.dao.model.PositionOrigin;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.dao.model.VariantReason;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.EstimateService;
import com.foremen.service.estimate.EstimateAssignmentService;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.position.PositionLifecycleService;
import com.foremen.service.procurement.position.PositionTransitionPolicy;
import com.foremen.service.procurement.position.PositionVariantService;
import com.foremen.service.procurement.position.ReplaceCommand;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService.ApplyCommand;
import com.foremen.service.procurement.approval.ClientMaterialChoiceService.Mode;

/** FOR-05-15 Requirement 6: replace / add of an AI-found material before and at ACTIVE. */
class ClientMaterialChoiceServiceTest {

    private static final long PROJECT_ID = 3L;
    private static final long MATERIAL_ID = 70L;

    private final FinishingMaterialDao materialDao = mock(FinishingMaterialDao.class);
    private final PurchasePositionDao positionDao = mock(PurchasePositionDao.class);
    private final EstimateLineRoomMaterialDao lineDao = mock(EstimateLineRoomMaterialDao.class);
    private final VatRateDao vatRateDao = mock(VatRateDao.class);
    private final EstimateService estimateService = mock(EstimateService.class);
    private final EstimateAssignmentService assignmentService = mock(EstimateAssignmentService.class);
    private final PositionVariantService variantService = mock(PositionVariantService.class);
    private final ProcurementProjectAccess access = mock(ProcurementProjectAccess.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PositionLifecycleService lifecycle = mock(PositionLifecycleService.class);
    private final ClientMaterialChoiceService service = new ClientMaterialChoiceService(
            materialDao, positionDao, lineDao, vatRateDao, estimateService, assignmentService, variantService,
            access, events, lifecycle);

    private ProjectEntity project;
    private MaterialTypeEntity tile;
    private FinishingMaterialEntity imported;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "1", "n/a", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        project = new ProjectEntity();
        project.setId(PROJECT_ID);
        project.setStatus(ProjectStatus.OFFERED);
        tile = type(5L);
        imported = material(MATERIAL_ID, tile);
        when(materialDao.findById(MATERIAL_ID)).thenReturn(Optional.of(imported));
        when(vatRateDao.findAll()).thenReturn(List.of());
        when(positionDao.save(any(PurchasePositionEntity.class))).thenAnswer(inv -> {
            PurchasePositionEntity p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(900L);
            }
            return p;
        });
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("ADD creates an AGREED / PROPOSED / CLIENT_AI position awaiting the manager and publishes the event")
    void addCreatesClientAiPosition() {
        ClientMaterialChoiceService.ApplyResult result =
                service.apply(MATERIAL_ID, new ApplyCommand(Mode.ADD, null, new BigDecimal("4")));

        ArgumentCaptor<PurchasePositionEntity> captor = ArgumentCaptor.forClass(PurchasePositionEntity.class);
        verify(positionDao).save(captor.capture());
        PurchasePositionEntity p = captor.getValue();
        assertThat(p.getOrigin()).isEqualTo(PositionOrigin.CLIENT_AI);
        assertThat(p.getStatus()).isEqualTo(PositionStatus.PROPOSED);
        assertThat(p.getAwaitingParty()).isEqualTo(com.foremen.dao.model.AwaitingParty.MANAGER);
        assertThat(p.getSourcingPath()).isEqualTo(SourcingPath.AGREED);
        assertThat(p.getEstimateSourceKey()).as("the estimate sync never touches it").isNull();
        assertThat(p.getQuantity()).isEqualByComparingTo("4");
        assertThat(result.targetId()).isEqualTo(900L);
        verify(events).publishEvent(any(ClientMaterialAddedEvent.class));
    }

    @Test
    @DisplayName("Round 8 #1: ADD sells at the net, buys at the net, and takes the project VAT as the sale VAT")
    void addUsesNetPricesAndTheProjectVat() {
        com.foremen.dao.model.VatRateEntity five = new com.foremen.dao.model.VatRateEntity();
        five.setId(55L);
        five.setRate(new BigDecimal("5"));
        five.setActive(true);
        project.setVatRate(five);
        imported.setPurchasePrice(new BigDecimal("406.46"));
        imported.setRetailGross(new BigDecimal("499.95"));
        imported.setRetailNet(null);
        service.apply(MATERIAL_ID, new ApplyCommand(Mode.ADD, null, BigDecimal.ONE));
        ArgumentCaptor<PurchasePositionEntity> captor = ArgumentCaptor.forClass(PurchasePositionEntity.class);
        verify(positionDao).save(captor.capture());
        PurchasePositionEntity p = captor.getValue();
        assertThat(p.getSalePrice()).isEqualByComparingTo("406.46");
        assertThat(p.getPlannedPurchasePrice()).isEqualByComparingTo("406.46");
        assertThat(p.getSaleVatRate()).isSameAs(five);
    }

    @Test
    @DisplayName("Round 8 #1: a material with only the shop gross is sold at its net, never at the gross")
    void clientSalePriceNeverTheGross() {
        FinishingMaterialEntity m = new FinishingMaterialEntity();
        m.setRetailGross(new BigDecimal("499.95"));
        assertThat(ClientMaterialChoiceService.clientSalePrice(m)).isEqualByComparingTo("406.46");
    }

    @Test
    @DisplayName("ADD is rejected outside the approval window")
    void addOutsideWindowIsRejected() {
        project.setStatus(ProjectStatus.COMPLETED);
        ForemenApiException ex = catchThrowableOfType(
                () -> service.apply(MATERIAL_ID, new ApplyCommand(Mode.ADD, null, null)), ForemenApiException.class);
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getMessageCode()).isEqualTo("error.approval.outsideWindow");
        verify(positionDao, never()).save(any());
    }

    @Test
    @DisplayName("REPLACE at ACTIVE keeps the old material in the history (CLIENT_CHOICE) and accepts the position")
    void replaceOnPositionKeepsVariantAndAccepts() {
        project.setStatus(ProjectStatus.ACTIVE);
        PurchasePositionEntity position = new PurchasePositionEntity();
        position.setId(40L);
        position.setProject(project);
        position.setSourcingPath(SourcingPath.AGREED);
        position.setStatus(PositionStatus.PLANNED);
        position.setPlannedMaterial(material(11L, tile));
        when(positionDao.findById(40L)).thenReturn(Optional.of(position));

        service.apply(MATERIAL_ID, new ApplyCommand(Mode.REPLACE, 40L, null));

        ArgumentCaptor<ReplaceCommand> cmd = ArgumentCaptor.forClass(ReplaceCommand.class);
        verify(variantService).replace(anyLong(), cmd.capture(), any());
        assertThat(cmd.getValue().materialId()).isEqualTo(MATERIAL_ID);
        assertThat(cmd.getValue().reason()).isEqualTo(VariantReason.CLIENT_CHOICE);
        // Round 7 #3: the choice waits for the manager's confirmation instead of being accepted.
        verify(lifecycle).transition(40L, PositionStatus.PROPOSED, PositionTransitionPolicy.Actor.SYSTEM);
        assertThat(position.getAwaitingParty()).isEqualTo(com.foremen.dao.model.AwaitingParty.MANAGER);
        verify(events).publishEvent(any(ClientMaterialReplacedEvent.class));
    }

    @Test
    @DisplayName("REPLACE of a position of another type is rejected 422")
    void replaceTypeMismatchOnPosition() {
        project.setStatus(ProjectStatus.ACTIVE);
        PurchasePositionEntity position = new PurchasePositionEntity();
        position.setId(41L);
        position.setProject(project);
        position.setSourcingPath(SourcingPath.AGREED);
        position.setStatus(PositionStatus.PLANNED);
        position.setPlannedMaterial(material(12L, type(6L)));
        when(positionDao.findById(41L)).thenReturn(Optional.of(position));

        ForemenApiException ex = catchThrowableOfType(
                () -> service.apply(MATERIAL_ID, new ApplyCommand(Mode.REPLACE, 41L, null)), ForemenApiException.class);

        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(ex.getMessageCode()).isEqualTo("error.approval.typeMismatch");
        verify(variantService, never()).replace(anyLong(), any(), any());
    }

    @Test
    @DisplayName("REPLACE before ACTIVE goes through the client estimate choice and rejects another type")
    void replaceOnLineUsesTheEstimateChoice() {
        EstimateLineRoomMaterialEntity row = row(8L, tile);
        EstimateLineRoomMaterialEntity other = row(9L, type(6L));
        when(lineDao.findById(8L)).thenReturn(Optional.of(row));
        when(lineDao.findById(9L)).thenReturn(Optional.of(other));

        service.apply(MATERIAL_ID, new ApplyCommand(Mode.REPLACE, 8L, null));
        verify(assignmentService).chooseConcreteAsClient(PROJECT_ID, 8L, MATERIAL_ID, true);

        ForemenApiException ex = catchThrowableOfType(
                () -> service.apply(MATERIAL_ID, new ApplyCommand(Mode.REPLACE, 9L, null)), ForemenApiException.class);
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        verify(assignmentService, never()).chooseConcreteAsClient(PROJECT_ID, 9L, MATERIAL_ID, true);
    }

    @Test
    @DisplayName("an imported material without a type has no replace candidates")
    void noTypeMeansNoCandidates() {
        imported.setType(null);
        assertThat(service.candidates(MATERIAL_ID)).isEmpty();
    }

    @Test
    @DisplayName("candidates before ACTIVE are the finishing rows of the same type")
    void candidatesAreRowsOfTheSameType() {
        EstimateEntity estimate = new EstimateEntity();
        estimate.setId(100L);
        when(estimateService.getOrCreateEntityForProject(PROJECT_ID)).thenReturn(estimate);
        when(lineDao.findByEstimateIdAndBranch(100L, ConsumptionBranch.finishing))
                .thenReturn(List.of(row(8L, tile), row(9L, type(6L))));

        List<ClientMaterialChoiceService.Candidate> found = service.candidates(MATERIAL_ID);

        assertThat(found).extracting(ClientMaterialChoiceService.Candidate::id).containsExactly(8L);
        assertThat(found.get(0).kind()).isEqualTo("LINE");
    }

    private PurchasePositionEntity position(long id, String key, SourcingPath path, PositionStatus status) {
        PurchasePositionEntity p = new PurchasePositionEntity();
        p.setId(id);
        p.setProject(project);
        p.setSourcingPath(path);
        p.setStatus(status);
        p.setEstimateSourceKey(key);
        p.setPlannedMaterial(material(11L, tile));
        when(positionDao.findById(id)).thenReturn(Optional.of(p));
        return p;
    }

    @Test
    @DisplayName("N2: a package row resolves to the :PKG position, not to the AGREED one of the same type")
    void packageRowPicksThePackagePosition() {
        project.setStatus(ProjectStatus.ACTIVE);
        PurchasePositionEntity agreed = position(1L, "T:5", SourcingPath.AGREED, PositionStatus.PLANNED);
        PurchasePositionEntity pkg = position(2L, "T:5:PKG", SourcingPath.PACKAGE, PositionStatus.PLANNED);
        when(positionDao.findEstimateDerivedByProjectId(PROJECT_ID)).thenReturn(List.of(agreed, pkg));
        EstimateLineRoomMaterialEntity packageRow = row(8L, tile);
        packageRow.setAppliedFromPackage(true);

        service.chooseOnPosition(PROJECT_ID, packageRow, MATERIAL_ID);

        verify(variantService).replace(org.mockito.ArgumentMatchers.eq(2L), any(), any());
        verify(variantService, never()).replace(org.mockito.ArgumentMatchers.eq(1L), any(), any());
    }

    @Test
    @DisplayName("N2: an over-package row (no package flag) resolves to the AGREED position, never the :PKG one")
    void overPackageRowPicksTheAgreedPosition() {
        project.setStatus(ProjectStatus.ACTIVE);
        PurchasePositionEntity agreed = position(1L, "T:5", SourcingPath.AGREED, PositionStatus.PLANNED);
        PurchasePositionEntity pkg = position(2L, "T:5:PKG", SourcingPath.PACKAGE, PositionStatus.PLANNED);
        when(positionDao.findEstimateDerivedByProjectId(PROJECT_ID)).thenReturn(List.of(pkg, agreed));

        service.chooseOnPosition(PROJECT_ID, row(8L, tile), MATERIAL_ID);

        verify(variantService).replace(org.mockito.ArgumentMatchers.eq(1L), any(), any());
        verify(variantService, never()).replace(org.mockito.ArgumentMatchers.eq(2L), any(), any());
    }

    @Test
    @DisplayName("N3 + N4: a PACKAGE position takes the choice with no 409 and awaits the manager (stays PLANNED)")
    void packagePositionIsAcceptedByTheSystemEdge() {
        project.setStatus(ProjectStatus.ACTIVE);
        PurchasePositionEntity pkg = position(2L, "T:5:PKG", SourcingPath.PACKAGE, PositionStatus.PLANNED);
        when(positionDao.findEstimateDerivedByProjectId(PROJECT_ID)).thenReturn(List.of(pkg));
        EstimateLineRoomMaterialEntity packageRow = row(8L, tile);
        packageRow.setAppliedFromPackage(true);

        service.chooseOnPosition(PROJECT_ID, packageRow, MATERIAL_ID);

        ArgumentCaptor<ReplaceCommand> cmd = ArgumentCaptor.forClass(ReplaceCommand.class);
        verify(variantService).replace(org.mockito.ArgumentMatchers.eq(2L), cmd.capture(), any());
        assertThat(cmd.getValue().salePrice()).as("a package position stays price-less").isEqualByComparingTo("0");
        verify(lifecycle, never()).transition(anyLong(), any(), any());
        assertThat(pkg.getStatus()).isEqualTo(PositionStatus.PLANNED);
        assertThat(pkg.getAwaitingParty()).isEqualTo(com.foremen.dao.model.AwaitingParty.MANAGER);
    }

    @Test
    @DisplayName("N6: replacing an already ACCEPTED position is written as the system (a manual replace is refused)")
    void replaceOnAcceptedPositionUsesTheSystemActor() {
        project.setStatus(ProjectStatus.ACTIVE);
        PurchasePositionEntity accepted = position(3L, "M:11", SourcingPath.AGREED, PositionStatus.ACCEPTED);

        service.apply(MATERIAL_ID, new ApplyCommand(Mode.REPLACE, 3L, null));

        verify(variantService).replace(org.mockito.ArgumentMatchers.eq(3L), any(),
                org.mockito.ArgumentMatchers.eq(PositionTransitionPolicy.Actor.SYSTEM));
        verify(lifecycle).transition(3L, PositionStatus.PROPOSED, PositionTransitionPolicy.Actor.SYSTEM);
        assertThat(accepted.getAwaitingParty()).isEqualTo(com.foremen.dao.model.AwaitingParty.MANAGER);
    }

    private EstimateLineRoomMaterialEntity row(long id, MaterialTypeEntity type) {
        EstimateEntity estimate = new EstimateEntity();
        estimate.setId(100L);
        estimate.setProject(project);
        EstimateLineEntity line = new EstimateLineEntity();
        line.setEstimate(estimate);
        EstimateLineRoomQtyEntity qty = new EstimateLineRoomQtyEntity();
        qty.setLine(line);
        EstimateLineRoomMaterialEntity row = new EstimateLineRoomMaterialEntity();
        row.setId(id);
        row.setRoomQty(qty);
        row.setBranch(ConsumptionBranch.finishing);
        row.setFinishingType(type);
        return row;
    }

    private FinishingMaterialEntity material(long id, MaterialTypeEntity type) {
        FinishingMaterialEntity m = new FinishingMaterialEntity();
        m.setId(id);
        m.setProject(project);
        m.setType(type);
        m.setModel("M" + id);
        m.setRetailNet(new BigDecimal("10.00"));
        return m;
    }

    private static MaterialTypeEntity type(long id) {
        MaterialTypeEntity t = new MaterialTypeEntity();
        t.setId(id);
        t.setNamePL("Typ " + id);
        t.setNameRU("Тип " + id);
        return t;
    }

    @Test
    @DisplayName("N12: an AI-imported material without a retail price is sold at the shop price; catalog retail wins")
    void clientSalePriceFallsBackToShopPrice() {
        FinishingMaterialEntity imported = new FinishingMaterialEntity();
        imported.setPurchasePrice(new BigDecimal("154.79"));
        assertThat(ClientMaterialChoiceService.clientSalePrice(imported)).isEqualByComparingTo("154.79");

        FinishingMaterialEntity catalog = new FinishingMaterialEntity();
        catalog.setRetailNet(new BigDecimal("120.00"));
        catalog.setPurchasePrice(new BigDecimal("90.00"));
        assertThat(ClientMaterialChoiceService.clientSalePrice(catalog)).isEqualByComparingTo("120.00");

        assertThat(ClientMaterialChoiceService.clientSalePrice(new FinishingMaterialEntity())).isNull();
    }
}
