package com.foremen.service.procurement.approval;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.EstimateLineRoomMaterialDao;
import com.foremen.dao.FinishingMaterialDao;
import com.foremen.dao.PurchasePositionDao;
import com.foremen.dao.VatRateDao;
import com.foremen.dao.model.AwaitingParty;
import com.foremen.dao.model.ConsumptionBranch;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.EstimateLineRoomMaterialEntity;
import com.foremen.dao.model.FinishingMaterialEntity;
import com.foremen.dao.model.PositionKind;
import com.foremen.dao.model.PositionOrigin;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.PurchasePositionEntity;
import com.foremen.dao.model.SourcingPath;
import com.foremen.dao.model.VariantReason;
import com.foremen.dao.model.VatRateEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.EstimateService;
import com.foremen.service.estimate.EstimateAssignmentService;
import com.foremen.service.procurement.ProjectVatDefaults;
import com.foremen.service.procurement.ShopPriceMath;
import com.foremen.service.procurement.access.ProcurementProjectAccess;
import com.foremen.service.procurement.position.PositionLifecycleService;
import com.foremen.service.procurement.position.PositionTransitionPolicy;
import com.foremen.service.procurement.position.PositionVariantService;
import com.foremen.service.procurement.position.ReplaceCommand;

/**
 * FOR-05-15 (R4.6, R5.2, R6): the client's material choices across the approval window. Before
 * {@code ACTIVE} the target is an estimate finishing row; at {@code ACTIVE} it is a purchase position.
 * Serves the offer-page choice at {@code ACTIVE} and the unbound AI search follow-up (replace / add).
 */
@Service
public class ClientMaterialChoiceService {

    public static final String OUTSIDE_WINDOW = "error.approval.outsideWindow";
    public static final String TYPE_MISMATCH = "error.approval.typeMismatch";
    private static final String PACKAGE_KEY_SUFFIX = ":PKG";
    private static final String ILLEGAL_TRANSITION = "error.position.illegal.transition";
    private static final String ENTITY_NOT_FOUND = "error.entity.not.found";
    private static final Set<PositionStatus> REPLACEABLE =
            Set.of(PositionStatus.PLANNED, PositionStatus.PROPOSED, PositionStatus.ACCEPTED);

    public enum Mode { REPLACE, ADD }

    /** One target a material can replace: an estimate row ({@code LINE}) or a purchase position ({@code POSITION}). */
    public record Candidate(String kind, Long id, Long materialId, String materialLabel, String typeNameRu,
                            String typeNamePl) {
    }

    public record ApplyCommand(Mode mode, Long targetId, BigDecimal quantity) {
    }

    public record ApplyResult(Mode mode, String kind, Long targetId) {
    }

    private final FinishingMaterialDao materialDao;
    private final PurchasePositionDao positionDao;
    private final EstimateLineRoomMaterialDao lineDao;
    private final VatRateDao vatRateDao;
    private final EstimateService estimateService;
    private final EstimateAssignmentService estimateAssignmentService;
    private final PositionVariantService variantService;
    private final ProcurementProjectAccess projectAccess;
    private final ApplicationEventPublisher events;
    private final PositionLifecycleService lifecycleService;

    public ClientMaterialChoiceService(FinishingMaterialDao materialDao,
                                       PurchasePositionDao positionDao,
                                       EstimateLineRoomMaterialDao lineDao,
                                       VatRateDao vatRateDao,
                                       EstimateService estimateService,
                                       EstimateAssignmentService estimateAssignmentService,
                                       @Lazy PositionVariantService variantService,
                                       ProcurementProjectAccess projectAccess,
                                       ApplicationEventPublisher events,
                                       @Lazy PositionLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
        this.materialDao = materialDao;
        this.positionDao = positionDao;
        this.lineDao = lineDao;
        this.vatRateDao = vatRateDao;
        this.estimateService = estimateService;
        this.estimateAssignmentService = estimateAssignmentService;
        this.variantService = variantService;
        this.projectAccess = projectAccess;
        this.events = events;
    }

