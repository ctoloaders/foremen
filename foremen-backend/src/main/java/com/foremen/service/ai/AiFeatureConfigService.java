package com.foremen.service.ai;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.AiFeatureConfigDao;
import com.foremen.dao.model.AiFeatureConfigEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.ai.AiFeatureCatalog.Definition;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.Part;

@Service
public class AiFeatureConfigService {

    private static final Logger log = LoggerFactory.getLogger(AiFeatureConfigService.class);

    public static final String MODEL_INVALID = "error.aiSettings.model.invalid";
    public static final String INSTRUCTION_TOO_LONG = "error.aiSettings.instruction.tooLong";
    public static final String NOT_TESTABLE = "error.aiSettings.notTestable";
    public static final String SAMPLE_REQUIRED = "error.aiSettings.sample.required";
    public static final String TEST_FAILED = "error.aiSettings.test.failed";

    private final AiFeatureConfigDao dao;
    private final AiFeatureCatalog catalog;
    private final AiRuntimeConfig runtime;

    public AiFeatureConfigService(AiFeatureConfigDao dao, AiFeatureCatalog catalog, AiRuntimeConfig runtime) {
        this.dao = dao;
        this.catalog = catalog;
        this.runtime = runtime;
    }

    @Transactional(readOnly = true)
    public List<AiFeatureView> list() {
        List<AiFeatureView> views = new ArrayList<>();
        for (Definition definition : catalog.definitions()) {
            views.add(view(definition, dao.findByCode(definition.code()).orElse(null)));
        }
        return views;
    }

    @Transactional
    public AiFeatureView update(String code, String model, String instruction) {
        Definition definition = catalog.require(code);
        String chosen = model == null ? "" : model.strip();
        String fallback = definition.modelDefault();
        if (!AiModels.allowed(chosen, fallback)) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, MODEL_INVALID);
        }
        String text = instruction == null ? "" : instruction.strip();
        if (text.length() > AiFeatureCatalog.MAX_INSTRUCTION) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, INSTRUCTION_TOO_LONG);
        }
        AiFeatureConfigEntity row = dao.findByCode(code).orElseGet(() -> {
            AiFeatureConfigEntity created = new AiFeatureConfigEntity();
            created.setCode(code);
            return created;
        });
        row.setModel(chosen.equals(fallback) ? null : chosen);
        row.setInstruction(text.isEmpty() || text.equals(definition.instructionDefault()) ? null : text);
        return view(definition, dao.save(row));
    }

    @Transactional(readOnly = true)
    public String test(String code, String sample) {
        Definition definition = catalog.require(code);
        if (!definition.testable()) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, NOT_TESTABLE);
        }
        if (sample == null || sample.isBlank()) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, SAMPLE_REQUIRED);
        }
        String text = sample.strip();
        if (text.length() > 4_000) {
            text = text.substring(0, 4_000);
        }
        String model = runtime.model(code, definition.modelDefault());
        String instruction = runtime.instruction(code, definition.instructionDefault());
        if (model == null || model.isBlank()) {
            throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, MODEL_INVALID);
        }
        try {
            return call(definition, model.strip(), instruction, text);
        } catch (ForemenApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("AI settings test for {} failed: {}", code, e.getMessage());
            String reason = e.getMessage() == null ? "" : e.getMessage().replace('\n', ' ').strip();
            if (reason.length() > 180) {
                reason = reason.substring(0, 180);
            }
            throw new ForemenApiException(HttpStatus.BAD_GATEWAY, TEST_FAILED, reason);
        }
    }

    private String call(Definition definition, String model, String instruction, String sample) {
        AiFeatureCatalog.Endpoint endpoint = definition.endpoint();
        Client client = GeminiClientFactory.build(endpoint.apiKey(), endpoint.project(), endpoint.location(),
                endpoint.credentialsPath(), endpoint.credentialsLocation());
        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(instruction)))
                .temperature(0f)
                .httpOptions(HttpOptions.builder().timeout(30_000).build())
                .build();
        GenerateContentResponse response = client.models.generateContent(model, sample, config);
        String output = response.text();
        return output == null ? "" : output;
    }

    private static AiFeatureView view(Definition definition, AiFeatureConfigEntity row) {
        String fallbackModel = definition.modelDefault();
        String fallbackInstruction = definition.instructionDefault();
        String storedModel = row == null ? null : blankToNull(row.getModel());
        String storedInstruction = row == null ? null : blankToNull(row.getInstruction());
        List<String> models = new ArrayList<>(AiModels.CHOICES);
        if (storedModel != null && !models.contains(storedModel)) {
            models.add(0, storedModel);
        }
        if (!fallbackModel.isBlank() && !models.contains(fallbackModel)) {
            models.add(0, fallbackModel);
        }
        return new AiFeatureView(
                definition.code(),
                definition.nameRu(),
                definition.namePl(),
                definition.descriptionRu(),
                definition.descriptionPl(),
                storedModel != null ? storedModel : fallbackModel,
                fallbackModel,
                storedInstruction != null ? storedInstruction : fallbackInstruction,
                storedInstruction != null,
                definition.testable(),
                List.copyOf(models));
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.strip();
    }

    public record AiFeatureView(
            String code,
            String nameRu,
            String namePl,
            String descriptionRu,
            String descriptionPl,
            String model,
            String defaultModel,
            String instruction,
            boolean instructionCustom,
            boolean testable,
            List<String> models) {
    }
}
