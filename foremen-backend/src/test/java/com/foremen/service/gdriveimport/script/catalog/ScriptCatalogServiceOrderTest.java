package com.foremen.service.gdriveimport.script.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.service.gdriveimport.script.catalog.ScriptCatalogService.Candidate;

/**
 * FOR-05-04c task 2.1 - the pure ordering of design A4.
 *
 * <p>Validates: Requirements 2.1, 2.2
 */
class ScriptCatalogServiceOrderTest {

    private static Candidate c(long id, int no, int ok, ScriptVersionStatus st) {
        return new Candidate(id, no, ok, st);
    }

    @Test
    void ordersBySuccessCountDescThenVersionAsc() {
        var list = List.of(c(1, 1, 2, ScriptVersionStatus.ACTIVE), c(2, 2, 5, ScriptVersionStatus.ACTIVE),
                c(3, 3, 2, ScriptVersionStatus.ACTIVE));
        assertThat(ScriptCatalogService.order(list, null)).extracting(Candidate::id).containsExactly(2L, 1L, 3L);
    }

    @Test
    void lastSuccessfulActiveVersionGoesFirst() {
        var list = List.of(c(1, 1, 9, ScriptVersionStatus.ACTIVE), c(2, 2, 1, ScriptVersionStatus.ACTIVE));
        assertThat(ScriptCatalogService.order(list, 2L)).extracting(Candidate::id).containsExactly(2L, 1L);
    }

    @Test
    void inactiveAndFailedAreExcludedEvenWhenLastSuccessful() {
        var list = List.of(c(1, 1, 1, ScriptVersionStatus.ACTIVE), c(2, 2, 9, ScriptVersionStatus.INACTIVE),
                c(3, 3, 9, ScriptVersionStatus.FAILED));
        assertThat(ScriptCatalogService.order(list, 2L)).extracting(Candidate::id).containsExactly(1L);
    }
}
