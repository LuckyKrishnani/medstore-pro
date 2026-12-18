package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.OrderRequirement;
import com.medstore.model.Permission;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Order requirements: what a branch needs ordered, sent to the main branch.
 * A branch sees and cancels only its own requirements; whoever may register purchase orders
 * (Order Registerer, main-branch Branch Head) sees every branch's.
 * Not a remote target itself: used through SmartOrderService.
 */
public class OrderRequirementDAO {

    private static final String SELECT =
        "SELECT r.*, po.order_number, po.supplier_name FROM order_requirements r " +
        "LEFT JOIN purchase_orders po ON po.id = r.purchase_order_id ";

    /** Records requirements for the caller's own branch. Name and stock come from the branch's own medicine row. */
    public int insertAll(List<OrderRequirement> reqs) throws SQLException {
        if (reqs == null || reqs.isEmpty()) throw new IllegalArgumentException("Add at least one item.");
        String branch = BranchFilter.writeBranch();
        String me = SessionManager.getCurrentUser().getUserId();
        int n = 0;
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement med = c.prepareStatement(
                     "SELECT name, manufacturer, stock_quantity FROM medicines WHERE id = ? AND branch_code = ?");
                 PreparedStatement ins = c.prepareStatement(
                     "INSERT INTO order_requirements (branch_code, medicine_id, medicine_name, manufacturer, quantity, " +
                     "current_stock, status, notes, created_by) VALUES (?,?,?,?,?,?,'REQUESTED',?,?)")) {
                for (OrderRequirement r : reqs) {
                    if (r.getQuantity() == null || r.getQuantity().signum() <= 0) {
                        throw new IllegalArgumentException("Quantity must be more than 0 for every item.");
                    }
                    med.setLong(1, r.getMedicineId());
                    med.setString(2, branch);
                    try (ResultSet rs = med.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Medicine " + r.getMedicineId() + " is not in branch " + branch + ".");
                        ins.setString(1, branch);
                        ins.setLong(2, r.getMedicineId());
                        ins.setString(3, rs.getString("name"));
                        ins.setString(4, rs.getString("manufacturer"));
                        ins.setBigDecimal(5, r.getQuantity());
                        ins.setBigDecimal(6, rs.getBigDecimal("stock_quantity"));
                    }
                    ins.setString(7, r.getNotes());
                    ins.setString(8, me);
                    n += ins.executeUpdate();
                }
                AuditDAO.log(c, "ORDER_REQUEST", "ORDER_REQUIREMENT", branch, null, String.valueOf(n),
                        n + " item(s) sent to the main branch");
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
        return n;
    }

    /**
     * @param status REQUESTED / ORDERED / RECEIVED / CANCELLED, or null for all
     */
    public List<OrderRequirement> find(String status) throws SQLException {
        boolean everyBranch = SessionManager.can(Permission.ORDERS_REGISTER);
        StringBuilder sql = new StringBuilder(SELECT).append("WHERE 1=1");
        if (!everyBranch) sql.append(" AND r.branch_code = ?");
        if (status != null && !status.isBlank()) sql.append(" AND r.status = ?");
        sql.append(" ORDER BY r.status = 'REQUESTED' DESC, r.created_at DESC LIMIT 1000");
        List<OrderRequirement> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql.toString())) {
            int i = 1;
            if (!everyBranch) ps.setString(i++, BranchFilter.writeBranch());
            if (status != null && !status.isBlank()) ps.setString(i, status.trim().toUpperCase());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    /** Requirements by id, locked, for registering (any branch: the caller is checked by the service). */
    public List<OrderRequirement> lockRequested(Connection c, Collection<Long> ids) throws SQLException {
        List<OrderRequirement> list = new ArrayList<>();
        if (ids.isEmpty()) return list;
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        try (PreparedStatement ps = c.prepareStatement(SELECT + "WHERE r.id IN (" + in + ") FOR UPDATE")) {
            int i = 1;
            for (Long id : ids) ps.setLong(i++, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        for (OrderRequirement r : list) {
            if (!OrderRequirement.REQUESTED.equals(r.getStatus())) {
                throw new IllegalArgumentException("\"" + r.getMedicineName() + "\" for " + r.getBranchCode()
                        + " is already " + r.getStatus() + ".");
            }
        }
        if (list.size() != ids.size()) throw new IllegalArgumentException("Some requirements no longer exist. Refresh the list.");
        return list;
    }

    public void markOrdered(Connection c, Collection<Long> ids, long purchaseOrderId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE order_requirements SET status = 'ORDERED', purchase_order_id = ? WHERE id = ? AND status = 'REQUESTED'")) {
            for (Long id : ids) {
                ps.setLong(1, purchaseOrderId);
                ps.setLong(2, id);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** When the order's stock has arrived: its requirements become RECEIVED. */
    public static void markReceived(Connection c, long purchaseOrderId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE order_requirements SET status = 'RECEIVED' WHERE purchase_order_id = ? AND status = 'ORDERED'")) {
            ps.setLong(1, purchaseOrderId);
            ps.executeUpdate();
        }
    }

    /** A branch withdraws one of its own requirements that has not been ordered yet. */
    public void cancel(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE order_requirements SET status = 'CANCELLED' WHERE id = ? AND branch_code = ? AND status = 'REQUESTED'")) {
            ps.setLong(1, id);
            ps.setString(2, BranchFilter.writeBranch());
            if (ps.executeUpdate() == 0) {
                throw new IllegalArgumentException("Only your own branch's requirements that are not yet ordered can be cancelled.");
            }
        }
    }

    private static OrderRequirement map(ResultSet rs) throws SQLException {
        OrderRequirement r = new OrderRequirement();
        r.setId(rs.getLong("id"));
        r.setBranchCode(rs.getString("branch_code"));
        r.setMedicineId(rs.getLong("medicine_id"));
        r.setMedicineName(rs.getString("medicine_name"));
        r.setManufacturer(rs.getString("manufacturer"));
        r.setQuantity(rs.getBigDecimal("quantity"));
        r.setCurrentStock(rs.getBigDecimal("current_stock"));
        r.setStatus(rs.getString("status"));
        r.setNotes(rs.getString("notes"));
        r.setCreatedBy(rs.getString("created_by"));
        Timestamp t = rs.getTimestamp("created_at");
        if (t != null) r.setCreatedAt(t.toLocalDateTime());
        long po = rs.getLong("purchase_order_id");
        r.setPurchaseOrderId(rs.wasNull() ? null : po);
        r.setOrderNumber(rs.getString("order_number"));
        r.setSupplierName(rs.getString("supplier_name"));
        return r;
    }

    static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
}
