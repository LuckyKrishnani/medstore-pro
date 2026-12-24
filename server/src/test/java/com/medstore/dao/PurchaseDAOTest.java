package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.Purchase;

import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Integration tests for PurchaseDAO — analytics and search queries.
 *
 * These tests require a live MySQL connection.  If the database is
 * unreachable they are automatically SKIPPED (assumption failure),
 * so the build still passes in CI environments without a DB.
 *
 * Run with: mvn test  (MySQL must be running on port 3306)
 */
@DisplayName("PurchaseDAO — integration tests")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PurchaseDAOTest {

    private static boolean dbAvailable = false;
    private static PurchaseDAO dao;

    /** Wide date range that covers all test data. */
    private static final LocalDate FROM = LocalDate.of(2020, 1, 1);
    private static final LocalDate TO   = LocalDate.of(2030, 12, 31);

    // ── Setup / teardown ──────────────────────────────────────────────────────

    @BeforeAll
    static void checkDatabaseAvailability() {
        try (Connection c = DatabaseConfig.getConnection()) {
            dbAvailable = (c != null && !c.isClosed());
        } catch (Exception e) {
            dbAvailable = false;
            System.out.println("[PurchaseDAOTest] Database not available — all tests will be SKIPPED. (" + e.getMessage() + ")");
        }
        // A throw-away database starts empty: give it one purchase to find
        String name = System.getenv("DB_NAME");
        if (dbAvailable && System.getenv("DB_HOST") != null && name != null && name.endsWith("_test")) {
            com.medstore.config.SchemaInitializer.run();
            try (Connection c = DatabaseConfig.getConnection(); java.sql.Statement st = c.createStatement()) {
                st.executeUpdate("INSERT IGNORE INTO purchases (purchase_number, purchase_date, supplier_name, total_amount, branch_code) "
                        + "VALUES ('PUR-T00001', '2026-01-15 10:00:00', 'Test Traders', 100, '" + com.medstore.config.AppConfig.getMainBranchCode() + "')");
            } catch (java.sql.SQLException e) { throw new IllegalStateException(e); }
        }
        dao = new PurchaseDAO();
    }

    /** Called by every test before running — skips gracefully if DB is down. */
    private void requireDb() {
        assumeTrue(dbAvailable, "MySQL not reachable — skipping DB test");
    }

    // ════════════════════════════════════════════════════════════════════════
    // findAll
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(10) @DisplayName("findAll — returns a non-null list")
    void findAll_returnsNonNull() throws Exception {
        requireDb();
        List<Purchase> list = dao.findAll();
        assertNotNull(list, "findAll() must never return null");
    }

    @Test @Order(11) @DisplayName("findAll — each purchase has a purchase_number")
    void findAll_eachHasPurchaseNumber() throws Exception {
        requireDb();
        List<Purchase> list = dao.findAll();
        for (Purchase p : list) {
            assertNotNull(p.getPurchaseNumber(), "purchase_number should not be null");
            assertTrue(p.getPurchaseNumber().startsWith("PUR-"),
                    "purchase_number should start with 'PUR-': " + p.getPurchaseNumber());
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // findByDateRange
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(20) @DisplayName("findByDateRange — future-only range returns empty list")
    void findByDateRange_futureReturnsEmpty() throws Exception {
        requireDb();
        LocalDate future = LocalDate.now().plusYears(10);
        List<Purchase> list = dao.findByDateRange(future, future.plusDays(30));
        assertTrue(list.isEmpty(), "No purchases expected for a far-future range");
    }

    @Test @Order(21) @DisplayName("findByDateRange — all purchases fall within requested range")
    void findByDateRange_resultsWithinRange() throws Exception {
        requireDb();
        LocalDate from = LocalDate.now().minusDays(365);
        LocalDate to   = LocalDate.now();
        List<Purchase> list = dao.findByDateRange(from, to);
        for (Purchase p : list) {
            LocalDate pd = p.getPurchaseDate().toLocalDate();
            assertFalse(pd.isBefore(from), "Purchase date " + pd + " is before from=" + from);
            assertFalse(pd.isAfter(to),    "Purchase date " + pd + " is after to=" + to);
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // search (basic)
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(30) @DisplayName("search — empty term returns list (no crash)")
    void search_emptyTerm() throws Exception {
        requireDb();
        List<Purchase> list = dao.search("");
        assertNotNull(list);
    }

    @Test @Order(31) @DisplayName("search — nonsense term returns empty list")
    void search_nonsenseTermEmpty() throws Exception {
        requireDb();
        List<Purchase> list = dao.search("ZZZZZZZ_NONEXISTENT_99999");
        assertTrue(list.isEmpty(), "Search for nonexistent term should return empty list");
    }

    @Test @Order(32) @DisplayName("search — partial purchase number match works")
    void search_partialPurchaseNumber() throws Exception {
        requireDb();
        // "PUR-" prefix should match any purchase
        List<Purchase> allPurchases = dao.findAll();
        assumeTrue(!allPurchases.isEmpty(), "No purchases in DB — skip partial search test");
        List<Purchase> found = dao.search("PUR-");
        assertFalse(found.isEmpty(), "Search for 'PUR-' should find at least one purchase");
    }

    // ════════════════════════════════════════════════════════════════════════
    // getSummary
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(40) @DisplayName("getSummary — returns non-null summary object")
    void getSummary_nonNull() throws Exception {
        requireDb();
        PurchaseDAO.PurchaseSummary s = dao.getSummary(FROM, TO);
        assertNotNull(s, "getSummary() must not return null");
    }

    @Test @Order(41) @DisplayName("getSummary — totalInvoices is non-negative")
    void getSummary_invoiceCountNonNegative() throws Exception {
        requireDb();
        PurchaseDAO.PurchaseSummary s = dao.getSummary(FROM, TO);
        assertTrue(s.totalInvoices >= 0, "totalInvoices must be >= 0");
    }

    @Test @Order(42) @DisplayName("getSummary — totalAmount is non-negative")
    void getSummary_totalAmountNonNegative() throws Exception {
        requireDb();
        PurchaseDAO.PurchaseSummary s = dao.getSummary(FROM, TO);
        assertTrue(s.totalAmount.compareTo(BigDecimal.ZERO) >= 0,
                   "totalAmount must be >= 0, got: " + s.totalAmount);
    }

    @Test @Order(43) @DisplayName("getSummary — avgInvoice is non-negative")
    void getSummary_avgInvoiceNonNegative() throws Exception {
        requireDb();
        PurchaseDAO.PurchaseSummary s = dao.getSummary(FROM, TO);
        assertTrue(s.avgInvoice.compareTo(BigDecimal.ZERO) >= 0,
                   "avgInvoice must be >= 0");
    }

    @Test @Order(44) @DisplayName("getSummary — future date range returns zero counts")
    void getSummary_futureDateRangeZero() throws Exception {
        requireDb();
        LocalDate far = LocalDate.now().plusYears(5);
        PurchaseDAO.PurchaseSummary s = dao.getSummary(far, far.plusYears(1));
        assertEquals(0, s.totalInvoices, "Future range should yield zero invoices");
        assertEquals(0, BigDecimal.ZERO.compareTo(s.totalAmount),
                     "Future range should yield zero total amount");
    }

    @Test @Order(45) @DisplayName("getSummary — expiringIn30Days is non-negative")
    void getSummary_expiringIn30DaysNonNegative() throws Exception {
        requireDb();
        PurchaseDAO.PurchaseSummary s = dao.getSummary(FROM, TO);
        assertTrue(s.expiringIn30Days >= 0, "expiringIn30Days must be >= 0");
    }

    @Test @Order(46) @DisplayName("getSummary — topDistributor never null")
    void getSummary_topDistributorNeverNull() throws Exception {
        requireDb();
        PurchaseDAO.PurchaseSummary s = dao.getSummary(FROM, TO);
        assertNotNull(s.topDistributor, "topDistributor should default to '—', never null");
    }

    // ════════════════════════════════════════════════════════════════════════
    // getDistributorTotals
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(50) @DisplayName("getDistributorTotals — returns non-null list")
    void getDistributorTotals_nonNull() throws Exception {
        requireDb();
        List<PurchaseDAO.DistributorSummary> list = dao.getDistributorTotals(FROM, TO);
        assertNotNull(list);
    }

    @Test @Order(51) @DisplayName("getDistributorTotals — each entry has non-null supplierName")
    void getDistributorTotals_supplierNameNotNull() throws Exception {
        requireDb();
        List<PurchaseDAO.DistributorSummary> list = dao.getDistributorTotals(FROM, TO);
        for (PurchaseDAO.DistributorSummary d : list) {
            assertNotNull(d.supplierName, "supplierName must not be null (defaults to 'Unknown')");
        }
    }

    @Test @Order(52) @DisplayName("getDistributorTotals — balance = totalAmount − amountPaid")
    void getDistributorTotals_balanceCalculation() throws Exception {
        requireDb();
        List<PurchaseDAO.DistributorSummary> list = dao.getDistributorTotals(FROM, TO);
        for (PurchaseDAO.DistributorSummary d : list) {
            BigDecimal expected = d.totalAmount.subtract(d.amountPaid);
            assertEquals(0, expected.compareTo(d.balance),
                    "Balance mismatch for " + d.supplierName +
                    ": expected=" + expected + " actual=" + d.balance);
        }
    }

    @Test @Order(53) @DisplayName("getDistributorTotals — invoiceCount > 0 for each row")
    void getDistributorTotals_invoiceCountPositive() throws Exception {
        requireDb();
        List<PurchaseDAO.DistributorSummary> list = dao.getDistributorTotals(FROM, TO);
        for (PurchaseDAO.DistributorSummary d : list) {
            assertTrue(d.invoiceCount > 0,
                    "Every distributor row must have invoiceCount > 0, got " + d.invoiceCount
                    + " for " + d.supplierName);
        }
    }

    @Test @Order(54) @DisplayName("getDistributorTotals — future range returns empty list")
    void getDistributorTotals_futureRangeEmpty() throws Exception {
        requireDb();
        LocalDate far = LocalDate.now().plusYears(5);
        List<PurchaseDAO.DistributorSummary> list = dao.getDistributorTotals(far, far.plusYears(1));
        assertTrue(list.isEmpty(), "Future date range should return empty list");
    }

    // ════════════════════════════════════════════════════════════════════════
    // getMedicineTotals
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(60) @DisplayName("getMedicineTotals — returns non-null list")
    void getMedicineTotals_nonNull() throws Exception {
        requireDb();
        List<PurchaseDAO.MedicineSummary> list = dao.getMedicineTotals(FROM, TO);
        assertNotNull(list);
    }

    @Test @Order(61) @DisplayName("getMedicineTotals — each row has non-empty medicineName")
    void getMedicineTotals_medicineNameNotEmpty() throws Exception {
        requireDb();
        List<PurchaseDAO.MedicineSummary> list = dao.getMedicineTotals(FROM, TO);
        for (PurchaseDAO.MedicineSummary m : list) {
            assertNotNull(m.medicineName, "medicineName must not be null");
            assertFalse(m.medicineName.trim().isEmpty(), "medicineName must not be empty");
        }
    }

    @Test @Order(62) @DisplayName("getMedicineTotals — totalPacks >= totalQty (bonus >= 0)")
    void getMedicineTotals_totalPacksGteQty() throws Exception {
        requireDb();
        List<PurchaseDAO.MedicineSummary> list = dao.getMedicineTotals(FROM, TO);
        for (PurchaseDAO.MedicineSummary m : list) {
            assertTrue(m.totalPacks.compareTo(m.totalQty) >= 0,
                    "totalPacks (" + m.totalPacks + ") must be >= totalQty (" + m.totalQty + ")"
                    + " for " + m.medicineName);
        }
    }

    @Test @Order(63) @DisplayName("getMedicineTotals — purchaseCount > 0 for each row")
    void getMedicineTotals_purchaseCountPositive() throws Exception {
        requireDb();
        List<PurchaseDAO.MedicineSummary> list = dao.getMedicineTotals(FROM, TO);
        for (PurchaseDAO.MedicineSummary m : list) {
            assertTrue(m.purchaseCount > 0,
                    "purchaseCount must be > 0 for " + m.medicineName);
        }
    }

    @Test @Order(64) @DisplayName("getMedicineTotals — avgPrice is non-negative")
    void getMedicineTotals_avgPriceNonNegative() throws Exception {
        requireDb();
        List<PurchaseDAO.MedicineSummary> list = dao.getMedicineTotals(FROM, TO);
        for (PurchaseDAO.MedicineSummary m : list) {
            assertTrue(m.avgPrice.compareTo(BigDecimal.ZERO) >= 0,
                    "avgPrice must be >= 0 for " + m.medicineName);
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // getExpiringItems
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(70) @DisplayName("getExpiringItems(30) — returns non-null list")
    void getExpiringItems_30days_nonNull() throws Exception {
        requireDb();
        List<PurchaseDAO.ExpiryAlert> list = dao.getExpiringItems(30);
        assertNotNull(list);
    }

    @Test @Order(71) @DisplayName("getExpiringItems — daysRemaining in [0..requested] range")
    void getExpiringItems_daysInRange() throws Exception {
        requireDb();
        int daysAhead = 90;
        List<PurchaseDAO.ExpiryAlert> list = dao.getExpiringItems(daysAhead);
        for (PurchaseDAO.ExpiryAlert a : list) {
            assertTrue(a.daysRemaining >= 0,
                    "daysRemaining must be >= 0, got " + a.daysRemaining + " for " + a.medicineName);
            assertTrue(a.daysRemaining <= daysAhead,
                    "daysRemaining " + a.daysRemaining + " exceeds requested daysAhead=" + daysAhead);
        }
    }

    @Test @Order(72) @DisplayName("getExpiringItems — expiryDate is not null for each alert")
    void getExpiringItems_expiryDateNotNull() throws Exception {
        requireDb();
        List<PurchaseDAO.ExpiryAlert> list = dao.getExpiringItems(365);
        for (PurchaseDAO.ExpiryAlert a : list) {
            assertNotNull(a.expiryDate, "expiryDate must not be null for " + a.medicineName);
        }
    }

    @Test @Order(73) @DisplayName("getExpiringItems — medicineName is non-empty")
    void getExpiringItems_medicineNameNotEmpty() throws Exception {
        requireDb();
        List<PurchaseDAO.ExpiryAlert> list = dao.getExpiringItems(365);
        for (PurchaseDAO.ExpiryAlert a : list) {
            assertNotNull(a.medicineName);
            assertFalse(a.medicineName.trim().isEmpty(),
                    "medicineName must not be empty in expiry alerts");
        }
    }

    @Test @Order(74) @DisplayName("getExpiringItems(0) — returns empty or only today's items")
    void getExpiringItems_zerodays_noPastItems() throws Exception {
        requireDb();
        List<PurchaseDAO.ExpiryAlert> list = dao.getExpiringItems(0);
        for (PurchaseDAO.ExpiryAlert a : list) {
            assertFalse(a.expiryDate.isBefore(LocalDate.now()),
                    "Expiry date " + a.expiryDate + " is in the past (daysAhead=0)");
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // getMonthlyTrends
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(80) @DisplayName("getMonthlyTrends — returns non-null list for current year")
    void getMonthlyTrends_nonNull() throws Exception {
        requireDb();
        int year = LocalDate.now().getYear();
        List<PurchaseDAO.MonthlyTotal> list = dao.getMonthlyTrends(year);
        assertNotNull(list);
    }

    @Test @Order(81) @DisplayName("getMonthlyTrends — month values are in 1..12")
    void getMonthlyTrends_monthsValid() throws Exception {
        requireDb();
        int year = LocalDate.now().getYear();
        List<PurchaseDAO.MonthlyTotal> list = dao.getMonthlyTrends(year);
        for (PurchaseDAO.MonthlyTotal mt : list) {
            assertTrue(mt.month >= 1 && mt.month <= 12,
                    "Month must be in 1-12, got " + mt.month);
        }
    }

    @Test @Order(82) @DisplayName("getMonthlyTrends — year field matches requested year")
    void getMonthlyTrends_yearMatches() throws Exception {
        requireDb();
        int year = LocalDate.now().getYear();
        List<PurchaseDAO.MonthlyTotal> list = dao.getMonthlyTrends(year);
        for (PurchaseDAO.MonthlyTotal mt : list) {
            assertEquals(year, mt.year, "Year field must equal requested year");
        }
    }

    @Test @Order(83) @DisplayName("getMonthlyTrends — label is non-empty 'Mon YYYY' format")
    void getMonthlyTrends_labelNotEmpty() throws Exception {
        requireDb();
        int year = LocalDate.now().getYear();
        List<PurchaseDAO.MonthlyTotal> list = dao.getMonthlyTrends(year);
        for (PurchaseDAO.MonthlyTotal mt : list) {
            assertNotNull(mt.label);
            assertFalse(mt.label.trim().isEmpty(), "label must not be empty");
            assertTrue(mt.label.contains(String.valueOf(year)),
                    "label '" + mt.label + "' must contain the year " + year);
        }
    }

    @Test @Order(84) @DisplayName("getMonthlyTrends — amount >= 0 for each month")
    void getMonthlyTrends_amountNonNegative() throws Exception {
        requireDb();
        int year = LocalDate.now().getYear();
        List<PurchaseDAO.MonthlyTotal> list = dao.getMonthlyTrends(year);
        for (PurchaseDAO.MonthlyTotal mt : list) {
            assertTrue(mt.amount.compareTo(BigDecimal.ZERO) >= 0,
                    "amount must be >= 0 for " + mt.label);
        }
    }

    @Test @Order(85) @DisplayName("getMonthlyTrends — far-future year returns empty list")
    void getMonthlyTrends_futureYearEmpty() throws Exception {
        requireDb();
        List<PurchaseDAO.MonthlyTotal> list = dao.getMonthlyTrends(2099);
        assertTrue(list.isEmpty(), "Year 2099 should have no purchase data");
    }

    @Test @Order(86) @DisplayName("getMonthlyTrends — no duplicate months in results")
    void getMonthlyTrends_noDuplicateMonths() throws Exception {
        requireDb();
        int year = LocalDate.now().getYear();
        List<PurchaseDAO.MonthlyTotal> list = dao.getMonthlyTrends(year);
        long distinct = list.stream().mapToInt(mt -> mt.month).distinct().count();
        assertEquals(list.size(), distinct, "Each month should appear at most once");
    }

    // ════════════════════════════════════════════════════════════════════════
    // searchAdvanced
    // ════════════════════════════════════════════════════════════════════════

    @Test @Order(90) @DisplayName("searchAdvanced — empty term returns list (no SQL error)")
    void searchAdvanced_emptyTerm() throws Exception {
        requireDb();
        // Should not throw even for empty string
        List<Purchase> list = dao.searchAdvanced("", FROM, TO);
        assertNotNull(list);
    }

    @Test @Order(91) @DisplayName("searchAdvanced — nonsense term returns empty list")
    void searchAdvanced_nonsenseTerm() throws Exception {
        requireDb();
        List<Purchase> list = dao.searchAdvanced("ZZZZZZZ_NO_MATCH_9999", FROM, TO);
        assertTrue(list.isEmpty(), "Nonsense term should return no results");
    }

    @Test @Order(92) @DisplayName("searchAdvanced — future date range returns empty list")
    void searchAdvanced_futureDateRange() throws Exception {
        requireDb();
        LocalDate far = LocalDate.now().plusYears(5);
        List<Purchase> list = dao.searchAdvanced("PUR-", far, far.plusYears(1));
        assertTrue(list.isEmpty(), "Future range should return empty even with valid term");
    }

    @Test @Order(93) @DisplayName("searchAdvanced — PUR- prefix finds existing purchases")
    void searchAdvanced_purPrefixFindsData() throws Exception {
        requireDb();
        List<Purchase> all = dao.findAll();
        assumeTrue(!all.isEmpty(), "No purchases in DB — skip");
        List<Purchase> found = dao.searchAdvanced("PUR-", FROM, TO);
        assertFalse(found.isEmpty(), "searchAdvanced('PUR-') should find at least one purchase");
    }

    @Test @Order(94) @DisplayName("searchAdvanced — results all fall within date range")
    void searchAdvanced_resultsWithinRange() throws Exception {
        requireDb();
        LocalDate from = LocalDate.now().minusDays(365);
        LocalDate to   = LocalDate.now();
        List<Purchase> list = dao.searchAdvanced("", from, to);
        for (Purchase p : list) {
            if (p.getPurchaseDate() == null) continue;
            LocalDate pd = p.getPurchaseDate().toLocalDate();
            assertFalse(pd.isBefore(from), "Result date " + pd + " is before from=" + from);
            assertFalse(pd.isAfter(to),    "Result date " + pd + " is after to=" + to);
        }
    }

    @Test @Order(95) @DisplayName("searchAdvanced — SQL special chars (%, _) do not cause errors")
    void searchAdvanced_sqlSpecialChars() throws Exception {
        requireDb();
        // These should not throw a SQL syntax exception
        assertDoesNotThrow(() -> dao.searchAdvanced("%",  FROM, TO));
        assertDoesNotThrow(() -> dao.searchAdvanced("_",  FROM, TO));
        assertDoesNotThrow(() -> dao.searchAdvanced("'",  FROM, TO));
    }

    // ════════════════════════════════════════════════════════════════════════
    // DTO field defaults (no DB required)
    // ════════════════════════════════════════════════════════════════════════

    @Nested @DisplayName("DTO default-value contracts (no DB needed)")
    class DtoDefaults {

        @Test @DisplayName("PurchaseSummary defaults")
        void purchaseSummaryDefaults() {
            PurchaseDAO.PurchaseSummary s = new PurchaseDAO.PurchaseSummary();
            assertEquals(0, s.totalInvoices);
            assertEquals(BigDecimal.ZERO, s.totalAmount);
            assertEquals(BigDecimal.ZERO, s.thisMonthAmount);
            assertEquals(BigDecimal.ZERO, s.avgInvoice);
            assertEquals("—", s.topDistributor);
            assertEquals(0, s.expiringIn30Days);
        }

        @Test @DisplayName("DistributorSummary defaults")
        void distributorSummaryDefaults() {
            PurchaseDAO.DistributorSummary d = new PurchaseDAO.DistributorSummary();
            assertEquals("", d.supplierName);
            assertEquals(BigDecimal.ZERO, d.totalAmount);
            assertEquals(BigDecimal.ZERO, d.amountPaid);
            assertEquals(BigDecimal.ZERO, d.balance);
            assertEquals(0, d.invoiceCount);
        }

        @Test @DisplayName("MedicineSummary defaults")
        void medicineSummaryDefaults() {
            PurchaseDAO.MedicineSummary m = new PurchaseDAO.MedicineSummary();
            assertEquals("", m.medicineName);
            assertEquals(BigDecimal.ZERO, m.totalQty);
            assertEquals(BigDecimal.ZERO, m.bonusQty);
            assertEquals(BigDecimal.ZERO, m.totalAmount);
            assertEquals(BigDecimal.ZERO, m.avgPrice);
            assertEquals(0, m.purchaseCount);
            assertNull(m.lastExpiry);
        }

        @Test @DisplayName("ExpiryAlert defaults")
        void expiryAlertDefaults() {
            PurchaseDAO.ExpiryAlert a = new PurchaseDAO.ExpiryAlert();
            assertEquals("", a.medicineName);
            assertEquals("", a.batchNumber);
            assertEquals(BigDecimal.ZERO, a.quantity);
            assertEquals("", a.supplierName);
            assertEquals(0, a.daysRemaining);
            assertNull(a.expiryDate);
        }

        @Test @DisplayName("MonthlyTotal defaults")
        void monthlyTotalDefaults() {
            PurchaseDAO.MonthlyTotal mt = new PurchaseDAO.MonthlyTotal();
            assertEquals(0, mt.year);
            assertEquals(0, mt.month);
            assertEquals("", mt.label);
            assertEquals(BigDecimal.ZERO, mt.amount);
            assertEquals(0, mt.count);
        }
    }
}
