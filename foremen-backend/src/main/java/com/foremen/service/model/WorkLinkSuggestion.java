package com.foremen.service.model;

/** A suggested work-category link for a purchase line that matched no planned material. */
public record WorkLinkSuggestion(Long workCategoryId, Long workItemId, String workCategoryName, String workItemName) {
}
