package com.foremen.service.gdriveimport.script;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.script.ScriptRunException.Code;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * FOR-05-04b task 3.4 - {@link ScriptRunner}: failure modes with fake scripts, strict schema checks,
 * and an end-to-end run of the real parsers on the fixture workbooks (skipped when python3,
 * openpyxl or the fixtures are missing).
 */
class ScriptRunnerTest {

    private static final Path FIXTURES = Path.of("src/test/python/gdrive_import/fixtures");
    private static boolean pythonReady;

    @TempDir
    Path tmp;

    @BeforeAll
    static void detectPython() {
        try {
            Process p = new ProcessBuilder("python3", "-c", "import openpyxl").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            pythonReady = p.waitFor() == 0;
        } catch (IOException | InterruptedException e) {
            pythonReady = false;
        }
    }

    private static GdriveImportProperties props(Duration timeout) {
        return new GdriveImportProperties(true, null, 4, 20, DataSize.ofMegabytes(50), timeout,
                Duration.ofHours(2), BigDecimal.ONE, new BigDecimal("0.01"), true, 120000,
                "python3", "classpath:gdrive-import/parsers", false, false);
    }

    /** Runner over a directory whose run.py is the given fake script. */
    private ScriptRunner fake(String script, Duration timeout, long maxStdout) throws IOException {
        assumeTrue(pythonReady, "python3 with openpyxl is not available");
        Path dir = Files.createDirectory(tmp.resolve("scripts-" + System.nanoTime()));
        Files.writeString(dir.resolve("run.py"), script);
        return new ScriptRunner(props(timeout), maxStdout, dir);
    }

    private ScriptRunner fake(String script) throws IOException {
        return fake(script, Duration.ofSeconds(20), ScriptRunner.DEFAULT_MAX_STDOUT_BYTES);
    }

    private Path workbook() throws IOException {
        return Files.writeString(tmp.resolve("w.xlsx"), "x");
    }

    @Test
    void timeoutKillsTheProcess() throws IOException {
        ScriptRunner runner = fake("import time\ntime.sleep(60)\n", Duration.ofMillis(800),
                ScriptRunner.DEFAULT_MAX_STDOUT_BYTES);
        long start = System.nanoTime();
        assertThatThrownBy(() -> runner.run(ParseGroup.SUMA, workbook()))
                .isInstanceOfSatisfying(ScriptRunException.class, e -> assertThat(e.code()).isEqualTo(Code.TIMEOUT));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
    }

    @Test
    void crashReportsExitCodeAndStderr() throws IOException {
        ScriptRunner runner = fake("import sys\nsys.stderr.write('boom happened')\nsys.exit(3)\n");
        assertThatThrownBy(() -> runner.run(ParseGroup.SUMA, workbook()))
                .isInstanceOfSatisfying(ScriptRunException.class, e -> {
                    assertThat(e.code()).isEqualTo(Code.CRASH);
                    assertThat(e.getMessage()).contains("code 3").contains("boom happened");
                });
    }

    @Test
    void missingInterpreterIsStartFailure() throws IOException {
        assumeTrue(pythonReady, "python3 with openpyxl is not available");
        Path dir = Files.createDirectory(tmp.resolve("s"));
        GdriveImportProperties p = new GdriveImportProperties(true, null, 4, 20, DataSize.ofMegabytes(50),
                Duration.ofSeconds(5), Duration.ofHours(2), BigDecimal.ONE, new BigDecimal("0.01"), true, 1000,
                "no-such-python-binary", "classpath:gdrive-import/parsers", false, false);
        ScriptRunner runner = new ScriptRunner(p, 1000, dir);
        assertThatThrownBy(() -> runner.run(ParseGroup.SUMA, workbook()))
                .isInstanceOfSatisfying(ScriptRunException.class, e -> assertThat(e.code()).isEqualTo(Code.START_FAILED));
    }

