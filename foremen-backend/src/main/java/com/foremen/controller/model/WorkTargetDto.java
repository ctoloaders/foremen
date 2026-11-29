package com.foremen.controller.model;

import java.util.List;

/** A work category on the estimate, with its estimate works. */
public record WorkTargetDto(Long workCategoryId, String workCategoryName, List<Item> works) {

    public record Item(Long workItemId, String workItemName) {
    }
}
