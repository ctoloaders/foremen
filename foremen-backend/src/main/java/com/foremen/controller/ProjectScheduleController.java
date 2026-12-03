package com.foremen.controller;

import com.foremen.config.security.PermissionOperation;
import com.foremen.config.security.PermissionResource;
import com.foremen.controller.model.schedule.AssignRoomsRequest;
import com.foremen.controller.model.schedule.AutoCreateRequest;
import com.foremen.controller.model.schedule.AutoCreateResult;
import com.foremen.controller.model.schedule.PlanActualView;
import com.foremen.controller.model.schedule.SaveBarsRequest;
import com.foremen.controller.model.schedule.ScheduleReadiness;
import com.foremen.controller.model.schedule.ScheduleView;
import com.foremen.service.PlanActualService;
import com.foremen.service.ProjectScheduleService;
import com.foremen.service.schedule.ScheduleAssignmentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for the planning Gantt (Harmonogram) of a design-stage project, exposed under
 * {@code /api/project-schedules} (FOR-05-10 Requirement 2). The class carries the ABAC resource via
 * a class-level {@link PermissionResource @PermissionResource("WORK_SCHEDULE")}; every handler
 * carries a method-level {@link PermissionOperation @PermissionOperation} naming its operation. The
 * {@code PermissionResolver} combines the two into the {@code (resource, operation)} pair enforced
 * at runtime by the {@code PermissionInterceptor} (ADMIN bypass included) and validated at startup
 * by {@code PermissionAnnotationValidator} — a controller that carried {@code @PermissionResource}
 * but left any in-scope handler without a matching {@code @PermissionOperation} would fail startup
 * (entity-creation-rules step 3). The {@code WORK_SCHEDULE} resource and its grants are seeded by
 * changeset 153.
 *
 * <p>Operation mapping (Requirement 2.2): the Schedule_View read and the readiness read resolve to
 * READ; the bar save and Auto_Create resolve to UPDATE. {@code projectId} always travels as a
 * required query parameter — a missing or non-numeric value yields HTTP 400 (Requirement 3.4),
 * matching {@code ProjectMemberController}. The service applies the project-scope gate (404 for a
 * non-accessible / non-existent project), the lifecycle lock (409), the optimistic-lock version
 * (409), and the business validation of Requirements 7–8 in the Requirement 3.5 order.
 *
 * <p>There is no CREATE or DELETE handler; the ADMIN / MANAGER CREATE and DELETE grants on
 * {@code WORK_SCHEDULE} are permission-matrix completeness only (design D13).
 *
 * <p>Requirements: 2.1, 2.2, 3.4
 */
@RestController
@RequestMapping("/api/project-schedules")
@RequiredArgsConstructor
@PermissionResource("WORK_SCHEDULE")
public class ProjectScheduleController {

    private static final String READ = "READ";
    private static final String UPDATE = "UPDATE";

    private final ProjectScheduleService projectScheduleService;
    private final PlanActualService planActualService;
    private final ScheduleAssignmentService scheduleAssignmentService;

    /**
     * Reads the {@link ScheduleView} of the given project (Requirement 5): the ordered Schedule_Rows
     * with their volumes and bars, the Schedule_Anchor, crew size, finish day / date, and warnings.
     * A project with no Project_Schedule row reads with version 0 and every row unscheduled, creating
     * no row (Requirement 5.6). Money fields are present only for Money_Viewers (Requirement 5.3).
     * {@code WORK_SCHEDULE} READ.
     */
    @GetMapping
    @PermissionOperation(READ)
    public ResponseEntity<ScheduleView> getView(@RequestParam Long projectId) {
        ScheduleView view = projectScheduleService.getView(projectId);
        // The schedule design screen shows room assignments; adopt category bars into them first.
        if (scheduleAssignmentService.adoptIfNeeded(projectId)) {
            view = projectScheduleService.getView(projectId);
        }
        return ResponseEntity.ok(view);
    }

