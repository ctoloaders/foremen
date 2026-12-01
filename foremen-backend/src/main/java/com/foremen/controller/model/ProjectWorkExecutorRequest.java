package com.foremen.controller.model;

/**
 * Body of {@code PUT /api/projects/{id}/work-executor} (FOR-05-14 R1.4): the work executor id, or
 * {@code null} to clear the link.
 */
public record ProjectWorkExecutorRequest(Long workExecutorId) {}
