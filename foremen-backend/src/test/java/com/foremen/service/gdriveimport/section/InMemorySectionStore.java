package com.foremen.service.gdriveimport.section;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.report.ImportReport;

/** Test store with the same conditional-update semantics as the JPA one. */
class InMemorySectionStore implements GdriveImportSectionStore {

    static final class Row {
        GdriveImportSectionStatus status = GdriveImportSectionStatus.WAITING;
        GdriveImportSectionStage stage = GdriveImportSectionStage.WAITING;
        String failureCode;
        String parseMethod;
        ImportReport report;
        final List<SectionProgress.Snapshot> flushes = Collections.synchronizedList(new ArrayList<>());
    }

    final Map<String, Row> rows = new LinkedHashMap<>();
    final AtomicBoolean cancel = new AtomicBoolean();
    final JobInfo job = new JobInfo(7L, 70L, 42L, "ADMIN", "file-1", false);

    InMemorySectionStore(GdriveImportSectionCode... codes) {
        GdriveImportSectionCode[] use = codes.length == 0 ? GdriveImportSectionCode.values() : codes;
        for (GdriveImportSectionCode c : use) {
            rows.put(c.name(), new Row());
        }
    }

    Row row(GdriveImportSectionCode code) {
        return rows.get(code.name());
    }

    boolean allTerminal() {
        synchronized (rows) {
            return rows.values().stream().allMatch(r -> r.status.isTerminal());
        }
    }

    @Override
    public JobInfo job(Long jobId) {
        return job;
    }

    @Override
    public boolean isCancelRequested(Long jobId) {
        return cancel.get();
    }

    @Override
    public void markJobRunning(Long jobId) {
    }

    @Override
    public List<SectionState> sections(Long jobId) {
        synchronized (rows) {
            return rows.entrySet().stream().map(e -> new SectionState(e.getKey(), e.getValue().status)).toList();
        }
    }

    @Override
    public boolean skip(Long jobId, String code, String failureCode) {
        synchronized (rows) {
            Row r = rows.get(code);
            if (r.status != GdriveImportSectionStatus.WAITING) {
                return false;
            }
            r.status = GdriveImportSectionStatus.SKIPPED;
            r.stage = GdriveImportSectionStage.SKIPPED;
            r.failureCode = failureCode;
            return true;
        }
    }

    @Override
    public boolean start(Long jobId, String code) {
        synchronized (rows) {
            Row r = rows.get(code);
            if (r.status != GdriveImportSectionStatus.WAITING) {
                return false;
            }
            r.status = GdriveImportSectionStatus.RUNNING;
            r.stage = GdriveImportSectionStage.PARSING;
            return true;
        }
    }

    @Override
    public boolean awaitDecision(Long jobId, String code) {
        synchronized (rows) {
            Row r = rows.get(code);
            if (r.status != GdriveImportSectionStatus.RUNNING) {
                return false;
            }
            r.status = GdriveImportSectionStatus.AWAITING_DECISION;
            r.stage = GdriveImportSectionStage.AWAITING_DECISION;
            return true;
        }
    }

    @Override
    public boolean resumeDecision(Long jobId, String code) {
        return answer(GdriveImportSectionCode.valueOf(code));
    }

    /** What the decision endpoint does: the paused section goes back to WAITING. */
    boolean answer(GdriveImportSectionCode code) {
        synchronized (rows) {
            Row r = rows.get(code.name());
            if (r.status != GdriveImportSectionStatus.AWAITING_DECISION) {
                return false;
            }
            r.status = GdriveImportSectionStatus.WAITING;
            r.stage = GdriveImportSectionStage.WAITING;
            return true;
        }
    }

    @Override
    public void stage(Long jobId, String code, GdriveImportSectionStage stage) {
        synchronized (rows) {
            rows.get(code).stage = stage;
        }
    }

    @Override
    public void counters(Long jobId, String code, SectionProgress.Snapshot snapshot) {
        rows.get(code).flushes.add(snapshot);
    }

    @Override
    public void finish(Long jobId, String code, GdriveImportSectionStatus status, String failureCode,
                       String parseMethod, ImportReport report) {
        synchronized (rows) {
            Row r = rows.get(code);
            if (r.status != GdriveImportSectionStatus.RUNNING) {
                return;
            }
            r.status = status;
            r.stage = GdriveImportSectionStage.valueOf(status.name());
            r.failureCode = failureCode;
            r.parseMethod = parseMethod;
            r.report = report;
        }
    }
}
