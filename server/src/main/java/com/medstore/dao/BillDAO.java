package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.Bill;
import com.medstore.model.Permission;
import com.medstore.model.BillItem;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * All bill inserts are called with an EXISTING Connection that the
 * BillingService owns; the transaction commit/rollback happens there.
 */
public class BillDAO {


    private static final String SQL_INSERT_BILL =
        "INSERT INTO bills (invoice_number,bill_year_month,bill_date,customer_id,customer_name," +
        "salesman_id,salesman_user_id,branch_code,subtotal,discount_amount,tax_amount," +
        "total_amount,amount_paid,change_amount,payment_method,status,notes) " +
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String SQL_INSERT_ITEM =
        "INSERT INTO bill_items (bill_id,medicine_id,medicine_name,barcode,batch_number," +
        "quantity,unit_price,discount_percent,tax_percent,line_total,sale_unit) VALUES (?,?,?,?,?,?,?,?,?,?,?)";

    private static final String SQL_FIND_BY_INVOICE =
        "SELECT b.* FROM bills b WHERE b.invoice_number = ? AND b.branch_code = ?";

    private static final String SQL_FIND_ITEMS =
        "SELECT bi.*, " +
        " (SELECT MIN(x.expiry_date) FROM bill_item_batches x WHERE x.bill_item_id = bi.id) AS batch_expiry, " +
        " (SELECT IF(COUNT(*) = 1, MAX(x.batch_id), NULL) FROM bill_item_batches x WHERE x.bill_item_id = bi.id) AS one_batch_id " +
        "FROM bill_items bi WHERE bi.bill_id = ?";

    private static final String SQL_FIND_BY_DATE_RANGE =
        "SELECT b.* FROM bills b WHERE b.bill_date BETWEEN ? AND ? " +
        "AND b.status != 'CANCELLED'";

    private static final String SQL_DAILY_TOTAL =
        "SELECT COALESCE(SUM(total_amount),0) FROM bills " +
        "WHERE DATE(bill_date)=CURDATE() AND status='COMPLETED'";

    // ── Insert (within external transaction) ─────────────────────────────────

