package com.medstore;

import com.medstore.model.BillItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for BillItem calculation logic (no DB required).
 */
class BillingServiceTest {

    private BillItem item;

    @BeforeEach
    void setUp() {
        item = new BillItem();
        item.setMedicineName("Paracetamol 500mg");
        item.setMedicineId(1L);
    }

    @Test
    void testLineTotal_noDiscountNoTax() {
        item.setQuantity(new BigDecimal("10"));
        item.setUnitPrice(new BigDecimal("5.00"));
        item.setDiscountPercent(BigDecimal.ZERO);
        item.setTaxPercent(BigDecimal.ZERO);
        item.recalculate();

        assertEquals(new BigDecimal("50.00"), item.getLineTotal());
    }

    @Test
    void testLineTotal_withDiscount() {
        item.setQuantity(new BigDecimal("10"));
        item.setUnitPrice(new BigDecimal("10.00"));
        item.setDiscountPercent(new BigDecimal("10"));  // 10% off 100 = 90
        item.setTaxPercent(BigDecimal.ZERO);
        item.recalculate();

        assertEquals(new BigDecimal("90.00"), item.getLineTotal());
    }

    @Test
    void testLineTotal_withTax() {
        item.setQuantity(new BigDecimal("2"));
        item.setUnitPrice(new BigDecimal("100.00"));
        item.setDiscountPercent(BigDecimal.ZERO);
        item.setTaxPercent(new BigDecimal("18"));   // 18% GST on 200 = 36
        item.recalculate();

        assertEquals(new BigDecimal("236.00"), item.getLineTotal());
    }

    @Test
    void testLineTotal_discountThenTax() {
        // qty=1, price=200, disc=10% → after disc = 180, tax 18% on 180 = 32.40, total = 212.40
        item.setQuantity(BigDecimal.ONE);
        item.setUnitPrice(new BigDecimal("200.00"));
        item.setDiscountPercent(new BigDecimal("10"));
        item.setTaxPercent(new BigDecimal("18"));
        item.recalculate();

        assertEquals(new BigDecimal("212.40"), item.getLineTotal());
    }

    @Test
    void testRecalculate_nullDiscountAndTaxDefaultsToZero() {
        item.setQuantity(new BigDecimal("5"));
        item.setUnitPrice(new BigDecimal("20.00"));
        item.setDiscountPercent(null);
        item.setTaxPercent(null);
        item.recalculate();

        assertEquals(new BigDecimal("100.00"), item.getLineTotal());
    }

    @Test
    void testRecalculate_noOpWhenQuantityNull() {
        item.setQuantity(null);
        item.setUnitPrice(new BigDecimal("10.00"));
        // Should not throw
        assertDoesNotThrow(() -> item.recalculate());
    }
}
