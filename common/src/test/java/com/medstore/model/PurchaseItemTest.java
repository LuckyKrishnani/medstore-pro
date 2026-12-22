package com.medstore.model;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for PurchaseItem calculated fields.
 * No database or JavaFX required.
 */
@DisplayName("PurchaseItem — calculated fields")
class PurchaseItemTest {

    private PurchaseItem item;

    @BeforeEach
    void setUp() {
        item = new PurchaseItem();
        item.setMedicineName("CYROCIN TABLETS 500MG");
        item.setMedicineId(101L);
        item.setBatchNumber("25999");
        item.setExpiryDate(LocalDate.of(2028, 11, 30));
    }

    // ── getTotalReceivedQty ────────────────────────────────────────────────────

    @Test @DisplayName("totalReceivedQty = qty + bonus")
    void totalReceivedQty_sumOfQtyAndBonus() {
        item.setQuantity(new BigDecimal("10"));
        item.setBonusQuantity(new BigDecimal("2"));
        assertEquals(new BigDecimal("12"), item.getTotalReceivedQty());
    }

    @Test @DisplayName("totalReceivedQty — null bonus treated as zero")
    void totalReceivedQty_nullBonusIsZero() {
        item.setQuantity(new BigDecimal("5"));
        item.setBonusQuantity(null);
        assertEquals(new BigDecimal("5"), item.getTotalReceivedQty());
    }

    @Test @DisplayName("totalReceivedQty — null qty treated as zero")
    void totalReceivedQty_nullQtyIsZero() {
        item.setQuantity(null);
        item.setBonusQuantity(new BigDecimal("3"));
        assertEquals(new BigDecimal("3"), item.getTotalReceivedQty());
    }

    @Test @DisplayName("totalReceivedQty — both null returns zero")
    void totalReceivedQty_bothNullReturnsZero() {
        item.setQuantity(null);
        item.setBonusQuantity(null);
        assertEquals(BigDecimal.ZERO, item.getTotalReceivedQty());
    }

    // ── getUnitPrice ──────────────────────────────────────────────────────────

    @Test @DisplayName("unitPrice = purchasePrice / packSize")
    void unitPrice_dividedByPackSize() {
        item.setPurchasePrice(new BigDecimal("323.00"));
        item.setPackSize(10);
        assertEquals(new BigDecimal("32.3000"), item.getUnitPrice());
    }

    @Test @DisplayName("unitPrice — packSize zero returns zero (no divide by zero)")
    void unitPrice_packSizeZeroReturnsZero() {
        item.setPurchasePrice(new BigDecimal("323.00"));
        item.setPackSize(0);
        assertEquals(BigDecimal.ZERO, item.getUnitPrice());
    }

    @Test @DisplayName("unitPrice — null price returns zero")
    void unitPrice_nullPriceReturnsZero() {
        item.setPurchasePrice(null);
        item.setPackSize(10);
        assertEquals(BigDecimal.ZERO, item.getUnitPrice());
    }

    // ── getTotalPacks ─────────────────────────────────────────────────────────

    @Test @DisplayName("totalPacks = qty + bonusQty")
    void totalPacks_qtyPlusBonus() {
        item.setQuantity(new BigDecimal("30"));
        item.setBonusQuantity(new BigDecimal("3"));
        assertEquals(new BigDecimal("33"), item.getTotalPacks());
    }

    // ── getTotalUnits ─────────────────────────────────────────────────────────

    @Test @DisplayName("totalUnits = (qty + bonus) × packSize")
    void totalUnits_packsTimesPackSize() {
        item.setQuantity(new BigDecimal("10"));
        item.setBonusQuantity(new BigDecimal("2"));
        item.setPackSize(14);    // 14 tablets per strip
        // (10+2) × 14 = 168
        assertEquals(new BigDecimal("168"), item.getTotalUnits());
    }

    @Test @DisplayName("totalUnits — packSize 0 uses minimum 1")
    void totalUnits_packSizeZeroUsesOne() {
        item.setQuantity(new BigDecimal("5"));
        item.setBonusQuantity(BigDecimal.ZERO);
        item.setPackSize(0);
        assertEquals(new BigDecimal("5"), item.getTotalUnits());
    }

    // ── getTpAmount ───────────────────────────────────────────────────────────

    @Test @DisplayName("tpAmount = qty × purchasePrice (gross, before disc/tax)")
    void tpAmount_qtyTimesPrice() {
        item.setQuantity(new BigDecimal("10"));
        item.setPurchasePrice(new BigDecimal("323.00"));
        assertEquals(new BigDecimal("3230.00"), item.getTpAmount());
    }

