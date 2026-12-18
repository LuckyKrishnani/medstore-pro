package com.medstore.dao;

import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.stock.BatchAllocator;
import com.medstore.stock.StockLedger;
import com.medstore.model.SupplierReturn;
import com.medstore.model.SupplierReturnItem;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class SupplierReturnDAO {

    // ── Find All ──────────────────────────────────────────────────────────────

    public List<SupplierReturn> findAll() throws SQLException {
        String sql =
            "SELECT sr.*, s.name AS sup_name FROM supplier_returns sr " +
            "LEFT JOIN suppliers s ON s.id = sr.supplier_id " +
            "WHERE (@view_branch IS NULL OR sr.branch_code = @view_branch) ORDER BY sr.created_at DESC LIMIT 500";
        List<SupplierReturn> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) list.add(map(rs));
        }
        return list;
    }

    public List<SupplierReturn> search(String term) throws SQLException {
        String sql =
            "SELECT sr.*, s.name AS sup_name FROM supplier_returns sr " +
            "LEFT JOIN suppliers s ON s.id = sr.supplier_id " +
            "WHERE (sr.return_number LIKE ? OR sr.supplier_name LIKE ? OR sr.purchase_ref LIKE ?) " +
            "  AND (@view_branch IS NULL OR sr.branch_code = @view_branch) " +
            "ORDER BY sr.created_at DESC LIMIT 200";
        String q = "%" + term + "%";
        List<SupplierReturn> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, q); ps.setString(2, q); ps.setString(3, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    // ── Save (full transaction) ───────────────────────────────────────────────

    public SupplierReturn save(SupplierReturn ret) throws SQLException {
        try (Connection conn = DatabaseConfig.getConnection()) {
            conn.setAutoCommit(false);
            try {
                // 1. Generate return number
                ret.setReturnNumber(nextReturnNumber(conn));
                ret.setBranchCode(BranchFilter.writeBranch());   // from the login token
                if (SessionManager.getCurrentUser() != null)
                    ret.setCreatedBy(SessionManager.getCurrentUser().getUserId());

                // 2. Insert header
                long id = insertHeader(conn, ret);
                ret.setId(id);

                // 3. Insert items + deduct stock from supplier (restore medicine stock)
                BigDecimal total = BigDecimal.ZERO;
                for (SupplierReturnItem item : ret.getItems()) {
                    item.setReturnId(id);
                    item.recalculate();
                    // Oldest expiry first (expired stock included), or the batch named on the line
                    try {
                        if (item.getBatchId() != null && item.getBatchId() > 0) {
                            // The exact batch picked on the return (expired batches can go back)
                            var a = StockLedger.takeFromBatch(conn, item.getMedicineId(), item.getBatchId(),
                                    item.getQuantity(), true, StockLedger.SUPPLIER_RETURN, ret.getReturnNumber());
                            item.setBatchNumber(a.batchNumber());
                            item.setExpiryDate(a.expiry());
                        } else {
                            var allocs = StockLedger.take(conn, item.getMedicineId(), item.getQuantity(),
                                    BatchAllocator.Mode.REMOVE_ANY, item.getBatchNumber(),
                                    StockLedger.SUPPLIER_RETURN, ret.getReturnNumber());
                            if (item.getBatchNumber() == null || item.getBatchNumber().isBlank()) {
                                item.setBatchNumber(StockLedger.batchLabel(allocs));
                            }
                            if (allocs.size() == 1) {
                                item.setBatchId(allocs.get(0).batchId());
                                item.setExpiryDate(allocs.get(0).expiry());
                            }
                        }
                    } catch (StockLedger.StockException e) {
                        throw new IllegalArgumentException("\"" + item.getMedicineName() + "\" "
                                + e.getMessage() + ". Return not saved.");
                    }
                    insertItem(conn, item);
                    total = total.add(item.getTotalAmount());
                }
                ret.setTotalAmount(total);
                updateTotal(conn, id, total);
                AuditDAO.log(conn, "SUPPLIER_RETURN", "SUPPLIER", ret.getReturnNumber(),
                        null, "value " + total.toPlainString() + ", " + ret.getItems().size() + " items to "
                                + ret.getSupplierName(), ret.getReason());

                // 4. Adjust supplier balance (credit: supplier owes us less)
                if (ret.getSupplierId() != null) {
                    new SupplierDAO().adjustBalance(conn, ret.getSupplierId(), total.negate());
                }

                conn.commit();
                return ret;
            } catch (Exception e) {
                conn.rollback();
                throw e;
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private long insertHeader(Connection conn, SupplierReturn r) throws SQLException {
        String sql =
            "INSERT INTO supplier_returns (return_number,return_date,supplier_id,supplier_name," +
            "purchase_ref,total_amount,refund_method,reason,status,branch_code,created_by) " +
            "VALUES (?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, r.getReturnNumber());
            ps.setTimestamp(2, Timestamp.valueOf(
                r.getReturnDate() != null ? r.getReturnDate() : java.time.LocalDateTime.now()));
            if (r.getSupplierId() != null) ps.setLong(3, r.getSupplierId());
            else ps.setNull(3, Types.BIGINT);
            ps.setString(4, r.getSupplierName());
            ps.setString(5, r.getPurchaseRef());
            ps.setBigDecimal(6, BigDecimal.ZERO);  // updated after items
            ps.setString(7, r.getRefundMethod() != null ? r.getRefundMethod() : "CREDIT");
            ps.setString(8, r.getReason());
            ps.setString(9, "COMPLETED");
            ps.setString(10, r.getBranchCode());
            ps.setString(11, r.getCreatedBy());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) return gk.getLong(1);
            }
        }
        throw new SQLException("Failed to get supplier_return id");
    }

    private void insertItem(Connection conn, SupplierReturnItem item) throws SQLException {
        String sql =
            "INSERT INTO supplier_return_items " +
            "(return_id,medicine_id,medicine_name,batch_number,quantity,purchase_price,total_amount,batch_id) " +
            "VALUES (?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, item.getReturnId());
            ps.setLong(2, item.getMedicineId());
            ps.setString(3, item.getMedicineName());
            ps.setString(4, item.getBatchNumber());
            ps.setBigDecimal(5, item.getQuantity());
            ps.setBigDecimal(6, item.getPurchasePrice());
            ps.setBigDecimal(7, item.getTotalAmount());
            if (item.getBatchId() != null) ps.setLong(8, item.getBatchId()); else ps.setNull(8, Types.BIGINT);
            ps.executeUpdate();
        }
    }

    private void updateTotal(Connection conn, long id, BigDecimal total) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE supplier_returns SET total_amount = ? WHERE id = ?")) {
            ps.setBigDecimal(1, total);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    private String nextReturnNumber(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                 "SELECT return_number FROM supplier_returns ORDER BY id DESC LIMIT 1")) {
            if (rs.next()) {
                String last = rs.getString(1); // SRET-000001
                if (last != null && last.startsWith("SRET-")) {
                    int n = Integer.parseInt(last.substring(5)) + 1;
                    return String.format("SRET-%06d", n);
                }
            }
        }
        return "SRET-000001";
    }

    private SupplierReturn map(ResultSet rs) throws SQLException {
        SupplierReturn r = new SupplierReturn();
        r.setId(rs.getLong("id"));
        r.setReturnNumber(rs.getString("return_number"));
        Timestamp rd = rs.getTimestamp("return_date");
        if (rd != null) r.setReturnDate(rd.toLocalDateTime());
        r.setSupplierId(rs.getLong("supplier_id"));
        // sup_name may or may not exist in query
        try { r.setSupplierName(rs.getString("sup_name")); } catch (SQLException e) {
            r.setSupplierName(rs.getString("supplier_name")); }
        r.setPurchaseRef(rs.getString("purchase_ref"));
        r.setTotalAmount(rs.getBigDecimal("total_amount"));
        r.setRefundMethod(rs.getString("refund_method"));
        r.setReason(rs.getString("reason"));
        r.setStatus(rs.getString("status"));
        r.setBranchCode(rs.getString("branch_code"));
        r.setCreatedBy(rs.getString("created_by"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) r.setCreatedAt(ca.toLocalDateTime());
        return r;
    }

    public Optional<SupplierReturn> findById(long id) throws SQLException {
        String sql =
            "SELECT sr.*, s.name AS sup_name FROM supplier_returns sr " +
            "LEFT JOIN suppliers s ON s.id = sr.supplier_id WHERE sr.id = ? AND (@view_branch IS NULL OR sr.branch_code = @view_branch)";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                SupplierReturn r = map(rs);
                r.setItems(findItems(c, id));
                return Optional.of(r);
            }
        }
    }

    private List<SupplierReturnItem> findItems(Connection conn, long returnId) throws SQLException {
        String sql = "SELECT * FROM supplier_return_items WHERE return_id = ?";
        List<SupplierReturnItem> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, returnId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    SupplierReturnItem i = new SupplierReturnItem();
                    i.setId(rs.getLong("id"));
                    i.setReturnId(rs.getLong("return_id"));
                    i.setMedicineId(rs.getLong("medicine_id"));
                    i.setMedicineName(rs.getString("medicine_name"));
                    i.setBatchNumber(rs.getString("batch_number"));
                    i.setQuantity(rs.getBigDecimal("quantity"));
                    i.setPurchasePrice(rs.getBigDecimal("purchase_price"));
                    i.setTotalAmount(rs.getBigDecimal("total_amount"));
                    list.add(i);
                }
            }
        }
        return list;
    }
}
