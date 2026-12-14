package com.foremen.service.gdriveimport.writer;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b task 4.2 (Requirements 5.1, 5.2, 21.1) - the {@code PROJECT} section. One unit: the project card.
 * The project row already exists ({@code DRAFT}, created by {@code GdriveImportService.start}); this writer
 * fills what the workbook knows: the name ({@code Inwestycja}) when the stored name is only the file-name
 * fallback, the address found in the file name when the user gave none, and the start and end dates of
 * {@code Harmonogram prac}. A sheet that cannot be read leaves its fields as they are (no failure).
 */
@Slf4j
@Component
public class ProjectSectionWriter implements SectionWriter<ProjectSectionWriter.Plan> {

    public static final String CHECKPOINT_CARD_FILLED = "projectCardFilled";

    /**
     * What the workbook offers for the card.
     *
     * @param workbookName {@code Inwestycja} (Suma first, then Harmonogram prac), or {@code null}
     * @param start        project start, or {@code null}
     * @param end          project deadline, or {@code null}
     */
    public record Plan(String workbookName, LocalDate start, LocalDate end) {
    }

    private final ProjectDao projectDao;
    private final GdriveImportJobDao jobDao;
    private final TransactionTemplate tx;

    public ProjectSectionWriter(ProjectDao projectDao, GdriveImportJobDao jobDao,
                                PlatformTransactionManager transactionManager) {
        this.projectDao = projectDao;
        this.jobDao = jobDao;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.PROJECT;
    }

    @Override
    public Plan parse(SectionContext context) {
        ParseModel.SumaData suma = optional(context, ParseGroup.SUMA, ParseModel.SumaData.class);
        ParseModel.HarmonogramPracData harm =
                optional(context, ParseGroup.HARMONOGRAM_PRAC, ParseModel.HarmonogramPracData.class);
        String name = blankToNull(suma == null ? null : suma.projectName());
        if (name == null) {
            name = blankToNull(harm == null ? null : harm.projectName());
        }
        LocalDate start = harm == null ? null : harm.start();
        LocalDate end = harm == null ? null : harm.deadline();
        if (start != null && end != null && end.isBefore(start)) {
            end = null; // the project rejects an end before the start; keep the start only
        }
        return new Plan(name, start, end);
    }

    @Override
    public int total(Plan parsed) {
        return 1;
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        String fileName = jobDao.findById(context.jobId()).map(j -> j.getFileName()).orElse(null);
        String stem = stem(fileName);
        Boolean[] complete = new Boolean[1];
        tx.executeWithoutResult(status -> {
            ProjectEntity project = projectDao.findById(context.projectId()).orElseThrow();
            if (plan.workbookName() != null && ProjectCardResolver.isFallbackName(project.getName(), stem)) {
                project.setName(truncate(plan.workbookName(), 255));
            }
            if (project.getAddress() == null || project.getAddress().isBlank()) {
                String address = ProjectCardResolver.addressFromFileName(stem);
                if (address != null) {
                    project.setAddress(truncate(address, 500));
                }
            }
            if (plan.start() != null) {
                project.setStartDate(plan.start());
            }
            if (plan.end() != null) {
                project.setEndDate(plan.end());
            }
            projectDao.save(project);
            complete[0] = filled(project) == 4;
        });
        return complete[0] ? UnitOutcome.SUCCEEDED : UnitOutcome.WARNED;
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        int filled = tx.execute(status -> filled(projectDao.findById(context.projectId()).orElseThrow()));
        String result = filled == 4 ? "PASSED" : "WARNED";
        return List.of(new Checkpoint(CHECKPOINT_CARD_FILLED, result, filled, 4, Map.of()));
    }

    /** Name, address, start and end found of four. The name always exists, so it counts as one. */
    private static int filled(ProjectEntity p) {
        int n = 0;
        if (p.getName() != null && !p.getName().isBlank()) {
            n++;
        }
        if (p.getAddress() != null && !p.getAddress().isBlank()) {
            n++;
        }
        if (p.getStartDate() != null) {
            n++;
        }
        if (p.getEndDate() != null) {
            n++;
        }
        return n;
    }

    private static <T extends ParseModel.ParseData> T optional(SectionContext context, ParseGroup group,
                                                              Class<T> type) {
        try {
            ParseResult r = context.parse(group);
            return r != null && r.ok() && r.data() != null ? r.dataAs(type) : null;
        } catch (RuntimeException e) {
            log.info("Gdrive import {}: group {} unavailable for the project card: {}", context.jobId(), group,
                    e.toString());
            return null;
        }
    }

    private static String stem(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        return (dot > 0 ? fileName.substring(0, dot) : fileName).trim();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
