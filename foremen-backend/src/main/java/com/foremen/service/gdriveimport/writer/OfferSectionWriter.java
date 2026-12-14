package com.foremen.service.gdriveimport.writer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.dao.OfferDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.OfferEntity;
import com.foremen.dao.model.OfferStatus;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.ImportLifecycleService;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;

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

    /** Nothing to parse: the plan only carries the single unit. */
    public record Plan() {
    }

    private final ImportLifecycleService lifecycle;
    private final OfferDao offerDao;
    private final ProjectDao projectDao;
    private final TransactionTemplate tx;

    public OfferSectionWriter(ImportLifecycleService lifecycle, OfferDao offerDao, ProjectDao projectDao,
                              PlatformTransactionManager transactionManager) {
        this.lifecycle = lifecycle;
        this.offerDao = offerDao;
        this.projectDao = projectDao;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.OFFER;
    }

    @Override
    public Plan parse(SectionContext context) {
        return new Plan();
    }

    @Override
    public int total(Plan parsed) {
        return 2;
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        if (index == UNIT_OFFER) {
            lifecycle.createApprovedOffer(context.projectId(), null);
        } else {
            lifecycle.activateProject(context.projectId());
        }
        return UnitOutcome.SUCCEEDED;
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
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
