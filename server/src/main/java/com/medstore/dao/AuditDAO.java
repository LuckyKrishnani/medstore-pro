package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.AuditEntry;
import com.medstore.util.Approvals;
import com.medstore.util.SessionManager;

import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Audit log. Writes happen inside the business transaction (Connection passed in),
 * so an action and its audit line are saved together or not at all. The log is
 * append-only: there is no update or delete.
 *
 * Actions: BILL_CANCEL, BILL_EDIT, SALE_RETURN, DISCOUNT_OVER_LIMIT, PRICE_CHANGE,
 * STOCK_ADJUST, SUPPLIER_RETURN, TRANSFER_DISPATCH, TRANSFER_RECEIVE, TRANSFER_CANCEL,
 * INVENTORY_CLEAR, USER_CHANGE, PASSWORD_RESET, PIN_SET.
 */
public class AuditDAO {

    /** Records one action by the current user in their own branch. */
    public static void log(Connection c, String action, String entity, String entityRef,
                           String oldValue, String newValue, String details) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO audit_log (branch_code, user_id, action, entity, entity_ref, old_value, " +
                "new_value, approved_by, details) VALUES (?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, SessionManager.scope() != null ? BranchFilter.writeBranch() : null);
            ps.setString(2, SessionManager.getCurrentUser() != null ? SessionManager.getCurrentUser().getUserId() : "SYSTEM");
            ps.setString(3, action);
            ps.setString(4, entity);
            ps.setString(5, cut(entityRef, 100));
            ps.setString(6, oldValue);
            ps.setString(7, newValue);
            ps.setString(8, SessionManager.scope() != null ? Approvals.current() : null);
            ps.setString(9, cut(details, 500));
            ps.executeUpdate();
        }
    }

    /** Same, in its own short transaction (for actions that have no transaction of their own). */
    public static void log(String action, String entity, String entityRef,
                           String oldValue, String newValue, String details) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            log(c, action, entity, entityRef, oldValue, newValue, details);
        }
    }

    /**
     * Audit lines for the date range, newest first. Follows the branch view
     * (own branch, or any/all branches for head office).
     *
     * @param action filter, or null/blank for all actions
     * @param userId filter, or null/blank for all users
     */
    public List<AuditEntry> search(LocalDate from, LocalDate to, String action, String userId) throws SQLException {
        StringBuilder sql = new StringBuilder(
            "SELECT * FROM audit_log WHERE created_at >= ? AND created_at < ?" + BranchFilter.view("branch_code"));
        if (action != null && !action.isBlank()) sql.append(" AND action = ?");
        if (userId != null && !userId.isBlank()) sql.append(" AND (user_id = ? OR approved_by = ?)");
        sql.append(" ORDER BY id DESC LIMIT 2000");
        List<AuditEntry> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql.toString())) {
            int i = 1;
            ps.setTimestamp(i++, Timestamp.valueOf(from.atStartOfDay()));
            ps.setTimestamp(i++, Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
            if (action != null && !action.isBlank()) ps.setString(i++, action.trim());
            if (userId != null && !userId.isBlank()) {
                ps.setString(i++, userId.trim().toUpperCase());
                ps.setString(i++, userId.trim().toUpperCase());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(map(rs));
            }
        }
        return out;
    }

    private static AuditEntry map(ResultSet rs) throws SQLException {
        AuditEntry e = new AuditEntry();
        e.setId(rs.getLong("id"));
        Timestamp t = rs.getTimestamp("created_at");
        if (t != null) e.setCreatedAt(t.toLocalDateTime());
        e.setBranchCode(rs.getString("branch_code"));
        e.setUserId(rs.getString("user_id"));
        e.setAction(rs.getString("action"));
        e.setEntity(rs.getString("entity"));
        e.setEntityRef(rs.getString("entity_ref"));
        e.setOldValue(rs.getString("old_value"));
        e.setNewValue(rs.getString("new_value"));
        e.setApprovedBy(rs.getString("approved_by"));
        e.setDetails(rs.getString("details"));
        return e;
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
