package com.foremen.service.document;

/**
 * FOR-05-08 Round 11 item 3: body of {@code PUT /api/signable-documents/{id}/data-sources}.
 *
 * @param clientUserId         the project client the data comes from, or {@code null} for the default
 * @param representativeUserId the executor representative the data comes from, or {@code null} for the default
 * @param regenerateBody       {@code true} re-merges the body with the new choice (overwrites hand edits)
 */
public record DataSourcesInput(Long clientUserId, Long representativeUserId, boolean regenerateBody) {
}