    @Test @DisplayName("tpAmount — null qty treated as zero")
    void tpAmount_nullQtyIsZero() {
        item.setQuantity(null);
        item.setPurchasePrice(new BigDecimal("100.00"));
        assertEquals(new BigDecimal("0.00"), item.getTpAmount());
    }

    // ── getNetAmount ──────────────────────────────────────────────────────────

    @Test @DisplayName("netAmount — no discount, no tax = tpAmount")
    void netAmount_noDiscNoTax() {
        item.setQuantity(new BigDecimal("10"));
        item.setPurchasePrice(new BigDecimal("323.00"));
        item.setDiscountPercent(BigDecimal.ZERO);
        item.setTaxPercent(BigDecimal.ZERO);
        assertEquals(new BigDecimal("3230.00"), item.getNetAmount());
    }

    @Test @DisplayName("netAmount — 10% discount applied correctly")
    void netAmount_discountOnly() {
        item.setQuantity(new BigDecimal("10"));
        item.setPurchasePrice(new BigDecimal("100.00"));
        item.setDiscountPercent(new BigDecimal("10"));
        item.setTaxPercent(BigDecimal.ZERO);
        // 1000 - 100 = 900
        assertEquals(new BigDecimal("900.00"), item.getNetAmount());
    }

    @Test @DisplayName("netAmount — 18% GST applied on amount after discount")
    void netAmount_taxOnDiscountedAmount() {
        item.setQuantity(BigDecimal.ONE);
        item.setPurchasePrice(new BigDecimal("200.00"));
        item.setDiscountPercent(new BigDecimal("10"));   // 200 - 20 = 180
        item.setTaxPercent(new BigDecimal("18"));        // 180 × 18% = 32.40 → 212.40
        assertEquals(new BigDecimal("212.40"), item.getNetAmount());
    }

    @Test @DisplayName("netAmount — null discount and tax defaults to zero")
    void netAmount_nullDiscountAndTaxAreZero() {
        item.setQuantity(new BigDecimal("5"));
        item.setPurchasePrice(new BigDecimal("200.00"));
        item.setDiscountPercent(null);
        item.setTaxPercent(null);
        assertEquals(new BigDecimal("1000.00"), item.getNetAmount());
    }

    @ParameterizedTest(name = "qty={0} price={1} disc={2}% tax={3}% → net={4}")
    @CsvSource({
        "10, 100.00,  0,   0,  1000.00",   // no adjustments
        "10, 100.00, 10,   0,   900.00",   // 10% disc only
        " 2, 100.00,  0,  18,   236.00",   // 18% GST only
        " 1, 200.00, 10,  18,   212.40",   // disc then tax
        " 5,  82.05,  0,   0,   410.25",   // PANADOL DROPS real TP
        " 3, 318.87,  0,   0,   956.61",   // LINJARDY-M real TP
    })
    @DisplayName("netAmount — parametrized real-bill scenarios")
    void netAmount_parametrized(String qty, String price, String disc, String tax, String expected) {
        item.setQuantity(new BigDecimal(qty));
        item.setPurchasePrice(new BigDecimal(price));
        item.setDiscountPercent(new BigDecimal(disc));
        item.setTaxPercent(new BigDecimal(tax));
        assertEquals(new BigDecimal(expected), item.getNetAmount());
    }

    // ── Sales Tax + Further Tax ───────────────────────────────────────────────

    @Test @DisplayName("netAmount — Sales Tax % and Further Tax % both on the value after discount")
    void netAmount_salesAndFurtherTaxPercent() {
        item.setQuantity(BigDecimal.ONE);
        item.setPurchasePrice(new BigDecimal("200.00"));
        item.setDiscountPercent(new BigDecimal("10"));        // 180
        item.setTaxPercent(new BigDecimal("18"));             // 32.40
        item.setFurtherTaxPercent(new BigDecimal("4"));       // 7.20
        assertEquals(new BigDecimal("32.40"), item.getSalesTax());
        assertEquals(new BigDecimal("7.20"), item.getFurtherTax());
        assertEquals(new BigDecimal("219.60"), item.getNetAmount());
    }

    @Test @DisplayName("netAmount — a tax typed as an amount is used as it is, not the rounded %")
    void netAmount_taxAmountsWin() {
        item.setQuantity(new BigDecimal("3"));
        item.setPurchasePrice(new BigDecimal("100.00"));      // 300
        item.setTaxPercent(new BigDecimal("16.67"));          // shown %, from 50.00 typed
        item.setSalesTaxAmount(new BigDecimal("50.00"));
        item.setFurtherTaxAmount(new BigDecimal("9.99"));
        assertEquals(new BigDecimal("50.00"), item.getSalesTax());
        assertEquals(new BigDecimal("9.99"), item.getFurtherTax());
        assertEquals(new BigDecimal("359.99"), item.getNetAmount());
    }
}
