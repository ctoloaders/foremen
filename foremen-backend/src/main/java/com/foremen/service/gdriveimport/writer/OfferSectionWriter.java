package com.foremen.service.gdriveimport.writer;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.OfferDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.GdriveImportMode;
import com.foremen.dao.model.OfferEntity;
import com.foremen.dao.model.OfferStatus;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.ImportLifecycleService;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner.Partition;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.status.ImportProjectStatus;
import com.foremen.service.gdriveimport.status.ImportProjectStatusResolver;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-04b task 4.4 (Requirement 6.6; design D5) - the {@code OFFER} section. One unit: the offer built from
 * the written estimate, flagged imported and {@code APPROVED}, then the project {@code APPROVED} and
 * {@code ACTIVE} through {@link ImportLifecycleService}. The section reads no workbook data of its own (the
 * {@code Oferta} tab was parsed by the {@code ESTIMATE} section); it only turns the estimate into the agreed
 * offer, so the later sections (annexes, payments) find an active project with an approved offer.
 */
@Component
public class OfferSectionWriter implements SectionWriter<OfferSectionWriter.Plan> {

    /** Unit 0 creates and approves the offer (project {@code APPROVED}); unit 1 activates the project. */
    static final int UNIT_OFFER = 0;
    public static final String CHECKPOINT_OFFER_CREATED = "offerCreated";
    public static final String CHECKPOINT_OFFER_APPROVED = "offerApproved";
    public static final String CHECKPOINT_PROJECT_ACTIVE = "projectActive";

    /**
     * Nothing to parse: the plan only carries the single unit.
     *
     * @param draft FOR-05-04c (Requirement 28.2): the import project status is {@code DRAFT}; no offer is
     *              created, the project is neither approved nor activated, and the section has zero units
     */
    public record Plan(boolean draft) {
        public Plan() {
            this(false);
        }
    }

    /**
     * FOR-05-04c (Requirement 17.5): the offer has no natural key to add against, so {@code IMPORT_AND_ADD}
     * is always refused. {@code SectionActionGuard} refuses it first; this is the writer's own check.
     */
    public static final String ADD_NOT_SUPPORTED = "error.gdriveImportAction.offerAddNotSupported";

    private final ImportLifecycleService lifecycle;
    private final OfferDao offerDao;
    private final ProjectDao projectDao;
    private final GdriveImportJobDao jobDao;
    private final EntityManager entityManager;
    private final ImportProjectStatusResolver statusResolver;
    private final TransactionTemplate tx;

    public OfferSectionWriter(ImportLifecycleService lifecycle, OfferDao offerDao, ProjectDao projectDao,
                              GdriveImportJobDao jobDao, EntityManager entityManager,
                              ImportProjectStatusResolver statusResolver,
                              PlatformTransactionManager transactionManager) {
        this.statusResolver = statusResolver;
        this.lifecycle = lifecycle;
        this.offerDao = offerDao;
        this.projectDao = projectDao;
        this.jobDao = jobDao;
        this.entityManager = entityManager;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.OFFER;
    }

    @Override
    public Plan parse(SectionContext context) {
        refuseAdd(context);
        boolean draft = context.jobId() != null
                && statusResolver.forJob(context.jobId()) == ImportProjectStatus.DRAFT;
        return new Plan(draft);
    }

    /** Requirement 28.2: a {@code DRAFT} import has no unit; otherwise the offer and the activation. */
    @Override
    public int total(Plan parsed) {
        return parsed.draft() ? 0 : 2;
    }

    /** Requirement 17.5: {@code IMPORT_AND_ADD} never reaches the write. */
    private void refuseAdd(SectionContext context) {
        GdriveImportMode mode = jobDao.findById(context.jobId()).map(j -> j.effectiveMode())
                .orElse(GdriveImportMode.INITIAL_IMPORT);
        if (mode == GdriveImportMode.IMPORT_AND_ADD) {
            throw new SectionFailedException(ADD_NOT_SUPPORTED);
        }
    }