    /** The finishing rows (before ACTIVE) or positions (ACTIVE) of the material's type that it can replace. */
    @Transactional(readOnly = true)
    public List<Candidate> candidates(Long materialId) {
        FinishingMaterialEntity material = requireMaterial(materialId);
        ProjectEntity project = requireProject(material);
        requireAccess(project.getId());
        List<Candidate> result = new ArrayList<>();
        if (material.getType() == null) {
            return result;
        }
        Long typeId = material.getType().getId();
        if (project.getStatus() == ProjectStatus.ACTIVE) {
            for (PurchasePositionEntity p : positionDao.findEstimateDerivedByProjectId(project.getId())) {
                FinishingMaterialEntity current = p.getPlannedMaterial();
                if (p.isEstimateRemoved() || p.getSourcingPath() != SourcingPath.AGREED
                        || !REPLACEABLE.contains(p.getStatus()) || current == null || current.getType() == null
                        || !Objects.equals(current.getType().getId(), typeId)
                        || Objects.equals(current.getId(), materialId)) {
                    continue;
                }
                result.add(new Candidate("POSITION", p.getId(), current.getId(), label(current),
                        current.getType().getNameRU(), current.getType().getNamePL()));
            }
            return result;
        }
        if (!project.getStatus().isInApprovalWindow()) {
            return result;
        }
        EstimateEntity estimate = estimateService.getOrCreateEntityForProject(project.getId());
        for (EstimateLineRoomMaterialEntity row : lineDao.findByEstimateIdAndBranch(
                estimate.getId(), ConsumptionBranch.finishing)) {
            FinishingMaterialEntity current = row.getConcreteFinishingMaterial();
            if (row.getFinishingType() == null || !Objects.equals(row.getFinishingType().getId(), typeId)
                    || current != null && Objects.equals(current.getId(), materialId)) {
                continue;
            }
            result.add(new Candidate("LINE", row.getId(), current == null ? null : current.getId(),
                    current == null ? null : label(current), row.getFinishingType().getNameRU(),
                    row.getFinishingType().getNamePL()));
        }
        return result;
    }

    /** REPLACE a row / position with the material, or ADD it as a new client-approved position. */
    @Transactional
    public ApplyResult apply(Long materialId, ApplyCommand cmd) {
        if (cmd == null || cmd.mode() == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.invalid.field.name", "mode");
        }
        FinishingMaterialEntity material = requireMaterial(materialId);
        ProjectEntity project = requireProject(material);
        requireAccess(project.getId());
        assertWindow(project);
        return cmd.mode() == Mode.ADD ? add(project, material, cmd) : replace(project, material, cmd);
    }

    /**
     * The offer-page choice at {@code ACTIVE} (R4.6): the position of the estimate row takes the material and is
     * accepted. Throws 409 when no replaceable position matches the row.
     */
    @Transactional
    public void chooseOnPosition(Long projectId, EstimateLineRoomMaterialEntity row, Long materialId) {
        FinishingMaterialEntity material = requireMaterial(materialId);
        PurchasePositionEntity position = positionOfRow(projectId, row);
        if (position == null) {
            throw new ForemenApiException(HttpStatus.CONFLICT, ILLEGAL_TRANSITION);
        }
        replaceOnPosition(position, material);
    }

    private ApplyResult add(ProjectEntity project, FinishingMaterialEntity material, ApplyCommand cmd) {
        BigDecimal quantity = cmd.quantity() != null && cmd.quantity().signum() > 0 ? cmd.quantity() : BigDecimal.ONE;
        PurchasePositionEntity p = new PurchasePositionEntity();
        p.setProject(project);
        p.setKind(PositionKind.FINISHING);
        p.setSourcingPath(SourcingPath.AGREED);
        // FOR-11-02 Round 7 #2: the client's addition waits for the manager's confirmation.
        p.setStatus(PositionStatus.PROPOSED);
        p.setAwaitingParty(AwaitingParty.MANAGER);
        p.setOrigin(PositionOrigin.CLIENT_AI);
        p.setPlannedMaterial(material);
        p.setQuantity(quantity);
        p.setUnit(material.getUnit());
        p.setSalePrice(clientSalePrice(material));
        p.setPlannedPurchasePrice(material.getPurchasePrice());
        p.setPurchaseVatRate(vatRate(new BigDecimal("23")));
        // FOR-11-02 Round 8 #1: the sale VAT of a client addition is the project VAT, not a literal 8 %.
        p.setSaleVatRate(ProjectVatDefaults.saleVatRate(project, vatRateDao.findAll()));
        PurchasePositionEntity saved = positionDao.save(p);
        events.publishEvent(new ClientMaterialAddedEvent(project.getId(), saved.getId(), label(material)));
        return new ApplyResult(Mode.ADD, "POSITION", saved.getId());
    }

