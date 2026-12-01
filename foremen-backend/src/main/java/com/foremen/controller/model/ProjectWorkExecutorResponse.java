package com.foremen.controller.model;

/** Response of {@code PUT /api/projects/{id}/work-executor} (FOR-05-14 R1.4): the stored executor id. */
public record ProjectWorkExecutorResponse(Long projectId, Long workExecutorId) {}
