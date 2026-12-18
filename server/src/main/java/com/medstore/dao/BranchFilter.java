package com.medstore.dao;

import com.medstore.util.SessionManager;

import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Adds the "which branch may this request see" condition to read queries.
 *
 * Usage:
 *   String sql = "SELECT ... FROM bills b WHERE b.status='ACTIVE'" + BranchFilter.and("b.branch_code");
 *   int i = 1; ps.setX(i++, ...); i = BranchFilter.bind(ps, i);
 *
 * Inside a remote request the filter is the caller's own branch; a main-branch admin
 * who chose "All branches" gets no filter. Outside a request (server start-up jobs)
 * there is no filter.
 */
public final class BranchFilter {

    private BranchFilter() {}

    /** Branch to filter on, or null for no filter. */
    public static String current() {
        return SessionManager.scope() == null ? null : SessionManager.viewBranch();
    }

    /** " AND column = ?" or "" */
    public static String and(String column) {
        return current() == null ? "" : " AND " + column + " = ?";
    }

    /** " WHERE column = ?" or "" */
    public static String where(String column) {
        return current() == null ? "" : " WHERE " + column + " = ?";
    }

    /** Binds the branch parameter (if any) at index i; returns the next free index. */
    public static int bind(PreparedStatement ps, int i) throws SQLException {
        String b = current();
        if (b != null) ps.setString(i++, b);
        return i;
    }

    /**
     * SQL condition using the connection's @view_branch session variable (set by
     * DatabaseConfig.getConnection()); needs no parameter binding. Use in static SQL:
     *   "... WHERE p.status='X'" + BranchFilter.VIEW_P + " ORDER BY ..."
     */
    public static String view(String column) {
        return " AND (@view_branch IS NULL OR " + column + " = @view_branch)";
    }

    /** Same, for queries whose WHERE clause starts with it. */
    public static String viewWhere(String column) {
        return " WHERE (@view_branch IS NULL OR " + column + " = @view_branch)";
    }

    /**
     * " AND column = ?" when the caller's access to {@code p} is OWN (e.g. a Salesman sees only
     * the bills they made), otherwise "". Bind with {@link #bindOwn}.
     */
    public static String own(com.medstore.model.Permission p, String column) {
        return ownOnly(p) ? " AND " + column + " = ?" : "";
    }

    public static int bindOwn(com.medstore.model.Permission p, PreparedStatement ps, int i) throws SQLException {
        if (ownOnly(p)) ps.setString(i++, SessionManager.getCurrentUser().getUserId());
        return i;
    }

    public static boolean ownOnly(com.medstore.model.Permission p) {
        return SessionManager.scope() != null && SessionManager.access(p) == com.medstore.model.Permission.Access.OWN;
    }

    /** Branch that new rows are written to (the caller's own branch). */
    public static String writeBranch() {
        return SessionManager.writeBranch();
    }
}
