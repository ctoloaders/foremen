package com.foremen.service.schedule;

import java.math.BigDecimal;

/** One estimate (work item, room) with the quantity and net value used to size an assignment. */
public record RoomWork(
        long workItemId,
        String code,
        long categoryId,
        long roomId,
        int roomSortOrder,
        BigDecimal quantity,
        BigDecimal value
) {
}
