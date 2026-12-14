package com.foremen.service.gdriveimport.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.parse.ParseResultReader;
import com.foremen.service.gdriveimport.script.ScriptRunException;

/**
 * FOR-05-04b (Requirement 4.5) - turns the model text into a {@link ParseResult}. The model returns
 * the {@code data} object of the group; it is wrapped into the script envelope and read with the
 * same strict {@link ParseResultReader}, so a schema violation becomes a failed outcome.
 */
public final class AiReparseAnswer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AiReparseAnswer() {
    }

    public static AiReparseOutcome read(ParseGroup group, String text) {
        if (text == null || text.isBlank()) {
            return AiReparseOutcome.failed(AiReparseOutcome.EMPTY_ANSWER);
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(stripFences(text));
        } catch (JsonProcessingException e) {
            return AiReparseOutcome.failed(AiReparseOutcome.INVALID_JSON);
        }
        if (node == null || !node.isObject()) {
            return AiReparseOutcome.failed(AiReparseOutcome.INVALID_JSON);
        }
        JsonNode data = node;
        if (node.has("data") && node.get("data").isObject() && node.has("group")) {
            // The model echoed the whole envelope: keep its data object.
            if (node.has("ok") && !node.get("ok").asBoolean(true)) {
                return AiReparseOutcome.failed(AiReparseOutcome.NOT_OK);
            }
            data = node.get("data");
        }
        ObjectNode envelope = MAPPER.createObjectNode();
        envelope.put("group", group.code());
        envelope.put("version", ParseResultReader.CONTRACT_VERSION);
        envelope.put("ok", true);
        envelope.set("data", data);
        envelope.putArray("diagnostics");
        try {
            ParseResult result = ParseResultReader.read(group, envelope.toString());
            return AiReparseOutcome.success(result);
        } catch (ScriptRunException e) {
            return AiReparseOutcome.failed(AiReparseOutcome.SCHEMA_VIOLATION);
        }
    }

    static String stripFences(String text) {
        String t = text.strip();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            t = nl < 0 ? "" : t.substring(nl + 1);
            if (t.endsWith("```")) {
                t = t.substring(0, t.length() - 3);
            }
        }
        return t.strip();
    }
}
