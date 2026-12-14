package com.foremen.config.gdrive;

import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.service.ai.AiRuntimeConfig;
import com.foremen.service.gdriveimport.ai.AiReparseClient;
import com.foremen.service.gdriveimport.ai.DisabledAiReparseClient;
import com.foremen.service.gdriveimport.ai.GeminiAiReparseClient;
import com.foremen.service.gdriveimport.ai.StubAiReparseClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * FOR-05-04b - selects the {@link AiReparseClient}: the stub when {@code ai-stub} is set (docker
 * profile), the disabled client when {@code ai-reparse-enabled=false} or the import is off,
 * otherwise the Gemini client (which itself reports disabled when the model is not configured).
 */
@Configuration
public class AiReparseClientConfig {

    @Bean
    public AiReparseClient aiReparseClient(GdriveImportProperties props, EstimateAiProperties estimateAi,
            AiRuntimeConfig aiConfig) {
        if (props.aiStub()) {
            return new StubAiReparseClient();
        }
        if (!props.enabled() || !props.aiReparseEnabled()) {
            return new DisabledAiReparseClient();
        }
        return new GeminiAiReparseClient(props, estimateAi, aiConfig);
    }
}
