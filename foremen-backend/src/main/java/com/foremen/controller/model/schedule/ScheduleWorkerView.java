package com.foremen.controller.model.schedule;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One ACTIVE worker of the project in the schedule legend. {@code categoryIds} are the work
 * categories the worker covers; {@code summary} is the worker's total assignment (null when the
 * schedule has no room assignments yet).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ScheduleWorkerView(
        Long projectMemberId,
        Long userId,
        String name,
        String color,
        List<Long> categoryIds,
        ScheduleWorkerSummary summary
) {
    public ScheduleWorkerView(Long projectMemberId, Long userId, String name, String color) {
        this(projectMemberId, userId, name, color, List.of(), null);
    }
}
