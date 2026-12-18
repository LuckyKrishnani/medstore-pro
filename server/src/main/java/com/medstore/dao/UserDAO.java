package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.User;
import com.medstore.model.UserRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class UserDAO {

    private static final Logger log = LoggerFactory.getLogger(UserDAO.class);

    // ── Queries ───────────────────────────────────────────────────────────────

    private static final String SQL_FIND_BY_ID =
        "SELECT * FROM users WHERE user_id = ? AND is_active = TRUE";

    private static final String SQL_FIND_ALL =
        "SELECT * FROM users ORDER BY role, user_id";

    private static final String SQL_INSERT =
        "INSERT INTO users (user_id, full_name, password_hash, role, branch_code, counter_number, is_active) " +
        "VALUES (?,?,?,?,?,?,?)";

    private static final String SQL_UPDATE =
        "UPDATE users SET full_name=?, password_hash=?, role=?, branch_code=?, " +
        "counter_number=?, is_active=? WHERE id=?";

    private static final String SQL_LAST_LOGIN =
        "UPDATE users SET last_login=NOW() WHERE user_id=?";

    private static final String SQL_NEXT_SALESMAN =
        "SELECT user_id FROM users WHERE user_id LIKE 'SM-%' ORDER BY user_id DESC LIMIT 1";

    // ── Public API ────────────────────────────────────────────────────────────

    public Optional<User> findByUserId(String userId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_ID)) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    public List<User> findAll() throws SQLException {
        List<User> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_FIND_ALL)) {
            while (rs.next()) list.add(map(rs));
        }
        return list;
    }

    public long insert(User u) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, u.getUserId());
            ps.setString(2, u.getFullName());
            ps.setString(3, u.getPasswordHash());
            ps.setString(4, u.getRole().name());
            ps.setString(5, u.getBranchCode());
            ps.setInt(6, u.getCounterNumber());
            ps.setBoolean(7, true);
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) { u.setId(gk.getLong(1)); return u.getId(); }
            }
        }
        return -1;
    }

    public void update(User u) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_UPDATE)) {
            ps.setString(1, u.getFullName());
            ps.setString(2, u.getPasswordHash());
            ps.setString(3, u.getRole().name());
            ps.setString(4, u.getBranchCode());
            ps.setInt(5, u.getCounterNumber());
            ps.setBoolean(6, u.isActive());
            ps.setLong(7, u.getId());
            ps.executeUpdate();
        }
    }

    public void updateLastLogin(String userId) {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_LAST_LOGIN)) {
            ps.setString(1, userId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Failed to update last_login for {}", userId, e);
        }
    }

    /**
     * Auto-generates next SM-XXX user ID (SM-001, SM-002, …).
     */
    public String nextSalesmanId() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_NEXT_SALESMAN)) {
            if (rs.next()) {
                String last = rs.getString("user_id"); // SM-012
                int n = Integer.parseInt(last.substring(3)) + 1;
                return String.format("SM-%03d", n);
            }
            return "SM-001";
        }
    }

    // ── Server-only helpers used by AccountService (UserDAO is never remotely callable) ──

    /** Any user by id, including deactivated ones. */
    public Optional<User> findAnyByUserId(String userId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM users WHERE user_id = ?")) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    /** Users of one branch, or of all branches when branchCode is null. */
    public List<User> findByBranch(String branchCode) throws SQLException {
        String sql = branchCode == null
                ? SQL_FIND_ALL
                : "SELECT * FROM users WHERE branch_code = ? ORDER BY role, user_id";
        List<User> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            if (branchCode != null) ps.setString(1, branchCode);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    /** Name / counter / active flag only — never touches role, branch or password. */
    public void updateProfile(String userId, String fullName, int counterNumber, boolean active) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE users SET full_name=?, counter_number=?, is_active=? WHERE user_id=?")) {
            ps.setString(1, fullName);
            ps.setInt(2, counterNumber);
            ps.setBoolean(3, active);
            ps.setString(4, userId);
            ps.executeUpdate();
        }
    }

    public void updatePasswordHash(String userId, String hash) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE users SET password_hash=? WHERE user_id=?")) {
            ps.setString(1, hash);
            ps.setString(2, userId);
            ps.executeUpdate();
        }
    }

    /** BCrypt hash of the user's manager-approval PIN, or null if none is set. */
    public String getApprovalPinHash(String userId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT approval_pin_hash FROM users WHERE user_id=?")) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        }
    }

    public void setApprovalPinHash(String userId, String hash) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE users SET approval_pin_hash=? WHERE user_id=?")) {
            ps.setString(1, hash);
            ps.setString(2, userId);
            ps.executeUpdate();
        }
    }

    public boolean anyUserExists() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT 1 FROM users LIMIT 1")) {
            return rs.next();
        }
    }

    // ── Mapping ───────────────────────────────────────────────────────────────

    private User map(ResultSet rs) throws SQLException {
        User u = new User();
        u.setId(rs.getLong("id"));
        u.setUserId(rs.getString("user_id"));
        u.setFullName(rs.getString("full_name"));
        u.setPasswordHash(rs.getString("password_hash"));
        u.setRole(UserRole.parse(rs.getString("role")));
        u.setBranchCode(rs.getString("branch_code"));
        u.setCounterNumber(rs.getInt("counter_number"));
        u.setActive(rs.getBoolean("is_active"));
        Timestamp ll = rs.getTimestamp("last_login");
        if (ll != null) u.setLastLogin(ll.toLocalDateTime());
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) u.setCreatedAt(ca.toLocalDateTime());
        return u;
    }
}
