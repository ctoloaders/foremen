package com.foremen.service.procurement;

import static com.foremen.service.procurement.PurchaseLineSelectability.INVOICED;
import static com.foremen.service.procurement.PurchaseLineSelectability.NO_PRICE;
import static com.foremen.service.procurement.PurchaseLineSelectability.PACKAGE;
import static com.foremen.service.procurement.PurchaseLineSelectability.SELECTABLE;
import static com.foremen.service.procurement.PurchaseLineSelectability.evaluate;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** FOR-06-14 (R1.2, R1.3, R1.7, R3.9): selectability of a purchase line. */
class PurchaseLineSelectabilityTest {

    private static final BigDecimal PRICE = new BigDecimal("10.00");

    @Test
    void lineWithProformaIsInvoicedEvenWhenPackage() {
        assertEquals(INVOICED, evaluate(5L, 7L, 7L, PRICE, PRICE));
    }

    @Test
    void lineMatchedToPackageMaterialIsPackage() {
        assertEquals(PACKAGE, evaluate(null, 7L, 7L, PRICE, null));
    }

    @Test
    void unmatchedLineIsSelectableWhenPackageMaterialExists() {
        assertEquals(SELECTABLE, evaluate(null, null, 7L, null, PRICE));
    }

    @Test
    void lineMatchedToOtherMaterialIsSelectable() {
        assertEquals(SELECTABLE, evaluate(null, 8L, 7L, PRICE, null));
    }

    @Test
    void everyLineIsSelectableWhenNoPackageMaterialExists() {
        assertEquals(SELECTABLE, evaluate(null, 7L, null, PRICE, PRICE));
    }

    @Test
    void lineWithoutAnyPriceHasNoPrice() {
        assertEquals(NO_PRICE, evaluate(null, null, null, null, null));
    }
}
