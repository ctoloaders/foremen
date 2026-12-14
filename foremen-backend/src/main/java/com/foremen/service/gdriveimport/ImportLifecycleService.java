package com.foremen.service.gdriveimport;

import org.springframework.stereotype.Service;

import com.foremen.dao.model.OfferEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.service.OfferService;
import com.foremen.service.ProjectActivationService;
import com.foremen.service.model.ProjectServiceExtendedModel;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-04b task 4.4 (Requirement 6.6; design D5, F2) — the import-mode lifecycle: an offer from the written
 * estimate, flagged imported and {@code APPROVED}; the project {@code APPROVED}, then {@code ACTIVE}.
 *
 * <p>The data describes work that was already agreed and partly done, so the signing flows cannot be replayed.
 * The service calls the same domain services as a normal user would, in the import scope of the project
 * ({@link ImportContext}), and each of them skips only what must not happen for an import:
 * <ul>
 *   <li>{@link OfferService#prepareApprovedForImport}: no {@code SENT} step and no client decision (the status
 *       machine needs a client actor), no negotiation, no client notification, no signable document;</li>
 *   <li>{@link ProjectActivationService#activateForImport}: no readiness gate, no caller permission gate, no
 *       contract signal; the estimate lock event still fires;</li>
 *   <li>the estimate sync after activation does not run (the import writes its own purchase requests).</li>
 * </ul>
 * Nothing else is bypassed: every call refuses to run outside the import scope. The methods are not
 * transactional on purpose: each domain call commits its own transaction inside the scope, so the
 * after-commit listeners see the scope too.
 */
@Service
@RequiredArgsConstructor
public class ImportLifecycleService {

    private final OfferService offerService;
    private final ProjectActivationService activationService;
    private final com.foremen.service.execution.amendment.AmendmentSigningService amendmentSigningService;

    /** The result of {@link #approveAndActivate}. */
    public record Result(Long offerId, ProjectStatus projectStatus) {
    }

    /**
     * Creates the imported {@code APPROVED} offer from the estimate; the project becomes {@code APPROVED}.
     * Must run inside the import bypass scope.
     */
    public OfferEntity createApprovedOffer(Long projectId, String offerName) {
        return offerService.prepareApprovedForImport(projectId, offerName);
    }

    /** Activates the project ({@code APPROVED → ACTIVE}) without the readiness gate. Import scope only. */
    public ProjectStatus activateProject(Long projectId) {
        ProjectServiceExtendedModel model = activationService.activateForImport(projectId);
        return model.status();
    }

    /**
     * Task 4.5: makes the imported annex ({@code OPEN} amendment with its lines) {@code EFFECTIVE} on the date
     * of the annex, without the signing ceremony, signable document or notification. Import scope only.
     */
    public void markAnnexEffective(Long amendmentId, java.time.LocalDate effectiveDate) {
        amendmentSigningService.markEffectiveForImport(amendmentId, effectiveDate);
    }

    /** The whole sequence of design D5: offer {@code APPROVED}, project {@code APPROVED}, project {@code ACTIVE}. */
    public Result approveAndActivate(Long projectId, String offerName) {
        OfferEntity offer = createApprovedOffer(projectId, offerName);
        ProjectStatus status = activateProject(projectId);
        return new Result(offer.getId(), status);
    }
}
