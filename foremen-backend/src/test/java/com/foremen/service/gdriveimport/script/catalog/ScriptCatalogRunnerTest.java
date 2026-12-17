package com.foremen.service.gdriveimport.script.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.ScriptVersionDao;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionOrigin;
import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.script.ScriptRunException;
import com.foremen.service.gdriveimport.script.ScriptRunner;
import com.foremen.service.gdriveimport.script.ScriptStaticCheck;
import com.foremen.service.gdriveimport.validate.Tolerances;
import com.foremen.service.gdriveimport.validate.ValidationContext;
import com.foremen.service.gdriveimport.validate.ValidationResult;
import com.foremen.service.gdriveimport.validate.ValidationStatus;
import com.foremen.service.gdriveimport.validate.Validator;
import com.foremen.service.gdriveimport.validate.Validators;

/**
 * FOR-05-04c task 4.3 - {@link ScriptCatalogRunner}: the generation budget and the source swap (unit,
 * fake collaborators), and the end-to-end path over the real Python parsers and sandbox (integration,
 * skipped without python3 + openpyxl). The catalog is held in memory; no database is involved.
 *
 * <p>Repeatability: every test builds its own in-memory catalog and temp directory.
 *
 * <p>Validates: Requirements 3.2, 3.4, 3.5, 9.1, 9.2
 */
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, task 4.3: script catalog runner")
class ScriptCatalogRunnerTest {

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

    // ------------------------------------------------------------------ in-memory catalog

    /** Versions held in memory behind mocks of the service and the DAO. */
    private static final class Catalog {
        final Map<Long, ScriptVersionEntity> rows = new ConcurrentHashMap<>();
        final AtomicLong ids = new AtomicLong();
        final ScriptCatalogService service = mock(ScriptCatalogService.class);
        final ScriptVersionDao dao = mock(ScriptVersionDao.class);

        Catalog() {
            when(service.attemptOrder(any(), any())).thenAnswer(inv -> {
                ParseGroup group = inv.getArgument(0);
                return rows.values().stream()
                        .filter(v -> v.getGroupCode().equals(group.code()) && v.getStatus() == ScriptVersionStatus.ACTIVE)
                        .sorted((a, b) -> Integer.compare(a.getVersionNo(), b.getVersionNo()))
                        .toList();
            });
            org.mockito.Mockito.doAnswer(inv -> {
                ScriptVersionEntity v = rows.get(inv.<Long>getArgument(0));
                if (inv.<Boolean>getArgument(1)) {
                    v.setSuccessCount(v.getSuccessCount() + 1);
                } else {
                    v.setFailureCount(v.getFailureCount() + 1);
                }
                return null;
            }).when(service).recordAttempt(anyLong(), anyBoolean());
            when(dao.save(any())).thenAnswer(inv -> {
                ScriptVersionEntity v = inv.getArgument(0);
                if (v.getId() == null) {
                    v.setId(ids.incrementAndGet());
                }
                rows.put(v.getId(), v);
                return v;
            });
            when(dao.findById(anyLong())).thenAnswer(inv -> Optional.ofNullable(rows.get(inv.<Long>getArgument(0))));
            when(dao.findMaxVersionNo(any())).thenAnswer(inv -> rows.values().stream()
                    .filter(v -> v.getGroupCode().equals(inv.getArgument(0)))
                    .map(ScriptVersionEntity::getVersionNo).max(Integer::compare).orElse(null));
        }

        ScriptVersionEntity add(ParseGroup group, ScriptVersionOrigin origin, ScriptVersionStatus status,
                String source) {
            ScriptVersionEntity v = new ScriptVersionEntity();
            v.setGroupCode(group.code());
            Integer max = dao.findMaxVersionNo(group.code());
            v.setVersionNo(max == null ? 1 : max + 1);
            v.setOrigin(origin);
            v.setStatus(status);
            v.setSource(source);
            return dao.save(v);
        }

