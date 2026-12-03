package com.foremen.controller.model.schedule;

import com.foremen.service.schedule.CapacityAllocator;

import jakarta.validation.constraints.NotNull;

/**
 * The {@code POST /api/project-schedules/auto-create} request (FOR-05-10 Requirement 8). It carries
 * the optimistic-locking {@link #version()} the client last read and the optional distribution
 * {@link #mode()}. Auto-create replaces all bars and room assignments by dividing each work category
 * among its covering workers by capacity (the worker's output norm, or the global default).
 *
 * <p>The rate is <strong>never</strong> accepted from the client and never appears in any request or
 * response (Requirement 9.2, 9.3). A {@link #version()} that no longer matches the stored schedule
 * yields 409 {@code error.schedule.conflict} (Requirement 11.2).
 *
 * @param version the optimistic-locking version the client last read (mandatory)
 * @param mode    {@code BY_WORK} (whole work, every room, to one worker until capacity is used) or
 *                {@code BY_ROOM} (whole room, every work of the category); {@code null} = BY_WORK
 */
public record AutoCreateRequest(
        @NotNull Long version,
        CapacityAllocator.Mode mode
) {
    public AutoCreateRequest(Long version) {
        this(version, null);
    }
}
