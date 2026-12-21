package com.foremen.service.estimateai.ai;

import java.time.Duration;
import java.util.Map;

import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.service.ai.AiFeatureCode;
import com.foremen.service.ai.AiRuntimeConfig;
import com.foremen.service.ai.GeminiClientFactory;
import com.foremen.service.estimateai.ai.EstimateAiException.Reason;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.File;
import com.google.genai.types.FileState;
import com.google.genai.types.UploadFileConfig;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.Part;

/**
 * FOR-05-04 — {@link PlanJsonTransport} over the google-genai SDK with structured (JSON schema) output.
 * The client is built lazily so a credential problem surfaces as a handled job failure.
 */
public class GenAiPlanJsonTransport implements PlanJsonTransport {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(GenAiPlanJsonTransport.class);

    /** FOR-05-04e: attachments sent inline in total (Vertex inline request limit is 20 MB). */
    static final long MAX_INLINE_BYTES = 15L * 1024 * 1024;
    /** FOR-05-04e: Gemini rejects PDFs above 50 MB even through the Files API. */
    static final long MAX_PDF_FILE_BYTES = 50L * 1024 * 1024;
    private static final Duration FILE_ACTIVE_WAIT = Duration.ofSeconds(90);

    private final EstimateAiProperties properties;
    private final AiRuntimeConfig ai;
    private volatile Client client;
    private final Object lock = new Object();

    public GenAiPlanJsonTransport(EstimateAiProperties properties) {
        this(properties, AiRuntimeConfig.passthrough());
    }

    public GenAiPlanJsonTransport(EstimateAiProperties properties, AiRuntimeConfig ai) {
        this.properties = properties;
        this.ai = ai == null ? AiRuntimeConfig.passthrough() : ai;
    }

    @Override
    public String generate(String systemInstruction, String userText, Map<String, Object> responseSchema,
                           Duration timeout) {
        return generate(systemInstruction, userText, responseSchema, timeout, java.util.List.of());
    }

    @Override
    public String generate(String systemInstruction, String userText, Map<String, Object> responseSchema,
                           Duration timeout, java.util.List<EstimatePlanClient.Attachment> attachments) {
        EstimateAiProperties.Llm llm = properties.llm();
        String model = ai.model(AiFeatureCode.ESTIMATE_PLAN, llm.model());
        if (model == null || model.isBlank()) {
            throw new EstimateAiException(Reason.DISABLED, "foremen.estimate-ai.llm.model is not configured");
        }
        try {
            GenerateContentConfig config = GenerateContentConfig.builder()
                    .systemInstruction(Content.fromParts(Part.fromText(systemInstruction)))
                    .responseMimeType("application/json")
                    .responseJsonSchema(responseSchema)
                    .temperature(llm.temperature().floatValue())
                    .httpOptions(HttpOptions.builder().timeout((int) timeout.toMillis()).build())
                    .build();
            Client c = client();
            java.util.List<Part> parts = new java.util.ArrayList<>();
            java.util.List<String> uploaded = new java.util.ArrayList<>();
            try {
                long inline = 0;
                for (EstimatePlanClient.Attachment a : attachments == null
                        ? java.util.List.<EstimatePlanClient.Attachment>of() : attachments) {
                    if (a == null || a.data() == null || a.data().length == 0 || a.mimeType() == null) {
                        continue;
                    }
                    long size = a.data().length;
                    if (inline + size <= MAX_INLINE_BYTES) {
                        parts.add(Part.fromBytes(a.data(), a.mimeType()));
                        inline += size;
                    } else if (c.vertexAI()) {
                        // FOR-05-04e: Vertex has no Files API; the file content still reaches the plan
                        // through the parsed rooms text, only the raw attachment is skipped.
                        LOG.info("Estimate AI: attachment of {} bytes skipped (Vertex inline limit)", size);
                    } else if ("application/pdf".equals(a.mimeType()) && size > MAX_PDF_FILE_BYTES) {
                        LOG.info("Estimate AI: PDF of {} bytes skipped (Gemini PDF limit)", size);
                    } else {
                        Part part = uploadPart(c, a, uploaded);
                        if (part != null) {
                            parts.add(part);
                        }
                    }
                }
                parts.add(Part.fromText(userText));
                Content content = Content.builder().role("user").parts(parts).build();
                GenerateContentResponse response = c.models.generateContent(model.strip(), content, config);
                String text = response.text();
                return text == null ? "" : text;
            } finally {
                for (String name : uploaded) {
                    try {
                        c.files.delete(name, null);
                    } catch (RuntimeException e) {
                        LOG.debug("Estimate AI: uploaded file {} not deleted (expires in 48h)", name);
                    }
                }
            }
        } catch (EstimateAiException e) {
            throw e;
        } catch (RuntimeException e) {
            LOG.warn("Gemini call failed: {}", e.getClass().getSimpleName());
            boolean timeoutLike = e.getCause() instanceof java.net.SocketTimeoutException
                    || e.getCause() instanceof java.net.http.HttpTimeoutException
                    || (e.getMessage() != null && e.getMessage().toLowerCase().contains("timed out"));
            throw new EstimateAiException(timeoutLike ? Reason.TIMEOUT : Reason.LLM_UNAVAILABLE,
                    "Gemini call failed: " + e.getClass().getSimpleName(), e);
        }
    }

    /**
     * FOR-05-04e: uploads one attachment through the Gemini Files API and returns a URI part, waiting
     * until the file is ACTIVE. Returns {@code null} (attachment skipped) when the upload fails.
     */
    private Part uploadPart(Client c, EstimatePlanClient.Attachment a, java.util.List<String> uploaded) {
        try {
            File file = c.files.upload(a.data(), UploadFileConfig.builder().mimeType(a.mimeType()).build());
            String name = file.name().orElse(null);
            if (name != null) {
                uploaded.add(name);
            }
            long deadline = System.currentTimeMillis() + FILE_ACTIVE_WAIT.toMillis();
            while (name != null && isProcessing(file) && System.currentTimeMillis() < deadline) {
                Thread.sleep(1000);
                file = c.files.get(name, null);
            }
            if (isProcessing(file) || file.uri().isEmpty()) {
                LOG.info("Estimate AI: uploaded file {} is not ready, skipped", name);
                return null;
            }
            return Part.fromUri(file.uri().get(), a.mimeType());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (RuntimeException e) {
            LOG.warn("Estimate AI: Files API upload failed: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private static boolean isProcessing(File file) {
        return file.state().map(s -> s.knownEnum() == FileState.Known.PROCESSING).orElse(false);
    }

    private Client client() {
        Client c = client;
        if (c == null) {
            synchronized (lock) {
                c = client;
                if (c == null) {
                    EstimateAiProperties.Llm llm = properties.llm();
                    c = GeminiClientFactory.build(llm.apiKey(), llm.project(), llm.location(),
                            llm.credentials().path(), llm.credentials().location());
                    client = c;
                }
            }
        }
        return c;
    }
}