    @Test
    void invalidJsonAndEmptyOutputAreRejected() throws IOException {
        ScriptRunner garbage = fake("print('this is not json')\n");
        assertThatThrownBy(() -> garbage.run(ParseGroup.SUMA, workbook()))
                .isInstanceOfSatisfying(ScriptRunException.class, e -> assertThat(e.code()).isEqualTo(Code.INVALID_JSON));
        ScriptRunner empty = fake("pass\n");
        assertThatThrownBy(() -> empty.run(ParseGroup.SUMA, workbook()))
                .isInstanceOfSatisfying(ScriptRunException.class, e -> assertThat(e.code()).isEqualTo(Code.INVALID_JSON));
        ScriptRunner array = fake("print('[1,2]')\n");
        assertThatThrownBy(() -> array.run(ParseGroup.SUMA, workbook()))
                .isInstanceOfSatisfying(ScriptRunException.class, e -> assertThat(e.code()).isEqualTo(Code.INVALID_JSON));
    }

    @Test
    void oversizedStdoutIsCutAndRejected() throws IOException {
        ScriptRunner runner = fake("import sys\nsys.stdout.write('x' * 5000000)\n", Duration.ofSeconds(20), 100_000);
        assertThatThrownBy(() -> runner.run(ParseGroup.SUMA, workbook()))
                .isInstanceOfSatisfying(ScriptRunException.class, e -> assertThat(e.code()).isEqualTo(Code.OUTPUT_TOO_LARGE));
    }

    @Test
    void okFalseEnvelopeCarriesOnlyDiagnostics() throws IOException {
        ScriptRunner runner = fake("""
                import json
                print(json.dumps({"group": "OFERTA", "version": 1, "ok": False,
                    "diagnostics": [{"code": "anchorMissing", "sheet": "Oferta", "detail": "header row with 'LP'"}]}))
                """);
        ParseResult result = runner.run(ParseGroup.OFERTA, workbook());
        assertThat(result.ok()).isFalse();
        assertThat(result.data()).isNull();
        assertThat(result.diagnostics()).singleElement().satisfies(d -> {
            assertThat(d.code()).isEqualTo("anchorMissing");
            assertThat(d.sheet()).isEqualTo("Oferta");
        });
    }

    @Test
    void schemaViolationsAreRejected() throws IOException {
        assertSchemaViolation("""
                import json
                print(json.dumps({"group": "WYMIARY", "version": 1, "ok": True, "data": {}, "diagnostics": []}))
                """, ParseGroup.SUMA); // wrong group
        assertSchemaViolation("""
                import json
                print(json.dumps({"group": "SUMA", "version": 2, "ok": True, "data": {"categories": []}, "diagnostics": []}))
                """, ParseGroup.SUMA); // wrong version
        assertSchemaViolation("""
                import json
                print(json.dumps({"group": "SUMA", "version": 1, "ok": "yes", "diagnostics": []}))
                """, ParseGroup.SUMA); // ok is not a boolean
        assertSchemaViolation("""
                import json
                print(json.dumps({"group": "SUMA", "version": 1, "ok": True, "diagnostics": []}))
                """, ParseGroup.SUMA); // ok=true without data
        assertSchemaViolation("""
                import json
                print(json.dumps({"group": "SUMA", "version": 1, "ok": True, "data": {"netto": 1}, "diagnostics": []}))
                """, ParseGroup.SUMA); // required list missing
        assertSchemaViolation("""
                import json
                print(json.dumps({"group": "SUMA", "version": 1, "ok": True,
                    "data": {"categories": [{"no": 1, "name": "x", "netto": "not a number"}]}, "diagnostics": []}))
                """, ParseGroup.SUMA); // wrong type
        assertSchemaViolation("""
                import json
                print(json.dumps({"group": "SUMA", "version": 1, "ok": True, "data": {"categories": []}}))
                """, ParseGroup.SUMA); // diagnostics missing
    }

    private void assertSchemaViolation(String script, ParseGroup group) throws IOException {
        ScriptRunner runner = fake(script);
        assertThatThrownBy(() -> runner.run(group, workbook()))
                .as(script)
                .isInstanceOfSatisfying(ScriptRunException.class,
                        e -> assertThat(e.code()).isEqualTo(Code.SCHEMA_VIOLATION));
    }

