package com.foremen.service.gdriveimport.writer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.RoleDao;
import com.foremen.dao.UserDao;
import com.foremen.dao.WorkCategoryDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.dao.model.WorkerKind;
import com.foremen.service.ProjectMemberService;
import com.foremen.service.UserService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseModel.Worker;
import com.foremen.service.gdriveimport.report.ReportCodes;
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
 *   <li>the member's work categories are the categories of the works named in the worker's lines
 *       (the Russian work name against the catalog), in order of first appearance.</li>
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
    public record Plan(List<Item> items, List<String> withoutSheet) {
    }

    private final UserDao userDao;
    private final RoleDao roleDao;
    private final UserService userService;
    private final ProjectMemberService projectMemberService;
    private final ProjectMemberDao projectMemberDao;
    private final WorkItemDao workItemDao;
    private final WorkCategoryDao workCategoryDao;
    private final TransactionTemplate tx;

    public TeamSectionWriter(UserDao userDao, RoleDao roleDao, UserService userService,
                             ProjectMemberService projectMemberService, ProjectMemberDao projectMemberDao,
                             WorkItemDao workItemDao, WorkCategoryDao workCategoryDao,
                             PlatformTransactionManager transactionManager) {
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
        Map<String, Long> categoryByWork = tx.execute(status -> categoryIndex());
        List<Item> items = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Worker w : data.workers()) {
            String name = w.name() == null ? "" : w.name().trim().replaceAll("\\s+", " ");
            if (name.isEmpty() || !seen.add(WorkerResolver.key(name))) {
                continue; // an empty or repeated name is one worker
            }
            items.add(new Item(w, WorkerResolver.isGenericName(name), categoriesOf(w, categoryByWork)));
        }
        for (String name : data.namesWithoutSheet()) {
            context.report().entry(ReportCodes.WORKER_WITHOUT_SHEET, SHEET, 0, Map.of("name", name));
        }
        return new Plan(List.copyOf(items), List.copyOf(data.namesWithoutSheet()));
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
        tx.executeWithoutResult(status -> {
            List<WorkerResolver.Candidate> candidates = userDao.findByRoleCode(WORKER_ROLE_CODE).stream()
                    .filter(UserEntity::isActive).map(u -> new WorkerResolver.Candidate(u.getId(), u.getName()))
                    .toList();
            WorkerResolver.Resolution resolution = WorkerResolver.resolve(name, candidates);
            if (resolution.kind() == WorkerResolver.Kind.AMBIGUOUS) {
                ambiguous[0] = true;
                return;
            }
            UserEntity user = resolution.kind() == WorkerResolver.Kind.MATCHED
                    ? userDao.findById(resolution.userId()).orElseThrow()
                    : createImportedWorker(name);
            ProjectMemberEntity member = projectMemberDao.findByUserIdAndProjectId(user.getId(), context.projectId())
                    .orElseGet(() -> projectMemberService.assign(user.getId(), context.projectId(), null));
            if (member.getWorkCategories().isEmpty() && !item.categoryIds().isEmpty()) {
                for (Long id : item.categoryIds()) {
                    workCategoryDao.findById(id).filter(WorkCategoryEntity::isActive)
                            .ifPresent(c -> member.getWorkCategories().add(c));
                }
                projectMemberDao.save(member);
            }
        });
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

    /** Normalized Russian work name to the id of its category (the first work of a name wins). */
    private Map<String, Long> categoryIndex() {
        Map<String, Long> index = new HashMap<>();
        for (WorkItemEntity w : workItemDao.findAll()) {
            if (w.getWorkCategory() != null && w.getNameRU() != null) {
                index.putIfAbsent(workKey(w.getNameRU()), w.getWorkCategory().getId());
            }
        }
        return index;
    }

    private static List<Long> categoriesOf(Worker worker, Map<String, Long> categoryByWork) {
        Set<Long> ids = new LinkedHashSet<>();
        worker.lines().forEach(l -> {
            Long id = l.nameRu() == null ? null : categoryByWork.get(workKey(l.nameRu()));
            if (id != null) {
                ids.add(id);
            }
        });
        return List.copyOf(ids);
    }

    static String workKey(String s) {
        return s.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
