package com.medstore.service;

import com.medstore.config.DatabaseConfig;
import com.medstore.dao.AuditDAO;
import com.medstore.dao.BranchFilter;
import com.medstore.model.StockTransfer;
import com.medstore.model.StockTransferItem;
import com.medstore.model.TransferLine;
import com.medstore.stock.BatchAllocator;
import com.medstore.stock.StockLedger;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Stock transfers between branches, in two steps:
 *
 *  1. dispatch — the sending branch's admin picks medicines and quantities; stock
 *     leaves the sender's batches first-expiry-first-out (never expired stock) and
 *     each batch becomes a transfer line. Status DISPATCHED.
 *  2. receive  — the receiving branch's admin confirms arrival; each line becomes a
 *     batch (same batch number and expiry) of the matching medicine in that branch,
 *     matched by barcode, then by name, else copied from the sender. Status RECEIVED.
 *
 * Until it is received, the sender can cancel it: the stock goes back into the
 * batches it came from. Every step is audited.
 */
public class TransferService {

    public static final String DISPATCHED = "DISPATCHED";
    public static final String RECEIVED   = "RECEIVED";
    public static final String CANCELLED  = "CANCELLED";

    // ── Dispatch ──────────────────────────────────────────────────────────────

    public StockTransfer dispatch(String toBranch, List<TransferLine> lines, String notes) throws SQLException {
        String from = BranchFilter.writeBranch();
        String to = toBranch == null ? "" : toBranch.trim().toUpperCase();
        if (to.isEmpty() || to.equalsIgnoreCase(from)) {
            throw new IllegalArgumentException("Choose another branch to send the stock to.");
        }
        if (lines == null || lines.isEmpty()) throw new IllegalArgumentException("Add at least one medicine.");

        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                requireActiveBranch(c, to);
                long id;
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO stock_transfers (transfer_no, from_branch, to_branch, status, notes, created_by) " +
                        "VALUES (?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, "TMP-" + System.nanoTime());
                    ps.setString(2, from);
                    ps.setString(3, to);
                    ps.setString(4, DISPATCHED);
                    ps.setString(5, notes);
                    ps.setString(6, userId());
                    ps.executeUpdate();
                    try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); id = gk.getLong(1); }
                }
                String no = String.format("TR-%06d", id);
                try (PreparedStatement ps = c.prepareStatement("UPDATE stock_transfers SET transfer_no=? WHERE id=?")) {
                    ps.setString(1, no);
                    ps.setLong(2, id);
                    ps.executeUpdate();
                }

                int count = 0;
                for (TransferLine line : lines) {
                    if (line.getQuantity() == null || line.getQuantity().signum() <= 0) {
                        throw new IllegalArgumentException("Every quantity must be more than zero.");
                    }
                    String[] med = medicineInfo(c, line.getMedicineId());   // {name, barcode}
                    List<BatchAllocator.Allocation> allocs;
                    try {
                        allocs = StockLedger.takeUnits(c, line.getMedicineId(), line.getQuantity(), line.getSaleUnit(),
                                BatchAllocator.Mode.SALE, StockLedger.TRANSFER_OUT, no);
                    } catch (StockLedger.StockException e) {
                        throw new IllegalArgumentException("\"" + med[0] + "\" " + e.getMessage() + ". Transfer not sent.");
                    }
                    for (BatchAllocator.Allocation a : allocs) {
                        insertItem(c, id, line.getMedicineId(), med, a, line.getSaleUnit());
                        count++;
                    }
                }
                AuditDAO.log(c, "TRANSFER_DISPATCH", "TRANSFER", no, null,
                        from + " → " + to + ", " + lines.size() + " medicines (" + count + " batches)", notes);
                c.commit();
                return findById(id);
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    // ── Receive ───────────────────────────────────────────────────────────────

    public void receive(long transferId) throws SQLException {
        String own = BranchFilter.writeBranch();
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                StockTransfer t = lockHeader(c, transferId);
                if (!own.equalsIgnoreCase(t.getToBranch())) {
                    throw new IllegalArgumentException("Only branch " + t.getToBranch() + " can receive " + t.getTransferNo() + ".");
                }
                if (!DISPATCHED.equals(t.getStatus())) {
                    throw new IllegalArgumentException(t.getTransferNo() + " is already " + t.getStatus() + ".");
                }
                for (StockTransferItem item : items(c, transferId)) {
                    long dest = findOrCopyMedicine(c, item, own);
                    try {
                        // The batch keeps its own selling prices in the receiving branch
                        StockLedger.BatchInfo src = item.getFromBatchId() == null ? null
                                : StockLedger.batch(c, item.getFromBatchId());
                        StockLedger.Receipt r = src == null ? StockLedger.Receipt.NONE
                                : new StockLedger.Receipt(src.salePrice(), src.stripPrice(), null, t.getTransferNo(), false);
                        StockLedger.put(c, dest, item.getQuantity(), item.getBatchNumber(), item.getExpiryDate(),
                                item.getPurchasePrice(), item.getMrp(), r, StockLedger.TRANSFER_IN, t.getTransferNo());
                    } catch (StockLedger.StockException e) {
                        throw new IllegalArgumentException("\"" + item.getMedicineName() + "\" " + e.getMessage());
                    }
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE stock_transfer_items SET to_medicine_id=? WHERE id=?")) {
                        ps.setLong(1, dest);
                        ps.setLong(2, item.getId());
                        ps.executeUpdate();
                    }
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE stock_transfers SET status=?, received_by=?, received_at=NOW() WHERE id=?")) {
                    ps.setString(1, RECEIVED);
                    ps.setString(2, userId());
                    ps.setLong(3, transferId);
                    ps.executeUpdate();
                }
                AuditDAO.log(c, "TRANSFER_RECEIVE", "TRANSFER", t.getTransferNo(), DISPATCHED, RECEIVED,
                        "From " + t.getFromBranch());
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    // ── Cancel ────────────────────────────────────────────────────────────────

    public void cancel(long transferId) throws SQLException {
        String own = BranchFilter.writeBranch();
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                StockTransfer t = lockHeader(c, transferId);
                if (!own.equalsIgnoreCase(t.getFromBranch())) {
                    throw new IllegalArgumentException("Only branch " + t.getFromBranch() + " can cancel " + t.getTransferNo() + ".");
                }
                if (!DISPATCHED.equals(t.getStatus())) {
                    throw new IllegalArgumentException(t.getTransferNo() + " is already " + t.getStatus() + ".");
                }
                try {
                    StockLedger.reverse(c, StockLedger.TRANSFER_OUT, t.getTransferNo(), StockLedger.TRANSFER_CANCEL);
                } catch (StockLedger.StockException e) {
                    throw new IllegalArgumentException(e.getMessage());
                }
                try (PreparedStatement ps = c.prepareStatement("UPDATE stock_transfers SET status=? WHERE id=?")) {
                    ps.setString(1, CANCELLED);
                    ps.setLong(2, transferId);
                    ps.executeUpdate();
                }
                AuditDAO.log(c, "TRANSFER_CANCEL", "TRANSFER", t.getTransferNo(), DISPATCHED, CANCELLED,
                        "Stock returned to " + own);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    // ── Reads ─────────────────────────────────────────────────────────────────

    /** Transfers waiting to be received by the caller's branch. */
    public List<StockTransfer> findIncoming() throws SQLException {
        return headers("SELECT * FROM stock_transfers WHERE status = 'DISPATCHED' AND to_branch = ? ORDER BY id",
                BranchFilter.writeBranch(), null, null);
    }

    /**
     * Transfers sent or received in the date range, newest first. Follows the branch
     * view (own branch, or any/all branches for head office).
     */
    public List<StockTransfer> findByDateRange(LocalDate from, LocalDate to) throws SQLException {
        return headers("SELECT * FROM stock_transfers WHERE created_at >= ? AND created_at < ? " +
                "AND (@view_branch IS NULL OR from_branch = @view_branch OR to_branch = @view_branch) " +
                "ORDER BY id DESC", null, from, to);
    }

    /** One transfer with its lines, if the caller's branch is the sender or receiver (or head office). */
    public StockTransfer findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            StockTransfer t;
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM stock_transfers WHERE id = ?")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    t = map(rs);
                }
            }
            String own = BranchFilter.writeBranch();
            if (!SessionManager.canViewAllBranches()
                    && !own.equalsIgnoreCase(t.getFromBranch()) && !own.equalsIgnoreCase(t.getToBranch())) {
                return null;
            }
            t.setItems(items(c, id));
            return t;
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private List<StockTransfer> headers(String sql, String branch, LocalDate from, LocalDate to) throws SQLException {
        List<StockTransfer> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            if (branch != null) ps.setString(1, branch);
            else {
                ps.setTimestamp(1, Timestamp.valueOf(from.atStartOfDay()));
                ps.setTimestamp(2, Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
            }
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(map(rs)); }
            for (StockTransfer t : out) t.setItems(items(c, t.getId()));
        }
        return out;
    }

    private static void requireActiveBranch(Connection c, String code) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT is_active FROM branches WHERE code = ?")) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || !rs.getBoolean(1)) {
                    throw new IllegalArgumentException("Branch " + code + " does not exist or is not active.");
                }
            }
        }
    }

    private static String[] medicineInfo(Connection c, long medicineId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT name, barcode FROM medicines WHERE id = ? AND branch_code = ?")) {
            ps.setLong(1, medicineId);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Medicine " + medicineId + " is not in your branch.");
                return new String[] { rs.getString(1), rs.getString(2) };
            }
        }
    }

    private static void insertItem(Connection c, long transferId, long medicineId, String[] med,
                                   BatchAllocator.Allocation a, String unit) throws SQLException {
        int per = StockLedger.units(c, medicineId).perPack();
        BigDecimal units = a.quantity().multiply(BigDecimal.valueOf(per))
                .divide(BigDecimal.valueOf(com.medstore.model.SaleUnits.stripsPerUnit(unit, per)), 0, java.math.RoundingMode.HALF_UP);
        BigDecimal pp = null, mrp = null;
        try (PreparedStatement ps = c.prepareStatement("SELECT purchase_price, mrp FROM medicine_batches WHERE id = ?")) {
            ps.setLong(1, a.batchId());
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { pp = rs.getBigDecimal(1); mrp = rs.getBigDecimal(2); } }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO stock_transfer_items (transfer_id, from_medicine_id, from_batch_id, medicine_name, barcode, " +
                "batch_number, expiry_date, quantity, purchase_price, mrp, sale_unit, units) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setLong(1, transferId);
            ps.setLong(2, medicineId);
            ps.setLong(3, a.batchId());
            ps.setString(4, med[0]);
            ps.setString(5, med[1]);
            ps.setString(6, a.batchNumber());
            ps.setDate(7, a.expiry() != null ? Date.valueOf(a.expiry()) : null);
            ps.setBigDecimal(8, a.quantity());
            ps.setBigDecimal(9, pp);
            ps.setBigDecimal(10, mrp);
            ps.setString(11, com.medstore.model.SaleUnits.unit(unit));
            ps.setBigDecimal(12, units);
            ps.executeUpdate();
        }
    }

    /** Medicine in the receiving branch: same barcode, else same name, else a copy of the sender's. */
    private static long findOrCopyMedicine(Connection c, StockTransferItem item, String own) throws SQLException {
        if (item.getBarcode() != null && !item.getBarcode().isBlank()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM medicines WHERE branch_code = ? AND barcode = ? LIMIT 1")) {
                ps.setString(1, own);
                ps.setString(2, item.getBarcode());
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) return rs.getLong(1); }
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM medicines WHERE branch_code = ? AND name = ? ORDER BY is_active DESC, id LIMIT 1")) {
            ps.setString(1, own);
            ps.setString(2, item.getMedicineName());
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) return rs.getLong(1); }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO medicines (branch_code, barcode, name, generic_name, manufacturer, category_id, unit, " +
                "purchase_price, sale_price, mrp, tax_percent, discount_percent, stock_quantity, minimum_stock, " +
                "batch_number, rack_location, pack_size, strips_per_pack, sell_by_strip, units_per_strip, is_active, supplier_id, is_fridge, " +
                "carton_size, purchase_discount, bonus_threshold, bonus_qty, is_controlled) " +
                "SELECT ?, barcode, name, generic_name, manufacturer, category_id, unit, purchase_price, sale_price, mrp, " +
                "tax_percent, discount_percent, 0, minimum_stock, batch_number, NULL, pack_size, strips_per_pack, " +
                "sell_by_strip, units_per_strip, TRUE, supplier_id, is_fridge, carton_size, purchase_discount, bonus_threshold, bonus_qty, " +
                "is_controlled FROM medicines WHERE id = ?", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, own);
            ps.setLong(2, item.getFromMedicineId());
            if (ps.executeUpdate() == 0) throw new SQLException("Source medicine " + item.getFromMedicineId() + " no longer exists");
            try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); return gk.getLong(1); }
        }
    }

    private static StockTransfer lockHeader(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM stock_transfers WHERE id = ? FOR UPDATE")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Transfer " + id + " not found.");
                return map(rs);
            }
        }
    }

    private static List<StockTransferItem> items(Connection c, long transferId) throws SQLException {
        List<StockTransferItem> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM stock_transfer_items WHERE transfer_id = ? ORDER BY id")) {
            ps.setLong(1, transferId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    StockTransferItem i = new StockTransferItem();
                    i.setId(rs.getLong("id"));
                    i.setTransferId(transferId);
                    i.setFromMedicineId(rs.getLong("from_medicine_id"));
                    long fb = rs.getLong("from_batch_id");
                    i.setFromBatchId(rs.wasNull() ? null : fb);
                    long tm = rs.getLong("to_medicine_id");
                    i.setToMedicineId(rs.wasNull() ? null : tm);
                    i.setMedicineName(rs.getString("medicine_name"));
                    i.setBarcode(rs.getString("barcode"));
                    i.setBatchNumber(rs.getString("batch_number"));
                    Date d = rs.getDate("expiry_date");
                    if (d != null) i.setExpiryDate(d.toLocalDate());
                    i.setQuantity(rs.getBigDecimal("quantity"));
                    i.setPurchasePrice(rs.getBigDecimal("purchase_price"));
                    i.setMrp(rs.getBigDecimal("mrp"));
                    out.add(i);
                }
            }
        }
        return out;
    }

    private static StockTransfer map(ResultSet rs) throws SQLException {
        StockTransfer t = new StockTransfer();
        t.setId(rs.getLong("id"));
        t.setTransferNo(rs.getString("transfer_no"));
        t.setFromBranch(rs.getString("from_branch"));
        t.setToBranch(rs.getString("to_branch"));
        t.setStatus(rs.getString("status"));
        t.setNotes(rs.getString("notes"));
        t.setCreatedBy(rs.getString("created_by"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) t.setCreatedAt(ca.toLocalDateTime());
        t.setReceivedBy(rs.getString("received_by"));
        Timestamp ra = rs.getTimestamp("received_at");
        if (ra != null) t.setReceivedAt(ra.toLocalDateTime());
        return t;
    }

    private static String userId() {
        return SessionManager.getCurrentUser() != null ? SessionManager.getCurrentUser().getUserId() : null;
    }
}
