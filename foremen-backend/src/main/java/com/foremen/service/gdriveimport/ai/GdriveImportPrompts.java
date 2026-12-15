package com.foremen.service.gdriveimport.ai;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Default instruction of the Google Drive import AI re-parse, loaded from the classpath. */
public final class GdriveImportPrompts {

    public static final String REPARSE_RESOURCE = "gdrive-import/reparse-system-prompt.md";

    public static final String SCRIPT_GENERATION_RESOURCE = "gdrive-import/script-generation-system-prompt.md";

    public static final String ROOM_TYPE_RESOURCE = "gdrive-import/room-type-system-prompt.md";

    private GdriveImportPrompts() {
    }

    public static String reparseSystem() {
        return load(REPARSE_RESOURCE);
    }

    public static String roomTypeSystem() {
        return load(ROOM_TYPE_RESOURCE);
    }

    public static String scriptGenerationSystem() {
        return load(SCRIPT_GENERATION_RESOURCE);
    }

    private static String load(String resource) {
        try (InputStream in = GdriveImportPrompts.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("Missing classpath resource " + resource);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + resource, e);
        }
    }
}
