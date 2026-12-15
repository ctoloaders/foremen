package com.foremen.service.gdriveimport.action;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;

import static com.foremen.service.gdriveimport.GdriveImportSectionCode.*;

/**
 * FOR-05-04c (design A11) - {@link ImportedDataProbe} over the provenance columns (changeset 421). A row
 * counts when it carries the section tag and its {@code updated_date} is not later than the
 * {@code finished_at} of its own tagged job. {@code PROJECT} writes no tagged rows; {@code ESTIMATE} is
 * detected through the AI marker of its cells (see {@link #ESTIMATE_SQL}).
 */
@Component
public class JdbcImportedDataProbe implements ImportedDataProbe {

    private static final String DIRECT = "t.project_id = ?";

    /** Table and the predicate (one {@code ?} = project id) that scopes it to the project. */
    private record Source(String table, String projectPredicate) {
    }

    private static final Map<GdriveImportSectionCode, List<Source>> SOURCES = Map.of(
            ROOMS, List.of(new Source("rooms", DIRECT)),
            OFFER, List.of(new Source("offers", DIRECT)),
            ANNEXES, List.of(new Source("estimate_amendments", DIRECT),
                    new Source("amendment_lines",
                            "t.amendment_id IN (SELECT id FROM estimate_amendments WHERE project_id = ?)")),
            TEAM, List.of(new Source("project_members", DIRECT)),
            SCHEDULE, List.of(
                    new Source("project_schedule_bars",
                            "t.schedule_id IN (SELECT id FROM project_schedules WHERE project_id = ?)"),
                    new Source("project_schedule_assignments",
                            "t.schedule_id IN (SELECT id FROM project_schedules WHERE project_id = ?)")),
            WORK_REPORTS, List.of(new Source("work_reports", DIRECT)),
            MATERIALS, List.of(new Source("procurement_documents", DIRECT)),
            PAYMENTS, List.of(new Source("client_payments", DIRECT),
                    new Source("payment_tranches",
                            "t.schedule_id IN (SELECT id FROM payment_schedules WHERE project_id = ?)")),
            DELIVERIES, List.of(new Source("purchase_requests", DIRECT), new Source("purchase_positions", DIRECT)));

    private final JdbcTemplate jdbc;

    public JdbcImportedDataProbe(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * ESTIMATE cells carry no provenance columns (design A9); an imported cell is recognised by its AI marker
     * (origin {@code JOB}, rationale {@code import.sheetRow|...}, as written by {@code EstimateSectionWriter}).
     * A cell counts when it was not modified after the latest finished job of the project that ran ESTIMATE.
     */
    private static final String ESTIMATE_SQL = "SELECT EXISTS (SELECT 1 FROM estimate_line_room_qty c "
            + "JOIN estimate_lines l ON l.id = c.line_id JOIN estimates e ON e.id = l.estimate_id "
            + "WHERE e.project_id = ? AND c.ai_meta ->> 'origin' = 'JOB' "
            + "AND c.ai_meta ->> 'rationale' LIKE 'import.sheetRow|%' "
            + "AND (c.updated_date IS NULL OR c.updated_date <= (SELECT MAX(j.finished_at) FROM gdrive_import_jobs j "
            + "JOIN gdrive_import_sections s ON s.job_id = j.id AND s.code = 'ESTIMATE' "
            + "WHERE j.project_id = e.project_id AND j.finished_at IS NOT NULL)))";

    @Override
    public boolean hasUneditedImportedRows(Long projectId, GdriveImportSectionCode section) {
        if (section == ESTIMATE) {
            return Boolean.TRUE.equals(jdbc.queryForObject(ESTIMATE_SQL, Boolean.class, projectId));
        }
        for (Source s : SOURCES.getOrDefault(section, List.of())) {
            String sql = "SELECT EXISTS (SELECT 1 FROM " + s.table() + " t JOIN gdrive_import_jobs j "
                    + "ON j.id = t.import_job_id WHERE t.import_section_code = ? AND j.finished_at IS NOT NULL "
                    + "AND (t.updated_date IS NULL OR t.updated_date <= j.finished_at) AND "
                    + s.projectPredicate() + ")";
            Boolean found = jdbc.queryForObject(sql, Boolean.class, section.name(), projectId);
            if (Boolean.TRUE.equals(found)) {
                return true;
            }
        }
        return false;
    }
}
