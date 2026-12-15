package com.foremen.service.gdriveimport.script;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * FOR-05-04c (design A6/A7, Requirements 4.5, 4.6) - vets a generated parser script with
 * {@code check.py} run through the {@link ScriptRunner} sandbox.
 *
 * <p>Only an exact {@code {"ok":true}} verdict is a pass. A crash, timeout, unparsable output or
 * any other shape is a failure with reason {@value #CHECKER_FAILED}; the Java side never treats a
 * garbled checker response as a pass.</p>
 */
@Slf4j
@Component
public class ScriptStaticCheck {

    public static final String CHECKER_FAILED = "checkerFailed";

    /** Verdict of one check; {@code reasonCode} and {@code detail} are null when {@code ok}. */
    public record CheckResult(boolean ok, String reasonCode, String detail) {
        static CheckResult pass() {
            return new CheckResult(true, null, null);
        }

        static CheckResult fail(String reasonCode, String detail) {
            return new CheckResult(false, reasonCode, detail);
        }
    }

    /** Trailing tokens after the first JSON value are rejected: {"ok":true}garbage is not a pass. */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final ScriptRunner runner;

    public ScriptStaticCheck(ScriptRunner runner) {
        this.runner = runner;
    }

    public CheckResult verify(String source) {
        if (source == null) {
            return CheckResult.fail(CHECKER_FAILED, "source is missing");
        }
        String stdout;
        try {
            stdout = runner.runCheckRaw(source);
        } catch (ScriptRunException e) {
            log.warn("Static check could not run: {} {}", e.code(), e.getMessage());
            return CheckResult.fail(CHECKER_FAILED, e.code() + ": " + e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Static check failed unexpectedly", e);
            return CheckResult.fail(CHECKER_FAILED, String.valueOf(e.getMessage()));
        }
        return interpret(stdout);
    }

    static CheckResult interpret(String stdout) {
        JsonNode root;
        try {
            root = MAPPER.readTree(stdout == null ? "" : stdout.strip());
        } catch (Exception e) {
            return CheckResult.fail(CHECKER_FAILED, "malformed checker output");
        }
        if (root == null || !root.isObject() || !root.has("ok") || !root.get("ok").isBoolean()) {
            return CheckResult.fail(CHECKER_FAILED, "unexpected checker output");
        }
        if (root.get("ok").booleanValue()) {
            // a pass is exactly {"ok": true}; anything extra is treated as ambiguous
            return root.size() == 1 ? CheckResult.pass()
                    : CheckResult.fail(CHECKER_FAILED, "unexpected checker output");
        }
        JsonNode reason = root.get("reason");
        if (reason == null || !reason.isTextual() || reason.asText().isBlank()) {
            return CheckResult.fail(CHECKER_FAILED, "checker rejected the source without a reason");
        }
        JsonNode detail = root.get("detail");
        return CheckResult.fail(reason.asText(), detail != null && detail.isTextual() ? detail.asText() : "");
    }
}