    private ApplyResult replace(ProjectEntity project, FinishingMaterialEntity material, ApplyCommand cmd) {
        if (cmd.targetId() == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.invalid.field.name", "targetId");
        }
        if (material.getType() == null) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, TYPE_MISMATCH);
        }
        if (project.getStatus() == ProjectStatus.ACTIVE) {
            PurchasePositionEntity position = positionDao.findById(cmd.targetId())
                    .filter(p -> p.getProject() != null && Objects.equals(p.getProject().getId(), project.getId()))
                    .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND,
                            "targetId", cmd.targetId()));
            String oldLabel = position.getPlannedMaterial() == null ? "" : label(position.getPlannedMaterial());
            assertSameType(position.getPlannedMaterial(), material);
            replaceOnPosition(position, material);
            events.publishEvent(new ClientMaterialReplacedEvent(project.getId(), position.getId(), "POSITION",
                    oldLabel, label(material)));
            return new ApplyResult(Mode.REPLACE, "POSITION", position.getId());
        }
        EstimateLineRoomMaterialEntity row = lineDao.findById(cmd.targetId()).orElseThrow(
                () -> new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "targetId", cmd.targetId()));
        Long rowProjectId = row.getRoomQty().getLine().getEstimate().getProject().getId();
        if (!Objects.equals(rowProjectId, project.getId())) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "targetId", cmd.targetId());
        }
        if (row.getFinishingType() == null
                || !Objects.equals(row.getFinishingType().getId(), material.getType().getId())) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, TYPE_MISMATCH);
        }
        FinishingMaterialEntity old = row.getConcreteFinishingMaterial();
        String oldLabel = old != null ? label(old) : row.getFinishingType().getNamePL();
        estimateAssignmentService.chooseConcreteAsClient(project.getId(), row.getId(), material.getId(), true);
        events.publishEvent(new ClientMaterialReplacedEvent(project.getId(), row.getId(), "LINE",
                oldLabel, label(material)));
        return new ApplyResult(Mode.REPLACE, "LINE", row.getId());
    }

    /**
     * Client sale price of a chosen material, always NET (FOR-11-00 R7.4, Round 8 #1): the catalog retail net, or, for
     * a material the client imported with the AI search (no retail net, e2e N12), the purchase net (the shop gross
     * without the 23 % shop VAT, stored at import), or the net of a stored shop gross. The client view adds the sale
     * VAT of the position on top. Without a price the position could not go into a proforma
     * ({@code error.proforma.position.noSalePrice}).
     */
    static BigDecimal clientSalePrice(FinishingMaterialEntity material) {
        BigDecimal retail = material.getRetailNet();
        if (retail != null && retail.signum() > 0) {
            return retail;
        }
        BigDecimal shop = material.getPurchasePrice();
        if (shop != null && shop.signum() > 0) {
            return shop;
        }
        BigDecimal gross = material.getRetailGross();
        return gross != null && gross.signum() > 0 ? ShopPriceMath.netFromShopGross(gross) : retail;
    }

    /**
     * The client's choice on a position: an {@code AGREED} or {@code PACKAGE} position in a replaceable stage takes
     * the material and becomes {@code ACCEPTED}. The variant history is written as the system: a manual replace is
     * refused from {@code ACCEPTED} on, which blocked the AI "Replace" of an approved position.
     */
    private void replaceOnPosition(PurchasePositionEntity position, FinishingMaterialEntity material) {
        boolean pkg = position.getSourcingPath() == SourcingPath.PACKAGE;
        if (!(pkg || position.getSourcingPath() == SourcingPath.AGREED)
                || !REPLACEABLE.contains(position.getStatus())) {
            throw new ForemenApiException(HttpStatus.CONFLICT, ILLEGAL_TRANSITION);
        }
        if (position.getPlannedMaterial() == null
                || !Objects.equals(position.getPlannedMaterial().getId(), material.getId())) {
            // A package position carries no client price (FOR-11-08 D3).
            variantService.replace(position.getId(), new ReplaceCommand(material.getId(),
                    pkg ? BigDecimal.ZERO : clientSalePrice(material), material.getPurchasePrice(),
                    VariantReason.CLIENT_CHOICE, null), PositionTransitionPolicy.Actor.SYSTEM);
        }
        // FOR-11-02 Round 7 #3: the client's choice needs the manager's final confirmation. An AGREED position goes
        // to PROPOSED, a PACKAGE position (no PROPOSED stage) back to PLANNED; the manager is the awaited party.
        PurchasePositionEntity fresh = positionDao.findById(position.getId()).orElse(position);
        if (pkg && fresh.getStatus() == PositionStatus.ACCEPTED) {
            lifecycleService.transition(fresh.getId(), PositionStatus.PLANNED, PositionTransitionPolicy.Actor.SYSTEM);
        } else if (!pkg && fresh.getStatus() != PositionStatus.PROPOSED) {
            lifecycleService.transition(fresh.getId(), PositionStatus.PROPOSED, PositionTransitionPolicy.Actor.SYSTEM);
        }
        fresh = positionDao.findById(position.getId()).orElse(fresh);
        fresh.setAwaitingParty(AwaitingParty.MANAGER);
        fresh.setAwaitingNote(null);
        positionDao.save(fresh);
    }

    /**
     * The position of an estimate finishing row, by source key: {@code M:<id>} / {@code T:<typeId>} for an
     * over-package ({@code AGREED}) row and the same key with {@code :PKG} for a package row. A package row
     * never resolves to the over-package position of the same material, and the other way round.
     */
    private PurchasePositionEntity positionOfRow(Long projectId, EstimateLineRoomMaterialEntity row) {
        Long typeId = row.getFinishingType() != null ? row.getFinishingType().getId() : null;
        Long concreteId = row.getConcreteFinishingMaterial() != null
                ? row.getConcreteFinishingMaterial().getId() : null;
        String suffix = row.isAppliedFromPackage() ? PACKAGE_KEY_SUFFIX : "";
        for (PurchasePositionEntity p : positionDao.findEstimateDerivedByProjectId(projectId)) {
            String key = p.getEstimateSourceKey();
            if (p.isEstimateRemoved() || key == null || !REPLACEABLE.contains(p.getStatus())) {
                continue;
            }
            if (typeId != null && key.equals("T:" + typeId + suffix)
                    || concreteId != null && key.equals("M:" + concreteId + suffix)) {
                return p;
            }
        }
        return null;
    }

    private void assertSameType(FinishingMaterialEntity current, FinishingMaterialEntity material) {
        if (current == null || current.getType() == null || material.getType() == null
                || !Objects.equals(current.getType().getId(), material.getType().getId())) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, TYPE_MISMATCH);
        }
    }

    /** 409 {@code error.approval.outsideWindow} when the project is outside {@code DRAFT..ACTIVE}. */
    public static void assertWindow(ProjectEntity project) {
        if (project == null || project.getStatus() == null || !project.getStatus().isInApprovalWindow()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, OUTSIDE_WINDOW);
        }
    }

    private FinishingMaterialEntity requireMaterial(Long materialId) {
        return materialId == null ? failNotFound(materialId) : materialDao.findById(materialId)
                .orElseGet(() -> failNotFound(materialId));
    }

    private FinishingMaterialEntity failNotFound(Long materialId) {
        throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "materialId", materialId);
    }

    private ProjectEntity requireProject(FinishingMaterialEntity material) {
        if (material.getProject() == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "materialId", material.getId());
        }
        return material.getProject();
    }

    private VatRateEntity vatRate(BigDecimal rate) {
        for (VatRateEntity r : vatRateDao.findAll()) {
            if (r.isActive() && r.getRate() != null && r.getRate().compareTo(rate) == 0) {
                return r;
            }
        }
        return null;
    }

    private static String label(FinishingMaterialEntity m) {
        String producer = m.getProducer() != null ? m.getProducer().getNamePL() : null;
        String model = m.getModel() == null ? "" : m.getModel();
        return producer == null || producer.isBlank() ? model : producer + " " + model;
    }

    private void requireAccess(Long projectId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, projectId);
        }
        for (GrantedAuthority ga : auth.getAuthorities()) {
            if ("ROLE_ADMIN".equals(ga.getAuthority()) || "ADMIN".equals(ga.getAuthority())) {
                return;
            }
        }
        Long userId;
        try {
            userId = Long.parseLong(auth.getName().trim());
        } catch (RuntimeException e) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, projectId);
        }
        Set<Long> allowed = projectAccess.allowedProjectIds(userId);
        if (allowed == null || !allowed.contains(projectId)) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, projectId);
        }
    }
}
