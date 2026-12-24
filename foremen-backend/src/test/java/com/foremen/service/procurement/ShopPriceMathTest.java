package com.foremen.service.procurement;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.VatRateEntity;

/** FOR-11-00 bug-report Round 2 #1: the shop gross -> purchase net -> client gross model and the project VAT default. */
class ShopPriceMathTest {

    private static VatRateEntity rate(long id, String percent, boolean active) {
        VatRateEntity r = new VatRateEntity();
        r.setId(id);
        r.setRate(new BigDecimal(percent));
        r.setActive(active);
        return r;
    }

    @Test
    @DisplayName("499,95 gross -> 406,46 net -> 438,98 for the client at 8 %")
    void worksTheReportedExample() {
        BigDecimal net = ShopPriceMath.netFromShopGross(new BigDecimal("499.95"));
        assertThat(net).isEqualByComparingTo("406.46");
        assertThat(ShopPriceMath.grossFromNet(net, new BigDecimal("8"))).isEqualByComparingTo("438.98");
        assertThat(ShopPriceMath.clientGrossFromShopGross(new BigDecimal("499.95"), new BigDecimal("8")))
                .isEqualByComparingTo("438.98");
    }

    @Test
    @DisplayName("129,99 typed gross shows net 105,68 and gross 114,13 at 8 % (each step rounded)")
    void secondExample() {
        BigDecimal net = ShopPriceMath.netFromShopGross(new BigDecimal("129.99"));
        assertThat(net).isEqualByComparingTo("105.68");
        assertThat(ShopPriceMath.grossFromNet(net, new BigDecimal("8"))).isEqualByComparingTo("114.13");
    }

    @Test
    @DisplayName("the sale VAT of the position is used as given: 5 % and 23 % work like 8 %")
    void otherSaleVat() {
        assertThat(ShopPriceMath.clientGrossFromShopGross(new BigDecimal("123.00"), new BigDecimal("5")))
                .isEqualByComparingTo("105.00");
        assertThat(ShopPriceMath.clientGrossFromShopGross(new BigDecimal("123.00"), new BigDecimal("23")))
                .isEqualByComparingTo("123.00");
    }

    @Test
    @DisplayName("net -> shop gross -> net round trips within one grosz; nulls stay null")
    void roundTripAndNulls() {
        for (int cents = 1; cents <= 200_000; cents += 7919) {
            BigDecimal gross = BigDecimal.valueOf(cents, 2);
            BigDecimal back = ShopPriceMath.shopGrossFromNet(ShopPriceMath.netFromShopGross(gross));
            assertThat(back.subtract(gross).abs()).isLessThanOrEqualTo(new BigDecimal("0.01"));
        }
        assertThat(ShopPriceMath.netFromShopGross(null)).isNull();
        assertThat(ShopPriceMath.grossFromNet(null, BigDecimal.TEN)).isNull();
        assertThat(ShopPriceMath.grossFromNet(new BigDecimal("10"), null)).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("the project VAT is the default sale VAT; without one the dictionary 8 % applies")
    void projectVatDefault() {
        ProjectEntity withVat = new ProjectEntity();
        withVat.setVatRate(rate(7, "5", true));
        assertThat(ProjectVatDefaults.saleVat(withVat)).isEqualByComparingTo("5");
        assertThat(ProjectVatDefaults.saleVatRate(withVat, List.of(rate(1, "8", true))).getId()).isEqualTo(7L);

        ProjectEntity without = new ProjectEntity();
        assertThat(ProjectVatDefaults.saleVat(without)).isEqualByComparingTo("8");
        assertThat(ProjectVatDefaults.saleVatRate(without, List.of(rate(2, "8", false), rate(3, "8", true))).getId())
                .isEqualTo(3L);
        assertThat(ProjectVatDefaults.saleVatRate(without, List.of(rate(4, "23", true)))).isNull();
    }
}
