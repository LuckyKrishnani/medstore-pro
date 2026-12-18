package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.PurchaseOrder;
import com.medstore.model.PurchaseOrderItem;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class PurchaseOrderDAO {

    private static final String SQL_FIND_ALL =
        "SELECT po.*, s.phone AS supplier_phone FROM purchase_orders po " +
        "LEFT JOIN suppliers s ON s.id = po.supplier_id " +
        "WHERE (@view_branch IS NULL OR po.branch_code = @view_branch OR po.for_branch = @view_branch) ORDER BY po.created_at DESC";

    private static final String SQL_FIND_BY_STATUS =
        "SELECT po.*, s.phone AS supplier_phone FROM purchase_orders po " +
        "LEFT JOIN suppliers s ON s.id = po.supplier_id " +
        "WHERE po.status = ? AND (@view_branch IS NULL OR po.branch_code = @view_branch OR po.for_branch = @view_branch) ORDER BY po.created_at DESC";

    private static final String SQL_FIND_BY_ID =
        "SELECT po.*, s.phone AS supplier_phone FROM purchase_orders po " +
        "LEFT JOIN suppliers s ON s.id = po.supplier_id WHERE po.id = ? AND (@view_branch IS NULL OR po.branch_code = @view_branch OR po.for_branch = @view_branch)";

    private static final String SQL_INSERT =
        "INSERT INTO purchase_orders " +
        "(order_number, order_date, supplier_id, supplier_name, status, total_amount, notes, branch_code, created_by, for_branch) " +
        "VALUES (?,NOW(),?,?,?,?,?,?,?,?)";

    private static final String SQL_INSERT_ITEM =
        "INSERT INTO purchase_order_items " +
        "(order_id, medicine_id, medicine_name, current_stock, minimum_stock, order_qty, purchase_price, total_amount) " +
        "VALUES (?,?,?,?,?,?,?,?)";

    private static final String SQL_ITEMS =
        "SELECT * FROM purchase_order_items WHERE order_id = ? ORDER BY medicine_name";

    private static final String SQL_UPDATE_STATUS =
        "UPDATE purchase_orders SET status=?, updated_at=NOW() WHERE id=? AND branch_code = @write_branch";

    private static final String SQL_UPDATE_TOTAL =
        "UPDATE purchase_orders SET total_amount=?, updated_at=NOW() WHERE id=?";

    private static final String SQL_DELETE =
        "DELETE FROM purchase_orders WHERE id=? AND branch_code = @write_branch";

    private static final String SQL_NEXT_NUMBER =
        "SELECT COALESCE(MAX(CAST(SUBSTRING(order_number,3) AS UNSIGNED)),0)+1 " +
        "FROM purchase_orders WHERE order_number LIKE 'PO%'";

    // ── Public API ────────────────────────────────────────────────────────────

    public List<PurchaseOrder> findAll() throws SQLException {
        List<PurchaseOrder> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_FIND_ALL)) {
            while (rs.next()) list.add(mapHeader(rs));
        }
        return list;
    }

    public List<PurchaseOrder> findByStatus(String status) throws SQLException {
        List<PurchaseOrder> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_STATUS)) {
            ps.setString(1, status);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    public Optional<PurchaseOrder> findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_ID)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                PurchaseOrder po = mapHeader(rs);
                po.setItems(loadItems(id, c));
                return Optional.of(po);
            }
        }
    }

    /** Save all orders in a single transaction. Returns list of generated IDs. */
    /** Registers purchase orders with distributors: main branch only (other branches send requirements). */
    public List<Long> saveAll(List<PurchaseOrder> orders) throws SQLException {
        requireMainBranch();
        List<Long> ids = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                for (PurchaseOrder po : orders) {
                    long id = insertOrder(po, c);
                    ids.add(id);
                }
                c.commit();
            } catch (SQLException e) { c.rollback(); throw e; }
        }
        return ids;
    }

    /** The destination branch confirms delivery of a SENT order placed for it. */
    public void markReceivedByDestination(long orderId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE purchase_orders SET status='RECEIVED', updated_at=NOW() " +
                 "WHERE id=? AND status='SENT' AND COALESCE(for_branch, branch_code) = @write_branch")) {
            ps.setLong(1, orderId);
            if (ps.executeUpdate() == 0) {
                throw new IllegalArgumentException("Only a SENT order placed for your branch can be marked received.");
            }
            OrderRequirementDAO.markReceived(c, orderId);
            AuditDAO.log(c, "PO_RECEIVED", "PURCHASE_ORDER", String.valueOf(orderId), "SENT", "RECEIVED",
                    "Delivery confirmed by the destination branch");
        }
    }

    public void updateStatus(long orderId, String status) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_UPDATE_STATUS)) {
            ps.setString(1, status);
            ps.setLong(2, orderId);
            ps.executeUpdate();
            if ("RECEIVED".equalsIgnoreCase(status)) OrderRequirementDAO.markReceived(c, orderId);
        }
    }

    public void delete(long orderId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_DELETE)) {
            ps.setLong(1, orderId);
            ps.executeUpdate();
        }
    }

    /** One order inside the caller's transaction (used when registering branch requirements). */
    public long insert(Connection c, PurchaseOrder po) throws SQLException {
        requireMainBranch();
        return insertOrder(po, c);
    }

    static void requireMainBranch() {
        if (com.medstore.util.SessionManager.scope() != null && !com.medstore.util.SessionManager.isAtMainBranch()) {
            throw new SecurityException("Purchase orders are registered only at the main branch. "
                    + "Send your requirements to the main branch instead.");
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private long insertOrder(PurchaseOrder po, Connection c) throws SQLException {
        po.recalcTotal();
        String num = nextOrderNumber(c);
        po.setOrderNumber(num);
        try (PreparedStatement ps = c.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, num);
            ps.setLong(2, po.getSupplierId());
            ps.setString(3, po.getSupplierName());
            ps.setString(4, po.getStatus() != null ? po.getStatus() : "DRAFT");
            ps.setBigDecimal(5, po.getTotalAmount());
            ps.setString(6, po.getNotes());
            po.setBranchCode(BranchFilter.writeBranch());   // from the login token
            ps.setString(7, po.getBranchCode());
            ps.setString(8, po.getCreatedBy());
            if (po.getForBranch() == null || po.getForBranch().isBlank()) po.setForBranch(po.getBranchCode());
            ps.setString(9, po.getForBranch().trim().toUpperCase());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) {
                    long id = gk.getLong(1);
                    po.setId(id);
                    for (PurchaseOrderItem item : po.getItems()) {
                        item.setOrderId(id);
                        insertItem(item, c);
                    }
                    return id;
                }
            }
        }
        return -1;
    }

    private void insertItem(PurchaseOrderItem item, Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(SQL_INSERT_ITEM)) {
            ps.setLong(1, item.getOrderId());
            ps.setLong(2, item.getMedicineId());
            ps.setString(3, item.getMedicineName());
            ps.setBigDecimal(4, item.getCurrentStock());
            ps.setBigDecimal(5, item.getMinimumStock());
            ps.setBigDecimal(6, item.getOrderQty());
            ps.setBigDecimal(7, item.getPurchasePrice());
            ps.setBigDecimal(8, item.getLineTotal());
            ps.executeUpdate();
        }
    }

    private List<PurchaseOrderItem> loadItems(long orderId, Connection c) throws SQLException {
        List<PurchaseOrderItem> list = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(SQL_ITEMS)) {
            ps.setLong(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapItem(rs));
            }
        }
        return list;
    }

    private String nextOrderNumber(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_NEXT_NUMBER)) {
            int n = rs.next() ? rs.getInt(1) : 1;
            return String.format("PO%05d", n);
        }
    }

    private PurchaseOrder mapHeader(ResultSet rs) throws SQLException {
        PurchaseOrder po = new PurchaseOrder();
        po.setId(rs.getLong("id"));
        po.setOrderNumber(rs.getString("order_number"));
        Timestamp od = rs.getTimestamp("order_date");
        if (od != null) po.setOrderDate(od.toLocalDateTime());
        po.setSupplierId(rs.getLong("supplier_id"));
        po.setSupplierName(rs.getString("supplier_name"));
        try { po.setSupplierPhone(rs.getString("supplier_phone")); } catch (SQLException ignored) {}
        po.setStatus(rs.getString("status"));
        po.setTotalAmount(rs.getBigDecimal("total_amount"));
        po.setNotes(rs.getString("notes"));
        po.setBranchCode(rs.getString("branch_code"));
        try { po.setForBranch(rs.getString("for_branch")); } catch (SQLException ignored) {}
        po.setCreatedBy(rs.getString("created_by"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) po.setCreatedAt(ca.toLocalDateTime());
        return po;
    }

    private PurchaseOrderItem mapItem(ResultSet rs) throws SQLException {
        PurchaseOrderItem i = new PurchaseOrderItem();
        i.setId(rs.getLong("id"));
        i.setOrderId(rs.getLong("order_id"));
        i.setMedicineId(rs.getLong("medicine_id"));
        i.setMedicineName(rs.getString("medicine_name"));
        i.setCurrentStock(rs.getBigDecimal("current_stock"));
        i.setMinimumStock(rs.getBigDecimal("minimum_stock"));
        i.setPurchasePrice(rs.getBigDecimal("purchase_price"));
        i.setOrderQty(rs.getBigDecimal("order_qty"));
        i.setTotalAmount(rs.getBigDecimal("total_amount"));
        return i;
    }
}
