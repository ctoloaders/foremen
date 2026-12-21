package com.foremen.service.procurement.position;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.model.SourcingPath;
import com.foremen.service.procurement.position.PositionPriceVisibility.Audience;

/** FOR-11-08 task 4.2 (R5.3, R6.1): the catalog price of a PACKAGE position is visible to STAFF_FULL only. */
class PositionPriceVisibilityCatalogTest {

    private static final BigDecimal RETAIL = new BigDecimal("100.00");

    @Test
    @DisplayName("STAFF_FULL sees the catalog price of a PACKAGE position")
    void staffSeesCatalogPrice() {
        assertThat(PositionPriceVisibility.catalogPrice(Audience.STAFF_FULL, SourcingPath.PACKAGE, RETAIL))
                .isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("SITE and CLIENT never see it")
    void siteAndClientDoNot() {
        assertThat(PositionPriceVisibility.catalogPrice(Audience.SITE, SourcingPath.PACKAGE, RETAIL)).isNull();
        assertThat(PositionPriceVisibility.catalogPrice(Audience.CLIENT, SourcingPath.PACKAGE, RETAIL)).isNull();
        assertThat(PositionPriceVisibility.catalogPrice(null, SourcingPath.PACKAGE, RETAIL)).isNull();
    }

    @Test
    @DisplayName("only PACKAGE positions carry a catalog price row")
    void onlyPackagePositions() {
        assertThat(PositionPriceVisibility.catalogPrice(Audience.STAFF_FULL, SourcingPath.AGREED, RETAIL)).isNull();
        assertThat(PositionPriceVisibility.catalogPrice(Audience.STAFF_FULL, SourcingPath.CLIENT_OWN, RETAIL)).isNull();
    }

    @Test
    @DisplayName("the client gets no money for a PACKAGE position at any stage")
    void clientGetsNoPackageMoney() {
        PositionMoney raw = new PositionMoney(new BigDecimal("80"), new BigDecimal("85"), 1L,
                new BigDecimal("100"), 2L, new BigDecimal("7"));
        for (com.foremen.dao.model.PositionStatus s : com.foremen.dao.model.PositionStatus.values()) {
            assertThat(PositionPriceVisibility.apply(Audience.CLIENT, SourcingPath.PACKAGE, s, raw))
                    .isEqualTo(PositionMoney.NONE);
        }
    }
}
