package com.medstore.model;

import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for CounterClosing — the day-end cash reconciliation record.
 *
 * Key business rules:
 *   expectedCash   = openingBalance + cashSales
 *   cashDifference = actualCash − expectedCash   (positive = overage, negative = shortage)
 */
@DisplayName("CounterClosing — day-end reconciliation")
class CounterClosingTest {

    private CounterClosing closing;

    @BeforeEach
    void setUp() {
        closing = new CounterClosing();
        closing.setUserId("cashier01");
        closing.setUserFullName("Ali Hassan");
        closing.setCounterNumber(1);
        closing.setBranchCode("DMS01");
        closing.setClosingDate(LocalDate.of(2026, 3, 22));
    }

    // ── Default values ────────────────────────────────────────────────────────

    @Test @DisplayName("all BigDecimal fields default to ZERO (never null)")
    void defaults_bigDecimalFieldsAreZero() {
        CounterClosing c = new CounterClosing();
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getTotalSales()),     "totalSales");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getTotalDiscounts()), "totalDiscounts");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getCashSales()),      "cashSales");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getCardSales()),      "cardSales");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getUpiSales()),       "upiSales");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getCreditSales()),    "creditSales");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getOpeningBalance()), "openingBalance");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getExpectedCash()),   "expectedCash");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getActualCash()),     "actualCash");
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getCashDifference()), "cashDifference");
    }

    @Test @DisplayName("totalBills defaults to 0")
    void defaults_totalBillsZero() {
        CounterClosing c = new CounterClosing();
        assertEquals(0, c.getTotalBills());
    }

    // ── expectedCash = openingBalance + cashSales ─────────────────────────────

    @Test @DisplayName("expectedCash = openingBalance + cashSales")
    void expectedCash_openingPlusCash() {
        closing.setOpeningBalance(new BigDecimal("5000.00"));
        closing.setCashSales(new BigDecimal("12500.00"));

        BigDecimal expected = closing.getOpeningBalance().add(closing.getCashSales());
        closing.setExpectedCash(expected);

        assertEquals(0, new BigDecimal("17500.00").compareTo(closing.getExpectedCash()));
    }

    @Test @DisplayName("expectedCash with zero opening balance = cashSales only")
    void expectedCash_zeroOpeningBalance() {
        closing.setOpeningBalance(BigDecimal.ZERO);
        closing.setCashSales(new BigDecimal("8300.00"));

        closing.setExpectedCash(closing.getOpeningBalance().add(closing.getCashSales()));
        assertEquals(0, new BigDecimal("8300.00").compareTo(closing.getExpectedCash()));
    }

    @Test @DisplayName("expectedCash with zero cash sales = opening balance only")
    void expectedCash_zeroCashSales() {
        closing.setOpeningBalance(new BigDecimal("3000.00"));
        closing.setCashSales(BigDecimal.ZERO);

        closing.setExpectedCash(closing.getOpeningBalance().add(closing.getCashSales()));
        assertEquals(0, new BigDecimal("3000.00").compareTo(closing.getExpectedCash()));
    }

    // ── cashDifference = actualCash − expectedCash ────────────────────────────

    @Test @DisplayName("exact match → cashDifference = 0 (balanced)")
    void cashDifference_exactMatch() {
        closing.setExpectedCash(new BigDecimal("10000.00"));
        closing.setActualCash(new BigDecimal("10000.00"));

        BigDecimal diff = closing.getActualCash().subtract(closing.getExpectedCash());
        closing.setCashDifference(diff);

        assertEquals(0, BigDecimal.ZERO.compareTo(closing.getCashDifference()),
                "Exact match should give zero difference");
    }

    @Test @DisplayName("overage — cashDifference is positive")
    void cashDifference_overage() {
        closing.setExpectedCash(new BigDecimal("10000.00"));
        closing.setActualCash(new BigDecimal("10050.00"));

        BigDecimal diff = closing.getActualCash().subtract(closing.getExpectedCash());
        closing.setCashDifference(diff);

        assertTrue(closing.getCashDifference().compareTo(BigDecimal.ZERO) > 0,
                "Overage should be positive");
        assertEquals(0, new BigDecimal("50.00").compareTo(closing.getCashDifference()));
    }

    @Test @DisplayName("shortage — cashDifference is negative")
    void cashDifference_shortage() {
        closing.setExpectedCash(new BigDecimal("10000.00"));
        closing.setActualCash(new BigDecimal("9800.00"));

        BigDecimal diff = closing.getActualCash().subtract(closing.getExpectedCash());
        closing.setCashDifference(diff);

        assertTrue(closing.getCashDifference().compareTo(BigDecimal.ZERO) < 0,
                "Shortage should be negative");
        assertEquals(0, new BigDecimal("-200.00").compareTo(closing.getCashDifference()));
    }

    // ── Sales breakdown by payment method ─────────────────────────────────────

    @Test @DisplayName("payment method breakdown stored independently")
    void sales_breakdownFields() {
        closing.setCashSales(new BigDecimal("8000.00"));
        closing.setCardSales(new BigDecimal("3000.00"));
        closing.setUpiSales(new BigDecimal("2000.00"));
        closing.setCreditSales(new BigDecimal("1000.00"));

        assertEquals(new BigDecimal("8000.00"), closing.getCashSales());
        assertEquals(new BigDecimal("3000.00"), closing.getCardSales());
        assertEquals(new BigDecimal("2000.00"), closing.getUpiSales());
        assertEquals(new BigDecimal("1000.00"), closing.getCreditSales());
    }

    @Test @DisplayName("totalSales = cashSales + cardSales + upiSales + creditSales")
    void sales_totalEqualsSumOfMethods() {
        closing.setCashSales(new BigDecimal("8000.00"));
        closing.setCardSales(new BigDecimal("3000.00"));
        closing.setUpiSales(new BigDecimal("2000.00"));
        closing.setCreditSales(new BigDecimal("1000.00"));

        BigDecimal total = closing.getCashSales()
            .add(closing.getCardSales())
            .add(closing.getUpiSales())
            .add(closing.getCreditSales());
        closing.setTotalSales(total);

        assertEquals(0, new BigDecimal("14000.00").compareTo(closing.getTotalSales()));
    }

    @Test @DisplayName("totalDiscounts stored correctly")
    void sales_discountsStored() {
        closing.setTotalDiscounts(new BigDecimal("350.00"));
        assertEquals(new BigDecimal("350.00"), closing.getTotalDiscounts());
    }

    @Test @DisplayName("totalBills count stored correctly")
    void sales_totalBillsStored() {
        closing.setTotalBills(47);
        assertEquals(47, closing.getTotalBills());
    }

    // ── Header fields ─────────────────────────────────────────────────────────

    @Test @DisplayName("closingDate stored correctly")
    void header_closingDate() {
        assertEquals(LocalDate.of(2026, 3, 22), closing.getClosingDate());
    }

    @Test @DisplayName("userId and fullName stored")
    void header_userFields() {
        assertEquals("cashier01",  closing.getUserId());
        assertEquals("Ali Hassan", closing.getUserFullName());
    }

    @Test @DisplayName("counterNumber stored")
    void header_counterNumber() {
        assertEquals(1, closing.getCounterNumber());
    }

    @Test @DisplayName("branchCode stored")
    void header_branchCode() {
        assertEquals("DMS01", closing.getBranchCode());
    }

    @Test @DisplayName("closedAt timestamp stored")
    void header_closedAt() {
        LocalDateTime now = LocalDateTime.now();
        closing.setClosedAt(now);
        assertEquals(now, closing.getClosedAt());
    }

    @Test @DisplayName("notes stored")
    void header_notes() {
        closing.setNotes("Rs 50 shortage found — recount done");
        assertEquals("Rs 50 shortage found — recount done", closing.getNotes());
    }

    // ── Full scenario: day-end reconciliation ─────────────────────────────────

    @Test @DisplayName("full day-end: 47 bills, mixed payments, Rs 50 overage")
    void scenario_fullDayEnd() {
        closing.setTotalBills(47);
        closing.setCashSales(new BigDecimal("18500.00"));
        closing.setCardSales(new BigDecimal("6200.00"));
        closing.setUpiSales(new BigDecimal("3300.00"));
        closing.setCreditSales(new BigDecimal("2000.00"));
        closing.setTotalDiscounts(new BigDecimal("450.00"));

        BigDecimal totalSales = new BigDecimal("18500.00")
            .add(new BigDecimal("6200.00"))
            .add(new BigDecimal("3300.00"))
            .add(new BigDecimal("2000.00"));
        closing.setTotalSales(totalSales);

        closing.setOpeningBalance(new BigDecimal("5000.00"));
        BigDecimal expectedCash = closing.getOpeningBalance().add(closing.getCashSales());
        closing.setExpectedCash(expectedCash);  // 5000 + 18500 = 23500

        closing.setActualCash(new BigDecimal("23550.00"));
        closing.setCashDifference(
            closing.getActualCash().subtract(closing.getExpectedCash())); // +50

        assertEquals(47, closing.getTotalBills());
        assertEquals(0, new BigDecimal("30000.00").compareTo(closing.getTotalSales()));
        assertEquals(0, new BigDecimal("23500.00").compareTo(closing.getExpectedCash()));
        assertEquals(0, new BigDecimal("50.00").compareTo(closing.getCashDifference()),
                "Should be Rs 50 overage");
    }
}
