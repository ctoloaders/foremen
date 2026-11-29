package com.foremen.service.model;

import java.util.List;

/**
 * One work category on a project's estimate, with the estimate's works in that category.
 */
public record WorkTargetModel(Long workCategoryId, String workCategoryName, List<WorkTargetItemModel> works) {
}
