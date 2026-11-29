package com.foremen.service.document;

import java.util.Map;

/**
 * One form of missing template values. Keys are property paths ({@code client.name},
 * {@code schedule.beginDate}). Values are JSON strings or numbers.
 */
public record UpdateProjectTemplateFieldsRequest(Map<String, Object> fields) {
}
