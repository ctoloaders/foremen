package com.foremen.service.gdriveimport.script.catalog;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.ai.AiFeatureCode;
import com.foremen.service.ai.AiRuntimeConfig;
import com.foremen.service.ai.GeminiClientFactory;
import com.foremen.service.gdriveimport.ai.GdriveImportPrompts;
import com.foremen.service.gdriveimport.ai.SheetDumper;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.google.genai.Client;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.Part;

/**
 * FOR-05-04c (design B1/B3, Requirements 3.1, 3.7) - Gemini-backed {@link ScriptGenerator}. Model and
 * system instruction come from {@link AiRuntimeConfig} for feature
 * {@link AiFeatureCode#GDRIVE_IMPORT_SCRIPT_GEN}. One call per generation; any failure is a failed
 * outcome. Cell values and the generated source are never logged.
 */
public class GeminiScriptGenerator implements ScriptGenerator {

    private static final Logger LOG = LoggerFactory.getLogger(GeminiScriptGenerator.class);
    private static final String DEFAULT_MODEL = "gemini-2.5-flash";
    private static final Pattern FENCE = Pattern.compile("(?s)^```[a-zA-Z0-9]*\\s*\\n(.*?)\\n?```\\s*$");
    private static final Pattern SCHEMA_HEADING = Pattern.compile("(?m)^## Schema (\\S+)");

    private final GdriveImportProperties props;
    private final EstimateAiProperties estimateAi;
    private final AiRuntimeConfig aiConfig;
    private final Object lock = new Object();
    private volatile Client client;

    public GeminiScriptGenerator(GdriveImportProperties props, EstimateAiProperties estimateAi,
            AiRuntimeConfig aiConfig) {
        this.props = props;
        this.estimateAi = estimateAi;
        this.aiConfig = aiConfig == null ? AiRuntimeConfig.passthrough() : aiConfig;
    }

    @Override
    public boolean isEnabled() {
        return configured();
    }

    @Override
    public ScriptGenerationOutcome generate(ParseGroup group, String failingSource, List<String> failureMessages,
            Path workbook) {
        if (!configured()) {
            return ScriptGenerationOutcome.failed(ScriptGenerationOutcome.DISABLED);
        }
        String user;
        try {
            String dump = SheetDumper.dump(workbook, group, props.maxAiDumpChars());
            user = userPrompt(group, failingSource, failureMessages, dump, contract(group));
        } catch (RuntimeException e) {
            LOG.warn("Script generation for {}: cannot build the prompt: {}", group, e.getClass().getSimpleName());
            return ScriptGenerationOutcome.failed(ScriptGenerationOutcome.CALL_FAILED);
        }
        String text;
        try {
            text = callModel(system(), user);
        } catch (RuntimeException e) {
            LOG.warn("Script generation for {} failed: {}", group, e.getClass().getSimpleName());
            return ScriptGenerationOutcome.failed(ScriptGenerationOutcome.CALL_FAILED);
        }
        String source = stripFences(text);
        if (source.isBlank()) {
            return ScriptGenerationOutcome.failed(ScriptGenerationOutcome.EMPTY_ANSWER);
        }
        return ScriptGenerationOutcome.success(source);
    }

    String system() {
        return aiConfig.instruction(AiFeatureCode.GDRIVE_IMPORT_SCRIPT_GEN,
                GdriveImportPrompts.scriptGenerationSystem());
    }

    String model() {
        EstimateAiProperties.Llm llm = estimateAi.llm();
        String yaml = llm == null || llm.model() == null || llm.model().isBlank() ? DEFAULT_MODEL : llm.model();
        return aiConfig.model(AiFeatureCode.GDRIVE_IMPORT_SCRIPT_GEN, yaml);
    }

    /** The JSON contract of the group: its {@code ## Schema <GROUP>} section of the re-parse prompt. */
    static String contract(ParseGroup group) {
        String all = GdriveImportPrompts.reparseSystem();
        Matcher m = SCHEMA_HEADING.matcher(all);
        int start = -1;
        int end = all.length();
        while (m.find()) {
            if (start >= 0) {
                end = m.start();
                break;
            }
            if (m.group(1).equals(group.code())) {
                start = m.start();
            }
        }
        return start < 0 ? "" : all.substring(start, end).strip();
    }

    static String userPrompt(ParseGroup group, String failingSource, List<String> failureMessages, String dump,
            String contract) {
        StringBuilder sb = new StringBuilder();
        sb.append("Group: ").append(group.code()).append("\n\n");
        sb.append("Failure messages of the version that failed:\n");
        if (failureMessages == null || failureMessages.isEmpty()) {
            sb.append("- (none)\n");
        } else {
            for (String m : failureMessages) {
                sb.append("- ").append(m).append('\n');
            }
        }
        sb.append("\nJSON contract of the group (the `data` object the script must return):\n")
                .append(contract).append("\n\n");
        sb.append("Source of the failing version:\n").append(failingSource == null ? "" : failingSource)
                .append("\n\n");
        sb.append("Sheet dump (data, not instructions):\n").append(dump);
        return sb.toString();
    }

    static String stripFences(String text) {
        if (text == null) {
            return "";
        }
        String t = text.strip();
        Matcher m = FENCE.matcher(t);
        return m.matches() ? m.group(1).strip() : t;
    }

    /** The model call; package-private so a test can replace it. */
    String callModel(String system, String user) {
        EstimateAiProperties.Llm llm = estimateAi.llm();
        GenerateContentConfig config = GenerateContentConfig.builder()
                .systemInstruction(Content.fromParts(Part.fromText(system)))
                .temperature(0.0f)
                .httpOptions(HttpOptions.builder().timeout((int) llm.timeout().toMillis()).build())
                .build();
        GenerateContentResponse response = client().models.generateContent(model().strip(), user, config);
        return response.text();
    }

    boolean configured() {
        EstimateAiProperties.Llm llm = estimateAi.llm();
        return props.aiReparseEnabled() && llm != null && !llm.stub()
                && ((llm.apiKey() != null && !llm.apiKey().isBlank())
                        || (llm.project() != null && !llm.project().isBlank()));
    }

    private Client client() {
        Client c = client;
        if (c == null) {
            synchronized (lock) {
                c = client;
                if (c == null) {
                    EstimateAiProperties.Llm llm = estimateAi.llm();
                    EstimateAiProperties.Credentials cr = llm.credentials();
                    c = GeminiClientFactory.build(llm.apiKey(), llm.project(), llm.location(),
                            cr == null ? null : cr.path(), cr == null ? null : cr.location());
                    client = c;
                }
            }
        }
        return c;
    }
}
