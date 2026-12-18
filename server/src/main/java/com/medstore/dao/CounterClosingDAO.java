package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.CounterClosing;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistence for counter closing records.
 * counter_status is keyed by counter_number (not user_id).
 * Two shifts per day (MORNING / NIGHT) are supported.
 */
public class CounterClosingDAO {

    public CounterClosingDAO() {
        createTablesIfNeeded();
    }

    // ── DDL ──────────────────────────────────────────────────────────────────────

    private void createTablesIfNeeded() {
        String ddlClosings =
            "CREATE TABLE IF NOT EXISTS counter_closings (" +
            "  id               BIGINT AUTO_INCREMENT PRIMARY KEY," +
            "  closing_date     DATE         NOT NULL," +
            "  user_id          VARCHAR(50)  NOT NULL," +
            "  user_full_name   VARCHAR(120)," +
            "  counter_number   INT          DEFAULT 1," +
            "  branch_code      VARCHAR(20)," +
            "  total_bills      INT          DEFAULT 0," +
            "  total_sales      DECIMAL(12,2) DEFAULT 0.00," +
            "  total_discounts  DECIMAL(12,2) DEFAULT 0.00," +
            "  cash_sales       DECIMAL(12,2) DEFAULT 0.00," +
            "  card_sales       DECIMAL(12,2) DEFAULT 0.00," +
            "  upi_sales        DECIMAL(12,2) DEFAULT 0.00," +
            "  credit_sales     DECIMAL(12,2) DEFAULT 0.00," +
            "  opening_balance  DECIMAL(12,2) DEFAULT 0.00," +
            "  expected_cash    DECIMAL(12,2) DEFAULT 0.00," +
            "  actual_cash      DECIMAL(12,2) DEFAULT 0.00," +
            "  cash_difference  DECIMAL(12,2) DEFAULT 0.00," +
            "  notes            TEXT," +
            "  closed_at        TIMESTAMP    DEFAULT CURRENT_TIMESTAMP" +
            ")";

        // counter_status: one row per COUNTER NUMBER (not per user)
        String ddlStatus =
            "CREATE TABLE IF NOT EXISTS counter_status (" +
            "  branch_code    VARCHAR(10) NOT NULL DEFAULT ''," +
            "  counter_number INT         NOT NULL," +
            "  status         VARCHAR(10) NOT NULL DEFAULT 'CLOSED'," +
            "  shift_type     VARCHAR(10) NOT NULL DEFAULT 'MORNING'," +
            "  opened_at      DATETIME    NULL DEFAULT NULL," +
            "  closed_at      DATETIME    NULL DEFAULT NULL," +
            "  opened_by      VARCHAR(50)," +
            "  closed_by      VARCHAR(50)," +
            "  PRIMARY KEY (branch_code, counter_number)" +
            ")";

        try (Connection conn = DatabaseConfig.getConnection()) {
            // Create counter_closings
            try (Statement s = conn.createStatement()) { s.execute(ddlClosings); }
            catch (SQLException e) { /* already exists */ }

            // Add shift_type column to counter_closings if missing
            try (Statement s = conn.createStatement()) {
                s.execute("ALTER TABLE counter_closings ADD COLUMN shift_type VARCHAR(10) NOT NULL DEFAULT 'MORNING'");
            } catch (SQLException ignored) {}

            // Ensure counter_status exists
            try (Statement s = conn.createStatement()) { s.execute(ddlStatus); }
            catch (SQLException e) { /* already exists */ }

            // Validate counter_status has counter_number column (migration from old user_id schema)
            try (Statement s = conn.createStatement()) {
                s.execute("SELECT counter_number FROM counter_status LIMIT 0");
                // new schema is in place — nothing to do
            } catch (SQLException e) {
                // old schema (user_id PK) — drop and recreate
                try (Statement s2 = conn.createStatement()) {
                    s2.execute("DROP TABLE IF EXISTS counter_status");
                } catch (SQLException ignored) {}
                try (Statement s3 = conn.createStatement()) {
                    s3.execute(ddlStatus.replace("IF NOT EXISTS ", ""));
                } catch (SQLException ignored) {}
            }

        } catch (SQLException e) {
            System.err.println("CounterClosingDAO init warning: " + e.getMessage());
        }
    }

