package com.foremen.service.ai;

import org.springframework.stereotype.Component;

import com.foremen.dao.AiFeatureConfigDao;

/**
 * The model and instruction a Gemini call should use. A saved row wins; otherwise the caller keeps
 * the value it already had (yaml model, classpath or constant prompt).
 */
@Component
public class AiRuntimeConfig {

    private static final AiRuntimeConfig PASSTHROUGH = new AiRuntimeConfig(null);

    private final AiFeatureConfigDao dao;

    public AiRuntimeConfig(AiFeatureConfigDao dao) {
        this.dao = dao;
    }

    /** Used by callers constructed in tests, before Spring injects the real bean. */
    public static AiRuntimeConfig passthrough() {
        return PASSTHROUGH;
    }

    public String model(String code, String fallback) {
        String stored = stored(code, true);
        return stored != null ? stored : fallback;
    }

    public String instruction(String code, String fallback) {
        String stored = stored(code, false);
        return stored != null ? stored : fallback;
    }

    private String stored(String code, boolean model) {
        if (dao == null || code == null) {
            return null;
        }
        return dao.findByCode(code)
                .map(row -> text(model ? row.getModel() : row.getInstruction()))
                .orElse(null);
    }

    private static String text(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.strip();
    }

}