    public long insertBill(Connection conn, Bill b) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SQL_INSERT_BILL, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, b.getInvoiceNumber());
            ps.setInt(2, b.getBillYearMonth());
            ps.setTimestamp(3, Timestamp.valueOf(b.getBillDate()));
            if (b.getCustomerId() != null) ps.setLong(4, b.getCustomerId()); else ps.setNull(4, Types.BIGINT);
            ps.setString(5, b.getCustomerName());
            if (b.getSalesmanId() != null) ps.setLong(6, b.getSalesmanId()); else ps.setNull(6, Types.BIGINT);
            ps.setString(7, b.getSalesmanUserId());
            b.setBranchCode(BranchFilter.writeBranch());   // never trust the client
            ps.setString(8, b.getBranchCode());
            ps.setBigDecimal(9,  b.getSubtotal());
            ps.setBigDecimal(10, b.getDiscountAmount());
            ps.setBigDecimal(11, b.getTaxAmount());
            ps.setBigDecimal(12, b.getTotalAmount());
            ps.setBigDecimal(13, b.getAmountPaid());
            ps.setBigDecimal(14, b.getChangeAmount());
            ps.setString(15, b.getPaymentMethod());
            ps.setString(16, b.getStatus() != null ? b.getStatus() : "COMPLETED");
            ps.setString(17, b.getNotes());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) {
                    long id = gk.getLong(1);
                    b.setId(id);
                    return id;
                }
            }
        }
        throw new SQLException("Failed to retrieve generated bill id");
    }

    /** Inserts the lines and sets each item's new id (needed for its batch records). */
    public void insertItems(Connection conn, long billId, List<BillItem> items) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SQL_INSERT_ITEM, Statement.RETURN_GENERATED_KEYS)) {
            for (BillItem item : items) {
                ps.setLong(1, billId);
                ps.setLong(2, item.getMedicineId());
                ps.setString(3, item.getMedicineName());
                ps.setString(4, item.getBarcode());
                ps.setString(5, item.getBatchNumber());
                ps.setBigDecimal(6, item.getQuantity());
                ps.setBigDecimal(7, item.getUnitPrice());
                ps.setBigDecimal(8, item.getDiscountPercent());
                ps.setBigDecimal(9, item.getTaxPercent());
                ps.setBigDecimal(10, item.getLineTotal());
                ps.setString(11, item.getSaleUnit());
                ps.executeUpdate();
                try (ResultSet gk = ps.getGeneratedKeys()) { if (gk.next()) item.setId(gk.getLong(1)); }
            }
        }
    }

    // ── Read ─────────────────────────────────────────────────────────────────

    /** Own-branch lookup used by edit/cancel inside BillingService's transaction. */
    public Optional<Bill> findByInvoice(Connection conn, String invoiceNumber) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SQL_FIND_BY_INVOICE)) {
            ps.setString(1, invoiceNumber);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                Bill b = mapBill(rs);
                b.setItems(findItems(conn, b.getId()));
                return Optional.of(b);
            }
        }
    }

    public List<BillItem> findItems(Connection conn, long billId) throws SQLException {
        List<BillItem> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(SQL_FIND_ITEMS)) {
            ps.setLong(1, billId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapItem(rs));
            }
        }
        return list;
    }

    public List<Bill> findByDateRange(Connection conn, LocalDateTime from, LocalDateTime to) throws SQLException {
        List<Bill> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                SQL_FIND_BY_DATE_RANGE + BranchFilter.and("b.branch_code") + " ORDER BY b.bill_date DESC")) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            BranchFilter.bind(ps, 3);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapBill(rs));
            }
        }
        return list;
    }

    /** Date-range listing for the UI (own connection). */
    public List<Bill> findByDateRange(LocalDateTime from, LocalDateTime to) throws SQLException {
        try (Connection conn = DatabaseConfig.getConnection()) {
            List<Bill> list = findByDateRange(conn, from, to);
            if (BranchFilter.ownOnly(Permission.BILLING_VIEW)) {     // a Salesman sees only their own bills
                String me = com.medstore.util.SessionManager.getCurrentUser().getUserId();
                list.removeIf(b -> !me.equalsIgnoreCase(b.getSalesmanUserId()));
            }
            return list;
        }
    }

    public java.math.BigDecimal getDailyTotal(Connection conn) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SQL_DAILY_TOTAL + BranchFilter.and("branch_code"))) {
            BranchFilter.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBigDecimal(1) : java.math.BigDecimal.ZERO;
            }
        }
    }

    // ── Standalone reads (own connection) ────────────────────────────────────

    /** Returns the most recently completed bill of the caller's own branch, with items. */
    public Optional<Bill> getLastBill() throws SQLException {
        String sql = "SELECT * FROM bills WHERE status='COMPLETED' AND branch_code = ?" + BranchFilter.own(Permission.BILLING_VIEW, "salesman_user_id") + " ORDER BY id DESC LIMIT 1";
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, BranchFilter.writeBranch());
            BranchFilter.bindOwn(Permission.BILLING_VIEW, ps, 2);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                Bill b = mapBill(rs);
                b.setItems(findItems(conn, b.getId()));
                return Optional.of(b);
            }
        }
    }

    /** Look up a single bill by invoice number within the branch view. */
    public Optional<Bill> findByInvoiceStandalone(String invoiceNumber) throws SQLException {
        String sql = "SELECT b.* FROM bills b WHERE b.invoice_number = ?" + BranchFilter.and("b.branch_code")
                + BranchFilter.own(Permission.BILLING_VIEW, "b.salesman_user_id");
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, invoiceNumber);
            BranchFilter.bindOwn(Permission.BILLING_VIEW, ps, BranchFilter.bind(ps, 2));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                Bill b = mapBill(rs);
                b.setItems(findItems(conn, b.getId()));
                return Optional.of(b);
            }
        }
    }

    /**
     * A bill as it stands after its sale returns, for a revised invoice: each line keeps only the
     * quantity the customer still has, and fully returned lines are left out.
     */
    public Optional<Bill> findForRevision(String invoiceNumber) throws SQLException {
        Optional<Bill> found = findByInvoiceStandalone(invoiceNumber);
        if (found.isEmpty()) return found;
        Bill b = found.get();
        java.util.Map<Long, java.math.BigDecimal> returned = new java.util.HashMap<>();
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT r.bill_item_id, COALESCE(SUM(r.quantity),0) FROM sale_return_items r " +
                 "JOIN sale_returns sr ON sr.id = r.return_id " +
                 "WHERE sr.bill_id = ? AND sr.status <> 'CANCELLED' AND r.bill_item_id IS NOT NULL GROUP BY r.bill_item_id")) {
            ps.setLong(1, b.getId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) returned.put(rs.getLong(1), rs.getBigDecimal(2));
            }
        }
        if (returned.isEmpty()) return found;
        List<BillItem> left = new ArrayList<>();
        for (BillItem it : b.getItems()) {
            java.math.BigDecimal back = returned.get(it.getId());
            if (back == null) { left.add(it); continue; }
            java.math.BigDecimal q = it.getQuantity().subtract(back);
            if (q.signum() <= 0) continue;
            it.setQuantity(q);
            it.recalculate();
            left.add(it);
        }
        b.setItems(left);
        return found;
    }

    /** Bills whose invoice number starts with the typed text (search as you type), newest first. */
    public List<Bill> findByInvoicePrefix(String prefix) throws SQLException {
        String p = prefix == null ? "" : prefix.trim();
        if (p.isEmpty()) return new ArrayList<>();
        String sql =
            "SELECT b.* FROM bills b " +
            "WHERE b.invoice_number LIKE ?" + BranchFilter.and("b.branch_code") + BranchFilter.own(Permission.BILLING_VIEW, "b.salesman_user_id") +
            " ORDER BY b.bill_date DESC LIMIT 50";
        return withItems(sql, MedicineDAO.likeEscape(p) + "%");
    }

    /**
     * Find all bills where the linked customer has this phone number.
     */
    public List<Bill> findByCustomerPhone(String phone) throws SQLException {
        String sql =
            "SELECT b.* FROM bills b " +
            "LEFT JOIN customers c ON b.customer_id = c.id " +
            "WHERE c.phone LIKE ?" + BranchFilter.and("b.branch_code") + BranchFilter.own(Permission.BILLING_VIEW, "b.salesman_user_id") +
            " ORDER BY b.bill_date DESC LIMIT 100";
        return withItems(sql, "%" + phone + "%");
    }

    /**
     * Find all bills for a customer by their name (partial match).
     */
    public List<Bill> findByCustomerName(String name) throws SQLException {
        String sql =
            "SELECT b.* FROM bills b " +
            "WHERE b.customer_name LIKE ?" + BranchFilter.and("b.branch_code") + BranchFilter.own(Permission.BILLING_VIEW, "b.salesman_user_id") +
            " ORDER BY b.bill_date DESC LIMIT 100";
        return withItems(sql, "%" + name + "%");
    }

    /** Find all CREDIT bills for a specific customer (customers are shared across branches). */
    public List<Bill> findByCustomerId(long customerId) throws SQLException {
        String sql =
            "SELECT * FROM bills WHERE customer_id = ? AND payment_method = 'CREDIT'" +
            BranchFilter.and("branch_code") + BranchFilter.own(Permission.BILLING_VIEW, "salesman_user_id") +
            " ORDER BY bill_date DESC LIMIT 200";
        List<Bill> list = new ArrayList<>();
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, customerId);
            BranchFilter.bindOwn(Permission.BILLING_VIEW, ps, BranchFilter.bind(ps, 2));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapBill(rs));
            }
        }
        return list;
    }

    private List<Bill> withItems(String sql, String param) throws SQLException {
        List<Bill> list = new ArrayList<>();
        try (Connection conn = DatabaseConfig.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, param);
            BranchFilter.bindOwn(Permission.BILLING_VIEW, ps, BranchFilter.bind(ps, 2));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapBill(rs));
            }
            for (Bill b : list) b.setItems(findItems(conn, b.getId()));
        }
        return list;
    }

    // ── Mapping ───────────────────────────────────────────────────────────────

    private Bill mapBill(ResultSet rs) throws SQLException {
        Bill b = new Bill();
        b.setId(rs.getLong("id"));
        b.setInvoiceNumber(rs.getString("invoice_number"));
        b.setBillYearMonth(rs.getInt("bill_year_month"));
        Timestamp bd = rs.getTimestamp("bill_date");
        if (bd != null) b.setBillDate(bd.toLocalDateTime());
        b.setCustomerId(rs.getLong("customer_id"));
        b.setCustomerName(rs.getString("customer_name"));
        b.setSalesmanId(rs.getLong("salesman_id"));
        b.setSalesmanUserId(rs.getString("salesman_user_id"));
        b.setBranchCode(rs.getString("branch_code"));
        b.setSubtotal(rs.getBigDecimal("subtotal"));
        b.setDiscountAmount(rs.getBigDecimal("discount_amount"));
        b.setTaxAmount(rs.getBigDecimal("tax_amount"));
        b.setTotalAmount(rs.getBigDecimal("total_amount"));
        b.setAmountPaid(rs.getBigDecimal("amount_paid"));
        b.setChangeAmount(rs.getBigDecimal("change_amount"));
        b.setPaymentMethod(rs.getString("payment_method"));
        b.setStatus(rs.getString("status"));
        b.setNotes(rs.getString("notes"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) b.setCreatedAt(ca.toLocalDateTime());
        return b;
    }

    private BillItem mapItem(ResultSet rs) throws SQLException {
        BillItem i = new BillItem();
        i.setId(rs.getLong("id"));
        i.setBillId(rs.getLong("bill_id"));
        i.setMedicineId(rs.getLong("medicine_id"));
        i.setMedicineName(rs.getString("medicine_name"));
        i.setBarcode(rs.getString("barcode"));
        i.setBatchNumber(rs.getString("batch_number"));
        i.setQuantity(rs.getBigDecimal("quantity"));
        i.setUnitPrice(rs.getBigDecimal("unit_price"));
        i.setDiscountPercent(rs.getBigDecimal("discount_percent"));
        i.setTaxPercent(rs.getBigDecimal("tax_percent"));
        i.setLineTotal(rs.getBigDecimal("line_total"));
        i.setSaleUnit(rs.getString("sale_unit"));
        java.sql.Date exp = rs.getDate("batch_expiry");
        if (exp != null) i.setExpiryDate(exp.toLocalDate());
        long ob = rs.getLong("one_batch_id");
        if (!rs.wasNull()) i.setBatchId(ob);
        return i;
    }
}
