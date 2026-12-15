package com.foremen.service.gdriveimport.roomtype;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RoomTypeDetectorsTest {

    private static final List<CatalogueEntry> CAT = List.of(
            new CatalogueEntry(1L, "lazienka", "Ванная", "Łazienka"),
            new CatalogueEntry(2L, "sypialnia", "Спальня", "Sypialnia"),
            new CatalogueEntry(3L, "pokoj", "Комната", "Pokój"));

    @Test
    void stubResolvesWithConfidence09AndLeavesUnknownOut() {
        RoomTypeDetector.Result r = new StubRoomTypeDetector().detect(List.of("Łazienka", "Xyzzy"), CAT);
        assertEquals(new Detected("lazienka", 0.9), r.answers().get("Łazienka"));
        assertFalse(r.answers().containsKey("Xyzzy"));
    }

    @Test
    void disabledReturnsNoAnswers() {
        RoomTypeDetector.Result r = new DisabledRoomTypeDetector().detect(List.of("Łazienka"), CAT);
        assertTrue(r.answers().isEmpty());
        assertEquals(RoomTypeDetector.DISABLED, r.failure());
    }

    @Test
    void geminiParseReadsFencedArrayAndSkipsMalformedElements() {
        Map<String, List<String>> sent = Map.of("A", List.of("A"), "B", List.of("B"), "C", List.of("C"));
        String text = "```json\n[{\"name\":\"A\",\"code\":\"lazienka\",\"confidence\":0.95},"
                + "{\"name\":\"B\",\"code\":null,\"confidence\":0},"
                + "{\"name\":\"C\",\"code\":\"x\",\"confidence\":7},"
                + "{\"name\":\"Z\",\"code\":\"x\",\"confidence\":0.9}, 5]\n```";
        RoomTypeDetector.Result r = GeminiRoomTypeDetector.parse(text, sent);
        assertEquals(Map.of("A", new Detected("lazienka", 0.95)), r.answers());
    }

    @Test
    void geminiParseReportsNonJsonAndEmptyAsFailure() {
        Map<String, List<String>> sent = Map.of("A", List.of("A"));
        assertEquals(RoomTypeDetector.INVALID_JSON, GeminiRoomTypeDetector.parse("not json", sent).failure());
        assertEquals(RoomTypeDetector.INVALID_JSON, GeminiRoomTypeDetector.parse("{\"a\":1}", sent).failure());
        assertEquals(RoomTypeDetector.EMPTY_ANSWER, GeminiRoomTypeDetector.parse(" ", sent).failure());
    }

    @Test
    void geminiTruncatesLongNames() {
        assertEquals(RoomTypeDetector.MAX_NAME_LENGTH, GeminiRoomTypeDetector.truncate("a".repeat(500)).length());
    }
}
