package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.GdriveImportSectionDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportSectionEntity;
import com.foremen.dao.model.GdriveImportSectionStatus;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.DriveFileCopy;
import com.foremen.service.gdriveimport.DriveFileMeta;
import com.foremen.service.gdriveimport.DriveFilePage;
import com.foremen.service.gdriveimport.GdriveImportDispatcher;
import com.foremen.service.gdriveimport.GdriveImportErrors;
import com.foremen.service.gdriveimport.GdriveImportJobTerminator;
import com.foremen.service.gdriveimport.GdriveImportNotificationHook;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.GdriveImportService;
import com.foremen.service.gdriveimport.GdriveImportSweepService;
import com.foremen.service.gdriveimport.GdriveImportTempFiles;

/**
 * FOR-05-04b task 4.1 - start (project + job + sections, early Drive check), the whole-project lock, the
 * terminator (terminal only when every section is terminal), cancel and the sweep, against the real schema.
 *
 * <p>Repeatability: generator strategy - every test starts its own project/job under a per-instance run id;
 * temp directories are removed by the terminator or the test.
 *
 * <p>Validates: Requirements 3.1, 3.2, 3.3, 3.5, 3.6, 3.8, 18.4
 */
@Import(GdriveImportJobLockIT.GdriveTestConfig.class)
class GdriveImportJobLockIT extends RoomsAutoimportItBase {

    static final String LOCKED = "error.gdriveImport.locked";
    static final Map<String, DriveFileMeta> FILES = new ConcurrentHashMap<>();
    static final List<Long> DISPATCHED = new CopyOnWriteArrayList<>();
    static final List<String> NOTIFIED = new CopyOnWriteArrayList<>();

    @TestConfiguration(proxyBeanMethods = false)
    static class GdriveTestConfig {
        @Bean
        @Primary
        DriveClient fakeDriveClient() {
            return new DriveClient() {
                @Override
                public DriveFilePage list(String folderId, String query, String pageToken) {
                    return new DriveFilePage(List.of(), null);
                }

                @Override
                public DriveFileMeta metadata(String fileId) {
                    DriveFileMeta meta = FILES.get(fileId);
                    if (meta == null) {
                        throw new ForemenApiException(HttpStatus.FORBIDDEN, "error.gdrive.forbidden");
                    }
                    return meta;
                }

                @Override
                public void download(String fileId, Path target) {
                }

                @Override
                public void exportXlsx(String fileId, Path target) {
                }

                @Override
                public DriveFileCopy copyForPurchase(String fileId) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public String serviceAccountEmail() {
                    return null;
                }
            };
        }

        /** Primary over the real coordinator, so these tests drive the job states by hand. */
        @Bean
        @Primary
        GdriveImportDispatcher recordingDispatcher() {
            return DISPATCHED::add;
        }

        @Bean
        @Primary
        GdriveImportNotificationHook recordingHook() {
            return (jobId, projectId, creatorId, status, code) -> NOTIFIED.add(jobId + ":" + status);
        }
    }

    @Autowired private GdriveImportService service;
    @Autowired private GdriveImportJobTerminator terminator;
    @Autowired private GdriveImportSweepService sweep;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportSectionDao sectionDao;
    @Autowired private GdriveImportTempFiles tempFiles;

    private String fileId;

    @BeforeEach
    void drive() {
        fileId = "file-" + runId + "-" + System.nanoTime();
        FILES.put(fileId, new DriveFileMeta(fileId, "lok. 32 " + runId + ".xlsx", DriveFileMeta.MIME_XLSX,
                null, List.of(), 1L));
    }

    private GdriveImportService.StartResult start() {
        return service.start(user("ADMIN").getId(), fileId, "Import " + runId + "-" + System.nanoTime(), null);
    }

    private void setAllSections(long jobId, GdriveImportSectionStatus status) {
        jdbc.update("UPDATE gdrive_import_sections SET status = ?, stage = ? WHERE job_id = ?", status.name(),
                status.name(), jobId);
    }

    private void setSection(long jobId, GdriveImportSectionCode code, GdriveImportSectionStatus status) {
        jdbc.update("UPDATE gdrive_import_sections SET status = ?, stage = ? WHERE job_id = ? AND code = ?",
                status.name(), status == GdriveImportSectionStatus.RUNNING ? "WRITING" : status.name(), jobId,
                code.name());
    }

    private int running(long jobId) {
        return tx().execute(s -> jobDao.markRunning(jobId, LocalDateTime.now()));
    }

