package com.medstore.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** Batch number / expiry rules from the batch & expiry design. */
class BatchRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);

    @Test
    @DisplayName("BT-13 ' b 12 ' and 'B12' are the same batch")
    void normalise() {
        assertEquals("B12", BatchRules.normaliseBatchNo(" b 12 "));
        assertEquals("B12", BatchRules.normaliseBatchNo("B12"));
        assertEquals("", BatchRules.normaliseBatchNo(null));
    }

    @Test
    @DisplayName("BT-14 expiry typed as month/year is kept as the month's last day")
    void monthYear() {
        assertEquals(LocalDate.of(2027, 3, 31), BatchRules.parseMonthYear("03/27"));
        assertEquals(LocalDate.of(2028, 2, 29), BatchRules.parseMonthYear("2/2028"));
        assertEquals(LocalDate.of(2027, 6, 30), BatchRules.monthEnd(LocalDate.of(2027, 6, 1)));
        assertNull(BatchRules.parseMonthYear("13/27"));
        assertNull(BatchRules.parseMonthYear("2027-03-01"));
        assertEquals("03/2027", BatchRules.formatMonthYear(LocalDate.of(2027, 3, 31)));
    }

    @Test
    @DisplayName("BT-15 purchase: expiry required, past refused, under 6 months warned")
    void purchaseCheck() {
        assertEquals(BatchRules.PurchaseCheck.MISSING, BatchRules.checkPurchaseExpiry(null, TODAY));
        assertEquals(BatchRules.PurchaseCheck.PAST, BatchRules.checkPurchaseExpiry(TODAY.minusDays(1), TODAY));
        assertEquals(BatchRules.PurchaseCheck.SHORT, BatchRules.checkPurchaseExpiry(TODAY.plusMonths(5), TODAY));
        assertEquals(BatchRules.PurchaseCheck.OK, BatchRules.checkPurchaseExpiry(TODAY.plusMonths(18), TODAY));
    }

    @Test
    @DisplayName("BT-10 POS colours: expired / red <= 30 days / orange <= 90 days")
    void levels() {
        assertEquals(BatchRules.Level.EXPIRED, BatchRules.level(TODAY.minusMonths(1), TODAY));   // A1
        assertEquals(BatchRules.Level.RED, BatchRules.level(TODAY.plusDays(20), TODAY));         // B2
        assertEquals(BatchRules.Level.ORANGE, BatchRules.level(TODAY.plusDays(60), TODAY));
        assertEquals(BatchRules.Level.OK, BatchRules.level(TODAY.plusMonths(18), TODAY));        // C3
        assertEquals(BatchRules.Level.NONE, BatchRules.level(null, TODAY));
    }

    @Test
    @DisplayName("BT-17 near-expiry warning (30 days) and hospital minimum shelf life (180 days)")
    void nearExpiryAndHospital() {
        assertTrue(BatchRules.nearExpiry(TODAY.plusDays(20), TODAY, 30));
        assertFalse(BatchRules.nearExpiry(TODAY.plusMonths(18), TODAY, 30));
        assertFalse(BatchRules.nearExpiry(TODAY.minusDays(1), TODAY, 30));   // expired: not sellable at all
        assertTrue(BatchRules.shortForHospital(TODAY.plusDays(20), TODAY, 180));
        assertFalse(BatchRules.shortForHospital(TODAY.plusMonths(18), TODAY, 180));
        assertFalse(BatchRules.shortForHospital(TODAY.plusDays(20), TODAY, 0));
    }

    @Test
    @DisplayName("MRP limit only applies when an MRP is recorded")
    void mrp() {
        assertTrue(BatchRules.aboveMrp(new BigDecimal("120"), new BigDecimal("110")));
        assertFalse(BatchRules.aboveMrp(new BigDecimal("110"), new BigDecimal("110")));
        assertFalse(BatchRules.aboveMrp(new BigDecimal("120"), BigDecimal.ZERO));
        assertFalse(BatchRules.aboveMrp(new BigDecimal("120"), null));
    }
}