        List<ScriptVersionEntity> byOrigin(ScriptVersionOrigin origin) {
            return rows.values().stream().filter(v -> v.getOrigin() == origin).toList();
        }
    }

    private static GdriveImportProperties props(int budget) {
        return new GdriveImportProperties(true, null, 4, 20, DataSize.ofMegabytes(50), Duration.ofSeconds(60),
                Duration.ofHours(2), BigDecimal.ONE, new BigDecimal("0.01"), true, 120000, "python3",
                "classpath:gdrive-import/parsers", false, false, null, budget);
    }

    private static ParseResult notOk(ParseGroup group) {
        return new ParseResult(group, 1, false, null,
                List.of(new ParseModel.Diagnostic("anchorMissing", "Oferta", null, "x")));
    }

    private static ScriptStaticCheck passingCheck() {
        ScriptStaticCheck check = mock(ScriptStaticCheck.class);
        when(check.verify(any())).thenReturn(new ScriptStaticCheck.CheckResult(true, null, null));
        return check;
    }

    private static Validators noValidators() {
        return new Validators(List.of());
    }

    // ------------------------------------------------------------------ unit

    @Test
    @DisplayName("budget 2, three consecutive failures: the generator is called exactly twice")
    void generationBudgetIsRespected() throws IOException {
        Catalog catalog = new Catalog();
        catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "seed");
        ScriptRunner runner = mock(ScriptRunner.class);
        when(runner.run(eq(ParseGroup.OFERTA), any(Path.class), any(String.class)))
                .thenReturn(notOk(ParseGroup.OFERTA)); // the seed and both generated versions fail
        ScriptGenerator generator = mock(ScriptGenerator.class);
        when(generator.isEnabled()).thenReturn(true);
        List<String> produced = new ArrayList<>();
        when(generator.generate(any(), any(), any(), any())).thenAnswer(inv -> {
            String source = "generated-" + (produced.size() + 1);
            produced.add(source);
            return ScriptGenerationOutcome.success(source);
        });
        ScriptCatalogRunner sut = new ScriptCatalogRunner(runner, catalog.service, catalog.dao, passingCheck(),
                generator, noValidators(), props(2));

