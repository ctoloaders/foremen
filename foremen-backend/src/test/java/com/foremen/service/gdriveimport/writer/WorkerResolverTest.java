package com.foremen.service.gdriveimport.writer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.service.gdriveimport.writer.WorkerResolver.Candidate;
import com.foremen.service.gdriveimport.writer.WorkerResolver.Kind;

/**
 * FOR-05-04b task 4.6 - the worker name rules: normalization, transliteration, either name order,
 * matched / ambiguous / none, and the generic-name flag.
 *
 * <p>Validates: Requirements 8.2, 8.3
 */
class WorkerResolverTest {

    @Test
    void keyTrimsCollapsesSpacesAndIgnoresCase() {
        assertThat(WorkerResolver.key("  Дима  ")).isEqualTo(WorkerResolver.key("дима"));
        assertThat(WorkerResolver.key("Женя   электрик")).isEqualTo(WorkerResolver.key("женя электрик"));
        assertThat(WorkerResolver.key("   ")).isEmpty();
        assertThat(WorkerResolver.key(null)).isEmpty();
    }

    @Test
    void cyrillicAndLatinSpellingsGiveOneKey() {
        assertThat(WorkerResolver.key("Дмитрий Бурлаков")).isEqualTo(WorkerResolver.key("Dmitrij Burlakov"));
        assertThat(WorkerResolver.key("Дмитрий Бурлаков")).isEqualTo(WorkerResolver.key("Dmitriy Burlakov"));
        assertThat(WorkerResolver.key("Володя")).isEqualTo(WorkerResolver.key("Volodya"));
        assertThat(WorkerResolver.key("Łukasz")).isEqualTo(WorkerResolver.key("Lukasz"));
    }

    @Test
    void firstAndLastNameInEitherOrder() {
        assertThat(WorkerResolver.key("Виталя Вощило")).isEqualTo(WorkerResolver.key("Вощило Виталя"));
    }

    @Test
    void numericSuffixIsPartOfTheName() {
        assertThat(WorkerResolver.key("Леша 2")).isNotEqualTo(WorkerResolver.key("Леша"));
    }

    @Test
    void oneMatchIsMatched() {
        var r = WorkerResolver.resolve("Бурлаков Дмитрий",
                List.of(new Candidate(1L, "Dmitry Burlakov"), new Candidate(2L, "Олег")));
        assertThat(r.kind()).isEqualTo(Kind.MATCHED);
        assertThat(r.userId()).isEqualTo(1L);
    }

    @Test
    void severalMatchesAreAmbiguousAndNameNoUser() {
        var r = WorkerResolver.resolve("Олег", List.of(new Candidate(1L, "олег"), new Candidate(2L, "Oleg"),
                new Candidate(3L, "Руслан")));
        assertThat(r.kind()).isEqualTo(Kind.AMBIGUOUS);
        assertThat(r.userIds()).containsExactly(1L, 2L);
        assertThat(r.userId()).isNull();
    }

    @Test
    void noMatchIsNone() {
        assertThat(WorkerResolver.resolve("Павло", List.of(new Candidate(1L, "Олег"))).kind()).isEqualTo(Kind.NONE);
        assertThat(WorkerResolver.resolve("  ", List.of(new Candidate(1L, "  "))).kind()).isEqualTo(Kind.NONE);
        assertThat(WorkerResolver.resolve("Павло", List.of()).kind()).isEqualTo(Kind.NONE);
    }

    @Test
    void sameUserListedTwiceIsNotAmbiguous() {
        var r = WorkerResolver.resolve("Олег", List.of(new Candidate(1L, "Олег"), new Candidate(1L, "Oleg")));
        assertThat(r.kind()).isEqualTo(Kind.MATCHED);
    }

    @Test
    void genericNamesAreTradeWordsOnly() {
        assertThat(WorkerResolver.isGenericName("Разнорабочие")).isTrue();
        assertThat(WorkerResolver.isGenericName("маляр")).isTrue();
        assertThat(WorkerResolver.isGenericName("Маляр разнорабочий")).isTrue();
        assertThat(WorkerResolver.isGenericName("Разнорабочие 2")).isTrue();
        assertThat(WorkerResolver.isGenericName("Женя электрик")).isFalse();
        assertThat(WorkerResolver.isGenericName("Леша разнорабочий")).isFalse();
        assertThat(WorkerResolver.isGenericName("Дима")).isFalse();
        assertThat(WorkerResolver.isGenericName("  ")).isFalse();
        assertThat(WorkerResolver.isGenericName(null)).isFalse();
    }
}
