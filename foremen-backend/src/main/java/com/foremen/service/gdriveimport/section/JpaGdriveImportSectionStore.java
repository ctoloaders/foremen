package com.foremen.service.gdriveimport.section;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.model.GdriveImportSectionStage;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.service.gdriveimport.report.ImportReport;
import com.foremen.service.gdriveimport.report.ImportReportWriter;

import lombok.RequiredArgsConstructor;

/** FOR-05-04b - database implementation of {@link GdriveImportSectionStore}; each call is its own transaction. */
@Component
@RequiredArgsConstructor
public class JpaGdriveImportSectionStore implements GdriveImportSectionStore {

    private final GdriveImportJobDao jobDao;
    private final GdriveImportSectionDao sectionDao;
    private final UserDao userDao;
    private final ImportReportWriter reportWriter;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public JobInfo job(Long jobId) {
        return jobDao.findById(jobId).map(j -> new JobInfo(j.getId(), j.getProjectId(), j.getCreatedById(),
                userDao.findRoleCodeById(j.getCreatedById()).orElse(null), j.getFileId(),
                j.isCancelRequested(), j.effectiveMode(), j.targetSectionsOrAll())).orElse(null);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean isCancelRequested(Long jobId) {
        return jobDao.findById(jobId).map(j -> j.isCancelRequested()).orElse(true);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markJobRunning(Long jobId) {
        jobDao.markRunning(jobId, LocalDateTime.now());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public List<SectionState> sections(Long jobId) {
        return sectionDao.findByJobIdOrderByIdAsc(jobId).stream()
                .map(s -> new SectionState(s.getCode(), s.getStatus())).toList();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean skip(Long jobId, String code, String failureCode) {
        return sectionDao.endWaiting(jobId, code, GdriveImportSectionStatus.WAITING,
                GdriveImportSectionStatus.SKIPPED, GdriveImportSectionStage.SKIPPED, failureCode,
                LocalDateTime.now()) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean start(Long jobId, String code) {
        return sectionDao.startWaiting(jobId, code, GdriveImportSectionStatus.WAITING,
                GdriveImportSectionStatus.RUNNING, GdriveImportSectionStage.PARSING, LocalDateTime.now()) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void stage(Long jobId, String code, GdriveImportSectionStage stage) {
        sectionDao.updateStage(jobId, code, GdriveImportSectionStatus.RUNNING, stage);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void counters(Long jobId, String code, SectionProgress.Snapshot s) {
        sectionDao.updateCounters(jobId, code, GdriveImportSectionStatus.RUNNING, s.total(), s.done(),
                s.succeeded(), s.warned(), s.skipped(), s.failed(), s.secondaryCode(), s.secondaryDone(),
                s.secondaryTotal());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void scriptVersion(Long jobId, String code, Long versionId, Integer attemptsTried,
                              Long generatedVersionId) {
        sectionDao.updateScriptVersion(jobId, code, GdriveImportSectionStatus.RUNNING, versionId, attemptsTried,
                generatedVersionId);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean awaitDecision(Long jobId, String code) {
        return sectionDao.markAwaitingDecision(jobId, code) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean resumeDecision(Long jobId, String code) {
        boolean reset = sectionDao.resetAwaitingDecision(jobId, code) == 1;
        jobDao.resumeFromDecision(jobId);
        return reset;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finish(Long jobId, String code, GdriveImportSectionStatus status, String failureCode,
                       String parseMethod, ImportReport report) {
        int updated = sectionDao.finishRunning(jobId, code, GdriveImportSectionStatus.RUNNING, status,
                GdriveImportSectionStage.valueOf(status.name()), failureCode, parseMethod, LocalDateTime.now());
        if (updated == 1 && report != null) {
            reportWriter.writeSectionPart(jobId, code, report);
        }
    }
}
