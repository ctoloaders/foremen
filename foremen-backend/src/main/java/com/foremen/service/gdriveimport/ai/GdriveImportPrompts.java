package com.foremen.service.gdriveimport.ai;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Default instruction of the Google Drive import AI re-parse, loaded from the classpath. */
public final class GdriveImportPrompts {

    public static final String REPARSE_RESOURCE = "gdrive-import/reparse-system-prompt.md";

    private GdriveImportPrompts() {
    }

    public static String reparseSystem() {
        try (InputStream in = GdriveImportPrompts.class.getClassLoader().getResourceAsStream(REPARSE_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing classpath resource " + REPARSE_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + REPARSE_RESOURCE, e);
        }
    }
}
