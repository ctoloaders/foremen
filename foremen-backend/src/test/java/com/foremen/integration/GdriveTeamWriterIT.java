package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.InviteTokenDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.GdriveImportStatus;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserStatus;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectMemberService;
import com.foremen.service.gdriveimport.GdriveImportLockGuard;
import com.foremen.service.gdriveimport.ImportContext;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.report.ImportReport;
import com.foremen.service.gdriveimport.report.ImportReportBuilder;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.script.ScriptRunner;
import com.foremen.service.gdriveimport.section.ParseCache;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionProgress;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.gdriveimport.writer.TeamSectionWriter;

/**
 * FOR-05-04b task 4.6 - the TEAM section writer against the real schema: matched, ambiguous and new workers,
 * the imported worker without credentials, the project team, the categories from the lines, and the guards
 * (no invitation, no notification, cannot sign in, the team service refuses writes without the import scope).
 *
 * <p>Repeatability: generator strategy - the synthetic names carry the per-instance run id and every test
 * creates its own project and job; the fixture test only counts what it created in its own project.
 *
 * <p>Validates: Requirements 8.1, 8.2, 8.3, 8.4, 8.5, 8.6
 */
class GdriveTeamWriterIT extends RoomsAutoimportItBase {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");

    @Autowired private ScriptRunner scriptRunner;
    @Autowired private GdriveImportJobDao jobDao;
    @Autowired private GdriveImportLockGuard lockGuard;
    @Autowired private TeamSectionWriter writer;
    @Autowired private InviteTokenDao inviteTokenDao;
    @Autowired private ProjectMemberService projectMemberService;

    private record Run(long projectId, long jobId, ImportReportBuilder report, SectionContext ctx) {
    }