    // ── Counter status (keyed by counter_number) ─────────────────────────────────

    /** Returns the status row for a given counter number, or null if never set (treat as CLOSED). */
    public CounterStatus getStatusByCounter(int counterNumber) throws SQLException {
        String sql = "SELECT * FROM counter_status WHERE counter_number = ? AND branch_code = ?";
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, counterNumber);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                CounterStatus s = new CounterStatus();
                s.counterNumber = counterNumber;
                s.status    = rs.getString("status");
                s.shiftType = rs.getString("shift_type");
                Timestamp oa = rs.getTimestamp("opened_at");
                Timestamp ca = rs.getTimestamp("closed_at");
                if (oa != null) s.openedAt = oa.toLocalDateTime();
                if (ca != null) s.closedAt = ca.toLocalDateTime();
                return s;
            }
        }
    }

    /** Mark a counter of the caller's branch as OPEN for the given shift (recorded as opened by the caller). */
    /** A Salesman (counter.close = Own) may only open, close and record their own counter. */
    private static void requireOwnCounter(int counterNumber) {
        if (!BranchFilter.ownOnly(com.medstore.model.Permission.COUNTER_CLOSE)) return;
        int mine = com.medstore.util.SessionManager.getCurrentUser().getCounterNumber();
        if (counterNumber != mine) {
            throw new SecurityException("You can only open or close your own counter (" + mine + ").");
        }
    }

    public void openCounterByNumber(int counterNumber, String shiftType,
                                    String openedByUserId) throws SQLException {
        requireOwnCounter(counterNumber);
        String by = currentUserId(openedByUserId);
        String sql =
            "INSERT INTO counter_status (branch_code, counter_number, status, shift_type, opened_at, closed_at, opened_by) " +
            "VALUES (?, ?, 'OPEN', ?, NOW(), NULL, ?) " +
            "ON DUPLICATE KEY UPDATE status='OPEN', shift_type=?, opened_at=NOW(), closed_at=NULL, opened_by=?";
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, BranchFilter.writeBranch());
            ps.setInt(2, counterNumber);
            ps.setString(3, shiftType);
            ps.setString(4, by);
            ps.setString(5, shiftType);
            ps.setString(6, by);
            ps.executeUpdate();
        }
    }

    /** Mark a counter of the caller's branch as CLOSED (recorded as closed by the caller). */
    public void closeCounterByNumber(int counterNumber, String closedByUserId) throws SQLException {
        requireOwnCounter(counterNumber);
        String by = currentUserId(closedByUserId);
        String sql =
            "INSERT INTO counter_status (branch_code, counter_number, status, shift_type, closed_at, closed_by) " +
            "VALUES (?, ?, 'CLOSED', 'MORNING', NOW(), ?) " +
            "ON DUPLICATE KEY UPDATE status='CLOSED', closed_at=NOW(), closed_by=?";
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, BranchFilter.writeBranch());
            ps.setInt(2, counterNumber);
            ps.setString(3, by);
            ps.setString(4, by);
            ps.executeUpdate();
        }
    }

    private static String currentUserId(String fallback) {
        com.medstore.model.User u = com.medstore.util.SessionManager.getCurrentUser();
        return u != null ? u.getUserId() : fallback;
    }

    // ── User lookup by counter ────────────────────────────────────────────────────

    /** Returns the user_id of the active salesman assigned to the given counter in the caller's branch, or null. */
    public String getUserIdForCounter(int counterNumber) throws SQLException {
        String sql = "SELECT user_id FROM users WHERE counter_number = ? AND branch_code = ? AND is_active = TRUE LIMIT 1";
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, counterNumber);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("user_id") : null;
            }
        }
    }

    /** Returns the full name of the active salesman on the given counter in the caller's branch, or "Unassigned". */
    public String getUserNameForCounter(int counterNumber) throws SQLException {
        String sql = "SELECT full_name FROM users WHERE counter_number = ? AND branch_code = ? AND is_active = TRUE LIMIT 1";
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, counterNumber);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString("full_name") : "Unassigned";
            }
        }
    }

    // ── Read — today's sales summary for a cashier ───────────────────────────────

    public CounterClosing loadTodaySummary(String userId, LocalDate date) throws SQLException {
        String sql =
            "SELECT " +
            "  COUNT(*)                                                        AS total_bills, " +
            "  COALESCE(SUM(total_amount),   0)                                AS total_sales, " +
            "  COALESCE(SUM(discount_amount),0)                                AS total_discounts, " +
            "  COALESCE(SUM(CASE WHEN payment_method='CASH'      THEN total_amount ELSE 0 END),0) AS cash_sales, " +
            "  COALESCE(SUM(CASE WHEN payment_method='EASYPAISA' THEN total_amount ELSE 0 END),0) AS card_sales, " +
            "  0 AS upi_sales, " +
            "  COALESCE(SUM(CASE WHEN payment_method='CREDIT'    THEN total_amount ELSE 0 END),0) AS credit_sales " +
            "FROM bills " +
            "WHERE DATE(bill_date) = ? AND salesman_user_id = ? AND status = 'COMPLETED'";

        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(date));
            ps.setString(2, userId);
            try (ResultSet rs = ps.executeQuery()) {
                CounterClosing cc = new CounterClosing();
                cc.setClosingDate(date);
                cc.setUserId(userId);
                if (rs.next()) {
                    cc.setTotalBills(rs.getInt("total_bills"));
                    cc.setTotalSales(rs.getBigDecimal("total_sales"));
                    cc.setTotalDiscounts(rs.getBigDecimal("total_discounts"));
                    cc.setCashSales(rs.getBigDecimal("cash_sales"));
                    cc.setCardSales(rs.getBigDecimal("card_sales"));
                    cc.setUpiSales(rs.getBigDecimal("upi_sales"));
                    cc.setCreditSales(rs.getBigDecimal("credit_sales"));
                }
                return cc;
            }
        }
    }

    // ── Write ────────────────────────────────────────────────────────────────────

    public void save(CounterClosing cc) throws SQLException {
        requireOwnCounter(cc.getCounterNumber());
        String sql =
            "INSERT INTO counter_closings " +
            "(closing_date,shift_type,user_id,user_full_name,counter_number,branch_code," +
            " total_bills,total_sales,total_discounts," +
            " cash_sales,card_sales,upi_sales,credit_sales," +
            " opening_balance,expected_cash,actual_cash,cash_difference,notes) " +
            "VALUES (?,?,?,?,?,?, ?,?,?, ?,?,?,?, ?,?,?,?,?)";

        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setDate(1,   Date.valueOf(cc.getClosingDate()));
            ps.setString(2, cc.getShiftType() != null ? cc.getShiftType() : "MORNING");
            ps.setString(3, cc.getUserId());
            ps.setString(4, cc.getUserFullName());
            ps.setInt(5,    cc.getCounterNumber());
            cc.setBranchCode(BranchFilter.writeBranch());
            ps.setString(6, cc.getBranchCode());
            ps.setInt(7,     cc.getTotalBills());
            ps.setBigDecimal(8,  cc.getTotalSales()     != null ? cc.getTotalSales()     : BigDecimal.ZERO);
            ps.setBigDecimal(9,  cc.getTotalDiscounts() != null ? cc.getTotalDiscounts() : BigDecimal.ZERO);
            ps.setBigDecimal(10, cc.getCashSales()      != null ? cc.getCashSales()      : BigDecimal.ZERO);
            ps.setBigDecimal(11, cc.getCardSales()      != null ? cc.getCardSales()      : BigDecimal.ZERO);
            ps.setBigDecimal(12, cc.getUpiSales()       != null ? cc.getUpiSales()       : BigDecimal.ZERO);
            ps.setBigDecimal(13, cc.getCreditSales()    != null ? cc.getCreditSales()    : BigDecimal.ZERO);
            ps.setBigDecimal(14, cc.getOpeningBalance() != null ? cc.getOpeningBalance() : BigDecimal.ZERO);
            ps.setBigDecimal(15, cc.getExpectedCash()   != null ? cc.getExpectedCash()   : BigDecimal.ZERO);
            ps.setBigDecimal(16, cc.getActualCash()     != null ? cc.getActualCash()     : BigDecimal.ZERO);
            ps.setBigDecimal(17, cc.getCashDifference() != null ? cc.getCashDifference() : BigDecimal.ZERO);
            ps.setString(18, cc.getNotes());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) cc.setId(keys.getLong(1));
            }
        }
    }

    // ── Check today ──────────────────────────────────────────────────────────────

    /** Returns today's closing record for a specific user/shift, or null if not yet closed. */
    public CounterClosing findTodaysClosingByShift(String userId, LocalDate date, String shiftType)
            throws SQLException {
        String sql =
            "SELECT * FROM counter_closings WHERE user_id=? AND closing_date=? AND shift_type=? LIMIT 1";
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setDate(2, Date.valueOf(date));
            ps.setString(3, shiftType);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    public BigDecimal getLastActualCash(String userId) throws SQLException {
        String sql =
            "SELECT actual_cash FROM counter_closings WHERE user_id=? " +
            "ORDER BY closing_date DESC, closed_at DESC LIMIT 1";
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBigDecimal("actual_cash") : BigDecimal.ZERO;
            }
        }
    }

    // ── History ──────────────────────────────────────────────────────────────────

    public List<CounterClosing> getRecentClosings(String userId, int limit) throws SQLException {
        String sql =
            "SELECT * FROM counter_closings WHERE user_id=? " +
            "ORDER BY closing_date DESC, closed_at DESC LIMIT ?";
        List<CounterClosing> list = new ArrayList<>();
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    /** All closings across all users — for admin dashboard / counter closing view. */
    public List<CounterClosing> getAllRecentClosings(int limit) throws SQLException {
        String sql =
            "SELECT * FROM counter_closings WHERE 1=1" + BranchFilter.and("branch_code") +
            " ORDER BY closing_date DESC, closed_at DESC LIMIT ?";
        List<CounterClosing> list = new ArrayList<>();
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            int i = BranchFilter.bind(ps, 1);
            ps.setInt(i, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    // ── Mapping ──────────────────────────────────────────────────────────────────

    private CounterClosing map(ResultSet rs) throws SQLException {
        CounterClosing cc = new CounterClosing();
        cc.setId(rs.getLong("id"));
        cc.setClosingDate(rs.getDate("closing_date").toLocalDate());
        cc.setUserId(rs.getString("user_id"));
        cc.setUserFullName(rs.getString("user_full_name"));
        cc.setCounterNumber(rs.getInt("counter_number"));
        cc.setBranchCode(rs.getString("branch_code"));
        cc.setTotalBills(rs.getInt("total_bills"));
        cc.setTotalSales(rs.getBigDecimal("total_sales"));
        cc.setTotalDiscounts(rs.getBigDecimal("total_discounts"));
        cc.setCashSales(rs.getBigDecimal("cash_sales"));
        cc.setCardSales(rs.getBigDecimal("card_sales"));
        cc.setUpiSales(rs.getBigDecimal("upi_sales"));
        cc.setCreditSales(rs.getBigDecimal("credit_sales"));
        cc.setOpeningBalance(rs.getBigDecimal("opening_balance"));
        cc.setExpectedCash(rs.getBigDecimal("expected_cash"));
        cc.setActualCash(rs.getBigDecimal("actual_cash"));
        cc.setCashDifference(rs.getBigDecimal("cash_difference"));
        cc.setNotes(rs.getString("notes"));
        try { cc.setShiftType(rs.getString("shift_type")); } catch (SQLException ignored) {}
        Timestamp ts = rs.getTimestamp("closed_at");
        if (ts != null) cc.setClosedAt(ts.toLocalDateTime());
        return cc;
    }

    // ── Inner class: status row ───────────────────────────────────────────────────

    public static class CounterStatus {
        public int           counterNumber;
        public String        status;    // "OPEN" or "CLOSED"
        public String        shiftType; // "MORNING" or "NIGHT"
        public LocalDateTime openedAt;
        public LocalDateTime closedAt;

        public boolean isOpen()   { return "OPEN".equals(status); }
        public boolean isClosed() { return !isOpen(); }
    }
}