        ParseResult result;
        try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 77L, null)) {
            result = sut.run(ParseGroup.OFERTA, Files.writeString(tmp.resolve("w.xlsx"), "x"));
        }

        verify(generator, times(2)).generate(eq(ParseGroup.OFERTA), any(), any(), any());
        assertThat(result.ok()).isFalse();
        assertThat(catalog.byOrigin(ScriptVersionOrigin.AI)).hasSize(2)
                .allSatisfy(v -> assertThat(v.getStatus()).isEqualTo(ScriptVersionStatus.FAILED));
        // the second generation is told about the first generated version's failure, not the seed's
        verify(generator).generate(eq(ParseGroup.OFERTA), eq("seed"), any(), any());
        verify(generator).generate(eq(ParseGroup.OFERTA), eq("generated-1"), any(), any());
    }

    @Test
    @DisplayName("the budget is per job: a second job generates again")
    void budgetIsPerJob() throws IOException {
        Catalog catalog = new Catalog();
        catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "seed");
        ScriptRunner runner = mock(ScriptRunner.class);
        when(runner.run(eq(ParseGroup.OFERTA), any(Path.class), any(String.class)))
                .thenReturn(notOk(ParseGroup.OFERTA));
        ScriptGenerator generator = mock(ScriptGenerator.class);
        when(generator.isEnabled()).thenReturn(true);
        when(generator.generate(any(), any(), any(), any()))
                .thenReturn(ScriptGenerationOutcome.success("generated"));
        ScriptCatalogRunner sut = new ScriptCatalogRunner(runner, catalog.service, catalog.dao, passingCheck(),
                generator, noValidators(), props(1));
        Path workbook = Files.writeString(tmp.resolve("w.xlsx"), "x");

        for (long job : new long[] {1L, 1L, 2L}) {
            try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, job, null)) {
                sut.run(ParseGroup.OFERTA, workbook);
            }
        }

        verify(generator, times(2)).generate(any(), any(), any(), any()); // job 1 once, job 2 once
    }

    @Test
    @DisplayName("an exhausted budget of 0 never calls the generator")
    void zeroBudgetNeverGenerates() throws IOException {
        Catalog catalog = new Catalog();
        catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "seed");
        ScriptRunner runner = mock(ScriptRunner.class);
        when(runner.run(eq(ParseGroup.OFERTA), any(Path.class), any(String.class)))
                .thenReturn(notOk(ParseGroup.OFERTA));
        ScriptGenerator generator = mock(ScriptGenerator.class);
        when(generator.isEnabled()).thenReturn(true);
        ScriptCatalogRunner sut = new ScriptCatalogRunner(runner, catalog.service, catalog.dao, passingCheck(),
                generator, noValidators(), props(0));

        try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 5L, null)) {
            sut.run(ParseGroup.OFERTA, Files.writeString(tmp.resolve("w.xlsx"), "x"));
        }

        verify(generator, never()).generate(any(), any(), any(), any());
    }

    @Test
    @DisplayName("FOR-05-04d: detection with a failing seed never calls the generator, records nothing, keeps the budget")
    void detectionNeverGeneratesAndRecordsNothing() throws IOException {
        Catalog catalog = new Catalog();
        ScriptVersionEntity seed = catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED,
                ScriptVersionStatus.ACTIVE, "seed");
        ScriptRunner runner = mock(ScriptRunner.class);
        when(runner.run(eq(ParseGroup.OFERTA), any(Path.class), any(String.class)))
                .thenReturn(notOk(ParseGroup.OFERTA));
        ScriptGenerator generator = mock(ScriptGenerator.class);
        when(generator.isEnabled()).thenReturn(true);
        when(generator.generate(any(), any(), any(), any())).thenReturn(ScriptGenerationOutcome.success("gen"));
        ScriptCatalogRunner sut = new ScriptCatalogRunner(runner, catalog.service, catalog.dao, passingCheck(),
                generator, noValidators(), props(1));
        Path workbook = Files.writeString(tmp.resolve("w.xlsx"), "x");
        try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 5L, null)) {
            assertThat(sut.runDetection(ParseGroup.OFERTA, workbook)).isNull();
            verify(generator, never()).generate(any(), any(), any(), any());
            verify(catalog.service, never()).recordAttempt(anyLong(), anyBoolean());
            assertThat(seed.getStatus()).isEqualTo(ScriptVersionStatus.ACTIVE);
            assertThat(catalog.byOrigin(ScriptVersionOrigin.AI)).isEmpty();
            assertThat(ScriptCatalogContext.usageOf(ParseGroup.OFERTA.code())).isNull();
            // the writing path of the same job still has its full generation budget
            sut.run(ParseGroup.OFERTA, workbook);
        }
        verify(generator, times(1)).generate(eq(ParseGroup.OFERTA), any(), any(), any());
    }
    @Test
    @DisplayName("FOR-05-04d: cancel during the first generation stops the runner, no second generator call")
    void cancelStopsGenerationBetweenAttempts() throws IOException {
        Catalog catalog = new Catalog();
        catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "seed");
        ScriptRunner runner = mock(ScriptRunner.class);
        when(runner.run(eq(ParseGroup.OFERTA), any(Path.class), any(String.class)))
                .thenReturn(notOk(ParseGroup.OFERTA));
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        ScriptGenerator generator = mock(ScriptGenerator.class);
        when(generator.isEnabled()).thenReturn(true);
        when(generator.generate(any(), any(), any(), any())).thenAnswer(inv -> {
            cancelled.set(true); // the user cancels while the first (long) generation runs
            return ScriptGenerationOutcome.success("generated");
        });
        ScriptCatalogRunner sut = new ScriptCatalogRunner(runner, catalog.service, catalog.dao, passingCheck(),
                generator, noValidators(), props(3));
        Path workbook = Files.writeString(tmp.resolve("w.xlsx"), "x");

        try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 6L, null, cancelled::get)) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> sut.run(ParseGroup.OFERTA, workbook))
                    .isInstanceOf(com.foremen.service.gdriveimport.section.JobCancelledException.class);
        }

        verify(generator, times(1)).generate(any(), any(), any(), any());
        assertThat(catalog.byOrigin(ScriptVersionOrigin.AI)).isEmpty(); // the generated source is dropped
    }

    @Test
    @DisplayName("FOR-05-04d: cancel set before the run makes no generator call and no script attempt")
    void cancelBeforeRunMakesNoCalls() throws IOException {
        Catalog catalog = new Catalog();
        catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "seed");
        ScriptRunner runner = mock(ScriptRunner.class);
        ScriptGenerator generator = mock(ScriptGenerator.class);
        when(generator.isEnabled()).thenReturn(true);
        ScriptCatalogRunner sut = new ScriptCatalogRunner(runner, catalog.service, catalog.dao, passingCheck(),
                generator, noValidators(), props(3));
        Path workbook = Files.writeString(tmp.resolve("w.xlsx"), "x");

        try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 6L, null, () -> true)) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> sut.run(ParseGroup.OFERTA, workbook))
                    .isInstanceOf(com.foremen.service.gdriveimport.section.JobCancelledException.class);
        }

        verify(generator, never()).generate(any(), any(), any(), any());
        verify(runner, never()).run(any(), any(Path.class), any(String.class));
    }

    @Test
    @DisplayName("the version's source reaches the run directory before the script executes")
    void versionSourceIsSwappedIntoTheRunDirectory() throws IOException {
        assumeTrue(pythonReady, "python3 is not available");
        // a scripts dir whose run.py prints the group module that the runner wrote next to it
        Path scripts = Files.createDirectory(tmp.resolve("scripts"));
        Files.writeString(scripts.resolve("oferta.py"), "MARK = 'shipped'\n");
        Files.writeString(scripts.resolve("run.py"), """
                import json, os, sys
                sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
                import oferta
                print(json.dumps({"group": "OFERTA", "version": 1, "ok": False,
                    "diagnostics": [{"code": oferta.MARK}]}))
                """);
        ScriptRunner real = new ScriptRunner(props(2), ScriptRunner.DEFAULT_MAX_STDOUT_BYTES, scripts);
        Catalog catalog = new Catalog();
        catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "MARK = 'from-catalog'\n");
        ScriptGenerator disabled = new DisabledScriptGenerator();
        ScriptCatalogRunner sut = new ScriptCatalogRunner(real, catalog.service, catalog.dao, passingCheck(),
                disabled, noValidators(), props(2));

        ParseResult result = sut.run(ParseGroup.OFERTA, Files.writeString(tmp.resolve("w.xlsx"), "x"));

        // the run is not ok (so it is a failing attempt) but it saw the catalog source, not the shipped file
        assertThat(result.diagnostics()).singleElement().satisfies(d -> assertThat(d.code()).isEqualTo("from-catalog"));
        assertThat(Files.readString(scripts.resolve("oferta.py"))).contains("shipped"); // shared dir untouched
    }

    @Test
    @DisplayName("an AI version failing the static check is not run and is marked FAILED")
    void aiVersionRecheckedBeforeRun() throws IOException {
        Catalog catalog = new Catalog();
        ScriptVersionEntity ai = catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.AI, ScriptVersionStatus.ACTIVE, "bad");
        ScriptRunner runner = mock(ScriptRunner.class);
        ScriptStaticCheck check = mock(ScriptStaticCheck.class);
        when(check.verify("bad")).thenReturn(new ScriptStaticCheck.CheckResult(false, "forbiddenCall", "eval"));
        ScriptCatalogRunner sut = new ScriptCatalogRunner(runner, catalog.service, catalog.dao, check,
                new DisabledScriptGenerator(), noValidators(), props(2));

        try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 9L, null)) {
            sut.run(ParseGroup.OFERTA, Files.writeString(tmp.resolve("w.xlsx"), "x"));
        } catch (RuntimeException e) {
            assertThat(e).isNotInstanceOf(ScriptRunException.class);
        }

        verify(runner, never()).run(any(), any(Path.class), any(String.class));
        assertThat(ai.getStatus()).isEqualTo(ScriptVersionStatus.FAILED);
    }

    // ------------------------------------------------------------------ integration (real parsers)

    /** FAILs when the parsed OFERTA has no lines, so a parse without content never counts as accepted. */
    private static Validator linesPresent() {
        return new Validator() {
            @Override
            public String code() {
                return "ofertaHasLines";
            }

            @Override
            public ParseGroup ownerGroup() {
                return ParseGroup.OFERTA;
            }

            @Override
            public ParseGroup reparseGroup() {
                return ParseGroup.OFERTA;
            }

            @Override
            public ValidationResult validate(ValidationContext ctx) {
                return ctx.data(ParseGroup.OFERTA, ParseModel.OfertaData.class)
                        .filter(d -> !d.lines().isEmpty())
                        .map(d -> ValidationResult.pass(code()))
                        .orElseGet(() -> new ValidationResult(code(), ValidationStatus.FAIL, "noLines", List.of()));
            }
        };
    }

    private ScriptRunner realRunner() {
        assumeTrue(pythonReady, "python3 with openpyxl is not available");
        return new ScriptRunner(props(2));
    }

    /** The seed OFERTA module from the classpath, as the seeder stores it. */
    private static String seedSource() throws IOException {
        try (InputStream in = ScriptCatalogRunnerTest.class.getResourceAsStream("/gdrive-import/parsers/oferta.py")) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /** Copy of a sample workbook whose sheet {@code Oferta} is renamed: the seed script cannot find it. */
    private Path craftedWorkbook(String sample) throws IOException {
        Path target = tmp.resolve("crafted-" + sample + ".xlsx");
        try (InputStream in = Files.newInputStream(FIXTURES.resolve(sample)); Workbook wb = WorkbookFactory.create(in);
                OutputStream out = Files.newOutputStream(target)) {
            wb.setSheetName(wb.getSheetIndex("Oferta"), "Zestawienie");
            wb.write(out);
        }
        return target;
    }

    @Test
    @DisplayName("a workbook the seed OFERTA script fails on: a generated version is created, activated and used")
    void generatedVersionIsCreatedActivatedAndUsed() throws IOException {
        ScriptRunner real = realRunner();
        Path workbook = craftedWorkbook("lok254.xlsx");
        Catalog catalog = new Catalog();
        ScriptVersionEntity seed = catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED,
                ScriptVersionStatus.ACTIVE, seedSource());
        List<String> failureMessages = new ArrayList<>();
        ScriptGenerator generator = new ScriptGenerator() {
            @Override
            public boolean isEnabled() {
                return true;
            }

            @Override
            public ScriptGenerationOutcome generate(ParseGroup group, String failingSource, List<String> messages,
                    Path wb) {
                failureMessages.addAll(messages);
                return ScriptGenerationOutcome.success(failingSource.replace("SHEET = \"Oferta\"",
                        "SHEET = \"Zestawienie\""));
            }
        };
        ScriptCatalogRunner sut = new ScriptCatalogRunner(real, catalog.service, catalog.dao,
                new ScriptStaticCheck(real), generator, new Validators(List.of(linesPresent())), props(2));

        ParseResult result;
        try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 100L, null)) {
            result = sut.run(ParseGroup.OFERTA, workbook);
        }

        assertThat(result.ok()).isTrue();
        assertThat(result.dataAs(ParseModel.OfertaData.class).lines()).isNotEmpty();
        assertThat(failureMessages).anyMatch(m -> m.contains("sheetMissing"));
        List<ScriptVersionEntity> generated = catalog.byOrigin(ScriptVersionOrigin.AI);
        assertThat(generated).singleElement().satisfies(v -> {
            assertThat(v.getStatus()).isEqualTo(ScriptVersionStatus.ACTIVE);
            assertThat(v.getVersionNo()).isEqualTo(2);
            assertThat(v.getSuccessCount()).isEqualTo(1);
            assertThat(v.getCreatedByJobId()).isEqualTo(100L);
            assertThat(v.getSource()).contains("Zestawienie");
        });
        assertThat(seed.getFailureCount()).isEqualTo(1);
        assertThat(seed.getStatus()).isEqualTo(ScriptVersionStatus.ACTIVE); // the seed stays in the catalog
    }

    @Test
    @DisplayName("a generated version that does not pass stays FAILED and the job gets the failing result")
    void failingGeneratedVersionIsMarkedFailed() throws IOException {
        ScriptRunner real = realRunner();
        Path workbook = craftedWorkbook("lok254.xlsx");
        Catalog catalog = new Catalog();
        catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, seedSource());
        ScriptGenerator unchanged = new StubScriptGenerator(); // returns the failing seed source again
        ScriptCatalogRunner sut = new ScriptCatalogRunner(real, catalog.service, catalog.dao,
                new ScriptStaticCheck(real), unchanged, new Validators(List.of(linesPresent())), props(2));

        ParseResult result;
        try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 101L, null)) {
            result = sut.run(ParseGroup.OFERTA, workbook);
        }

        assertThat(result.ok()).isFalse();
        assertThat(catalog.byOrigin(ScriptVersionOrigin.AI)).hasSize(2)
                .allSatisfy(v -> assertThat(v.getStatus()).isEqualTo(ScriptVersionStatus.FAILED));
    }

    @Test
    @DisplayName("workbooks the seed script already handles: no generation, seed version used (Requirement 9.2)")
    void seedHandledWorkbooksAreUnaffected() throws IOException {
        ScriptRunner real = realRunner();
        for (String sample : Stream.of("lok254.xlsx", "noakowskiego.xlsx").toList()) {
            Catalog catalog = new Catalog();
            ScriptVersionEntity seed = catalog.add(ParseGroup.OFERTA, ScriptVersionOrigin.SEED,
                    ScriptVersionStatus.ACTIVE, seedSource());
            ScriptGenerator generator = mock(ScriptGenerator.class);
            when(generator.isEnabled()).thenReturn(true);
            ScriptCatalogRunner sut = new ScriptCatalogRunner(real, catalog.service, catalog.dao,
                    new ScriptStaticCheck(real), generator, new Validators(List.of(linesPresent())), props(2));

            ParseResult viaCatalog;
            try (ScriptCatalogContext.Handle ignored = ScriptCatalogContext.open(1L, 200L, null)) {
                viaCatalog = sut.run(ParseGroup.OFERTA, FIXTURES.resolve(sample));
            }
            ParseResult direct = real.run(ParseGroup.OFERTA, FIXTURES.resolve(sample));

            assertThat(viaCatalog.ok()).as(sample).isTrue();
            assertThat(viaCatalog).as(sample).isEqualTo(direct); // same parse as the FOR-05-04b script step
            verify(generator, never()).generate(any(), any(), any(), any());
            assertThat(catalog.byOrigin(ScriptVersionOrigin.AI)).as(sample).isEmpty();
            assertThat(seed.getSuccessCount()).as(sample).isEqualTo(1);
            assertThat(seed.getFailureCount()).as(sample).isZero();
        }
    }
}
