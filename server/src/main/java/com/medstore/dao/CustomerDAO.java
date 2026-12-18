package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.Customer;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Udhar (credit) customers. Each customer belongs to one branch: reads follow the branch view, and
 * every change is limited to the caller's own branch (an id from another branch is refused).
 * The same phone number may exist as a customer in two branches.
 */
public class CustomerDAO {

    // Auto-add notes column if the customers table was created before it existed
    static {
        try (Connection c = DatabaseConfig.getConnection(); Statement st = c.createStatement()) {
            st.executeUpdate("ALTER TABLE customers ADD COLUMN notes TEXT NULL");
        } catch (Exception ignored) {} // column already exists — safe to ignore
    }

    private static final String SQL_FIND_ALL =
        "SELECT * FROM customers WHERE is_active = TRUE" + BranchFilter.view("branch_code") + " ORDER BY name";

    private static final String SQL_FIND_BY_ID =
        "SELECT * FROM customers WHERE id = ?" + BranchFilter.view("branch_code");

    private static final String SQL_SEARCH =
        "SELECT * FROM customers WHERE is_active = TRUE " +
        "AND (name LIKE ? OR phone LIKE ? OR customer_code LIKE ?)" + BranchFilter.view("branch_code") +
        " ORDER BY name LIMIT 50";

    private static final String SQL_FIND_OUTSTANDING =
        "SELECT * FROM customers WHERE is_active = TRUE AND current_balance > 0" + BranchFilter.view("branch_code") +
        " ORDER BY current_balance DESC";

    private static final String SQL_INSERT =
        "INSERT INTO customers (customer_code, name, phone, email, address, credit_limit, " +
        "current_balance, notes, branch_code) VALUES (?,?,?,?,?,?,0.00,?,?)";

    private static final String SQL_UPDATE =
        "UPDATE customers SET name=?, phone=?, email=?, address=?, credit_limit=?, notes=?, " +
        "is_active=? WHERE id=? AND branch_code=?";

    private static final String SQL_NEXT_CODE =
        "SELECT COALESCE(MAX(CAST(SUBSTRING(customer_code,4) AS UNSIGNED)),0)+1 " +
        "FROM customers WHERE customer_code LIKE 'CUS%'";

    // ── Public API ─────────────────────────────────────────────────────────────

