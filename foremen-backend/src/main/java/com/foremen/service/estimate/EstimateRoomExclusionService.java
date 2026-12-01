package com.foremen.service.estimate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.EstimateDao;
import com.foremen.dao.EstimateLineDao;
import com.foremen.dao.EstimateLineRoomExclusionDao;
import com.foremen.dao.RoomDao;
import com.foremen.dao.WorkItemDao;
import com.foremen.dao.model.EstimateEntity;
import com.foremen.dao.model.EstimateLineEntity;
import com.foremen.dao.model.EstimateLineRoomExclusionEntity;
import com.foremen.dao.model.EstimateLineRoomQtyEntity;
import com.foremen.dao.model.RoomEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-14 (Requirement 5): removal of works that appeared after a room change.
 *
 * <p>{@link #exclude} removes the work from one room and stores the exclusion, so later room changes do not
 * re-add that pair (5.3). {@link #undo} lifts the exclusion and puts the work back (5.4). Every change writes an
 * {@code AuditLogEntity} row of class {@code EstimateLineRoomExclusion} (5.5). {@link #acknowledge} clears the
 * "changed by room update" mark of a line (5.1).
 */
@Service
@RequiredArgsConstructor
public class EstimateRoomExclusionService {

    /** Audit entity class name of an exclusion change. */
    public static final String AUDIT_ENTITY_CLASS = "EstimateLineRoomExclusion";

    private static final String NOT_FOUND = "error.entity.not.found";

    private final EstimateDao estimateDao;
    private final EstimateLineDao estimateLineDao;
    private final EstimateLineRoomExclusionDao exclusionDao;
    private final RoomDao roomDao;
    private final WorkItemDao workItemDao;
    private final EstimateAssignmentService estimateAssignmentService;
    private final DraftGateGuard draftGateGuard;
    private final AuditLogDao auditLogDao;
    private final EntityManager entityManager;

    /** One stored exclusion. */
    public record Exclusion(Long id, Long workItemId, Long roomId) {
    }

    /** Exclusions of a project's estimate plus the work items whose line carries the room-update mark. */
    public record State(List<Exclusion> exclusions, List<Long> changedWorkItemIds) {
    }

    /** Removes {@code workItemId} from {@code roomId} and stores the exclusion. A no-op when already excluded. */
    @Transactional
    public void exclude(Long projectId, Long workItemId, Long roomId) {
        EstimateEntity estimate = requireDraftEstimate(projectId);
        WorkItemEntity work = requireWork(workItemId);
        RoomEntity room = requireRoom(roomId, projectId);
        storeExclusion(estimate, work, room);
        estimateAssignmentService.unassign(projectId, workItemId, roomId);
    }

    /** Removes the whole line: every room of the work is excluded. */
    @Transactional
    public void excludeLine(Long projectId, Long workItemId) {
        EstimateEntity estimate = requireDraftEstimate(projectId);
        WorkItemEntity work = requireWork(workItemId);
        List<Long> roomIds = new ArrayList<>();
        for (EstimateLineEntity line : estimate.getLines()) {
            if (line.getWorkItem() != null && workItemId.equals(line.getWorkItem().getId())) {
                for (EstimateLineRoomQtyEntity qty : line.getRoomQtys()) {
                    roomIds.add(qty.getRoom().getId());
                }
            }
        }
        for (Long roomId : roomIds) {
            storeExclusion(estimate, work, requireRoom(roomId, projectId));
            estimateAssignmentService.unassign(projectId, workItemId, roomId);
        }
    }

    /** Lifts the exclusion and assigns the work to the room again. */
    @Transactional
    public void undo(Long projectId, Long workItemId, Long roomId) {
        EstimateEntity estimate = requireDraftEstimate(projectId);
        requireRoom(roomId, projectId);
        EstimateLineRoomExclusionEntity exclusion = exclusionDao.findOne(estimate.getId(), workItemId, roomId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND, "workItemId", workItemId));
        audit(exclusion, "DELETE");
        exclusionDao.delete(exclusion);
        entityManager.flush();
        estimateAssignmentService.assign(projectId, workItemId, roomId, null);
    }

    @Transactional(readOnly = true)
    public State state(Long projectId) {
        EstimateEntity estimate = estimateDao.findByProjectId(projectId).orElse(null);
        if (estimate == null) {
            return new State(List.of(), List.of());
        }
        List<Exclusion> exclusions = exclusionDao.findByEstimateId(estimate.getId()).stream()
                .map(x -> new Exclusion(x.getId(), x.getWorkItem().getId(), x.getRoom().getId()))
                .toList();
        List<Long> changed = estimate.getLines().stream()
                .filter(EstimateLineEntity::isChangedByRoomUpdate)
                .map(l -> l.getWorkItem().getId())
                .toList();
        return new State(exclusions, changed);
    }

    /** Clears the "changed by room update" mark of the line of {@code workItemId}, or of all lines when {@code null}. */
    @Transactional
    public void acknowledge(Long projectId, Long workItemId) {
        EstimateEntity estimate = requireDraftEstimate(projectId);
        for (EstimateLineEntity line : estimate.getLines()) {
            boolean match = workItemId == null
                    || (line.getWorkItem() != null && workItemId.equals(line.getWorkItem().getId()));
            if (match && line.isChangedByRoomUpdate()) {
                line.setChangedByRoomUpdate(false);
                estimateLineDao.save(line);
            }
        }
    }

    // --- helpers ---------------------------------------------------------------------------

    private void storeExclusion(EstimateEntity estimate, WorkItemEntity work, RoomEntity room) {
        if (exclusionDao.findOne(estimate.getId(), work.getId(), room.getId()).isPresent()) {
            return;
        }
        EstimateLineRoomExclusionEntity exclusion = new EstimateLineRoomExclusionEntity();
        exclusion.setEstimate(estimate);
        exclusion.setWorkItem(work);
        exclusion.setRoom(room);
        exclusion = exclusionDao.save(exclusion);
        entityManager.flush();
        audit(exclusion, "CREATE");
    }

    private EstimateEntity requireDraftEstimate(Long projectId) {
        EstimateEntity estimate = estimateDao.findByProjectId(projectId)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND, "projectId", projectId));
        draftGateGuard.assertDraft(estimate);
        return estimate;
    }

    private WorkItemEntity requireWork(Long workItemId) {
        return workItemId == null ? throwNotFound("workItemId", workItemId)
                : workItemDao.findById(workItemId).orElseGet(() -> throwNotFound("workItemId", workItemId));
    }

    private RoomEntity requireRoom(Long roomId, Long projectId) {
        RoomEntity room = roomId == null ? null : roomDao.findById(roomId).orElse(null);
        if (room == null || room.getProject() == null || !projectId.equals(room.getProject().getId())) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND, "roomId", roomId);
        }
        return room;
    }

    private static <T> T throwNotFound(String field, Object value) {
        throw new ForemenApiException(HttpStatus.NOT_FOUND, NOT_FOUND, field, value);
    }

    private void audit(EstimateLineRoomExclusionEntity exclusion, String operation) {
        String snapshot = "{\"estimateId\":" + exclusion.getEstimate().getId()
                + ",\"workItemId\":" + exclusion.getWorkItem().getId()
                + ",\"roomId\":" + exclusion.getRoom().getId() + "}";
        AuditLogEntity entry = new AuditLogEntity();
        entry.setEntityClass(AUDIT_ENTITY_CLASS);
        entry.setEntityId(exclusion.getId());
        entry.setOperation(operation);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        entry.setPerformedBy(auth != null && auth.isAuthenticated() ? auth.getName() : "SYSTEM");
        entry.setPerformedAt(LocalDateTime.now());
        if ("DELETE".equals(operation)) {
            entry.setSnapshotBefore(snapshot);
        } else {
            entry.setSnapshotAfter(snapshot);
        }
        auditLogDao.save(entry);
    }
}
