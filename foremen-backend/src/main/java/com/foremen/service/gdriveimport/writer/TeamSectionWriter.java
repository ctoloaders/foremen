package com.foremen.service.gdriveimport.writer;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.dao.GdriveImportJobDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.WorkCategoryDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.GdriveImportJobEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkerKind;
import com.foremen.service.ProjectMemberService;
import com.foremen.service.UserService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseModel.Worker;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.DeletePlan;
import com.foremen.service.gdriveimport.section.DeletePlan.KeptRecord;
import com.foremen.service.gdriveimport.section.EditedAfterImportPartitioner;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;

/**
 * FOR-05-04b task 4.6 (Requirements 8.1 to 8.6, 21.1) - the {@code TEAM} section. One unit per worker that
 * has a sheet in {@code Lista pracowników}:
 *
 * <ol>
 *   <li>the name is looked up among the active WORKER users ({@link WorkerResolver}); one match is used,
 *       several are reported as {@code workerAmbiguous} and the worker is skipped (nothing is created),
 *       none creates an <b>imported worker</b>: no password, no e-mail, status {@code INVITED} (cannot sign
 *       in), no invitation token, {@code imported = true}, display name = sheet name;</li>
 *   <li>the user joins the project team with the project role WORKER through
 *       {@link ProjectMemberService#assign}, which writes no duplicate and, inside the import scope, sends
 *       no notification;</li>
 *   <li>the member's work categories are the catalogue categories of the works the worker's lines are
 *       placed on by the shared {@link WorkerLineStageResolver} (FOR-05-04c Requirement 29), in order of first
 *       appearance.</li>
 * </ol>
 *
 * <p>A name made only of trade words ("Разнорабочие", "маляр") is imported but flagged
 * {@code workerGenericName} so the manager can replace it with a person. Names listed without a sheet are
 * reported as {@code workerWithoutSheet} and create nothing.
 */
@Component
public class TeamSectionWriter implements SectionWriter<TeamSectionWriter.Plan> {

    public static final String SHEET = "Lista pracowników";
    public static final String WORKER_ROLE_CODE = "WORKER";
    public static final String CHECKPOINT_WORKERS_RESOLVED = "workersResolved";
    public static final String CHECKPOINT_AMBIGUOUS = "ambiguousWorkers";
    public static final String CHECKPOINT_IN_TEAM = "workersInTeam";

    /** One worker sheet to write; {@code categoryIds} are the catalog categories of its lines. */
    public record Item(Worker worker, boolean generic, List<Long> categoryIds) {
    }

    /** @param items workers with a sheet, in list order; @param withoutSheet names listed without a sheet */
    public record Plan(List<Item> items, List<String> withoutSheet, NaturalKeyIndex<Long> existing,
                       AtomicInteger alreadyPresent) {

        public Plan(List<Item> items, List<String> withoutSheet) {
            this(items, withoutSheet, null, new AtomicInteger());
        }
    }

    /** Report code of a worker skipped because the user is already a member (Requirement 17.2). */
    public static final String ALREADY_PRESENT = "alreadyPresent";
    /** {@link KeptRecord} entity type of a kept team member. */
    public static final String ENTITY_TYPE = "PROJECT_MEMBER";

    /** A tagged member the delete step removes, with what is needed to decide on its imported user. */
    private record DeleteTarget(Long memberId, Long userId, LocalDateTime jobFinishedAt) {
    }

    private final UserDao userDao;
    private final RoleDao roleDao;
    private final UserService userService;
    private final ProjectMemberService projectMemberService;
    private final ProjectMemberDao projectMemberDao;
    private final WorkItemDao workItemDao;
    private final WorkCategoryDao workCategoryDao;
    private final GdriveImportJobDao jobDao;
    private final EntityManager entityManager;
    private final TransactionTemplate tx;

