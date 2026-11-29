package com.foremen.controller.model.schedule;

import java.util.List;

/** An ACTIVE worker the plan/actual matrix can assign, with the categories that worker covers. */
public record PlanActualWorker(Long projectMemberId, String name, List<Long> categoryIds) {
}
