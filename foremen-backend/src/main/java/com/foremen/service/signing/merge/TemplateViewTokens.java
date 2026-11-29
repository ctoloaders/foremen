package com.foremen.service.signing.merge;

/**
 * Template placeholders are the property paths of {@link com.foremen.service.document.ProjectTemplateViewDTO}
 * ({@code {client.name}}, {@code {executor.nip}}, {@code {document.createdAt}}). Bitrix field codes are
 * not accepted: a stored template is rewritten to these paths by the template changeset.
 */
public final class TemplateViewTokens {

    private TemplateViewTokens() {
    }

    /** The token the resolvers answer. Paths are already canonical. */
    public static String canonical(String token) {
        return token;
    }
}
