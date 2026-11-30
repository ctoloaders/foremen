package com.foremen.service.ai;

import java.util.List;

/** Gemini model ids the AI settings screen offers. The yaml value stays a fallback, not a second list. */
public final class AiModels {

    public static final List<String> CHOICES = List.of(
            "gemini-4-carbon",
            "gemini-4-neon",
            "gemini-4-hydrogen",
            "gemini-4-argon",
            "gemini-3.8-flash",
            "gemini-3.7-flash",
            "gemini-3.5-flash",
            "gemini-flash-latest");

    private AiModels() {
    }

    public static boolean allowed(String model, String defaultModel) {
        if (model == null || model.isBlank()) {
            return false;
        }
        String chosen = model.strip();
        return CHOICES.contains(chosen) || chosen.equals(defaultModel == null ? null : defaultModel.strip());
    }
}
