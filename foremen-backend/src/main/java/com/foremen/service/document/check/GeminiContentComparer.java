package com.foremen.service.document.check;

import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.dao.model.ContentCheckVerdict;
import com.foremen.service.ai.AiFeatureCode;
import com.foremen.service.ai.AiRuntimeConfig;
import com.foremen.service.ai.GeminiClientFactory;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.Part;

/**
 * FOR-05-08 Round 11 item 6: Gemini-backed {@link ContentComparer}. The model comes from
 * {@link AiRuntimeConfig#model} and the instruction from {@link AiRuntimeConfig#instruction} for
 * {@link AiFeatureCode#DOCUMENT_SIGNING_CONTENT_CHECK}; the endpoint is the one of the estimate AI.
 * The answer is parsed defensively and the document content is never logged.
 */
@Component
public class GeminiContentComparer implements ContentComparer {

    private static final Logger LOG = LoggerFactory.getLogger(GeminiContentComparer.class);
    private static final String DEFAULT_MODEL = "gemini-2.5-flash";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final EstimateAiProperties estimateAi;
    private final AiRuntimeConfig aiConfig;
    private final Object lock = new Object();
    private volatile Client client;

    public GeminiContentComparer(EstimateAiProperties estimateAi, AiRuntimeConfig aiConfig) {
        this.estimateAi = estimateAi;
        this.aiConfig = aiConfig == null ? AiRuntimeConfig.passthrough() : aiConfig;
    }

    @Override
    public boolean available() {
        EstimateAiProperties.Llm llm = estimateAi.llm();
        return llm != null && !llm.stub()
                && ((llm.apiKey() != null && !llm.apiKey().isBlank())
                        || (llm.project() != null && !llm.project().isBlank()));
    }

    @Override
    public Answer compare(byte[] previous, String previousMime, byte[] upload, String uploadMime) {
        EstimateAiProperties.Llm llm = estimateAi.llm();
        String model = model();
        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(
                        aiConfig.instruction(AiFeatureCode.DOCUMENT_SIGNING_CONTENT_CHECK,
                                DocumentContentCheckPrompts.SYSTEM))))
                .temperature(0.0f)
                .httpOptions(HttpOptions.builder().timeout((int) llm.timeout().toMillis()).build())
                .build();
        Content content = Content.fromParts(
                Part.fromText("First file: previous version."),
                Part.fromBytes(previous, previousMime),
                Part.fromText("Second file: signed copy to check."),
                Part.fromBytes(upload, uploadMime));
        GenerateContentResponse response = client().models.generateContent(model, content, config);
        Answer answer = parse(response.text(), model);
        LOG.info("Content check answered {} with model {}", answer.verdict(), model);
        return answer;
    }

    /** Defensive parse: anything that is not a clear verdict is UNCERTAIN. */
    static Answer parse(String text, String model) {
        if (text == null || text.isBlank()) {
            return new Answer(ContentCheckVerdict.UNCERTAIN, null, model);
        }
        String t = text.strip();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            t = nl < 0 ? "" : t.substring(nl + 1);
            if (t.endsWith("```")) {
                t = t.substring(0, t.length() - 3);
            }
        }
        try {
            JsonNode root = MAPPER.readTree(t.strip());
            JsonNode verdict = root == null ? null : root.get("verdict");
            if (verdict == null || !verdict.isTextual()) {
                return new Answer(ContentCheckVerdict.UNCERTAIN, null, model);
            }
            ContentCheckVerdict v;
            try {
                v = ContentCheckVerdict.valueOf(verdict.asText().strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                v = ContentCheckVerdict.UNCERTAIN;
            }
            JsonNode diff = root.get("differences");
            String differences = diff == null || diff.isNull() ? null
                    : (diff.isTextual() ? diff.asText() : diff.toString());
            if (differences != null && differences.isBlank()) {
                differences = null;
            }
            return new Answer(v, differences, model);
        } catch (Exception e) {
            return new Answer(ContentCheckVerdict.UNCERTAIN, null, model);
        }
    }

    private String model() {
        EstimateAiProperties.Llm llm = estimateAi.llm();
        String yaml = llm == null || llm.model() == null || llm.model().isBlank() ? DEFAULT_MODEL : llm.model();
        return aiConfig.model(AiFeatureCode.DOCUMENT_SIGNING_CONTENT_CHECK, yaml).strip();
    }

    private Client client() {
        Client c = client;
        if (c == null) {
            synchronized (lock) {
                c = client;
                if (c == null) {
                    EstimateAiProperties.Llm llm = estimateAi.llm();
                    c = GeminiClientFactory.build(llm.apiKey(), llm.project(), llm.location(),
                            llm.credentials().path(), llm.credentials().location());
                    client = c;
                }
            }
        }
        return c;
    }
}
