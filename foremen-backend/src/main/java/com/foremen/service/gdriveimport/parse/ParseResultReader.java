package com.foremen.service.gdriveimport.parse;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.foremen.service.gdriveimport.script.ScriptRunException;
import com.foremen.service.gdriveimport.script.ScriptRunException.Code;

import java.util.ArrayList;
import java.util.List;

/**
 * FOR-05-04b (design B3) - reads the JSON printed by a parser script into a {@link ParseResult}
 * with strict schema checks: the envelope fields, the group and the contract version must match,
 * {@code ok=true} needs a {@code data} object that fits the group's record, and the required
 * properties of that record must be present. Unknown properties are ignored.
 */
public final class ParseResultReader {

    /** Contract version of the scripts ({@code CONTRACT_VERSION} in {@code common.py}). */
    public static final int CONTRACT_VERSION = 1;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, true)
            .configure(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, true);

    private ParseResultReader() {
    }

    /**
     * @param expected the group that was requested
     * @param json     the complete stdout of the script
     * @throws ScriptRunException {@code INVALID_JSON} or {@code SCHEMA_VIOLATION}
     */
    public static ParseResult read(ParseGroup expected, String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new ScriptRunException(Code.INVALID_JSON, "Parser output is not valid JSON: " + e.getOriginalMessage(), e);
        }
        if (root == null || root.isMissingNode() || root.isNull()) {
            throw new ScriptRunException(Code.INVALID_JSON, "Parser output is empty");
        }
        if (!root.isObject()) {
            throw new ScriptRunException(Code.INVALID_JSON, "Parser output is not a JSON object");
        }
        ObjectNode envelope = (ObjectNode) root;

        JsonNode group = envelope.get("group");
        if (group == null || !group.isTextual() || !expected.code().equals(group.asText())) {
            throw schema("'group' must be " + expected.code() + ", got " + group);
        }
        JsonNode version = envelope.get("version");
        if (version == null || !version.isInt() || version.asInt() != CONTRACT_VERSION) {
            throw schema("'version' must be " + CONTRACT_VERSION + ", got " + version);
        }
        JsonNode ok = envelope.get("ok");
        if (ok == null || !ok.isBoolean()) {
            throw schema("'ok' must be a boolean, got " + ok);
        }
        List<ParseModel.Diagnostic> diagnostics = readDiagnostics(envelope.get("diagnostics"));

        if (!ok.asBoolean()) {
            return new ParseResult(expected, CONTRACT_VERSION, false, null, diagnostics);
        }
        JsonNode data = envelope.get("data");
        if (data == null || !data.isObject()) {
            throw schema("ok=true needs a 'data' object, got " + data);
        }
        try {
            ParseModel.ParseData parsed = MAPPER.treeToValue(data, expected.dataType());
            return new ParseResult(expected, CONTRACT_VERSION, true, parsed, diagnostics);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw schema("'data' of " + expected.code() + " violates the contract: " + firstLine(e), e);
        }
    }

    private static List<ParseModel.Diagnostic> readDiagnostics(JsonNode node) {
        if (node == null || !node.isArray()) {
            throw schema("'diagnostics' must be an array, got " + node);
        }
        List<ParseModel.Diagnostic> out = new ArrayList<>();
        for (JsonNode item : node) {
            try {
                out.add(MAPPER.treeToValue(item, ParseModel.Diagnostic.class));
            } catch (JsonProcessingException | IllegalArgumentException e) {
                throw schema("bad diagnostics entry: " + firstLine(e), e);
            }
        }
        return out;
    }

    private static String firstLine(Exception e) {
        String message = e instanceof JsonProcessingException jpe ? jpe.getOriginalMessage() : e.getMessage();
        if (message == null) {
            return e.getClass().getSimpleName();
        }
        int nl = message.indexOf('\n');
        return nl < 0 ? message : message.substring(0, nl);
    }

    private static ScriptRunException schema(String message) {
        return new ScriptRunException(Code.SCHEMA_VIOLATION, message);
    }

    private static ScriptRunException schema(String message, Throwable cause) {
        return new ScriptRunException(Code.SCHEMA_VIOLATION, message, cause);
    }
}
