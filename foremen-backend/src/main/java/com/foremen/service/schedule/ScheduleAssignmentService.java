package com.foremen.service.schedule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.config.ScheduleProperties;
import com.foremen.controller.model.schedule.AssignRoomsRequest;
import com.foremen.controller.model.schedule.PlanActualWorker;
import com.foremen.dao.AmendmentLineDao;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.ProjectMemberDao;
import com.foremen.dao.ProjectScheduleAssignmentDao;
import com.foremen.dao.ProjectScheduleBarDao;
import com.foremen.dao.ProjectScheduleDao;
import com.foremen.dao.model.AmendmentLineEntity;
import com.foremen.dao.model.AssignmentStatus;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectMemberEntity;
import com.foremen.dao.model.ProjectScheduleAssignmentEntity;
import com.foremen.dao.model.ProjectScheduleBarEntity;
import com.foremen.dao.model.ProjectScheduleEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.WorkCategoryEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ProjectScheduleService;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;
import com.foremen.service.schedule.RoomAllocator.Allocation;
import com.foremen.service.schedule.RoomAllocator.WorkerRef;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;

/**
 * Turns a schedule that only names a worker per work group into one assignment per room, and lets
 * a later save give a worker a chosen set of those rooms. The category bars themselves are left
 * where they are. This write is allowed while the project is ACTIVE; bar editing stays locked.
 */
@Service
@RequiredArgsConstructor
public class ScheduleAssignmentService {

    static final String INVALID = "error.schedule.assignment.invalid";
    static final String NOT_ESTIMATED = "error.schedule.assignment.notEstimated";
    static final String ROOM_CONFLICT = "error.schedule.assignment.room.conflict";
    static final String OPERATION = "ASSIGN_ROOMS";

    private final ProjectScheduleDao scheduleDao;
    private final ProjectScheduleBarDao barDao;
    private final ProjectScheduleAssignmentDao assignmentDao;
    private final EstimateLineDao estimateLineDao;
    private final AmendmentLineDao amendmentLineDao;
    private final ProjectMemberDao memberDao;
    private final ProjectScheduleService projectScheduleService;
    private final ScheduleProperties scheduleProperties;
    private final AuditLogDao auditLogDao;
    private final EntityManager entityManager;

    private static final ObjectMapper AUDIT_JSON = new ObjectMapper();

    /** FOR-05-04b (R3.3): whole-project lock of a Drive import; optional so unit tests may omit it. */
    private com.foremen.service.gdriveimport.GdriveImportLockGuard importLockGuard;

    @org.springframework.beans.factory.annotation.Autowired
    public void setImportLockGuard(com.foremen.service.gdriveimport.GdriveImportLockGuard importLockGuard) {
        this.importLockGuard = importLockGuard;
    }

    /** A worker already stored on a room, or absent when that room has nobody. */
    public record AssignedWorker(Long projectMemberId, String name) {
    }

    /**
     * Copies category bars into room rows once. Safe to call on every plan/actual read: a schedule
     * that is already adopted, or that has no row yet, returns immediately. The schedule version
     * is not incremented.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean adoptIfNeeded(Long projectId) {
        ProjectScheduleEntity existing = scheduleDao.findByProjectId(projectId).orElse(null);
        if (existing == null || existing.isAssignmentsAdopted()) {
            return false;
        }
        adoptInside(existing);
        return true;
    }

    private void adoptInside(ProjectScheduleEntity existing) {
        ProjectScheduleEntity schedule = scheduleDao.lockById(existing.getId()).orElse(null);
        if (schedule == null || schedule.isAssignmentsAdopted()) {
            return;
        }
        List<RoomWork> works = derive(
                estimateLineDao.findByProjectIdWithWorkItemCategoryAndUnit(schedule.getProject().getId()));
        List<ProjectScheduleBarEntity> bars = barDao.findByScheduleId(schedule.getId());
        BigDecimal output = dailyOutput(schedule);
        Map<Long, List<ProjectScheduleBarEntity>> barsByCategory = new LinkedHashMap<>();
        for (ProjectScheduleBarEntity bar : bars) {
            if (bar.getProjectMember() == null || bar.getWorkCategory() == null) {
                continue;
            }
            barsByCategory.computeIfAbsent(bar.getWorkCategory().getId(), id -> new ArrayList<>()).add(bar);
        }
        for (var entry : barsByCategory.entrySet()) {
            long categoryId = entry.getKey();
            List<RoomWork> categoryWorks = works.stream().filter(work -> work.categoryId() == categoryId).toList();
            if (categoryWorks.isEmpty()) {
                continue;
            }
            Map<Long, Integer> startByMember = new HashMap<>();
            List<WorkerRef> workers = new ArrayList<>();
            for (ProjectScheduleBarEntity bar : entry.getValue()) {
                long memberId = bar.getProjectMember().getId();
                startByMember.merge(memberId, bar.getStartHalfDays() == null ? 1 : bar.getStartHalfDays(), Math::min);
                if (workers.stream().noneMatch(worker -> worker.memberId() == memberId)) {
                    workers.add(new WorkerRef(memberId, Set.of(categoryId)));
                }
            }
            List<Allocation> allocations = RoomAllocator.allocate(categoryWorks, workers, Map.of(), output);
            place(schedule, allocations, startByMember, output);
        }
        entityManager.flush();
        scheduleDao.markAdopted(schedule.getId());
    }

    /**
     * Workers of rooms that already have an assignment. Null when the project has no schedule, so
     * the overlay can keep its older "someone has a category bar" check.
     */
    @Transactional(readOnly = true)
    public Map<String, AssignedWorker> workersByCell(Long projectId) {
        ProjectScheduleEntity schedule = scheduleDao.findByProjectId(projectId).orElse(null);
        if (schedule == null || !schedule.isAssignmentsAdopted()) {
            return null;
        }
        Map<String, AssignedWorker> byCell = new HashMap<>();
        for (ProjectScheduleAssignmentEntity row : assignmentDao.findByScheduleId(schedule.getId())) {
            String name = row.getProjectMember().getUser() == null ? null : row.getProjectMember().getUser().getName();
            byCell.put(key(row.getWorkItem().getId(), row.getRoom().getId()),
                    new AssignedWorker(row.getProjectMember().getId(), name));
        }
        return byCell;
    }

