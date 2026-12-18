package com.medstore.model;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for BillItem.recalculate() — the core line-total computation
 * for every sale transaction.
 *
 * Formula: lineTotal = (qty × unitPrice) − discount + tax
 *   discountAmt = gross × disc%/100
 *   taxAmt      = (gross − discountAmt) × tax%/100
 */
@DisplayName("BillItem — recalculate() line-total")
class BillItemTest {

    private BillItem item;

    @BeforeEach
    void setUp() {
        item = new BillItem();
        item.setMedicineName("PANADOL 500MG");
        item.setMedicineId(1L);
    }

    // ── Basic calculations ────────────────────────────────────────────────────

    @Test @DisplayName("no discount, no tax → lineTotal = qty × unitPrice")
    void recalculate_noDiscNoTax() {
        item.setQuantity(new BigDecimal("5"));
        item.setUnitPrice(new BigDecimal("100.00"));
        item.setDiscountPercent(BigDecimal.ZERO);
        item.setTaxPercent(BigDecimal.ZERO);
        item.recalculate();
        assertEquals(new BigDecimal("500.00"), item.getLineTotal());
    }

    @Test @DisplayName("10% discount only → 5 × 100 − 50 = 450.00")
    void recalculate_discountOnly() {
        item.setQuantity(new BigDecimal("5"));
        item.setUnitPrice(new BigDecimal("100.00"));
        item.setDiscountPercent(new BigDecimal("10"));
        item.setTaxPercent(BigDecimal.ZERO);
        item.recalculate();
        assertEquals(new BigDecimal("450.00"), item.getLineTotal());
    }

    @Test @DisplayName("18% GST only → 1 × 200 + 36 = 236.00")
    void recalculate_taxOnly() {
        item.setQuantity(BigDecimal.ONE);
        item.setUnitPrice(new BigDecimal("200.00"));
        item.setDiscountPercent(BigDecimal.ZERO);
        item.setTaxPercent(new BigDecimal("18"));
        item.recalculate();
        assertEquals(new BigDecimal("236.00"), item.getLineTotal());
    }

    @Test @DisplayName("10% discount then 18% tax: 1×200 → disc=20 → 180 → tax=32.40 → 212.40")
    void recalculate_discountThenTax() {
        item.setQuantity(BigDecimal.ONE);
        item.setUnitPrice(new BigDecimal("200.00"));
        item.setDiscountPercent(new BigDecimal("10"));
        item.setTaxPercent(new BigDecimal("18"));
        item.recalculate();
        assertEquals(new BigDecimal("212.40"), item.getLineTotal());
    }

    @Test @DisplayName("null discount treated as zero")
    void recalculate_nullDiscountAsZero() {
        item.setQuantity(new BigDecimal("3"));
        item.setUnitPrice(new BigDecimal("100.00"));
        item.setDiscountPercent(null);
        item.setTaxPercent(BigDecimal.ZERO);
        item.recalculate();
        assertEquals(new BigDecimal("300.00"), item.getLineTotal());
    }

    @Test @DisplayName("null tax treated as zero")
    void recalculate_nullTaxAsZero() {
        item.setQuantity(new BigDecimal("2"));
        item.setUnitPrice(new BigDecimal("150.00"));
        item.setDiscountPercent(BigDecimal.ZERO);
        item.setTaxPercent(null);
        item.recalculate();
        assertEquals(new BigDecimal("300.00"), item.getLineTotal());
    }

    @Test @DisplayName("null quantity → recalculate is no-op, lineTotal stays null")
    void recalculate_nullQtyIsNoOp() {
        item.setQuantity(null);
        item.setUnitPrice(new BigDecimal("100.00"));
        item.recalculate();               // must not throw
        assertNull(item.getLineTotal());  // unchanged
    }