    @BeforeEach
    void admin() {
        var auth = new UsernamePasswordAuthenticationToken(String.valueOf(user("ADMIN").getId()), null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private Run start(ParseCache cache) {
        long projectId = createProject("gdrive-4.6");
        long jobId = tx().execute(s -> {
            GdriveImportJobEntity job = new GdriveImportJobEntity();
            job.setProjectId(projectId);
            job.setCreatedById(user("ADMIN").getId());
            job.setFileId("file-" + runId + "-" + projectId);
            job.setFileName("team.xlsx");
            job.setStatus(GdriveImportStatus.RUNNING);
            return jobDao.save(job).getId();
        });
        ImportReportBuilder report = new ImportReportBuilder();
        SectionContext ctx = new SectionContext(jobId, projectId, user("ADMIN").getId(), null, cache,
                new SectionProgress(s -> { }, 20), report, () -> false);
        return new Run(projectId, jobId, report, ctx);
    }

    private ParseCache cacheOf(ParseModel.WorkersData data) {
        ParseResult result = new ParseResult(ParseGroup.WORKERS, 1, true, data, List.of());
        return new ParseCache(g -> result);
    }

    private List<UnitOutcome> runSection(Run run, List<SectionWriter.Checkpoint> cps) {
        List<UnitOutcome> outcomes = new ArrayList<>();
        try (GdriveImportLockGuard.Scope ignored = lockGuard.bypass(new ImportContext(run.jobId(), run.projectId()))) {
            TeamSectionWriter.Plan plan = writer.parse(run.ctx());
            for (int i = 0; i < writer.total(plan); i++) {
                outcomes.add(writer.writeUnit(run.ctx(), plan, i));
            }
            cps.addAll(writer.checkpoints(run.ctx(), plan));
        }
        return outcomes;
    }

    private UserEntity worker(String name) {
        return tx().execute(s -> {
            UserEntity u = new UserEntity();
            u.setName(name);
            u.setEmail("team-it-" + java.util.UUID.randomUUID() + "@example.com");
            u.setRole(roleDao.findByCode("WORKER").orElseThrow());
            u.setActive(true);
            u.setStatus(UserStatus.ACTIVE);
            return userDao.save(u);
        });
    }

    private static ParseModel.Worker sheet(String name, ParseModel.WorkerLine... lines) {
        return new ParseModel.Worker(name, name, BigDecimal.TEN, List.of(lines));
    }

    private static ParseModel.WorkerLine line(String work, int row) {
        return new ParseModel.WorkerLine(work, "m2", BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, row);
    }

    private List<Map<String, Object>> usersNamed(String name) {
        return jdbc.queryForList("SELECT id, imported, status, password_hash, email, active FROM users WHERE name = ?",
                name);
    }

    private List<Long> memberUserIds(long projectId) {
        return jdbc.queryForList("SELECT user_id FROM project_members WHERE project_id = ? ORDER BY id", Long.class,
                projectId);
    }

    @Test
    void matchedAmbiguousAndNewWorkersAreResolvedAndTheTeamBuilt() throws Exception {
        UserEntity existing = worker("Petrov Ivan r" + runId);
        UserEntity dupA = worker("Sidorov Oleg r" + runId);
        UserEntity dupB = worker("Oleg Sidorov r" + runId);
        String matchedSheet = "Иван Петров r" + runId;
        String ambiguousSheet = "Олег Сидоров r" + runId;
        String newSheet = "Пётр Новиков r" + runId;
        String genericSheet = "Разнорабочие";

        // One catalog work (when the catalog is seeded) to prove the categories come from the lines.
        List<Map<String, Object>> works = jdbc.queryForList(
                "SELECT name_ru, work_category_id FROM work_items WHERE active = true AND name_ru IS NOT NULL LIMIT 1");
        String workName = works.isEmpty() ? "no-such-work" : (String) works.get(0).get("name_ru");

        var data = new ParseModel.WorkersData(
                List.of(sheet(matchedSheet), sheet(ambiguousSheet), sheet(newSheet, line(workName, 3), line("zzz", 4)),
                        sheet(genericSheet)),
                List.of("Без листа r" + runId));
        Run run = start(cacheOf(data));

        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        List<UnitOutcome> outcomes = runSection(run, cps);

        assertThat(outcomes).containsExactly(UnitOutcome.SUCCEEDED, UnitOutcome.SKIPPED, UnitOutcome.SUCCEEDED,
                UnitOutcome.WARNED);

        // Matched: the existing user joins the team; no second user.
        assertThat(usersNamed(matchedSheet)).isEmpty();
        List<Long> members = memberUserIds(run.projectId());
        assertThat(members).contains(existing.getId()).doesNotContain(dupA.getId(), dupB.getId());

        // Ambiguous: nothing created, nobody added, listed.
        assertThat(usersNamed(ambiguousSheet)).isEmpty();

        // New: an imported worker without credentials, with the sheet name, in the team as WORKER.
        List<Map<String, Object>> created = usersNamed(newSheet);
        assertThat(created).hasSize(1);
        Map<String, Object> row = created.get(0);
        assertThat(row.get("imported")).isEqualTo(true);
        assertThat(row.get("password_hash")).isNull();
        assertThat(row.get("email")).isNull();
        assertThat(row.get("status")).isEqualTo("INVITED");
        assertThat(row.get("active")).isEqualTo(true);
        long createdId = ((Number) row.get("id")).longValue();
        assertThat(members).contains(createdId);
        assertThat(jdbc.queryForObject("SELECT r.code FROM users u JOIN roles r ON r.id = u.role_id WHERE u.id = ?",
                String.class, createdId)).isEqualTo("WORKER");
        assertThat(jdbc.queryForObject("SELECT r.code FROM project_members m JOIN roles r ON r.id = m.project_role_id "
                + "WHERE m.user_id = ? AND m.project_id = ?", String.class, createdId, run.projectId()))
                .isEqualTo("WORKER");
        assertThat(jdbc.queryForObject("SELECT assignment_status FROM project_members WHERE user_id = ? "
                + "AND project_id = ?", String.class, createdId, run.projectId())).isEqualTo("ACTIVE");

        // Categories of the member come from the lines (the matched works only).
        List<Long> categories = jdbc.queryForList("SELECT c.work_category_id FROM project_member_work_categories c "
                + "JOIN project_members m ON m.id = c.project_member_id WHERE m.user_id = ? AND m.project_id = ? "
                + "ORDER BY c.order_no", Long.class, createdId, run.projectId());
        if (works.isEmpty()) {
            assertThat(categories).isEmpty();
        } else {
            assertThat(categories).containsExactly(((Number) works.get(0).get("work_category_id")).longValue());
        }

        // No invitation, no notification, for any of the users the import touched.
        for (Long id : List.of(existing.getId(), createdId)) {
            assertThat(inviteTokenDao.findByUserIdAndUsedFalse(id)).isEmpty();
            assertThat(notificationDao.findByRecipientIdOrderByCreatedDateDesc(id)).isEmpty();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invite_tokens WHERE user_id = ?", Integer.class,
                createdId)).isZero();

        // Report: ambiguous, without sheet, generic name.
        ImportReport report = run.report().build();
        assertThat(report.lists().get(ReportCodes.WORKER_AMBIGUOUS)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.WORKER_WITHOUT_SHEET)).hasSize(1);
        assertThat(report.lists().get(ReportCodes.WORKER_GENERIC_NAME)).hasSize(1);

        Map<String, SectionWriter.Checkpoint> byCode = new java.util.HashMap<>();
        cps.forEach(c -> byCode.put(c.code(), c));
        assertThat(byCode.get("workersResolved").passed()).isEqualTo(3);
        assertThat(byCode.get("workersResolved").total()).isEqualTo(4);
        assertThat(byCode.get("ambiguousWorkers").result()).isEqualTo("WARNED");
        assertThat(byCode.get("ambiguousWorkers").passed()).isEqualTo(1);
        assertThat(byCode.get("workersInTeam").passed()).isEqualTo(3);

        // Running the section again changes nothing: no duplicate user, no duplicate member.
        int before = memberUserIds(run.projectId()).size();
        runSection(run, new ArrayList<>());
        assertThat(memberUserIds(run.projectId())).hasSize(before);
        assertThat(usersNamed(newSheet)).hasSize(1);
    }