    @Transactional(readOnly = true)
    public List<PlanActualWorker> activeWorkers(Long projectId) {
        List<PlanActualWorker> workers = new ArrayList<>();
        for (ProjectMemberEntity member : memberDao.findByProjectIdWithUserAndRole(projectId)) {
            if (!isActiveWorker(member)) {
                continue;
            }
            List<Long> categories = new ArrayList<>();
            if (member.getWorkCategories() != null) {
                for (WorkCategoryEntity category : member.getWorkCategories()) {
                    if (category != null && category.getId() != null) {
                        categories.add(category.getId());
                    }
                }
            }
            String name = member.getUser() == null ? null : member.getUser().getName();
            workers.add(new PlanActualWorker(member.getId(), name, List.copyOf(categories)));
        }
        workers.sort(Comparator.comparing(PlanActualWorker::projectMemberId));
        return workers;
    }

    /**
     * Gives {@code projectMemberId} the listed rooms. Does not call the schedule lifecycle lock, so
     * an ACTIVE project can still be assigned. A room owned by someone else is refused until
     * {@code confirmReassign} is set.
     */
    @Transactional
    public void assign(AssignRoomsRequest request) {
        // FOR-05-04b (R3.3): refused while a Drive import runs, except for the import's own write.
        if (importLockGuard != null) {
            importLockGuard.assertUnlocked(request.projectId());
        }
        ProjectEntity project = projectScheduleService.loadAccessibleProject(request.projectId());
        ProjectScheduleEntity schedule = scheduleDao.findByProjectId(project.getId()).orElse(null);
        projectScheduleService.assertVersion(schedule, request.version());
        if (schedule == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID);
        }
        if (!schedule.isAssignmentsAdopted()) {
            adoptInside(schedule);
        }
        schedule = scheduleDao.findByProjectId(project.getId()).orElseThrow();

