package com.foremen.service.gdriveimport.report;

import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * FOR-05-04b (Requirement 14.5; design B7) - progressive report storage. A section stores its part in
 * {@code gdrive_import_sections.part} and the same part under {@code sections.<code>} of the job's
 * {@code report}. Targeted column updates, so the counters and statuses written by other threads are
 * never overwritten by a stale entity.
 */
@Component
public class ImportReportWriter {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    private final JdbcTemplate jdbc;

    public ImportReportWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores the part of {@code sectionCode}; call when the section ends (or at each checkpoint of it). */
    public void writeSectionPart(Long jobId, String sectionCode, ImportReport report) {
        String json = toJson(report.toMap());
        jdbc.update("UPDATE gdrive_import_sections SET part = CAST(? AS jsonb) WHERE job_id = ? AND code = ?",
                json, jobId, sectionCode);
        jdbc.update("UPDATE gdrive_import_jobs SET report = jsonb_set(COALESCE(report, '{}'::jsonb), '{sections}', "
                + "COALESCE(report -> 'sections', '{}'::jsonb) || jsonb_build_object(CAST(? AS text), "
                + "CAST(? AS jsonb))) WHERE id = ?", sectionCode, json, jobId);
    }

    /** Merges top-level keys (for example the review, written when the job ends) into the job report. */
    public void mergeJobReport(Long jobId, Map<String, Object> keys) {
        jdbc.update("UPDATE gdrive_import_jobs SET report = COALESCE(report, '{}'::jsonb) || CAST(? AS jsonb) "
                + "WHERE id = ?", toJson(keys), jobId);
    }

    private static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize the import report", e);
        }
    }
}
