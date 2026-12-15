package com.foremen.service.gdriveimport.script.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.gdriveimport.parse.ParseGroup;

/** FOR-05-04c task 4.1 (Requirements 3.1, 3.7) - script generators. */
class ScriptGeneratorTest {

    @TempDir
    Path tmp;

    private static GdriveImportProperties props() {
        return new GdriveImportProperties(true, null, 4, 20, null, null, null, null, null, true, 5000,
                "python3", "classpath:gdrive-import/parsers", false, false);
    }

    private Path workbook() throws Exception {
        Path file = tmp.resolve("book.xlsx");
        try (XSSFWorkbook wb = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(file)) {
            Row row = wb.createSheet("Wymiary").createRow(0);
            row.createCell(0).setCellValue("Room");
            wb.write(out);
        }
        return file;
    }

    private static GeminiScriptGenerator gemini(boolean configured, Supplier<String> answer, String[] seenUser) {
        EstimateAiProperties estimateAi = new EstimateAiProperties(true, null, 0, 0, null, null, null);
        return new GeminiScriptGenerator(props(), estimateAi, null) {
            @Override
            boolean configured() {
                return configured;
            }

            @Override
            String callModel(String system, String user) {
                seenUser[0] = user;
                return answer.get();
            }
        };
    }

    @Test
    void geminiPromptCarriesSourceMessagesDumpAndContract() throws Exception {
        String[] seen = new String[1];
        ScriptGenerationOutcome out = gemini(true, () -> "```python\nprint(1)\n```", seen)
                .generate(ParseGroup.WYMIARY, "OLD_SOURCE", List.of("floor sum differs"), workbook());

        assertThat(out.ok()).isTrue();
        assertThat(out.source()).isEqualTo("print(1)");
        assertThat(seen[0]).contains("OLD_SOURCE", "floor sum differs", "### Sheet: Wymiary", "## Schema WYMIARY")
                .doesNotContain("## Schema SUMA");
    }

    @Test
    void geminiFailuresAreFailedOutcomes() throws Exception {
        Path wb = workbook();
        assertThat(gemini(true, () -> "  ", new String[1]).generate(ParseGroup.WYMIARY, "s", List.of(), wb)
                .failureCode()).isEqualTo(ScriptGenerationOutcome.EMPTY_ANSWER);
        assertThat(gemini(true, () -> {
            throw new IllegalStateException("boom");
        }, new String[1]).generate(ParseGroup.WYMIARY, "s", List.of(), wb).failureCode())
                .isEqualTo(ScriptGenerationOutcome.CALL_FAILED);
        GeminiScriptGenerator off = gemini(false, () -> "x", new String[1]);
        assertThat(off.isEnabled()).isFalse();
        assertThat(off.generate(ParseGroup.WYMIARY, "s", List.of(), wb).failureCode())
                .isEqualTo(ScriptGenerationOutcome.DISABLED);
    }

    @Test
    void disabledAndStub() {
        DisabledScriptGenerator disabled = new DisabledScriptGenerator();
        assertThat(disabled.isEnabled()).isFalse();
        assertThat(disabled.generate(ParseGroup.SUMA, "s", List.of(), null).failureCode())
                .isEqualTo(ScriptGenerationOutcome.DISABLED);
        StubScriptGenerator stub = new StubScriptGenerator();
        assertThat(stub.isEnabled()).isTrue();
        assertThat(stub.generate(ParseGroup.SUMA, "seed", List.of(), null).source()).isEqualTo("seed");
        assertThat(stub.generate(ParseGroup.SUMA, " ", List.of(), null).failureCode())
                .isEqualTo(ScriptGenerationOutcome.NO_SOURCE);
    }
}
