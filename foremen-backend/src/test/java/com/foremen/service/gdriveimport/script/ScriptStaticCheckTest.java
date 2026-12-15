package com.foremen.service.gdriveimport.script;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.gdriveimport.script.ScriptStaticCheck.CheckResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * FOR-05-04c task 3.4 - {@link ScriptStaticCheck}: a checker crash, timeout or malformed/ambiguous
 * output is a failure with reason {@code checkerFailed}, never a pass (Requirements 4.5, 4.6).
 * Process-level cases run a fake {@code check.py} through the real {@link ScriptRunner} sandbox.
 */
class ScriptStaticCheckTest {

    private static boolean pythonReady;

    @TempDir
    Path tmp;

    @BeforeAll
    static void detectPython() {
        try {
            Process p = new ProcessBuilder("python3", "--version").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            pythonReady = p.waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            pythonReady = false;
        }
    }

    private static GdriveImportProperties props(Duration timeout, String python) {
        return new GdriveImportProperties(true, null, 4, 20, DataSize.ofMegabytes(50), timeout,
                Duration.ofHours(2), BigDecimal.ONE, new BigDecimal("0.01"), true, 120000,
                python, "classpath:gdrive-import/parsers", false, false);
    }

    private ScriptStaticCheck checkerWith(String checkPy, Duration timeout) throws IOException {
        assumeTrue(pythonReady, "python3 is not available");
        Path dir = Files.createDirectory(tmp.resolve("scripts-" + System.nanoTime()));
        Files.writeString(dir.resolve("check.py"), checkPy);
        return new ScriptStaticCheck(new ScriptRunner(props(timeout, "python3"),
                ScriptRunner.DEFAULT_MAX_STDOUT_BYTES, dir));
    }

    private ScriptStaticCheck checkerWith(String checkPy) throws IOException {
        return checkerWith(checkPy, Duration.ofSeconds(20));
    }

    private static void assertCheckerFailed(CheckResult r) {
        assertThat(r.ok()).isFalse();
        assertThat(r.reasonCode()).isEqualTo(ScriptStaticCheck.CHECKER_FAILED);
    }

    // ---- process-level behaviour through the real sandbox ----

    @Test
    void exactOkTrueEnvelopeIsAPass() throws IOException {
        CheckResult r = checkerWith("print('{\"ok\": true}')\n").verify("x = 1\n");
        assertThat(r.ok()).isTrue();
        assertThat(r.reasonCode()).isNull();
    }

    @Test
    void checkerReportedRejectionKeepsItsReason() throws IOException {
        CheckResult r = checkerWith(
                "print('{\"ok\": false, \"reason\": \"forbiddenImport\", \"detail\": \"os\"}')\n").verify("x");
        assertThat(r.ok()).isFalse();
        assertThat(r.reasonCode()).isEqualTo("forbiddenImport");
        assertThat(r.detail()).isEqualTo("os");
    }

    @Test
    void checkerCrashIsCheckerFailed() throws IOException {
        assertCheckerFailed(checkerWith("import sys\nsys.stderr.write('boom')\nsys.exit(3)\n").verify("x = 1\n"));
    }

    @Test
    void checkerTimeoutIsCheckerFailed() throws IOException {
        ScriptStaticCheck check = checkerWith("import time\ntime.sleep(60)\n", Duration.ofMillis(800));
        long start = System.nanoTime();
        assertCheckerFailed(check.verify("x = 1\n"));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
    }

    @Test
    void malformedJsonOutputIsCheckerFailed() throws IOException {
        assertCheckerFailed(checkerWith("print('{\"ok\": tru')\n").verify("x = 1\n"));
    }

    @Test
    void emptyOutputWithExitZeroIsCheckerFailed() throws IOException {
        assertCheckerFailed(checkerWith("pass\n").verify("x = 1\n"));
    }

    @Test
    void missingCheckerScriptIsCheckerFailed() throws IOException {
        assumeTrue(pythonReady, "python3 is not available");
        Path dir = Files.createDirectory(tmp.resolve("empty-" + System.nanoTime()));
        ScriptStaticCheck check = new ScriptStaticCheck(new ScriptRunner(props(Duration.ofSeconds(10), "python3"),
                ScriptRunner.DEFAULT_MAX_STDOUT_BYTES, dir));
        assertCheckerFailed(check.verify("x = 1\n"));
    }

    @Test
    void missingInterpreterIsCheckerFailed() throws IOException {
        Path dir = Files.createDirectory(tmp.resolve("s-" + System.nanoTime()));
        Files.writeString(dir.resolve("check.py"), "print('{\"ok\": true}')\n");
        ScriptStaticCheck check = new ScriptStaticCheck(new ScriptRunner(
                props(Duration.ofSeconds(5), "no-such-python-binary"), 1000, dir));
        assertCheckerFailed(check.verify("x = 1\n"));
    }

    @Test
    void nullSourceIsCheckerFailed() throws IOException {
        Path dir = Files.createDirectory(tmp.resolve("n-" + System.nanoTime()));
        ScriptStaticCheck check = new ScriptStaticCheck(new ScriptRunner(
                props(Duration.ofSeconds(5), "python3"), 1000, dir));
        assertCheckerFailed(check.verify(null));
    }

    // ---- interpretation of the checker's stdout ----

    @Test
    void interpretAcceptsOnlyExactOkTrue() {
        assertThat(ScriptStaticCheck.interpret("{\"ok\":true}\n").ok()).isTrue();
        assertThat(ScriptStaticCheck.interpret("  {\"ok\": true}  ").ok()).isTrue();
    }

    @Test
    void interpretTreatsEveryAmbiguousShapeAsCheckerFailed() {
        String[] ambiguous = {
                null, "", "   ", "not json", "{\"ok\": tru", "[]", "null", "\"ok\"", "true", "{}",
                "{\"ok\": \"true\"}", "{\"ok\": 1}", "{\"ok\": null}",
                "{\"ok\": true, \"reason\": \"x\"}",           // pass with extras is ambiguous
                "{\"ok\": true, \"extra\": 1}",
                "{\"ok\": false}",                              // rejection without a reason
                "{\"ok\": false, \"reason\": \"\"}",
                "{\"ok\": false, \"reason\": 5}",
                "{\"ok\": true}{\"ok\": true}"
        };
        for (String out : ambiguous) {
            CheckResult r = ScriptStaticCheck.interpret(out);
            assertThat(r.ok()).as("output %s must not pass", out).isFalse();
            assertThat(r.reasonCode()).as("output %s", out).isEqualTo(ScriptStaticCheck.CHECKER_FAILED);
        }
    }

    @Test
    void interpretKeepsReasonOfAWellFormedRejection() {
        CheckResult r = ScriptStaticCheck.interpret("{\"ok\": false, \"reason\": \"tooLarge\"}");
        assertThat(r.ok()).isFalse();
        assertThat(r.reasonCode()).isEqualTo("tooLarge");
        assertThat(r.detail()).isEmpty();
    }
}
