package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.UdharPayment;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class UdharPaymentDAO {

    // Create the table the first time this DAO is used
    static {
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement()) {
            st.executeUpdate(
                "CREATE TABLE IF NOT EXISTS udhar_payments (" +
                "  id            BIGINT       PRIMARY KEY AUTO_INCREMENT," +
                "  customer_id   BIGINT       NOT NULL," +
                "  amount        DECIMAL(12,2) NOT NULL," +
                "  payment_mode  VARCHAR(20)  DEFAULT 'CASH'," +
                "  notes         TEXT," +
                "  received_by   VARCHAR(100)," +
                "  received_at   TIMESTAMP    DEFAULT CURRENT_TIMESTAMP," +
                "  branch_code   VARCHAR(10)," +
                "  FOREIGN KEY (customer_id) REFERENCES customers(id)" +
                ")"
            );
        } catch (Exception ignored) {}
    }

    private static final String SQL_INSERT =
        "INSERT INTO udhar_payments (customer_id, amount, payment_mode, notes, received_by, branch_code) " +
        "VALUES (?,?,?,?,?,?)";

    private static final String SQL_BY_CUSTOMER =
        "SELECT p.*, c.name AS customer_name FROM udhar_payments p " +
        "JOIN customers c ON c.id = p.customer_id " +
        "WHERE p.customer_id = ?" + BranchFilter.view("c.branch_code") + " ORDER BY p.received_at DESC";

    private static final String SQL_ALL_RECENT =
        "SELECT p.*, c.name AS customer_name FROM udhar_payments p " +
        "JOIN customers c ON c.id = p.customer_id " +
        "WHERE 1=1";

    // ── Public API ─────────────────────────────────────────────────────────────

    /** Records a payment receipt. Returns the generated id. */
    public long insert(UdharPayment payment) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, payment.getCustomerId());
            ps.setBigDecimal(2, payment.getAmount());
            ps.setString(3, payment.getPaymentMode() != null ? payment.getPaymentMode() : "CASH");
            ps.setString(4, payment.getNotes());
            ps.setString(5, payment.getReceivedBy());
            ps.setString(6, BranchFilter.writeBranch());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) { payment.setId(gk.getLong(1)); return payment.getId(); }
            }
        }
        return -1;
    }

    /** All payment receipts for a single customer, newest first. */
    public List<UdharPayment> findByCustomer(long customerId) throws SQLException {
        List<UdharPayment> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BY_CUSTOMER)) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    /** Sum of all payments received on a specific date. */
    public BigDecimal getTotalReceivedOnDate(java.time.LocalDate date) throws SQLException {
        String sql = "SELECT COALESCE(SUM(amount), 0) FROM udhar_payments WHERE DATE(received_at) = ?" + BranchFilter.and("branch_code");
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, java.sql.Date.valueOf(date));
            BranchFilter.bind(ps, 2);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO;
            }
        }
    }

    /** Count of payment receipts on a specific date. */
    public int getCountOnDate(java.time.LocalDate date) throws SQLException {
        String sql = "SELECT COUNT(*) FROM udhar_payments WHERE DATE(received_at) = ?" + BranchFilter.and("branch_code");
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, java.sql.Date.valueOf(date));
            BranchFilter.bind(ps, 2);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /** All payment receipts on a specific date (for the closing report detail). */
    public List<UdharPayment> findByDate(java.time.LocalDate date) throws SQLException {
        String sql =
            "SELECT p.*, c.name AS customer_name FROM udhar_payments p " +
            "JOIN customers c ON c.id = p.customer_id " +
            "WHERE DATE(p.received_at) = ?" + BranchFilter.and("p.branch_code") + " ORDER BY p.received_at DESC";
        List<UdharPayment> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, java.sql.Date.valueOf(date));
            BranchFilter.bind(ps, 2);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    /** Recent receipts across all customers, in the request's branch view (for the ledger overview). */
    public List<UdharPayment> findAllRecent() throws SQLException {
        List<UdharPayment> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 SQL_ALL_RECENT + BranchFilter.and("p.branch_code") + " ORDER BY p.received_at DESC LIMIT 200")) {
            BranchFilter.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    // ── Mapping ────────────────────────────────────────────────────────────────

    private UdharPayment map(ResultSet rs) throws SQLException {
        UdharPayment p = new UdharPayment();
        p.setId(rs.getLong("id"));
        p.setCustomerId(rs.getLong("customer_id"));
        p.setCustomerName(rs.getString("customer_name"));
        p.setAmount(rs.getBigDecimal("amount"));
        p.setPaymentMode(rs.getString("payment_mode"));
        p.setNotes(rs.getString("notes"));
        p.setReceivedBy(rs.getString("received_by"));
        Timestamp ts = rs.getTimestamp("received_at");
        if (ts != null) p.setReceivedAt(ts.toLocalDateTime());
        return p;
    }
}
