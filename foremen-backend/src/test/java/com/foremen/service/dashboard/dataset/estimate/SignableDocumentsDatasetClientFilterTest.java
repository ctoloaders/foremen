package com.foremen.service.dashboard.dataset.estimate;

import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.model.DocumentStatus;
import com.foremen.service.dashboard.query.QueryContext;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** FOR-05-08 Round 11 item 2: dashboards never show a CLIENT a draft or a voided document. */
class SignableDocumentsDatasetClientFilterTest {

    private final SignableDocumentsDataset dataset = new SignableDocumentsDataset();

    @Test
    @DisplayName("CLIENT: status restricted to PENDING_SIGNATURES and SIGNED")
    @SuppressWarnings("unchecked")
    void clientGetsStatusPredicate() {
        Root<Object> root = mock(Root.class);
        Path<Object> status = mock(Path.class);
        Predicate predicate = mock(Predicate.class);
        when(root.get("status")).thenReturn(status);
        when(status.in(any(Object[].class))).thenReturn(predicate);

        Predicate result = dataset.extraPredicate(ctx("CLIENT"), mock(CriteriaBuilder.class), root);

        assertThat(result).isSameAs(predicate);
        verify(status).in(DocumentStatus.PENDING_SIGNATURES, DocumentStatus.SIGNED);
    }

    @Test
    @DisplayName("other roles: no extra predicate")
    void otherRolesUnfiltered() {
        for (String role : new String[] {"ADMIN", "MANAGER", "FOREMAN"}) {
            assertThat(dataset.extraPredicate(ctx(role), mock(CriteriaBuilder.class), mock(Root.class))).isNull();
        }
    }

    private static QueryContext ctx(String role) {
        return new QueryContext(1L, role, Set.of(1L), "ADMIN".equals(role), null, null, null, "pl");
    }
}