    @Test
    void extraFieldsAreTolerated() throws IOException {
        ScriptRunner runner = fake("""
                import json
                print(json.dumps({"group": "SUMA", "version": 1, "ok": True, "extraTop": 1,
                    "data": {"vat": 5, "newField": [1], "date": "2026-01-31", "vatRate": 0.23,
                             "categories": [{"no": 1, "name": "Prace", "netto": 100.5, "vat": 23.1, "brutto": 123.6, "zzz": 1}]},
                    "diagnostics": []}))
                """);
        ParseModel.SumaData data = runner.run(ParseGroup.SUMA, workbook()).dataAs(ParseModel.SumaData.class);
        assertThat(data.categories()).singleElement().satisfies(c -> {
            assertThat(c.name()).isEqualTo("Prace");
            assertThat(c.netto()).isEqualByComparingTo("100.5");
        });
        assertThat(data.date()).hasToString("2026-01-31");
    }

    @Test
    void childRunsWithoutProxyEnvironmentInACleanDirectory() throws IOException {
        Path marker = tmp.resolve("env-and-cwd.txt");
        ScriptRunner runner = fake("""
                import json, os
                with open(r'%s', 'w') as f:
                    f.write(os.getcwd() + '\\n' + ','.join(sorted(os.environ)) + '\\n' + ','.join(os.listdir('.')))
                print(json.dumps({"group": "DODATKOWE", "version": 1, "ok": True, "data": {"annexes": []}, "diagnostics": []}))
                """.formatted(marker));
        assertThat(runner.run(ParseGroup.DODATKOWE, workbook()).ok()).isTrue();
        String[] lines = Files.readString(marker).split("\n", -1);
        assertThat(lines[1]).doesNotContain("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy");
        assertThat(lines[2]).isEmpty(); // the run directory starts empty
        assertThat(Path.of(lines[0])).doesNotExist(); // and is removed afterwards
    }

    // ------------------------------------------------------------------ real scripts on fixtures

    @Test
    void realScriptsParseTheFixtures() throws IOException {
        assumeTrue(pythonReady, "python3 with openpyxl is not available");
        Path lok = FIXTURES.resolve("lok254.xlsx");
        Path noak = FIXTURES.resolve("noakowskiego.xlsx");
        assumeTrue(Files.exists(lok) && Files.exists(noak),
                "fixtures are missing; regenerate with src/test/python/gdrive_import/tools/make_fixtures.py");

        ScriptRunner runner = new ScriptRunner(props(Duration.ofSeconds(60))); // extracts from the classpath
        try {
            for (Path wb : new Path[] {lok, noak}) {
                ParseResult wymiary = runner.run(ParseGroup.WYMIARY, wb);
                assertThat(wymiary.ok()).as("WYMIARY " + wb).isTrue();
                ParseModel.WymiaryData w = wymiary.dataAs(ParseModel.WymiaryData.class);
                assertThat(w.rooms()).isNotEmpty();
                assertThat(w.rooms()).extracting(ParseModel.Room::name).doesNotHaveDuplicates();
                assertThat(w.totals().floorArea()).isNotNull();
                assertThat(w.roomColumns()).isNotEmpty();

                ParseResult suma = runner.run(ParseGroup.SUMA, wb);
                assertThat(suma.ok()).as("SUMA " + wb).isTrue();
                ParseModel.SumaData s = suma.dataAs(ParseModel.SumaData.class);
                assertThat(s.categories()).isNotEmpty();
                assertThat(s.netto()).isNotNull();

                ParseResult oferta = runner.run(ParseGroup.OFERTA, wb);
                assertThat(oferta.ok()).as("OFERTA " + wb).isTrue();
                ParseModel.OfertaData o = oferta.dataAs(ParseModel.OfertaData.class);
                assertThat(o.lines()).isNotEmpty();
                assertThat(o.categories()).isNotEmpty();
                assertThat(o.contractTotal()).isNotNull();
                assertThat(o.lines()).allSatisfy(l -> assertThat(l.row()).isPositive());
            }
        } finally {
            runner.cleanup();
        }
    }

    @Test
    void realScriptReportsUnreadableWorkbookAsOkFalse() throws IOException {
        assumeTrue(pythonReady, "python3 with openpyxl is not available");
        ScriptRunner runner = new ScriptRunner(props(Duration.ofSeconds(60)));
        try {
            ParseResult result = runner.run(ParseGroup.WYMIARY, workbook()); // not a real xlsx
            assertThat(result.ok()).isFalse();
            assertThat(result.diagnostics()).extracting(ParseModel.Diagnostic::code).contains("workbookUnreadable");
        } finally {
            runner.cleanup();
        }
    }
}
