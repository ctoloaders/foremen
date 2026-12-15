package com.foremen.config.gdrive;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.service.ai.AiRuntimeConfig;
import com.foremen.service.gdriveimport.roomtype.DisabledRoomTypeDetector;
import com.foremen.service.gdriveimport.roomtype.GeminiRoomTypeDetector;
import com.foremen.service.gdriveimport.roomtype.RoomTypeDetector;
import com.foremen.service.gdriveimport.roomtype.StubRoomTypeDetector;

/**
 * FOR-05-04c (Requirements 22.4, 22.5) - selects the {@link RoomTypeDetector} like {@link AiReparseClientConfig}:
 * stub when {@code ai-stub} is set, disabled when the import or {@code room-type-ai-enabled} is off, else Gemini.
 */
@Configuration
public class RoomTypeDetectorConfig {

    @Bean
    public RoomTypeDetector roomTypeDetector(GdriveImportProperties props, EstimateAiProperties estimateAi,
            AiRuntimeConfig aiConfig) {
        if (props.aiStub()) {
            return new StubRoomTypeDetector();
        }
        if (!props.enabled() || !props.roomTypeAiEnabled()) {
            return new DisabledRoomTypeDetector();
        }
        return new GeminiRoomTypeDetector(props, estimateAi, aiConfig);
    }
}