        ProjectMemberEntity member = memberDao.findById(request.projectMemberId()).orElse(null);
        if (member == null || !project.getId().equals(member.getProjectId()) || !isActiveWorker(member)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID);
        }
        Set<Long> covered = member.getWorkCategories() == null
                ? Set.of()
                : member.getWorkCategories().stream()
                        .filter(category -> category != null && category.getId() != null)
                        .map(WorkCategoryEntity::getId)
                        .collect(java.util.stream.Collectors.toSet());

        Map<String, RoomWork> estimated = new HashMap<>();
        for (RoomWork work : derive(estimateLineDao.findByProjectIdWithWorkItemCategoryAndUnit(project.getId()))) {
            estimated.put(key(work.workItemId(), work.roomId()), work);
        }
        for (AmendmentLineEntity line : amendmentLineDao.findEffectiveAdditionalRoomWorks(project.getId())) {
            if (line.getWorkItem() == null || line.getWorkItem().getWorkCategory() == null
                    || line.getRoom() == null) {
                continue;
            }
            String cell = key(line.getWorkItem().getId(), line.getRoom().getId());
            if (estimated.containsKey(cell)) {
                continue;
            }
            BigDecimal quantity = line.getDeltaQuantity() == null ? BigDecimal.ZERO : line.getDeltaQuantity();
            BigDecimal price = line.getExtraUnitPrice() == null ? BigDecimal.ZERO : line.getExtraUnitPrice();
            estimated.put(cell, new RoomWork(
                    line.getWorkItem().getId(),
                    line.getWorkItem().getCode(),
                    line.getWorkItem().getWorkCategory().getId(),
                    line.getRoom().getId(),
                    line.getRoom().getSortOrder(),
                    quantity,
                    price.multiply(quantity).setScale(2, RoundingMode.HALF_UP)));
        }
        List<RoomWork> targets = new ArrayList<>();
        for (AssignRoomsRequest.Cell cell : request.cells()) {
            RoomWork work = estimated.get(key(cell.workItemId(), cell.roomId()));
            if (work == null) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, NOT_ESTIMATED);
            }
            if (!covered.contains(work.categoryId())) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, INVALID);
            }
            targets.add(work);
        }

        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        List<Map<String, Object>> conflicts = new ArrayList<>();
        List<ProjectScheduleAssignmentEntity> removed = new ArrayList<>();
        for (RoomWork target : targets) {
            String cellKey = key(target.workItemId(), target.roomId());
            ProjectScheduleAssignmentEntity current = assignmentDao
                    .findCell(schedule.getId(), target.workItemId(), target.roomId()).orElse(null);
            before.put(cellKey, current == null ? null : current.getProjectMember().getId());
            if (current != null && !current.getProjectMember().getId().equals(member.getId())) {
                String name = current.getProjectMember().getUser() == null
                        ? null : current.getProjectMember().getUser().getName();
                conflicts.add(Map.of(
                        "workItemId", target.workItemId(),
                        "roomId", target.roomId(),
                        "projectMemberId", current.getProjectMember().getId(),
                        "workerName", name == null ? "" : name));
                removed.add(current);
            }
        }
        if (!conflicts.isEmpty() && !request.confirmReassign()) {
            throw new ForemenApiException(HttpStatus.CONFLICT, ROOM_CONFLICT)
                    .withParams(Map.of("conflicts", conflicts));
        }
        if (!removed.isEmpty()) {
            assignmentDao.deleteAll(removed);
            entityManager.flush();
        }

        BigDecimal output = dailyOutput(schedule);
        int cursor = nextStart(schedule.getId(), member.getId());
        List<RoomWork> fresh = new ArrayList<>();
        for (RoomWork target : targets) {
            ProjectScheduleAssignmentEntity current = assignmentDao
                    .findCell(schedule.getId(), target.workItemId(), target.roomId()).orElse(null);
            if (current != null && current.getProjectMember().getId().equals(member.getId())) {
                after.put(key(target.workItemId(), target.roomId()), member.getId());
                continue;
            }
            fresh.add(target);
        }
        fresh.sort(Comparator
                .comparing(RoomWork::code, NaturalCodeComparator.INSTANCE)
                .thenComparingInt(RoomWork::roomSortOrder)
                .thenComparingLong(RoomWork::roomId));
        for (RoomWork target : fresh) {
            int duration = RoomValueCalculator.halfDays(target.value(), output);
            ProjectScheduleAssignmentEntity row = new ProjectScheduleAssignmentEntity();
            row.setSchedule(schedule);
            row.setProjectMember(member);
            row.setWorkItem(entityManager.getReference(WorkItemEntity.class, target.workItemId()));
            row.setRoom(entityManager.getReference(RoomEntity.class, target.roomId()));
            row.setStartHalfDays(cursor);
            row.setDurationHalfDays(duration);
            assignmentDao.save(row);
            after.put(key(target.workItemId(), target.roomId()), member.getId());
            cursor = cursor + duration;
        }
        entityManager.lock(schedule, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        writeAudit(schedule, before, after);
    }

    private void place(ProjectScheduleEntity schedule, List<Allocation> allocations,
                       Map<Long, Integer> startByMember, BigDecimal output) {
        Map<Long, List<Allocation>> byMember = new LinkedHashMap<>();
        for (Allocation allocation : allocations) {
            byMember.computeIfAbsent(allocation.memberId(), id -> new ArrayList<>()).add(allocation);
        }
        for (var entry : byMember.entrySet()) {
            List<Allocation> owned = new ArrayList<>(entry.getValue());
            owned.sort(Comparator
                    .comparing((Allocation allocation) -> allocation.room().code(), NaturalCodeComparator.INSTANCE)
                    .thenComparingInt(allocation -> allocation.room().roomSortOrder())
                    .thenComparingLong(allocation -> allocation.room().roomId()));
            int cursor = Math.max(1, startByMember.getOrDefault(entry.getKey(), 1));
            ProjectMemberEntity member = entityManager.getReference(ProjectMemberEntity.class, entry.getKey());
            for (Allocation allocation : owned) {
                RoomWork room = allocation.room();
                int duration = RoomValueCalculator.halfDays(room.value(), output);
                ProjectScheduleAssignmentEntity row = new ProjectScheduleAssignmentEntity();
                row.setSchedule(schedule);
                row.setProjectMember(member);
                row.setWorkItem(entityManager.getReference(WorkItemEntity.class, room.workItemId()));
                row.setRoom(entityManager.getReference(RoomEntity.class, room.roomId()));
                row.setStartHalfDays(cursor);
                row.setDurationHalfDays(duration);
                assignmentDao.save(row);
                cursor = cursor + duration;
            }
        }
    }

    private int nextStart(Long scheduleId, Long memberId) {
        int next = 1;
        for (ProjectScheduleAssignmentEntity row : assignmentDao.findByScheduleId(scheduleId)) {
            if (!memberId.equals(row.getProjectMember().getId())) {
                continue;
            }
            int finish = row.getStartHalfDays() + row.getDurationHalfDays();
            next = Math.max(next, finish);
        }
        return next;
    }

    private BigDecimal dailyOutput(ProjectScheduleEntity schedule) {
        if (schedule.getDailyOutputPerWorker() != null && schedule.getDailyOutputPerWorker().signum() > 0) {
            return schedule.getDailyOutputPerWorker();
        }
        return scheduleProperties.dailyOutputPerWorker();
    }

    public static List<RoomWork> derive(List<EstimateLineEntity> lines) {
        Map<String, RoomWork> merged = new LinkedHashMap<>();
        for (EstimateLineEntity line : lines) {
            if (line.getWorkItem() == null || line.getWorkItem().getWorkCategory() == null
                    || line.getRoomQtys() == null) {
                continue;
            }
            BigDecimal price = line.getUnitPriceOverride() != null ? line.getUnitPriceOverride() : line.getUnitPrice();
            if (price == null) {
                price = BigDecimal.ZERO;
            }
            for (EstimateLineRoomQtyEntity qty : line.getRoomQtys()) {
                if (qty.getRoom() == null || qty.getRoom().getId() == null) {
                    continue;
                }
                BigDecimal quantity = qty.getQuantity() == null ? BigDecimal.ZERO : qty.getQuantity();
                BigDecimal value = price.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
                String cell = key(line.getWorkItem().getId(), qty.getRoom().getId());
                RoomWork prior = merged.get(cell);
                if (prior == null) {
                    merged.put(cell, new RoomWork(
                            line.getWorkItem().getId(),
                            line.getWorkItem().getCode(),
                            line.getWorkItem().getWorkCategory().getId(),
                            qty.getRoom().getId(),
                            qty.getRoom().getSortOrder(),
                            quantity,
                            value));
                } else {
                    merged.put(cell, new RoomWork(
                            prior.workItemId(), prior.code(), prior.categoryId(), prior.roomId(),
                            prior.roomSortOrder(),
                            prior.quantity().add(quantity),
                            prior.value().add(value)));
                }
            }
        }
        return List.copyOf(merged.values());
    }

    private static boolean isActiveWorker(ProjectMemberEntity member) {
        return member.getAssignmentStatus() == AssignmentStatus.ACTIVE
                && member.getProjectRole() != null
                && "WORKER".equals(member.getProjectRole().getCode());
    }

    private void writeAudit(ProjectScheduleEntity schedule, Map<String, Object> before, Map<String, Object> after) {
        AuditLogEntity audit = new AuditLogEntity();
        audit.setEntityClass(ProjectScheduleEntity.class.getSimpleName());
        audit.setEntityId(schedule.getId());
        audit.setOperation(OPERATION);
        audit.setPerformedBy(actor());
        audit.setPerformedAt(LocalDateTime.now());
        audit.setSnapshotBefore(json(before));
        audit.setSnapshotAfter(json(after));
        auditLogDao.save(audit);
    }

    private String json(Map<String, Object> snapshot) {
        try {
            return AUDIT_JSON.writeValueAsString(snapshot);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    private static String actor() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return "SYSTEM";
        }
        return authentication.getName();
    }

    static String key(long workItemId, long roomId) {
        return workItemId + ":" + roomId;
    }
}
