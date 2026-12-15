package com.foremen.config.gdrive;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.service.ai.AiRuntimeConfig;
import com.foremen.service.gdriveimport.script.catalog.DisabledScriptGenerator;
import com.foremen.service.gdriveimport.script.catalog.GeminiScriptGenerator;
import com.foremen.service.gdriveimport.script.catalog.ScriptGenerator;
import com.foremen.service.gdriveimport.script.catalog.StubScriptGenerator;

/**
 * FOR-05-04c - selects the {@link ScriptGenerator} the same way {@link AiReparseClientConfig} selects the
 * re-parse client: stub when {@code ai-stub} is set (docker profile), disabled when the import or the AI
 * is off, otherwise Gemini (which itself reports disabled when the model is not configured).
 */
@Configuration
public class ScriptGeneratorConfig {

    @Bean
    public ScriptGenerator scriptGenerator(GdriveImportProperties props, EstimateAiProperties estimateAi,
            AiRuntimeConfig aiConfig) {
        if (props.aiStub()) {
            return new StubScriptGenerator();
        }
        if (!props.enabled() || !props.aiReparseEnabled()) {
            return new DisabledScriptGenerator();
        }
        return new GeminiScriptGenerator(props, estimateAi, aiConfig);
    }
}