    /**
     * Saves the submitted bars (Requirement 7): sets or clears the Bar of each listed category,
     * leaves unlisted categories unchanged, purges Orphan_Bars, and increments the Schedule_Version
     * on a real change (a no-op save keeps the version and writes no audit row). The request carries
     * the Schedule_Version the client last read; a stale version yields 409 {@code
     * error.schedule.conflict}. Returns the refreshed {@link ScheduleView}. {@code WORK_SCHEDULE}
     * UPDATE.
     */
    @PutMapping("/bars")
    @PermissionOperation(UPDATE)
    public ResponseEntity<ScheduleView> saveBars(
            @RequestParam Long projectId, @Valid @RequestBody SaveBarsRequest request) {
        return ResponseEntity.ok(projectScheduleService.saveBars(projectId, request));
    }

    /**
     * Auto-creates the schedule into a per-worker plan (FOR-05-10b Requirement 4): replaces all bars
     * with the per-worker {@code Worker_Bar}s laid out by {@code CoverageResolver} +
     * {@code WorkerScheduleLayout} — each covered category split equally among its covering workers,
     * each worker's bars sequenced along their own timeline, and each uncovered category laid out as a
     * single virtual (null-member) bar. It no longer requires or hard-fails on a crew: an empty crew
     * is a valid outcome (every category uncovered) reported via the result's alert (R4.6). It still
     * requires at least one {@code Schedule_Row} ({@code error.schedule.rows.empty}, R4.7) and rejects
     * a horizon overrun ({@code error.schedule.too.long}, R4.4). The request carries only the
     * Schedule_Version (the rate always comes from configuration, Requirement 9.2). Returns an
     * {@link AutoCreateResult} wrapping the refreshed {@link ScheduleView} and the uncovered /
     * empty-crew alert. {@code WORK_SCHEDULE} UPDATE.
     */
    /**
     * Assigns one worker to the given rooms. Allowed while the project is ACTIVE. Does not move
     * or resize the category bars. {@code WORK_SCHEDULE} UPDATE.
     */
    @PostMapping("/assignments")
    @PermissionOperation(UPDATE)
    public ResponseEntity<Void> assignRooms(@Valid @RequestBody AssignRoomsRequest request) {
        scheduleAssignmentService.assign(request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/auto-create")
    @PermissionOperation(UPDATE)
    public ResponseEntity<AutoCreateResult> autoCreate(
            @RequestParam Long projectId, @Valid @RequestBody AutoCreateRequest request) {
        return ResponseEntity.ok(projectScheduleService.autoCreate(projectId, request));
    }

    /**
     * Reads the {@code schedule} readiness gate of the given project (Requirement 12): the current
     * row count, the number of scheduled rows, and the derived {@code DONE} / {@code PARTIAL} /
     * {@code BLOCKED} state. {@code WORK_SCHEDULE} READ.
     */
    @GetMapping("/readiness")
    @PermissionOperation(READ)
    public ResponseEntity<ScheduleReadiness> readiness(@RequestParam Long projectId) {
        return ResponseEntity.ok(projectScheduleService.readiness(projectId));
    }

    /**
     * FOR-06-02 (Requirement 1) — reads the read-only {@link PlanActualView} overlay of the given
     * project: per work category the planned window (from the schedule bars), the planned quantity,
     * the confirmed (APPROVED) and pending (SUBMITTED + CHANGES_REQUESTED) reported quantity, the
     * confirmed completion, the trajectory classification ({@code ON_TRACK}/{@code AT_RISK}/
     * {@code OVERDUE}) with a projected finish, and a per-work-item/room drill-down. Strictly
     * read-only: it creates/updates/deletes no row and bumps no schedule version (R1.6). Rides the
     * existing {@code WORK_SCHEDULE} resource at READ — no new resource or grant (R6.3). Money fields
     * are present only for a Money_Viewer (R6.5).
     */
    @GetMapping("/plan-actual")
    @PermissionOperation(READ)
    public ResponseEntity<PlanActualView> planActual(@RequestParam Long projectId) {
        return ResponseEntity.ok(planActualService.getPlanActual(projectId));
    }
}