    @Test @DisplayName("null unit price → recalculate is no-op, lineTotal stays null")
    void recalculate_nullPriceIsNoOp() {
        item.setQuantity(new BigDecimal("5"));
        item.setUnitPrice(null);
        item.recalculate();
        assertNull(item.getLineTotal());
    }

    @Test @DisplayName("lineTotal always has scale 2 (rounded HALF_UP)")
    void recalculate_resultScaleIsTwo() {
        // 3 × 33.33 = 99.99
        item.setQuantity(new BigDecimal("3"));
        item.setUnitPrice(new BigDecimal("33.33"));
        item.setDiscountPercent(BigDecimal.ZERO);
        item.setTaxPercent(BigDecimal.ZERO);
        item.recalculate();
        assertEquals(2, item.getLineTotal().scale(), "lineTotal must be rounded to 2 decimal places");
    }

    @Test @DisplayName("fractional discount rounding: 1 × 99.99 @ 5% disc → 94.99")
    void recalculate_fractionalDiscountRounded() {
        // gross=99.99, disc=5%=5.00, after=94.99
        item.setQuantity(BigDecimal.ONE);
        item.setUnitPrice(new BigDecimal("99.99"));
        item.setDiscountPercent(new BigDecimal("5"));
        item.setTaxPercent(BigDecimal.ZERO);
        item.recalculate();
        assertEquals(new BigDecimal("94.99"), item.getLineTotal());
    }

    // ── Parametrized real-sale scenarios ──────────────────────────────────────

    @ParameterizedTest(name = "qty={0} price={1} disc={2}% tax={3}% → total={4}")
    @CsvSource({
        "1,  100.00,  0,   0,  100.00",   // plain sale
        "2,   50.00, 10,   0,   90.00",   // 10% disc on 2 × 50
        "1,  200.00,  0,  18,  236.00",   // 18% GST only
        "3,   82.05,  0,   0,  246.15",   // PANADOL DROPS real price
        "10, 323.00,  0,   0, 3230.00",   // CYROCIN 10 strips
        "1,  545.05,  5,   0,  517.80",   // 5% disc
        "2,  100.00, 10,  18,  212.40",   // disc then tax, × 2
    })
    @DisplayName("recalculate — parametrized real scenarios")
    void recalculate_parametrized(String qty, String price, String disc, String tax, String expected) {
        item.setQuantity(new BigDecimal(qty));
        item.setUnitPrice(new BigDecimal(price));
        item.setDiscountPercent(new BigDecimal(disc));
        item.setTaxPercent(new BigDecimal(tax));
        item.recalculate();
        assertEquals(new BigDecimal(expected), item.getLineTotal(),
                "qty=" + qty + " price=" + price + " disc=" + disc + "% tax=" + tax + "%");
    }

    // ── Multiple recalculate calls ────────────────────────────────────────────

    @Test @DisplayName("recalculate is idempotent — same result on second call")
    void recalculate_idempotent() {
        item.setQuantity(new BigDecimal("4"));
        item.setUnitPrice(new BigDecimal("75.00"));
        item.setDiscountPercent(new BigDecimal("10"));
        item.setTaxPercent(BigDecimal.ZERO);
        item.recalculate();
        BigDecimal first = item.getLineTotal();
        item.recalculate();
        assertEquals(first, item.getLineTotal(), "Second recalculate must give the same result");
    }

    @Test @DisplayName("changing quantity after recalculate and calling again updates lineTotal")
    void recalculate_updatesOnQtyChange() {
        item.setUnitPrice(new BigDecimal("100.00"));
        item.setDiscountPercent(BigDecimal.ZERO);
        item.setTaxPercent(BigDecimal.ZERO);

        item.setQuantity(new BigDecimal("2"));
        item.recalculate();
        assertEquals(new BigDecimal("200.00"), item.getLineTotal());

        item.setQuantity(new BigDecimal("5"));
        item.recalculate();
        assertEquals(new BigDecimal("500.00"), item.getLineTotal());
    }
}