    @Test
    void importedWorkerCannotSignIn() throws Exception {
        String name = "Войтех Тестовый r" + runId;
        Run run = start(cacheOf(new ParseModel.WorkersData(List.of(sheet(name)), List.of())));
        runSection(run, new ArrayList<>());
        long id = ((Number) usersNamed(name).get(0).get("id")).longValue();

        // Even when an administrator later gives it an e-mail, the worker has no password and no activation.
        String email = "imported-" + runId + "@example.com";
        tx().executeWithoutResult(s -> {
            UserEntity u = userDao.findById(id).orElseThrow();
            u.setEmail(email);
            userDao.save(u);
        });
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"Password123!\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void teamServiceRefusesWritesOutsideTheImportScope() {
        String name = "Гость Заблокированный r" + runId;
        Run run = start(cacheOf(new ParseModel.WorkersData(List.of(sheet(name)), List.of())));
        UserEntity other = worker("Other Locked r" + runId);

        assertThatThrownBy(() -> projectMemberService.assign(other.getId(), run.projectId(), null))
                .isInstanceOfSatisfying(ForemenApiException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo("error.gdriveImport.locked"));
        assertThat(memberUserIds(run.projectId())).isEmpty();
    }

    @Test
    void lok254FixtureCreatesItsEightWorkersInTheTeam() {
        Path workbook = FIXTURES.resolve("lok254.xlsx");
        assumeTrue(Files.exists(workbook), "fixture lok254.xlsx is missing (run tools/make_fixtures.py)");
        Run run = start(new ParseCache(group -> scriptRunner.run(group, workbook)));

        List<SectionWriter.Checkpoint> cps = new ArrayList<>();
        List<UnitOutcome> outcomes = runSection(run, cps);

        assertThat(outcomes).hasSize(8).doesNotContain(UnitOutcome.SKIPPED);
        assertThat(memberUserIds(run.projectId())).hasSize(8);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM project_members m JOIN roles r ON r.id = m.project_role_id "
                + "WHERE m.project_id = ? AND r.code = 'WORKER'", Integer.class, run.projectId())).isEqualTo(8);
        ImportReport report = run.report().build();
        // "маляр" and "Маляр разнорабочий" are trades, not persons.
        assertThat(report.lists().get(ReportCodes.WORKER_GENERIC_NAME)).hasSize(2);
        assertThat(cps).extracting(SectionWriter.Checkpoint::code)
                .containsExactly("workersResolved", "ambiguousWorkers", "workersInTeam");
        for (Long id : memberUserIds(run.projectId())) {
            assertThat(notificationDao.findByRecipientIdOrderByCreatedDateDesc(id)).isEmpty();
        }
    }
}
