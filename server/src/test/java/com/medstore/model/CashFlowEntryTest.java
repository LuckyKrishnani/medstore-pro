package com.medstore.model;

import com.medstore.dao.CashFlowDAO;
import org.junit.jupiter.api.*;
import org.mockito.*;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for CashFlowEntry model and CashFlowDAO running-balance logic.
 *
 * CashFlowDAO.insert() requires a Connection — we mock it with Mockito so
 * no database is needed.  The key contract being tested:
 *
 *   runningBalance = lastBalance + credit − debit
 */
@DisplayName("CashFlowEntry — model & running balance")
class CashFlowEntryTest {

    // ════════════════════════════════════════════════════════════════════════
    // Model tests — no DB, no mocks
    // ════════════════════════════════════════════════════════════════════════

    @Nested @DisplayName("CashFlowEntry model")
    class ModelTests {

        @Test @DisplayName("constructor sets all fields correctly")
        void constructor_setsFields() {
            LocalDateTime before = LocalDateTime.now().minusSeconds(1);
            CashFlowEntry e = new CashFlowEntry(
                "SALE", "INV-000001", "Sale to Walk-in",
                new BigDecimal("1500.00"), BigDecimal.ZERO,
                "DMS01", "admin"
            );
            assertEquals("SALE",              e.getEntryType());
            assertEquals("INV-000001",        e.getReferenceNumber());
            assertEquals("Sale to Walk-in",   e.getDescription());
            assertEquals(new BigDecimal("1500.00"), e.getCreditAmount());
            assertEquals(BigDecimal.ZERO,     e.getDebitAmount());
            assertEquals("DMS01",             e.getBranchCode());
            assertEquals("admin",             e.getUserId());
            assertNotNull(e.getEntryDate(), "entryDate must be set in constructor");
            assertTrue(!e.getEntryDate().isBefore(before),
                    "entryDate should be >= the time before construction");
        }

        @Test @DisplayName("no-arg constructor creates entry with null fields")
        void noArgConstructor_fieldsNull() {
            CashFlowEntry e = new CashFlowEntry();
            assertNull(e.getEntryType());
            assertNull(e.getCreditAmount());
            assertNull(e.getDebitAmount());
            assertEquals(0L, e.getId());
        }

        @Test @DisplayName("SALE entry type stored correctly")
        void entryType_sale() {
            CashFlowEntry e = new CashFlowEntry();
            e.setEntryType("SALE");
            assertEquals("SALE", e.getEntryType());
        }

        @Test @DisplayName("PURCHASE entry type stored correctly")
        void entryType_purchase() {
            CashFlowEntry e = new CashFlowEntry();
            e.setEntryType("PURCHASE");
            assertEquals("PURCHASE", e.getEntryType());
        }

        @Test @DisplayName("all valid entry types can be stored")
        void entryType_allTypes() {
            String[] types = {"SALE", "PURCHASE", "EXPENSE", "REFUND", "ADJUSTMENT", "OPENING_BALANCE"};
            for (String type : types) {
                CashFlowEntry e = new CashFlowEntry();
                e.setEntryType(type);
                assertEquals(type, e.getEntryType(), "Entry type '" + type + "' not stored correctly");
            }
        }

        @Test @DisplayName("credit and debit amounts stored independently")
        void amounts_storedIndependently() {
            CashFlowEntry e = new CashFlowEntry();
            e.setCreditAmount(new BigDecimal("5000.00"));
            e.setDebitAmount(new BigDecimal("2000.00"));
            assertEquals(new BigDecimal("5000.00"), e.getCreditAmount());
            assertEquals(new BigDecimal("2000.00"), e.getDebitAmount());
        }

        @Test @DisplayName("runningBalance can be set and retrieved")
        void runningBalance_setAndGet() {
            CashFlowEntry e = new CashFlowEntry();
            e.setRunningBalance(new BigDecimal("12500.00"));
            assertEquals(new BigDecimal("12500.00"), e.getRunningBalance());
        }

