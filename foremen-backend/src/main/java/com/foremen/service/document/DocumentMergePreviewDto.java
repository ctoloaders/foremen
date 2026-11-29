package com.foremen.service.document;

import java.util.List;
import java.util.Map;

/**
 * A draft document's active template merged against the project, without persisting the body.
 * {@code document.id} and {@code document.createdAt} are included in {@code tokens} when the
 * document already has them. {@code unresolved} lists property paths the project cannot fill.
 */
public record DocumentMergePreviewDto(
        String templateBody,
        Map<String, String> tokens,
        List<String> unresolved) {
}
