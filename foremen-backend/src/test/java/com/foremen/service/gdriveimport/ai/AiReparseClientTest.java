package com.foremen.service.gdriveimport.ai;

import com.foremen.config.estimateai.EstimateAiProperties;
import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseResult;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/** FOR-05-04b task 3.6 (Requirements 4.4, 4.5, 4.6, 17.1, 17.2) - AI re-parse clients and answer checks. */
class AiReparseClientTest {

    private static final String VALID_WYMIARY = """
            {"rooms":[{"name":"salon","column":"C","metrics":{"floorArea":12.5}}],"totals":{"floorArea":12.5}}""";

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

    private static GeminiAiReparseClient gemini(Supplier<String> answer) {
        return new GeminiAiReparseClient(props(), new EstimateAiProperties(true, null, 0, 0, null, null, null), null) {
            @Override
            boolean configured() {
                return true;
            }

            @Override
            String callModel(String system, String user) {
                return answer.get();
            }
        };
    }

    @Test
    void validAnswerBecomesSchemaCheckedResult() throws Exception {
        AiReparseOutcome outcome = gemini(() -> "```json\n" + VALID_WYMIARY + "\n```")
                .reparse(ParseGroup.WYMIARY, workbook(), null, List.of("floor sum differs"));

        assertThat(outcome.ok()).isTrue();
        ParseModel.WymiaryData data = outcome.result().dataAs(ParseModel.WymiaryData.class);
        assertThat(data.rooms()).hasSize(1);
        assertThat(data.rooms().get(0).name()).isEqualTo("salon");
    }

    @Test
    void invalidModelAnswerBecomesFailedGroup() throws Exception {
        Path wb = workbook();
        assertThat(gemini(() -> "not json at all").reparse(ParseGroup.WYMIARY, wb, null, List.of()).failureCode())
                .isEqualTo(AiReparseOutcome.INVALID_JSON);
        assertThat(gemini(() -> "").reparse(ParseGroup.WYMIARY, wb, null, List.of()).failureCode())
                .isEqualTo(AiReparseOutcome.EMPTY_ANSWER);
        // room without the required name, and a missing required list
        assertThat(gemini(() -> "{\"rooms\":[{\"column\":\"C\",\"metrics\":{}}],\"totals\":{}}")
                .reparse(ParseGroup.WYMIARY, wb, null, List.of()).failureCode())
                .isEqualTo(AiReparseOutcome.SCHEMA_VIOLATION);
        assertThat(gemini(() -> "{\"totals\":{}}").reparse(ParseGroup.WYMIARY, wb, null, List.of()).failureCode())
                .isEqualTo(AiReparseOutcome.SCHEMA_VIOLATION);
        assertThat(gemini(() -> "[1,2]").reparse(ParseGroup.WYMIARY, wb, null, List.of()).ok()).isFalse();
    }

    @Test
    void failedModelCallBecomesFailedGroup() throws Exception {
        AiReparseOutcome outcome = gemini(() -> {
            throw new IllegalStateException("boom");
        }).reparse(ParseGroup.WYMIARY, workbook(), null, List.of());

        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.failureCode()).isEqualTo(AiReparseOutcome.CALL_FAILED);
    }

    @Test
    void geminiWithoutModelConfigurationIsDisabled() throws Exception {
        GeminiAiReparseClient client = new GeminiAiReparseClient(props(),
                new EstimateAiProperties(true, null, 0, 0, null, null, null), null);

        assertThat(client.isEnabled()).isFalse();
        assertThat(client.reparse(ParseGroup.WYMIARY, workbook(), null, List.of()).failureCode())
                .isEqualTo(AiReparseOutcome.DISABLED);
    }

    @Test
    void disabledClientAlwaysFails() throws Exception {
        DisabledAiReparseClient client = new DisabledAiReparseClient();

        assertThat(client.isEnabled()).isFalse();
        AiReparseOutcome outcome = client.reparse(ParseGroup.OFERTA, workbook(), null, List.of("x"));
        assertThat(outcome.ok()).isFalse();
        assertThat(outcome.failureCode()).isEqualTo(AiReparseOutcome.DISABLED);
    }

    @Test
    void stubReturnsThePreviousResultUntouched() throws Exception {
        ParseResult previous = new ParseResult(ParseGroup.WYMIARY, 1, true,
                new ParseModel.WymiaryData(List.of(), null, null, null), List.of());
        StubAiReparseClient stub = new StubAiReparseClient();

        assertThat(stub.reparse(ParseGroup.WYMIARY, workbook(), previous, List.of()).result()).isSameAs(previous);
        assertThat(stub.reparse(ParseGroup.WYMIARY, workbook(), null, List.of()).ok()).isFalse();
    }

    @Test
    void defaultPromptDescribesEveryGroupSchema() {
        String prompt = GdriveImportPrompts.reparseSystem();
        for (ParseGroup group : ParseGroup.values()) {
            assertThat(prompt).contains("## Schema " + group.code());
        }
    }

    @Test
    void userPromptCarriesGroupMessagesAndDump() {
        String user = GeminiAiReparseClient.userPrompt(ParseGroup.OFERTA, List.of("sum differs by 5"), "R1: C1=x");

        assertThat(user).contains("Group: OFERTA").contains("sum differs by 5").contains("R1: C1=x");
    }
}