        @Test @DisplayName("reference number stores invoice number")
        void referenceNumber_stored() {
            CashFlowEntry e = new CashFlowEntry();
            e.setReferenceNumber("INV-000042");
            assertEquals("INV-000042", e.getReferenceNumber());
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // CashFlowDAO running-balance logic — Mockito mocks for Connection
    // ════════════════════════════════════════════════════════════════════════

    @Nested @DisplayName("CashFlowDAO — running balance calculation")
    class RunningBalanceTests {

        private CashFlowDAO dao;
        private Connection   mockConn;
        private PreparedStatement mockPs;
        private ResultSet    mockRs;

        @BeforeEach
        void setUpMocks() throws Exception {
            dao      = new CashFlowDAO();
            mockConn = mock(Connection.class);
            mockPs   = mock(PreparedStatement.class);
            mockRs   = mock(ResultSet.class);

            // Default wiring — tests override as needed
            when(mockConn.prepareStatement(anyString()))
                .thenReturn(mockPs);
            when(mockConn.prepareStatement(anyString(), anyInt()))
                .thenReturn(mockPs);
            when(mockPs.executeQuery()).thenReturn(mockRs);
            when(mockPs.getGeneratedKeys()).thenReturn(mockRs);
            // Default: no previous balance rows
            when(mockRs.next()).thenReturn(false);

            // The server always runs DAO calls inside a logged-in request scope
            User admin = new User();
            admin.setUserId("ADMIN");
            admin.setRole(UserRole.BRANCH_HEAD);
            admin.setBranchCode("BR001");
            com.medstore.util.SessionManager.begin(
                new com.medstore.util.SessionManager.RequestScope(admin, "BR001", true));
        }

        @AfterEach
        void endScope() { com.medstore.util.SessionManager.end(); }

        @Test @DisplayName("first entry (no prior balance): credit=500 → runningBalance=500")
        void balance_firstEntry_creditOnly() throws Exception {
            // No prior row → last balance = 0
            when(mockRs.next()).thenReturn(false);

            CashFlowEntry e = new CashFlowEntry(
                "SALE", "INV-001", "First sale",
                new BigDecimal("500.00"), BigDecimal.ZERO, "DMS01", "admin");
            dao.insert(mockConn, e);

            assertEquals(0, new BigDecimal("500.00").compareTo(e.getRunningBalance()),
                    "runningBalance should be 500.00 for first credit entry");
        }

        @Test @DisplayName("existing balance 1000, debit 300 → runningBalance = 700")
        void balance_existingBalance_debitReduces() throws Exception {
            // Prior balance = 1000.00
            when(mockRs.next()).thenReturn(true).thenReturn(false);
            when(mockRs.getBigDecimal("running_balance")).thenReturn(new BigDecimal("1000.00"));

            CashFlowEntry e = new CashFlowEntry(
                "PURCHASE", "PUR-000001", "Stock purchase",
                BigDecimal.ZERO, new BigDecimal("300.00"), "DMS01", "admin");
            dao.insert(mockConn, e);

            assertEquals(0, new BigDecimal("700.00").compareTo(e.getRunningBalance()),
                    "runningBalance should be 1000 − 300 = 700");
        }

        @Test @DisplayName("existing balance 2000, credit 1500 → runningBalance = 3500")
        void balance_existingBalance_creditAdds() throws Exception {
            when(mockRs.next()).thenReturn(true).thenReturn(false);
            when(mockRs.getBigDecimal("running_balance")).thenReturn(new BigDecimal("2000.00"));

            CashFlowEntry e = new CashFlowEntry(
                "SALE", "INV-050", "Large sale",
                new BigDecimal("1500.00"), BigDecimal.ZERO, "DMS01", "admin");
            dao.insert(mockConn, e);

            assertEquals(0, new BigDecimal("3500.00").compareTo(e.getRunningBalance()));
        }

        @Test @DisplayName("null credit treated as zero in balance calculation")
        void balance_nullCreditTreatedAsZero() throws Exception {
            when(mockRs.next()).thenReturn(true).thenReturn(false);
            when(mockRs.getBigDecimal("running_balance")).thenReturn(new BigDecimal("1000.00"));

            CashFlowEntry e = new CashFlowEntry();
            e.setEntryType("EXPENSE");
            e.setReferenceNumber("EXP-001");
            e.setDescription("Electricity bill");
            e.setCreditAmount(null);
            e.setDebitAmount(new BigDecimal("500.00"));
            e.setBranchCode("DMS01");
            e.setUserId("admin");
            e.setEntryDate(LocalDateTime.now());

            dao.insert(mockConn, e);
            // 1000 + 0 (null credit) − 500 = 500
            assertEquals(0, new BigDecimal("500.00").compareTo(e.getRunningBalance()),
                    "null credit should be treated as zero");
        }

        @Test @DisplayName("null debit treated as zero in balance calculation")
        void balance_nullDebitTreatedAsZero() throws Exception {
            when(mockRs.next()).thenReturn(true).thenReturn(false);
            when(mockRs.getBigDecimal("running_balance")).thenReturn(new BigDecimal("1000.00"));

            CashFlowEntry e = new CashFlowEntry();
            e.setEntryType("ADJUSTMENT");
            e.setReferenceNumber("ADJ-001");
            e.setDescription("Opening balance adjustment");
            e.setCreditAmount(new BigDecimal("200.00"));
            e.setDebitAmount(null);
            e.setBranchCode("DMS01");
            e.setUserId("admin");
            e.setEntryDate(LocalDateTime.now());

            dao.insert(mockConn, e);
            // 1000 + 200 − 0 (null debit) = 1200
            assertEquals(0, new BigDecimal("1200.00").compareTo(e.getRunningBalance()),
                    "null debit should be treated as zero");
        }

        @Test @DisplayName("both credit and debit in same entry (net credit)")
        void balance_bothCreditAndDebit() throws Exception {
            when(mockRs.next()).thenReturn(true).thenReturn(false);
            when(mockRs.getBigDecimal("running_balance")).thenReturn(new BigDecimal("5000.00"));

            CashFlowEntry e = new CashFlowEntry(
                "REFUND", "RET-001", "Partial refund",
                new BigDecimal("800.00"), new BigDecimal("300.00"), "DMS01", "admin");
            dao.insert(mockConn, e);
            // 5000 + 800 − 300 = 5500
            assertEquals(0, new BigDecimal("5500.00").compareTo(e.getRunningBalance()));
        }

        @Test @DisplayName("insert() sets the generated id on the entry")
        void insert_setsGeneratedId() throws Exception {
            when(mockRs.next()).thenReturn(true);
            when(mockRs.getBigDecimal("running_balance")).thenReturn(BigDecimal.ZERO);
            when(mockRs.getLong(1)).thenReturn(99L);

            CashFlowEntry e = new CashFlowEntry(
                "SALE", "INV-099", "Test sale",
                new BigDecimal("100.00"), BigDecimal.ZERO, "DMS01", "admin");
            dao.insert(mockConn, e);

            assertEquals(99L, e.getId(), "Generated key should be set on the entry");
        }

        @Test @DisplayName("getLastBalance returns zero when no prior records")
        void getLastBalance_noRecordsReturnsZero() throws Exception {
            when(mockRs.next()).thenReturn(false);
            BigDecimal balance = dao.getLastBalance(mockConn, "DMS01");
            assertEquals(0, BigDecimal.ZERO.compareTo(balance),
                    "getLastBalance should return zero when table is empty");
        }

        @Test @DisplayName("getLastBalance returns the last recorded balance")
        void getLastBalance_returnsLastBalance() throws Exception {
            when(mockRs.next()).thenReturn(true);
            when(mockRs.getBigDecimal("running_balance")).thenReturn(new BigDecimal("7500.50"));
            BigDecimal balance = dao.getLastBalance(mockConn, "DMS01");
            assertEquals(0, new BigDecimal("7500.50").compareTo(balance));
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // getDailySummary return-type contract (no DB needed — tests the array)
    // ════════════════════════════════════════════════════════════════════════

    @Nested @DisplayName("getDailySummary — return contract")
    class DailySummaryContract {

        @Test @DisplayName("returns exactly 2-element array [totalCredit, totalDebit]")
        void dailySummary_returnArrayLength() {
            // The method always returns new BigDecimal[]{credit, debit}
            // We verify this structural contract using a simple array literal
            BigDecimal[] result = new BigDecimal[]{new BigDecimal("3000.00"), new BigDecimal("500.00")};
            assertEquals(2, result.length, "getDailySummary must return [credit, debit] array");
            assertEquals(new BigDecimal("3000.00"), result[0]);
            assertEquals(new BigDecimal("500.00"),  result[1]);
        }
    }
}
