package com.foremen.service.gdriveimport.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Unit tests of {@link ImportReportBuilder} and {@link ReportCodes}. Validates: Requirements 14.1, 14.3, 14.5. */
class ImportReportBuilderTest {

    @Test
    void everyCodeNamedInTheRequirementsIsKnown() {
        for (String c : List.of("unmatchedWorks", "priceDifference", "workerLineUnmatched", "paymentRowSkipped",
                "purchaseFileCopyFailed", "annexSkippedNotActive", "unmappedMetric", "workerAmbiguous",
                "workerWithoutSheet", "progressWithoutWorker", "purchaseLinkRejected", "purchaseWithoutDate",
                "annexEmpty", "reconciliation.estimateTotalMismatch", "dependencyFailed", "sectionFailed")) {
            assertTrue(ReportCodes.isKnown(c), c);
        }
        assertEquals(42, ReportCodes.ALL.size());
        assertFalse(ReportCodes.isKnown("nope"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void scriptVersionIsStoredInThePart() {
        ImportReport r = new ImportReportBuilder()
                .scriptVersion("OFERTA", 5L, 2, 3, 9L, 4, "ACTIVATED").build();
        Map<String, Object> sv = (Map<String, Object>) r.toMap().get("scriptVersion");
        assertEquals(5L, sv.get("versionId"));
        assertEquals(2, sv.get("versionNo"));
        assertEquals(3, sv.get("attemptsTried"));
        assertEquals(9L, sv.get("generatedVersionId"));
        assertEquals("ACTIVATED", sv.get("generationOutcome"));
        assertEquals(5L, r.scriptVersionId());
        assertEquals(9L, r.generatedVersionId());
        assertFalse(new ImportReportBuilder().build().toMap().containsKey("scriptVersion"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void entryKeepsSheetAndRowAndCutsLongText() {
        ImportReportBuilder b = new ImportReportBuilder(10, 5);
        b.entry(ReportCodes.UNMATCHED_WORKS, "Oferta", 12, Map.of("name", "x".repeat(50), "qty", 3));
        Map<String, Object> m = b.build().toMap();

        Map<String, List<Map<String, Object>>> lists = (Map<String, List<Map<String, Object>>>) m.get("lists");
        Map<String, Object> e = lists.get("unmatchedWorks").get(0);
        assertEquals("Oferta", e.get("sheet"));
        assertEquals(12, e.get("row"));
        Map<String, Object> p = (Map<String, Object>) e.get("params");
        assertEquals(10, ((String) p.get("name")).length());
        assertEquals(3, p.get("qty"));
    }

    @Test
    void listIsCappedAndTotalRecorded() {
        ImportReportBuilder b = new ImportReportBuilder(200, 2);
        for (int i = 1; i <= 5; i++) {
            b.entry(ReportCodes.PAYMENT_ROW_SKIPPED, "Rozliczenie", i);
        }
        ImportReport r = b.build();
        assertEquals(2, r.lists().get("paymentRowSkipped").size());
        assertEquals(5, r.listTotals().get("paymentRowSkipped"));
        assertTrue(r.toMap().containsKey("listTotals"));
    }

    @Test
    void unknownCodeIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ImportReportBuilder().entry("bogus", "S", 1));
    }

    @Test
    void validatorComputesDifferenceAndCheckpointAndMethodAreStored() {
        ImportReport r = new ImportReportBuilder()
                .parseMethod("SCRIPT").parseMethod("SCRIPT").parseMethod("AI")
                .validator("ofertaVsSumaTotal", "FAIL", new BigDecimal("100.00"), new BigDecimal("90.50"), null)
                .checkpoint("linesCreated", "ESTIMATE", "PASSED", 8, 8, null)
                .build();

        assertEquals(List.of("SCRIPT", "AI"), r.parseMethods());
        assertEquals(new BigDecimal("-9.50"), r.validators().get(0).get("difference"));
        assertEquals(8, r.checkpoints().get(0).get("passed"));
        assertFalse(r.toMap().containsKey("listTotals"));
    }
}