    private String jobStatus(long jobId) {
        return jdbc.queryForObject("SELECT status FROM gdrive_import_jobs WHERE id = ?", String.class, jobId);
    }

    private MvcResult postJson(String url, String body) throws Exception {
        return mockMvc.perform(post(url).header("Authorization", bearer("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private MvcResult putJson(String url, String body) throws Exception {
        return mockMvc.perform(put(url).header("Authorization", bearer("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private void assertLocked(MvcResult r) throws Exception {
        String body = r.getResponse().getContentAsString();
        assertThat(r.getResponse().getStatus()).as(body).isEqualTo(409);
        assertThat(body).contains(LOCKED);
    }

    private void assertNotLocked(MvcResult r) throws Exception {
        assertThat(r.getResponse().getContentAsString()).doesNotContain(LOCKED);
    }

    @Test
    @DisplayName("start creates the DRAFT project, the QUEUED job and one WAITING section row per section")
    void startCreatesProjectJobAndSections() {
        var result = start();

        assertThat(jdbc.queryForObject("SELECT status FROM projects WHERE id = ?", String.class,
                result.projectId())).isEqualTo(ProjectStatus.DRAFT.name());
        GdriveImportJobEntity job = jobDao.findById(result.jobId()).orElseThrow();
        assertThat(job.getProjectId()).isEqualTo(result.projectId());
        assertThat(job.getStatus()).isEqualTo(GdriveImportStatus.QUEUED);
        assertThat(job.getFileId()).isEqualTo(fileId);
        assertThat(job.getCreatedById()).isEqualTo(user("ADMIN").getId());
        List<GdriveImportSectionEntity> sections = sectionDao.findByJobIdOrderByIdAsc(job.getId());
        assertThat(sections).extracting(GdriveImportSectionEntity::getCode)
                .containsExactlyElementsOf(GdriveImportSectionCode.ordered().stream().map(Enum::name).toList());
        assertThat(sections).allMatch(s -> s.getStatus() == GdriveImportSectionStatus.WAITING);
        assertThat(DISPATCHED).contains(result.jobId());
        assertThat(service.current(result.projectId())).get()
                .satisfies(snapshot -> assertThat(snapshot.sections()).hasSize(sections.size()));
    }

    @Test
    @DisplayName("an unreadable file creates nothing: no project, no job")
    void unreadableFileCreatesNothing() {
        Integer projectsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM projects", Integer.class);
        Integer jobsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM gdrive_import_jobs", Integer.class);

        assertThatThrownBy(() -> service.start(user("ADMIN").getId(), "missing-" + runId, "X", null))
                .isInstanceOf(ForemenApiException.class).hasMessageContaining("error.gdrive.forbidden");
        FILES.put("folder-" + runId, new DriveFileMeta("folder-" + runId, "dir", DriveFileMeta.MIME_FOLDER,
                null, List.of(), null));
        assertThatThrownBy(() -> service.start(user("ADMIN").getId(), "folder-" + runId, "X", null))
                .isInstanceOf(ForemenApiException.class).hasMessageContaining("error.gdrive.notWorkbook");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM projects", Integer.class)).isEqualTo(projectsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM gdrive_import_jobs", Integer.class))
                .isEqualTo(jobsBefore);
    }

    @Test
    @DisplayName("while the job runs every project edit endpoint answers 409 error.gdriveImport.locked; after it, they work")
    void lockCoversEditEndpointsUntilTerminal() throws Exception {
        var result = start();
        long projectId = result.projectId();
        long jobId = result.jobId();
        long roomId = seedRoom(projectId, "Locked room", "9.00");

        assertThat(running(jobId)).isEqualTo(1);
        assertLocked(putJson("/api/projects/" + projectId + "/bank-account", "{}"));
        assertLocked(postJson("/api/projects/" + projectId + "/activate", "{}"));
        assertLocked(postJson("/api/rooms/project/" + projectId + "/save", "{\"deleteIds\":[" + roomId + "]}"));
        assertLocked(postJson("/api/estimates/project/" + projectId + "/assignments", "{\"edits\":[]}"));
        assertLocked(postJson("/api/estimates/project/" + projectId + "/labour-price-adjustment",
                "{\"scope\":\"PROJECT\",\"pct\":5}"));
        assertLocked(postJson("/api/offers/project/" + projectId + "/prepare", "{}"));
        assertLocked(mockMvc.perform(multipart("/api/rooms/" + roomId + "/media").file(png("files", "a.png"))
                .header("Authorization", bearer("ADMIN"))).andReturn());
        assertThat(roomDao.findById(roomId)).isPresent();
        // Reads stay available.
        assertThat(mockMvc.perform(get("/api/projects/" + projectId).header("Authorization", bearer("ADMIN")))
                .andReturn().getResponse().getStatus()).isEqualTo(200);
        assertNotLocked(mockMvc.perform(get("/api/estimates/project/" + projectId + "/matrix")
                .header("Authorization", bearer("ADMIN"))).andReturn());

        setAllSections(jobId, GdriveImportSectionStatus.COMPLETED);
        assertThat(terminator.finish(jobId)).isEqualTo(1);

        assertNotLocked(putJson("/api/projects/" + projectId + "/bank-account", "{}"));
        assertNotLocked(postJson("/api/rooms/project/" + projectId + "/save", "{}"));
        assertNotLocked(postJson("/api/offers/project/" + projectId + "/prepare", "{}"));
        assertThat(mockMvc.perform(multipart("/api/rooms/" + roomId + "/media").file(png("files", "a.png"))
                .header("Authorization", bearer("ADMIN"))).andReturn().getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("the job becomes terminal only when every section is terminal; the lock lifts with it")
    void terminalOnlyWhenAllSectionsTerminal() {
        var result = start();
        long jobId = result.jobId();
        running(jobId);
        tempFiles.dir(jobId);
        NOTIFIED.clear();

        assertThat(terminator.finish(jobId)).isZero();
        setAllSections(jobId, GdriveImportSectionStatus.COMPLETED);
        setSection(jobId, GdriveImportSectionCode.TEAM, GdriveImportSectionStatus.RUNNING);
        assertThat(terminator.finish(jobId)).isZero();
        assertThat(jobStatus(jobId)).isEqualTo("RUNNING");
        assertThat(NOTIFIED).isEmpty();
        assertThat(tempFiles.dir(jobId)).exists();
        tempFiles.cleanup(jobId);
    }

    @Test
    @DisplayName("terminal status follows the sections; the winner notifies once and cleans the temp directory")
    void terminalStatusNotificationAndCleanup() throws Exception {
        var clean = start();
        running(clean.jobId());
        Path dir = tempFiles.dir(clean.jobId());
        Files.writeString(dir.resolve("workbook.xlsx"), "x");
        NOTIFIED.clear();
        setAllSections(clean.jobId(), GdriveImportSectionStatus.COMPLETED);

        assertThat(terminator.finish(clean.jobId())).isEqualTo(1);
        assertThat(terminator.finish(clean.jobId())).isZero();

        assertThat(jobStatus(clean.jobId())).isEqualTo("COMPLETED");
        assertThat(NOTIFIED).containsExactly(clean.jobId() + ":COMPLETED");
        assertThat(dir).doesNotExist();

        var warned = start();
        running(warned.jobId());
        setAllSections(warned.jobId(), GdriveImportSectionStatus.COMPLETED);
        setSection(warned.jobId(), GdriveImportSectionCode.MATERIALS, GdriveImportSectionStatus.FAILED);
        assertThat(terminator.finish(warned.jobId())).isEqualTo(1);
        assertThat(jobStatus(warned.jobId())).isEqualTo("COMPLETED_WITH_WARNINGS");

        var failed = start();
        running(failed.jobId());
        setAllSections(failed.jobId(), GdriveImportSectionStatus.COMPLETED);
        setSection(failed.jobId(), GdriveImportSectionCode.ESTIMATE, GdriveImportSectionStatus.FAILED);
        assertThat(terminator.finish(failed.jobId())).isEqualTo(1);
        assertThat(jobStatus(failed.jobId())).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("one non-terminal job per project")
    void oneActiveJobPerProject() {
        var result = start();

        assertThatThrownBy(() -> tx().executeWithoutResult(s -> {
            GdriveImportJobEntity second = new GdriveImportJobEntity();
            second.setProjectId(result.projectId());
            second.setCreatedById(user("ADMIN").getId());
            second.setFileId(fileId);
            second.setStatus(GdriveImportStatus.QUEUED);
            jobDao.save(second);
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jobDao.findActiveByProjectId(result.projectId())).get()
                .extracting(GdriveImportJobEntity::getId).isEqualTo(result.jobId());
    }

    @Test
    @DisplayName("cancel with no running section skips the waiting ones and ends the job CANCELLED, lock lifted")
    void cancelWithoutRunningSection() throws Exception {
        var result = start();
        long jobId = result.jobId();
        NOTIFIED.clear();
        assertLocked(putJson("/api/projects/" + result.projectId() + "/bank-account", "{}"));

        service.cancel(result.projectId());

        assertThat(jobStatus(jobId)).isEqualTo("CANCELLED");
        assertThat(sectionDao.findByJobIdOrderByIdAsc(jobId)).allMatch(s -> s.getStatus()
                == GdriveImportSectionStatus.SKIPPED && GdriveImportErrors.SKIPPED_JOB_ENDED.equals(s.getFailureCode()));
        assertNotLocked(putJson("/api/projects/" + result.projectId() + "/bank-account", "{}"));
        assertThatThrownBy(() -> service.cancel(result.projectId())).isInstanceOf(ForemenApiException.class)
                .hasMessageContaining(GdriveImportErrors.NOT_ACTIVE);
    }

    @Test
    @DisplayName("cancel with a running section keeps the job active until that section ends")
    void cancelWaitsForRunningSection() {
        var result = start();
        long jobId = result.jobId();
        running(jobId);
        setSection(jobId, GdriveImportSectionCode.PROJECT, GdriveImportSectionStatus.RUNNING);

        service.cancel(result.projectId());

        assertThat(jobStatus(jobId)).isEqualTo("RUNNING");
        assertThat(jobDao.findById(jobId).orElseThrow().isCancelRequested()).isTrue();
        assertThat(sectionDao.findByJobIdAndCode(jobId, "ROOMS").orElseThrow().getStatus())
                .isEqualTo(GdriveImportSectionStatus.SKIPPED);

        setSection(jobId, GdriveImportSectionCode.PROJECT, GdriveImportSectionStatus.CANCELLED);
        assertThat(terminator.finish(jobId)).isEqualTo(1);
        assertThat(jobStatus(jobId)).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("cancel on a project without a job is 404")
    void cancelWithoutJobIs404() {
        long projectId = createProject("nojob");

        assertThatThrownBy(() -> service.cancel(projectId)).isInstanceOf(ForemenApiException.class)
                .hasMessageContaining(GdriveImportErrors.NOT_FOUND);
    }

    @Test
    @DisplayName("sweep fails stale jobs and running sections, skips waiting sections and lifts the lock")
    void sweepFailsStaleJobs() throws Exception {
        var stale = start();
        long staleId = stale.jobId();
        running(staleId);
        setSection(staleId, GdriveImportSectionCode.PROJECT, GdriveImportSectionStatus.COMPLETED);
        setSection(staleId, GdriveImportSectionCode.ROOMS, GdriveImportSectionStatus.RUNNING);
        Path dir = tempFiles.dir(staleId);
        jdbc.update("UPDATE gdrive_import_jobs SET created_date = ? WHERE id = ?",
                LocalDateTime.now().minus(Duration.ofHours(3)), staleId);
        var fresh = start();
        var finished = start();
        setAllSections(finished.jobId(), GdriveImportSectionStatus.COMPLETED);
        terminator.finish(finished.jobId());
        NOTIFIED.clear();

        int failed = sweep.failStale(LocalDateTime.now().minus(Duration.ofHours(2)), GdriveImportErrors.TIMEOUT);

        assertThat(failed).isEqualTo(1);
        assertThat(jobStatus(staleId)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT failure_code FROM gdrive_import_jobs WHERE id = ?", String.class,
                staleId)).isEqualTo(GdriveImportErrors.TIMEOUT);
        assertThat(sectionDao.findByJobIdAndCode(staleId, "PROJECT").orElseThrow().getStatus())
                .isEqualTo(GdriveImportSectionStatus.COMPLETED);
        assertThat(sectionDao.findByJobIdAndCode(staleId, "ROOMS").orElseThrow().getStatus())
                .isEqualTo(GdriveImportSectionStatus.FAILED);
        assertThat(sectionDao.findByJobIdAndCode(staleId, "ESTIMATE").orElseThrow().getStatus())
                .isEqualTo(GdriveImportSectionStatus.SKIPPED);
        assertThat(dir).doesNotExist();
        assertThat(NOTIFIED).containsExactly(staleId + ":FAILED");
        assertThat(jobStatus(fresh.jobId())).isEqualTo("QUEUED");
        assertThat(jobStatus(finished.jobId())).isEqualTo("COMPLETED");
        assertNotLocked(putJson("/api/projects/" + stale.projectId() + "/bank-account", "{}"));
        assertLocked(putJson("/api/projects/" + fresh.projectId() + "/bank-account", "{}"));
    }
}
