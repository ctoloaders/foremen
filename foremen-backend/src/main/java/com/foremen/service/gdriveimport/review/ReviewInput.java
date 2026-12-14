package com.foremen.service.gdriveimport.review;

import java.util.List;
import java.util.Map;

import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04b (Requirement 22.7) - everything the review is built from: the data of the job only (the
 * final job status, the finished section rows with their counters and report part).
 *
 * @param jobStatus the status the job gets (or has); {@code CANCELLED} and {@code FAILED} decide the verdict
 * @param currency  currency of the amounts in the impact of the problems
 */
public record ReviewInput(GdriveImportStatus jobStatus, List<SectionResult> sections, String currency) {

    /**
     * @param total   {@code null} when the parse never counted the items
     * @param part    the section part of the report ({@code checkpoints}, {@code lists}, {@code listTotals});
     *                may be {@code null}
     */
    public record SectionResult(GdriveImportSectionCode code, GdriveImportSectionStatus status, Integer total,
                                int succeeded, int warned, int skipped, int failed, String failureCode,
                                Map<String, Object> part) {
    }
}