    public TeamSectionWriter(UserDao userDao, RoleDao roleDao, UserService userService,
                             ProjectMemberService projectMemberService, ProjectMemberDao projectMemberDao,
                             WorkItemDao workItemDao, WorkCategoryDao workCategoryDao,
                             GdriveImportJobDao jobDao, EntityManager entityManager,
                             PlatformTransactionManager transactionManager) {
        this.jobDao = jobDao;
        this.entityManager = entityManager;
        this.userDao = userDao;
        this.roleDao = roleDao;
        this.userService = userService;
        this.projectMemberService = projectMemberService;
        this.projectMemberDao = projectMemberDao;
        this.workItemDao = workItemDao;
        this.workCategoryDao = workCategoryDao;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.TEAM;
    }

    @Override
    public Plan parse(SectionContext context) {
        var result = context.parseOwn(ParseGroup.WORKERS);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        ParseModel.WorkersData data = result.dataAs(ParseModel.WorkersData.class);
        // FOR-05-04c (Requirement 29.1, 29.5): the categories come from the resolver the schedule and the work
        // reports sections use, so a line cannot be placed in one section and uncovered in another.
        WorkerLineStageResolver.Context stages = tx.execute(status ->
                WorkerLineStages.load(context, workItemDao.findAll()));
        WorkerLineStageResolver resolver = new WorkerLineStageResolver();
        List<Item> items = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Worker w : data.workers()) {
            String name = w.name() == null ? "" : w.name().trim().replaceAll("\\s+", " ");
            if (name.isEmpty() || !seen.add(WorkerResolver.key(name))) {
                continue; // an empty or repeated name is one worker
            }
            items.add(new Item(w, WorkerResolver.isGenericName(name), categoriesOf(w, resolver, stages)));
        }
        for (String name : data.namesWithoutSheet()) {
            context.report().entry(ReportCodes.WORKER_WITHOUT_SHEET, SHEET, 0, Map.of("name", name));
        }
        // FOR-05-04c (Requirement 17.3): the users already on the team. Empty on an initial import and after a
        // delete step, so those modes keep their behaviour.
        NaturalKeyIndex<Long> existing = tx.execute(status ->
                NaturalKeyIndexes.Team.load(projectMemberDao, context.projectId()));
        return new Plan(List.copyOf(items), List.copyOf(data.namesWithoutSheet()), existing, new AtomicInteger());
    }

    /**
     * FOR-05-04c (Requirements 12.1, 13.2, 16.1): members tagged {@code TEAM} are split by
     * {@link EditedAfterImportPartitioner}; an unedited member is removed, one per unit, and its user is deleted
     * only when it is an imported worker with no other project membership and no edit after the import.
     * Anything else is left untouched.
     */
    @Override
    public DeletePlan delete(SectionContext context) {
        Map<Long, LocalDateTime> finished = new HashMap<>();
        List<DeleteTarget> targets = new ArrayList<>();
        List<KeptRecord> kept = new ArrayList<>();
        tx.executeWithoutResult(status -> {
            List<ProjectMemberEntity> tagged = projectMemberDao.findByProjectId(context.projectId()).stream()
                    .filter(m -> m.getImportJobId() != null && code().name().equals(m.getImportSectionCode()))
                    .toList();
            var parts = EditedAfterImportPartitioner.partition(tagged, ProjectMemberEntity::getImportJobId,
                    ProjectMemberEntity::getUpdatedDate,
                    jobId -> finished.computeIfAbsent(jobId, id -> jobDao.findById(id)
                            .map(GdriveImportJobEntity::getFinishedAt).orElse(null)));
            parts.toDelete().forEach(m -> targets.add(
                    new DeleteTarget(m.getId(), m.getUser().getId(), finished.get(m.getImportJobId()))));
            parts.kept().forEach(m -> kept.add(KeptRecord.editedAfterImport(ENTITY_TYPE, m.getId())));
        });
        return DeletePlan.of(targets.size(), kept, i -> deleteUnit(targets.get(i)));
    }

    private UnitOutcome deleteUnit(DeleteTarget target) {
        Boolean removed = tx.execute(status -> {
            if (!projectMemberDao.existsById(target.memberId())) {
                return false;
            }
            projectMemberDao.deleteById(target.memberId());
            entityManager.flush();
            return true;
        });
        if (!Boolean.TRUE.equals(removed)) {
            return UnitOutcome.SKIPPED;
        }
        try {
            tx.executeWithoutResult(status -> deleteImportedUser(target));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // The user is referenced elsewhere (history, audit): it stays, only the membership went.
        }
        return UnitOutcome.SUCCEEDED;
    }

    /** Deletes the imported user when nothing else holds it: no membership left, no edit after the import. */
    private void deleteImportedUser(DeleteTarget target) {
        UserEntity user = userDao.findById(target.userId()).orElse(null);
        if (user == null || !user.isImported()) {
            return;
        }
        if (!projectMemberDao.findDistinctProjectIdsByUserIdOrderByProjectIdAsc(user.getId()).isEmpty()) {
            return;
        }
        if (EditedAfterImportPartitioner.isEditedAfterImport(target.jobFinishedAt(), user.getUpdatedDate())) {
            return;
        }
        userDao.delete(user);
        entityManager.flush();
    }

    @Override
    public int total(Plan parsed) {
        return parsed.items().size();
    }

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        Item item = plan.items().get(index);
        String name = item.worker().name().trim().replaceAll("\\s+", " ");
        String sheet = item.worker().sheet() == null ? name : item.worker().sheet();
        boolean[] ambiguous = new boolean[1];
        boolean[] alreadyPresent = new boolean[1];
        tx.executeWithoutResult(status -> {
            List<WorkerResolver.Candidate> candidates = userDao.findByRoleCode(WORKER_ROLE_CODE).stream()
                    .filter(UserEntity::isActive).map(u -> new WorkerResolver.Candidate(u.getId(), u.getName()))
                    .toList();
            WorkerResolver.Resolution resolution = WorkerResolver.resolve(name, candidates);
            if (resolution.kind() == WorkerResolver.Kind.AMBIGUOUS) {
                ambiguous[0] = true;
                return;
            }
            if (resolution.kind() == WorkerResolver.Kind.MATCHED && plan.existing() != null
                    && plan.existing().exists(resolution.userId())) {
                alreadyPresent[0] = true;
                return;
            }
            UserEntity user = resolution.kind() == WorkerResolver.Kind.MATCHED
                    ? userDao.findById(resolution.userId()).orElseThrow()
                    : createImportedWorker(name);
            ProjectMemberEntity member = projectMemberDao.findByUserIdAndProjectId(user.getId(), context.projectId())
                    .orElseGet(() -> tagCreated(context,
                            projectMemberService.assign(user.getId(), context.projectId(), null)));
            if (member.getWorkCategories().isEmpty() && !item.categoryIds().isEmpty()) {
                for (Long id : item.categoryIds()) {
                    workCategoryDao.findById(id).filter(WorkCategoryEntity::isActive)
                            .ifPresent(c -> member.getWorkCategories().add(c));
                }
                projectMemberDao.save(member);
            }
        });
        if (alreadyPresent[0]) {
            plan.alreadyPresent().incrementAndGet();
            if (ReportCodes.isKnown(ALREADY_PRESENT)) {
                context.report().entry(ALREADY_PRESENT, sheet, 1, Map.of("name", name));
            }
            return UnitOutcome.SKIPPED;
        }
        if (ambiguous[0]) {
            context.report().entry(ReportCodes.WORKER_AMBIGUOUS, sheet, 1, Map.of("name", name));
            return UnitOutcome.SKIPPED;
        }
        if (item.generic()) {
            context.report().entry(ReportCodes.WORKER_GENERIC_NAME, sheet, 1, Map.of("name", name));
            return UnitOutcome.WARNED;
        }
        return UnitOutcome.SUCCEEDED;
    }

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        int total = plan.items().size();
        int[] counts = tx.execute(status -> {
            int ambiguous = 0;
            int inTeam = 0;
            List<WorkerResolver.Candidate> candidates = userDao.findByRoleCode(WORKER_ROLE_CODE).stream()
                    .filter(UserEntity::isActive).map(u -> new WorkerResolver.Candidate(u.getId(), u.getName()))
                    .toList();
            for (Item item : plan.items()) {
                WorkerResolver.Resolution r = WorkerResolver.resolve(item.worker().name(), candidates);
                if (r.kind() == WorkerResolver.Kind.AMBIGUOUS) {
                    ambiguous++;
                } else if (r.kind() == WorkerResolver.Kind.MATCHED
                        && projectMemberDao.findByUserIdAndProjectId(r.userId(), context.projectId()).isPresent()) {
                    inTeam++;
                }
            }
            return new int[] {ambiguous, inTeam};
        });
        int ambiguous = counts[0];
        int inTeam = counts[1];
        int resolved = total - ambiguous;
        List<Checkpoint> out = new ArrayList<>();
        out.add(new Checkpoint(CHECKPOINT_WORKERS_RESOLVED, resolved == total ? "PASSED" : "WARNED", resolved, total,
                Map.of("withoutSheet", plan.withoutSheet().size())));
        out.add(new Checkpoint(CHECKPOINT_AMBIGUOUS, ambiguous == 0 ? "PASSED" : "WARNED", ambiguous, ambiguous,
                Map.of()));
        out.add(new Checkpoint(CHECKPOINT_IN_TEAM, inTeam == resolved ? "PASSED" : "WARNED", inTeam, resolved,
                new LinkedHashMap<>()));
        return out;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Tags the created member with the job and {@code TEAM} (Requirement 12.1). The provenance columns are
     * {@code updatable = false} and {@code assign} has already inserted the row, so the pair is persisted with
     * one targeted update in the same transaction.
     */
    private ProjectMemberEntity tagCreated(SectionContext context, ProjectMemberEntity member) {
        tag(member, context);
        entityManager.createNativeQuery("UPDATE project_members SET import_job_id = :jobId, "
                        + "import_section_code = :code WHERE id = :id")
                .setParameter("jobId", member.getImportJobId())
                .setParameter("code", member.getImportSectionCode())
                .setParameter("id", member.getId()).executeUpdate();
        return member;
    }

    /** The imported worker: no credentials, cannot sign in, no invitation (Requirement 8.3). */
    private UserEntity createImportedWorker(String name) {
        RoleEntity role = roleDao.findByCode(WORKER_ROLE_CODE)
                .orElseThrow(() -> new IllegalStateException("Role WORKER is missing"));
        // createWorkerRecord is the uninvited path: INVITED status, no password, no e-mail, no token.
        UserEntity user = userService.createWorkerRecord(truncate(name, 255), null, null, role,
                WorkerKind.PERSON, null, null);
        user.setImported(true);
        return userDao.save(user);
    }

    /**
     * The catalogue categories of the works the worker's lines are placed on, in order of first appearance. A line
     * that has a work but no stage (a stage without dates) still counts: the member covers the work's category
     * and the line is reported as unmatched by the schedule section.
     */
    static List<Long> categoriesOf(Worker worker, WorkerLineStageResolver resolver,
                                   WorkerLineStageResolver.Context stages) {
        Set<Long> ids = new LinkedHashSet<>();
        worker.lines().forEach(l -> {
            Long workItemId = resolver.place(l, stages).workItemId();
            Long id = workItemId == null ? null : stages.catalogueCategoryByWork().get(workItemId);
            if (id != null) {
                ids.add(id);
            }
        });
        return List.copyOf(ids);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