    public List<Customer> findAll() throws SQLException {
        List<Customer> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_FIND_ALL)) {
            while (rs.next()) list.add(map(rs));
        }
        return list;
    }

    public Optional<Customer> findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_ID)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    public List<Customer> search(String term) throws SQLException {
        String q = "%" + term + "%";
        List<Customer> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_SEARCH)) {
            ps.setString(1, q); ps.setString(2, q); ps.setString(3, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    /** Returns all customers who still have an outstanding balance. */
    public List<Customer> findWithOutstanding() throws SQLException {
        List<Customer> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_FIND_OUTSTANDING)) {
            while (rs.next()) list.add(map(rs));
        }
        return list;
    }

    public long insert(Customer cust) throws SQLException {
        if (cust.getCreditLimit() != null && cust.getCreditLimit().signum() > 0) {
            com.medstore.util.Approvals.require(com.medstore.model.Permission.UDHAR_LIMIT,
                    "Giving \"" + cust.getName() + "\" a credit limit");
        }
        cust.setBranchCode(BranchFilter.writeBranch());
        String code = nextCustomerCode();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, code);
            ps.setString(2, cust.getName());
            ps.setString(3, cust.getPhone());
            ps.setString(4, cust.getEmail());
            ps.setString(5, cust.getAddress());
            ps.setBigDecimal(6, cust.getCreditLimit() != null ? cust.getCreditLimit() : BigDecimal.ZERO);
            ps.setString(7, cust.getNotes());
            ps.setString(8, BranchFilter.writeBranch());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) {
                    cust.setId(gk.getLong(1));
                    cust.setCustomerCode(code);
                    return cust.getId();
                }
            }
        }
        return -1;
    }

    public void update(Customer cust) throws SQLException {
        Customer stored = ownCustomer(cust.getId());
        BigDecimal newLimit = cust.getCreditLimit() != null ? cust.getCreditLimit() : BigDecimal.ZERO;
        BigDecimal oldLimit = stored.getCreditLimit() != null ? stored.getCreditLimit() : BigDecimal.ZERO;
        if (newLimit.compareTo(oldLimit) != 0) {
            com.medstore.util.Approvals.require(com.medstore.model.Permission.UDHAR_LIMIT,
                    "Changing the credit limit of \"" + stored.getName() + "\"");
        }
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_UPDATE)) {
            ps.setString(1,  cust.getName());
            ps.setString(2,  cust.getPhone());
            ps.setString(3,  cust.getEmail());
            ps.setString(4,  cust.getAddress());
            ps.setBigDecimal(5, cust.getCreditLimit() != null ? cust.getCreditLimit() : BigDecimal.ZERO);
            ps.setString(6,  cust.getNotes());
            ps.setBoolean(7, cust.isActive());
            ps.setLong(8,    cust.getId());
            ps.setString(9,  BranchFilter.writeBranch());
            ps.executeUpdate();
        }
        if (newLimit.compareTo(oldLimit) != 0) {
            AuditDAO.log("CREDIT_LIMIT", "CUSTOMER", stored.getCustomerCode(), oldLimit.toPlainString(),
                    newLimit.toPlainString(), stored.getName());
        }
    }

    /**
     * Adds delta to customer's current_balance atomically.
     * delta > 0  → customer owes more  (new credit sale)
     * delta < 0  → customer paid back  (payment received)
     * Must be called within an open connection/transaction.
     */
    public void adjustBalance(Connection conn, long customerId, BigDecimal delta) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE customers SET current_balance = current_balance + ? WHERE id = ? AND branch_code = ?")) {
            ps.setBigDecimal(1, delta);
            ps.setLong(2, customerId);
            ps.setString(3, BranchFilter.writeBranch());
            if (ps.executeUpdate() == 0) throw new IllegalArgumentException("That customer belongs to another branch");
        }
    }

    /** Sum of current_balance across all active customers (total Udhar outstanding). */
    public BigDecimal getTotalOutstanding() throws SQLException {
        String sql = "SELECT COALESCE(SUM(current_balance), 0) FROM customers WHERE is_active = TRUE AND current_balance > 0"
                + BranchFilter.view("branch_code");
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO;
        }
    }

    /** Count of customers who have an outstanding balance. */
    public int getOutstandingCustomerCount() throws SQLException {
        String sql = "SELECT COUNT(*) FROM customers WHERE is_active = TRUE AND current_balance > 0"
                + BranchFilter.view("branch_code");
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    /**
     * Records a payment received from a customer (standalone transaction).
     * Decreases current_balance by paymentAmount.
     */
    public void receivePayment(long customerId, BigDecimal paymentAmount) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                "UPDATE customers SET current_balance = current_balance - ? WHERE id = ? AND branch_code = ?")) {
            ps.setBigDecimal(1, paymentAmount);
            ps.setLong(2, customerId);
            ps.setString(3, BranchFilter.writeBranch());
            if (ps.executeUpdate() == 0) throw new IllegalArgumentException("That customer belongs to another branch");
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    /** The customer, if it belongs to the caller's own branch. */
    private Customer ownCustomer(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM customers WHERE id = ? AND branch_code = ?")) {
            ps.setLong(1, id);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("That customer belongs to another branch");
                return map(rs);
            }
        }
    }

    private String nextCustomerCode() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_NEXT_CODE)) {
            int next = rs.next() ? rs.getInt(1) : 1;
            return String.format("CUS%04d", next);
        }
    }

    private Customer map(ResultSet rs) throws SQLException {
        Customer cust = new Customer();
        cust.setId(rs.getLong("id"));
        cust.setCustomerCode(rs.getString("customer_code"));
        cust.setName(rs.getString("name"));
        cust.setPhone(rs.getString("phone"));
        cust.setEmail(rs.getString("email"));
        cust.setAddress(rs.getString("address"));
        cust.setCreditLimit(rs.getBigDecimal("credit_limit"));
        cust.setCurrentBalance(rs.getBigDecimal("current_balance"));
        cust.setActive(rs.getBoolean("is_active"));
        try { cust.setNotes(rs.getString("notes")); } catch (SQLException ignored) {}
        try { cust.setBranchCode(rs.getString("branch_code")); } catch (SQLException ignored) {}
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) cust.setCreatedAt(ca.toLocalDateTime());
        Timestamp ua = rs.getTimestamp("updated_at");
        if (ua != null) cust.setUpdatedAt(ua.toLocalDateTime());
        return cust;
    }
}
