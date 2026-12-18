package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.CashFlowEntry;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class CashFlowDAO {

    private static final String SQL_INSERT =
        "INSERT INTO cash_flow (entry_date,entry_type,reference_number,description," +
        "credit_amount,debit_amount,running_balance,branch_code,user_id) " +
        "VALUES (?,?,?,?,?,?,?,?,?)";

    private static final String SQL_LAST_BALANCE =
        "SELECT running_balance FROM cash_flow WHERE branch_code=? ORDER BY id DESC LIMIT 1 FOR UPDATE";

    private static final String SQL_FIND_BY_DATE_RANGE =
        "SELECT * FROM cash_flow WHERE entry_date BETWEEN ? AND ?";

    private static final String SQL_DAILY_SUMMARY =
        "SELECT COALESCE(SUM(credit_amount),0) AS total_credit, " +
        "COALESCE(SUM(debit_amount),0) AS total_debit " +
        "FROM cash_flow WHERE DATE(entry_date)=?";

    /**
     * Inserts a cash-flow entry within an existing transaction.
     * Branch and user always come from the logged-in caller; the running balance is
     * per branch and computed under a row lock.
     */
    public void insert(Connection conn, CashFlowEntry entry) throws SQLException {
        entry.setBranchCode(BranchFilter.writeBranch());
        if (com.medstore.util.SessionManager.getCurrentUser() != null) {
            entry.setUserId(com.medstore.util.SessionManager.getCurrentUser().getUserId());
        }
        BigDecimal balance = getLastBalance(conn, entry.getBranchCode());
        balance = balance.add(entry.getCreditAmount() != null ? entry.getCreditAmount() : BigDecimal.ZERO)
                         .subtract(entry.getDebitAmount() != null ? entry.getDebitAmount() : BigDecimal.ZERO);
        entry.setRunningBalance(balance);

        try (PreparedStatement ps = conn.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
            ps.setTimestamp(1, Timestamp.valueOf(entry.getEntryDate() != null ? entry.getEntryDate() : LocalDateTime.now()));
            ps.setString(2, entry.getEntryType());
            ps.setString(3, entry.getReferenceNumber());
            ps.setString(4, entry.getDescription());
            ps.setBigDecimal(5, entry.getCreditAmount() != null ? entry.getCreditAmount() : BigDecimal.ZERO);
            ps.setBigDecimal(6, entry.getDebitAmount() != null ? entry.getDebitAmount() : BigDecimal.ZERO);
            ps.setBigDecimal(7, balance);
            ps.setString(8, entry.getBranchCode());
            ps.setString(9, entry.getUserId());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) entry.setId(gk.getLong(1));
            }
        }
    }

    /** Manual cash-book entry from the UI, in its own transaction. */
    public CashFlowEntry insert(CashFlowEntry entry) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                insert(c, entry);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
        return entry;
    }

    public BigDecimal getLastBalance(Connection conn, String branchCode) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SQL_LAST_BALANCE)) {
            ps.setString(1, branchCode);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBigDecimal("running_balance") : BigDecimal.ZERO;
            }
        }
    }

    /**
     * Entries in the request's branch view. The branchCode argument is kept for
     * compatibility but ignored: the branch comes from the login token (and, for the
     * main-branch admin, the branch picker).
     */
    public List<CashFlowEntry> findByDateRange(LocalDateTime from, LocalDateTime to,
                                                String branchCode) throws SQLException {
        List<CashFlowEntry> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 SQL_FIND_BY_DATE_RANGE + BranchFilter.and("branch_code") + " ORDER BY entry_date DESC")) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            BranchFilter.bind(ps, 3);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    /** Daily credit/debit totals in the request's branch view (branchCode argument ignored). */
    public BigDecimal[] getDailySummary(java.time.LocalDate date, String branchCode) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_DAILY_SUMMARY + BranchFilter.and("branch_code"))) {
            ps.setDate(1, Date.valueOf(date));
            BranchFilter.bind(ps, 2);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return new BigDecimal[]{rs.getBigDecimal("total_credit"), rs.getBigDecimal("total_debit")};
                }
            }
        }
        return new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO};
    }

    private CashFlowEntry map(ResultSet rs) throws SQLException {
        CashFlowEntry e = new CashFlowEntry();
        e.setId(rs.getLong("id"));
        Timestamp ed = rs.getTimestamp("entry_date");
        if (ed != null) e.setEntryDate(ed.toLocalDateTime());
        e.setEntryType(rs.getString("entry_type"));
        e.setReferenceNumber(rs.getString("reference_number"));
        e.setDescription(rs.getString("description"));
        e.setCreditAmount(rs.getBigDecimal("credit_amount"));
        e.setDebitAmount(rs.getBigDecimal("debit_amount"));
        e.setRunningBalance(rs.getBigDecimal("running_balance"));
        e.setBranchCode(rs.getString("branch_code"));
        e.setUserId(rs.getString("user_id"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) e.setCreatedAt(ca.toLocalDateTime());
        return e;
    }
}
