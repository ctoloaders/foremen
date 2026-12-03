package com.foremen.controller.model.schedule;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What one worker is assigned in total (FOR-05-10c round 5): number of cells, distinct works and
 * rooms, and the net value. {@code assignedValue} is sent only to a caller who may see money.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ScheduleWorkerSummary(
        int assignedCells,
        int assignedWorkItems,
        int assignedRooms,
        BigDecimal assignedValue
) {}
