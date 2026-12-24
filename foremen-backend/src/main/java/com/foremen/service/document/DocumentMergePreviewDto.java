package com.foremen.service.document;

import java.util.List;
import java.util.Map;

/**
 * A draft document's active template merged against the project, without persisting the body.
 * {@code document.id} and {@code document.createdAt} are included in {@code tokens} when the
 * document already has them. {@code unresolved} lists property paths the project cannot fill.
 *
 * <p>Round 11 item 3: {@code sources} says where each token value comes from, {@code candidates}
 * lists the people the client and representative data can be taken from, and the selected ids are
 * the document's stored choice ({@code null} = the default, first candidate).
 */
public record DocumentMergePreviewDto(
        String templateBody,
        Map<String, String> tokens,
        List<String> unresolved,
        Map<String, Source> sources,
        Candidates candidates,
        Long selectedClientUserId,
        Long selectedRepresentativeUserId) {

    /** Source kinds: CLIENT, REPRESENTATIVE, PROJECT, COMPANY, OFFER. */
    public record Source(String kind, String label) {
    }

    public record Candidate(Long userId, String name) {
    }

    public record Candidates(List<Candidate> clients, List<Candidate> representatives) {
    }
}
