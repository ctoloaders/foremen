package com.foremen.service.gdriveimport.roomtype;

import com.foremen.service.gdriveimport.roomtype.RoomTypeAssigner.Assigned;
import com.foremen.service.gdriveimport.roomtype.RoomTypeAssigner.Method;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class RoomTypeAssignerTest {

    private static final List<CatalogueEntry> CAT = List.of(
            new CatalogueEntry(1L, "pokoj", "Комната", "Pokój"),
            new CatalogueEntry(2L, "sypialnia", "Спальня", "Sypialnia"),
            new CatalogueEntry(3L, "lazienka", "Ванная", "Łazienka"),
            new CatalogueEntry(4L, "kuchnia", "Кухня", "Kuchnia"));

    private static Assigned one(String name, Map<String, Detected> answer) {
        return RoomTypeAssigner.assign(List.of(name), CAT, answer, 0.7).get(name);
    }

    @Test
    void exactMatchWinsOverDetector() {
        Assigned a = one("Kuchnia", Map.of("Kuchnia", new Detected("lazienka", 1.0)));
        assertThat(a.method()).isEqualTo(Method.EXACT);
        assertThat(a.code()).isEqualTo("kuchnia");
    }

    @Test
    void exactMatchIgnoresTrailingCounter() {
        assertThat(one("Sypialnia 2", Map.of()).method()).isEqualTo(Method.EXACT);
    }

    @Test
    void validDetectorAnswerIsUsed() {
        Assigned a = one("Alkowa", Map.of("Alkowa", new Detected("sypialnia", 0.9)));
        assertThat(a.method()).isEqualTo(Method.AI);
        assertThat(a.roomTypeId()).isEqualTo(2L);
        assertThat(a.confidence()).isEqualTo(0.9);
    }

    @Test
    void unknownCodeOrLowConfidenceIsIgnored() {
        assertThat(one("Alkowa", Map.of("Alkowa", new Detected("garage", 0.99))).method()).isEqualTo(Method.UNKNOWN);
        assertThat(one("Alkowa", Map.of("Alkowa", new Detected("sypialnia", 0.5))).method())
                .isEqualTo(Method.UNKNOWN);
    }

    @Test
    void ruleFallbackAndNeutralType() {
        Assigned rule = one("Sypialnia główna", Map.of());
        assertThat(rule.method()).isEqualTo(Method.RULE);
        assertThat(rule.code()).isEqualTo("sypialnia");
        Assigned unknown = one("Xyzzy", Map.of());
        assertThat(unknown.method()).isEqualTo(Method.UNKNOWN);
        assertThat(unknown.code()).isEqualTo("pokoj");
    }

    @Test
    void matcherRequiresMargin() {
        List<CatalogueEntry> twins = List.of(new CatalogueEntry(1L, "a", "Sypialnia", "Sypialnia"),
                new CatalogueEntry(2L, "b", "Sypialnia", "Sypialnia"));
        assertThat(RoomTypeNameMatcher.match("Sypialnia główna", twins)).isEqualTo(Optional.empty());
    }
}
