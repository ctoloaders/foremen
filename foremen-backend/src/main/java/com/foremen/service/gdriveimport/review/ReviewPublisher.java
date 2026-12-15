package com.foremen.service.gdriveimport.review;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.DecisionDao;
import com.foremen.dao.model.DecisionStatus;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.report.ImportReportWriter;
import com.foremen.service.gdriveimport.validate.Tolerances;

/**
 * FOR-05-04b (Requirement 22.1) - builds the review of a job from its section rows and stores it under
 * {@code review} in the job report. Called by {@code GdriveImportJobTerminator} before the job's terminal
 * update, in the same transaction.
 */
@Component
public class ReviewPublisher {

    private final ImportReportWriter reportWriter;
    private final ReviewBuilder builder;

    private final DecisionDao decisionDao;

    public ReviewPublisher(ImportReportWriter reportWriter, GdriveImportProperties properties,
                           DecisionDao decisionDao) {
        this.reportWriter = reportWriter;
        this.decisionDao = decisionDao;
        this.builder = new ReviewBuilder(Tolerances.from(properties));
    }

    /** Builds the review for {@code finalStatus} and merges it into the job report. */
    public Review publish(Long jobId, GdriveImportStatus finalStatus, List<GdriveImportSectionEntity> sections) {
        Review review = builder.build(toInput(finalStatus, sections, resolvedDecisions(jobId)));
        reportWriter.mergeJobReport(jobId, Map.of("review", review.toMap()));
        return review;
    }

    private List<ReviewInput.ResolvedDecision> resolvedDecisions(Long jobId) {
        return decisionDao.findByJobIdAndStatusOrderByIdAsc(jobId, DecisionStatus.RESOLVED).stream()
                .map(d -> new ReviewInput.ResolvedDecision(d.getDecisionCode(), d.getChosenCode(),
                        d.getChosenValue(), d.getRecommendedCode()))
                .toList();
    }

    static ReviewInput toInput(GdriveImportStatus finalStatus, List<GdriveImportSectionEntity> sections) {
        return toInput(finalStatus, sections, List.of());
    }

    static ReviewInput toInput(GdriveImportStatus finalStatus, List<GdriveImportSectionEntity> sections,
                               List<ReviewInput.ResolvedDecision> decisions) {
        List<ReviewInput.SectionResult> results = new ArrayList<>();
        for (GdriveImportSectionEntity s : sections) {
            GdriveImportSectionCode code;
            try {
                code = GdriveImportSectionCode.valueOf(s.getCode());
            } catch (IllegalArgumentException e) {
                continue;
            }
            results.add(new ReviewInput.SectionResult(code, s.getStatus(), s.getTotal(), s.getSucceeded(),
                    s.getWarned(), s.getSkipped(), s.getFailed(), s.getFailureCode(), s.getPart()));
        }
        return new ReviewInput(finalStatus, results, ReviewBuilder.DEFAULT_CURRENCY, decisions);
    }
}
