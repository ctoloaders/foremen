package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.writer.WorkMatcher.CatalogWork;
import com.foremen.service.gdriveimport.writer.WorkMatcher.Method;

/**
 * FOR-05-04b task 4.3 - {@link WorkMatcher}: code first, then Polish name, then Russian name, exact normalized
 * equality only.
 *
 * <p>Validates: Requirements 6.1, 6.9
 */
class WorkMatcherTest {

    private static final CatalogWork DEMOLITION = new CatalogWork(1L, "1.08",
            "Wyburzenie posadzki cementowej z wywozem", "Разбитие и вынос стяжки");
    private static final CatalogWork TILES = new CatalogWork(2L, "1.09", "Demontaże / wyburzenie płytek",
            "Демонтаж плитки");
    private static final CatalogWork NO_CODE = new CatalogWork(3L, null, "Łączenie ścian", "Стыки стен");

    private final WorkMatcher matcher = new WorkMatcher(List.of(DEMOLITION, TILES, NO_CODE));

    @Test
    void codeWinsEvenWhenTheNamesDisagree() {
        var m = matcher.match("1.08", "Zupełnie inna nazwa", "Другое имя");
        assertThat(m).isPresent();
        assertThat(m.get().work()).isEqualTo(DEMOLITION);
        assertThat(m.get().method()).isEqualTo(Method.CODE);
    }

    @Test
    void commaCodeAndSurroundingSpacesAreNormalized() {
        assertThat(matcher.match(" 1,09 ", null, null)).get().extracting(WorkMatcher.Match::work).isEqualTo(TILES);
    }

    @Test
    void polishNameMatchesIgnoringCaseDiacriticsAndPunctuation() {
        var m = matcher.match("9.99", "DEMONTAZE  wyburzenie  PLYTEK.", null);
        assertThat(m).isPresent();
        assertThat(m.get().work()).isEqualTo(TILES);
        assertThat(m.get().method()).isEqualTo(Method.NAME_PL);
    }

    @Test
    void polishStrokedLIsFolded() {
        assertThat(matcher.match(null, "Laczenie scian", null)).get().extracting(WorkMatcher.Match::work)
                .isEqualTo(NO_CODE);
    }

    @Test
    void russianNameIsTheLastResort() {
        var m = matcher.match("9.99", "Nie ma takiej", "демонтаж  плитки");
        assertThat(m).isPresent();
        assertThat(m.get().work()).isEqualTo(TILES);
        assertThat(m.get().method()).isEqualTo(Method.NAME_RU);
    }

    @Test
    void nothingMatchesWithoutExactEquality() {
        assertThat(matcher.match("9.99", "Demontaże płytek", "Демонтаж плитки пола")).isEmpty();
        assertThat(matcher.match(null, null, null)).isEmpty();
        assertThat(matcher.match("", " ", "")).isEmpty();
    }

    @Test
    void aNameSharedByTwoWorksNeverMatches() {
        var a = new CatalogWork(10L, "5.01", "Malowanie", "Покраска");
        var b = new CatalogWork(11L, "5.02", "Malowanie", "Покраска стен");
        var m = new WorkMatcher(List.of(a, b));
        assertThat(m.match(null, "Malowanie", null)).isEmpty();
        assertThat(m.match("5.02", "Malowanie", null)).get().extracting(WorkMatcher.Match::work).isEqualTo(b);
        assertThat(m.match(null, null, "Покраска стен")).get().extracting(WorkMatcher.Match::work).isEqualTo(b);
    }
}