    /**
     * Requirements 12.1, 13.2, 16.1: the offer row tagged {@code OFFER} is deleted unless it was edited after
     * its job finished. Reached only when {@code SectionActionGuard} has not refused under Requirement 15.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        List<OfferEntity> tagged = tx.execute(status -> offerDao.findByProjectIdOrderByIdAsc(context.projectId())
                .stream()
                .filter(o -> GdriveImportSectionCode.OFFER.name().equals(o.getImportSectionCode()))
                .toList());
        Map<Long, LocalDateTime> finished = new HashMap<>();
        Partition<OfferEntity> split = EditedAfterImportPartitioner.partition(tagged,
                OfferEntity::getImportJobId, OfferEntity::getUpdatedDate,
                id -> finished.computeIfAbsent(id,
                        k -> jobDao.findById(k).map(j -> j.getFinishedAt()).orElse(null)));
        List<Long> ids = split.toDelete().stream().map(OfferEntity::getId).toList();
        List<KeptRecord> kept = split.kept().stream()
                .map(o -> KeptRecord.editedAfterImport("OFFER", o.getId())).toList();
        return DeletePlan.of(ids.size(), kept, i -> {
            tx.executeWithoutResult(status -> offerDao.deleteById(ids.get(i)));
            return UnitOutcome.SUCCEEDED;
        });
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        if (index == UNIT_OFFER) {
            refuseAdd(context);
            OfferEntity offer = lifecycle.createApprovedOffer(context.projectId(), null);
            tagCreated(offer, context);
        } else {
            lifecycle.activateProject(context.projectId());
        }
        return UnitOutcome.SUCCEEDED;
    }

    /**
     * Tags the created offer through {@link #tag}. The offer is saved by {@code OfferService} inside the
     * lifecycle call, and the tag columns are not updatable through the entity, so the tag set on the
     * entity is written with a bulk update of the row.
     */
    private void tagCreated(OfferEntity offer, SectionContext context) {
        tag(offer, context);
        tx.executeWithoutResult(status -> entityManager.createQuery(
                        "update OfferEntity o set o.importJobId = :job, o.importSectionCode = :code "
                                + "where o.id = :id and o.importJobId is null")
                .setParameter("job", offer.getImportJobId())
                .setParameter("code", offer.getImportSectionCode())
                .setParameter("id", offer.getId())
                .executeUpdate());
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        if (plan.draft()) {
            // Requirement 28.6: nothing was meant to be created for a DRAFT import
            List<Checkpoint> notApplicable = new ArrayList<>();
            for (String code : List.of(CHECKPOINT_OFFER_CREATED, CHECKPOINT_OFFER_APPROVED,
                    CHECKPOINT_PROJECT_ACTIVE)) {
                notApplicable.add(new Checkpoint(code, "NOT_APPLICABLE", 0, 0, Map.of()));
            }
            return notApplicable;
        }
        record State(boolean offerCreated, boolean offerApproved, boolean active) {
        }
        State state = tx.execute(status -> {
            List<OfferEntity> offers = offerDao.findByProjectIdOrderByIdAsc(context.projectId());
            boolean created = offers.stream().anyMatch(OfferEntity::isImported);
            boolean approved = offers.stream()
                    .anyMatch(o -> o.getStatus() == OfferStatus.APPROVED && o.isImported());
            boolean active = projectDao.findById(context.projectId())
                    .map(p -> p.getStatus() == ProjectStatus.ACTIVE).orElse(false);
            return new State(created, approved, active);
        });
        List<Checkpoint> out = new ArrayList<>();
        out.add(new Checkpoint(CHECKPOINT_OFFER_CREATED, state.offerCreated() ? "PASSED" : "FAILED",
                state.offerCreated() ? 1 : 0, 1, Map.of()));
        out.add(new Checkpoint(CHECKPOINT_OFFER_APPROVED, state.offerApproved() ? "PASSED" : "FAILED",
                state.offerApproved() ? 1 : 0, 1, Map.of()));
        out.add(new Checkpoint(CHECKPOINT_PROJECT_ACTIVE, state.active() ? "PASSED" : "FAILED",
                state.active() ? 1 : 0, 1, Map.of()));
        return out;
    }
}
