package com.foremen.service.clientpayment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.foremen.dao.model.VatRateEntity;

/** FOR-06-14 (Requirement 2.4): project VAT, else the 8% rate. */
class ProjectVatDefaultResolverTest {

    private static VatRateEntity rate(String value) {
        VatRateEntity v = new VatRateEntity();
        v.setRate(new BigDecimal(value));
        return v;
    }

    @Test
    void projectVatWinsOverFallback() {
        VatRateEntity project = rate("23.00");
        assertThat(ProjectVatDefaultResolver.choose(project, List.of(rate("8.00")))).isSameAs(project);
    }

    @Test
    void fallsBackToFirstEightPercentRateWhenProjectHasNone() {
        VatRateEntity first = rate("8.00");
        assertThat(ProjectVatDefaultResolver.choose(null, List.of(first, rate("8.00")))).isSameAs(first);
    }

    @Test
    void returnsNullWhenNeitherExists() {
        assertThat(ProjectVatDefaultResolver.choose(null, List.of())).isNull();
        assertThat(ProjectVatDefaultResolver.choose(null, null)).isNull();
    }
}
