package com.foremen.controller.model.schedule;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One estimate cell (work item x room) of a schedule row with its planned quantity and the worker
 * who owns it (FOR-05-10c round 5). {@code projectMemberId} and {@code workerName} are {@code null}
 * while nobody owns the cell. {@code value} is the net value of the cell and is sent only to a
 * caller who may see money.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ScheduleCellView(
        Long workItemId,
        String workItemName,
        String unit,
        Long roomId,
        String roomName,
        BigDecimal plannedQuantity,
        BigDecimal value,
        Long projectMemberId,
        String workerName
) {}
