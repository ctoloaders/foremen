package com.foremen.controller.model.schedule;

import java.util.List;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

/**
 * Assigns one worker to the listed (work item, room) cells. The plan/actual matrix sends a whole
 * work, a whole room, or the checked cells as this list. An ACTIVE project may use this write;
 * it does not unlock moving schedule bars.
 */
public record AssignRoomsRequest(
        @NotNull Long projectId,
        @NotNull Long version,
        @NotNull Long projectMemberId,
        @NotEmpty List<Cell> cells,
        boolean confirmReassign
) {
    public record Cell(@NotNull Long workItemId, @NotNull Long roomId) {
    }
}
