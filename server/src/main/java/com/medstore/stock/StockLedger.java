package com.medstore.stock;

import com.medstore.dao.BranchFilter;
import com.medstore.model.BatchRules;
import com.medstore.model.SaleUnits;
import com.medstore.stock.BatchAllocator.Allocation;
import com.medstore.stock.BatchAllocator.Batch;
import com.medstore.stock.BatchAllocator.InsufficientStockException;
import com.medstore.stock.BatchAllocator.Mode;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The only place that changes stock. Works inside the caller's transaction
 * (Connection passed in) and only on the caller's own branch.
 *
 * Every change is written to {@code medicine_batches} and recorded in
 * {@code stock_movements}; {@code medicines.stock_quantity} is kept equal to the
 * sum of the medicine's batches, and {@code medicines.expiry_date} to the earliest
 * expiry still on the shelf, so existing reports keep working.
 *
 * Quantities are in packs (the unit stock is kept in).
 */
public final class StockLedger {

    // Movement types
    public static final String SALE              = "SALE";
    public static final String SALE_CANCEL       = "SALE_CANCEL";
    public static final String SALE_EDIT_REVERSE = "SALE_EDIT_REVERSE";
    public static final String SALE_RETURN       = "SALE_RETURN";
    public static final String PURCHASE          = "PURCHASE";
    public static final String SUPPLIER_RETURN   = "SUPPLIER_RETURN";
    public static final String ADJUST            = "ADJUST";
    public static final String OPENING           = "OPENING";
    public static final String TRANSFER_OUT      = "TRANSFER_OUT";
    public static final String TRANSFER_IN       = "TRANSFER_IN";
    public static final String TRANSFER_CANCEL   = "TRANSFER_CANCEL";
    public static final String HOSPITAL_SUPPLY        = "HOSPITAL_SUPPLY";
    public static final String HOSPITAL_SUPPLY_CANCEL = "HOSPITAL_SUPPLY_CANCEL";
    public static final String EXPIRED_WRITE_OFF      = "EXPIRED_WRITE_OFF";
    /** A hospital invoice revised: its old lines go back before the new lines are supplied. */
    public static final String HOSPITAL_EDIT_REVERSE  = "HOSPITAL_EDIT_REVERSE";
    /** A purchase invoice revised: its old lines leave stock before the new lines come in. */
    public static final String PURCHASE_EDIT_REVERSE  = "PURCHASE_EDIT_REVERSE";

    /** Stock refused, with a message a cashier understands. */
    public static final class StockException extends Exception {
        public StockException(String msg) { super(msg); }
    }

    /** A recorded change, used to undo it exactly. */
    public record Movement(long id, long medicineId, Long batchId, BigDecimal qtyChange) {}

    /** A batch row with its prices (what a sale or a hospital line is charged from). */
    public record BatchInfo(long id, long medicineId, String batchNumber, LocalDate expiry, BigDecimal quantity,
                            BigDecimal purchasePrice, BigDecimal salePrice, BigDecimal stripPrice,
                            BigDecimal mrp) {}

    /** Extra details stored on a batch when stock comes in (all optional). */
    public record Receipt(BigDecimal salePrice, BigDecimal stripPrice, Long supplierId, String purchaseRef,
                          boolean correctExpiry) {
        public static final Receipt NONE = new Receipt(null, null, null, null, false);
    }

    private static final String LOCK_MEDICINE =
        "SELECT id FROM medicines WHERE id = ? AND branch_code = ? FOR UPDATE";
    private static final String LOCK_BATCHES =
        "SELECT id, batch_number, expiry_date, quantity FROM medicine_batches " +
        "WHERE medicine_id = ? AND quantity > 0 FOR UPDATE";
    /**
     * stock_quantity = usable stock (batches not past expiry); expired_quantity = the rest;
     * expiry_date = the earliest usable expiry (else the earliest expired one).
     * Parameters 1-4 are today's date, then the WHERE clause's own.
     */
    private static final String SYNC_SET =
        "UPDATE medicines m SET " +
        " stock_quantity = (SELECT COALESCE(SUM(b.quantity),0) FROM medicine_batches b WHERE b.medicine_id = m.id " +
        "                   AND (b.expiry_date IS NULL OR b.expiry_date >= ?)), " +
        " expired_quantity = (SELECT COALESCE(SUM(b.quantity),0) FROM medicine_batches b WHERE b.medicine_id = m.id " +
        "                   AND b.expiry_date < ?), " +
        " from_catalog = IF(m.stock_quantity > 0, 0, m.from_catalog), " +
        " expiry_date = COALESCE(" +
        "   (SELECT MIN(b.expiry_date) FROM medicine_batches b WHERE b.medicine_id = m.id AND b.quantity > 0 " +
        "     AND b.expiry_date >= ?), " +
        "   (SELECT MIN(b.expiry_date) FROM medicine_batches b WHERE b.medicine_id = m.id AND b.quantity > 0 " +
        "     AND b.expiry_date < ?), " +
        "   m.expiry_date) ";
    private static final String SYNC_TOTALS = SYNC_SET + "WHERE m.id = ?";
    private static final String SYNC_ALL =
        SYNC_SET + "WHERE EXISTS (SELECT 1 FROM medicine_batches b WHERE b.medicine_id = m.id)";

    private StockLedger() {}

    // ── Taking stock out ────────────────────────────────────────────────────

    /**
     * Removes {@code qty} from the medicine's batches.
     *
     * @param mode        SALE = FEFO over non-expired batches; REMOVE_ANY = oldest expiry first, expired included
     * @param batchNumber only take from this batch number (null = any batch)
     */
    public static List<Allocation> take(Connection c, long medicineId, BigDecimal qty, Mode mode,
                                        String batchNumber, String movementType, String refNo)
            throws SQLException, StockException {
        lockMedicine(c, medicineId);
        List<Batch> batches = new ArrayList<>();
        for (Batch b : lockBatches(c, medicineId)) {
            if (batchNumber == null || batchNumber.isBlank() || batchNumber.equalsIgnoreCase(b.batchNumber())) {
                batches.add(b);
            }
        }
        List<Allocation> allocs;
        try {
            allocs = BatchAllocator.allocate(batches, qty, LocalDate.now(), mode);
        } catch (InsufficientStockException e) {
            throw new StockException(describe(e, mode, batchNumber));
        }
        for (Allocation a : allocs) {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE medicine_batches SET quantity = quantity - ? WHERE id = ?")) {
                ps.setBigDecimal(1, a.quantity());
                ps.setLong(2, a.batchId());
                ps.executeUpdate();
            }
            record(c, medicineId, a.batchId(), a.quantity().negate(), movementType, refNo);
        }
        sync(c, medicineId);
        return allocs;
    }

    /**
     * Removes {@code qty} from one chosen batch (the cashier's pick, a hospital line's batch,
     * a supplier return of a named batch).
     *
     * @param allowExpired false = refuse a batch past its expiry (sales, hospital supply)
     */
    public static Allocation takeFromBatch(Connection c, long medicineId, long batchId, BigDecimal qty,
                                           boolean allowExpired, String movementType, String refNo)
            throws SQLException, StockException {
        if (qty == null || qty.signum() <= 0) throw new StockException("quantity must be more than zero");
        lockMedicine(c, medicineId);
        BatchInfo b = lockBatch(c, medicineId, batchId);
        if (b == null) throw new StockException("batch was not found for this medicine");
        String name = b.batchNumber() == null || b.batchNumber().isBlank() ? "(no number)" : b.batchNumber();
        if (!allowExpired && b.expiry() != null && b.expiry().isBefore(LocalDate.now())) {
            throw new StockException("batch " + name + " EXPIRED on " + b.expiry() + " and cannot be sold or supplied");
        }
        if (b.quantity().compareTo(qty) < 0) {
            throw new StockException("batch " + name + " has only " + plain(b.quantity()) + " in stock (needs "
                    + plain(qty) + ")");
        }
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE medicine_batches SET quantity = quantity - ? WHERE id = ?")) {
            ps.setBigDecimal(1, qty);
            ps.setLong(2, batchId);
            ps.executeUpdate();
        }
        record(c, medicineId, batchId, qty.negate(), movementType, refNo);
        sync(c, medicineId);
        return new Allocation(batchId, b.batchNumber(), b.expiry(), qty);
    }

    // ── Whole strips / packs ────────────────────────────────────────────────

    /** How a medicine is counted: strips per pack (1 = sold by pack only) and whether strips may be sold. */
    public record Units(int perPack, boolean sellByStrip, String name) {
        /** Strips per sale unit, after checking the unit is allowed for this medicine. */
        public int stripsPerUnit(String unit) throws StockException {
            if (SaleUnits.STRIP.equals(SaleUnits.unit(unit)) && perPack <= 1) {
                throw new StockException("is sold by the pack only (no strips)");
            }
            return SaleUnits.stripsPerUnit(unit, perPack);
        }
    }

    public static Units units(Connection c, long medicineId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT name, strips_per_pack, sell_by_strip FROM medicines WHERE id = ?")) {
            ps.setLong(1, medicineId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return new Units(1, false, "");
                boolean byStrip = rs.getBoolean("sell_by_strip");
                return new Units(SaleUnits.perPack(byStrip, rs.getInt("strips_per_pack")), byStrip, rs.getString("name"));
            }
        }
    }

    /** Refuses anything that is not a positive whole number of strips or packs. */
    public static long wholeUnits(BigDecimal qty, String unit) throws StockException {
        if (!SaleUnits.isWholePositive(qty)) {
            throw new StockException("can only be sold, returned or moved in whole "
                    + (SaleUnits.STRIP.equals(SaleUnits.unit(unit)) ? "strips" : "packs")
                    + " (" + plain(qty) + " is not a whole number)");
        }
        return qty.longValueExact();
    }

    /**
     * Takes whole strips or packs, first expiry first (SALE) or oldest first (REMOVE_ANY).
     * Allocation quantities are in packs.
     */
    public static List<Allocation> takeUnits(Connection c, long medicineId, BigDecimal qty, String unit,
                                             Mode mode, String movementType, String refNo)
            throws SQLException, StockException {
        Units u = units(c, medicineId);
        long n = wholeUnits(qty, unit);
        int per = u.stripsPerUnit(unit);
        lockMedicine(c, medicineId);
        List<Allocation> allocs;
        try {
            allocs = BatchAllocator.allocateUnits(lockBatches(c, medicineId), n, u.perPack(), per, LocalDate.now(), mode);
        } catch (InsufficientStockException e) {
            throw new StockException(describeUnits(e, mode, u.perPack(), unit));
        }
        for (Allocation a : allocs) {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE medicine_batches SET quantity = quantity - ? WHERE id = ?")) {
                ps.setBigDecimal(1, a.quantity());
                ps.setLong(2, a.batchId());
                ps.executeUpdate();
            }
            record(c, medicineId, a.batchId(), a.quantity().negate(), movementType, refNo);
        }
        sync(c, medicineId);
        return allocs;
    }

    /** Takes whole strips or packs from one chosen batch. */
    public static Allocation takeUnitsFromBatch(Connection c, long medicineId, long batchId, BigDecimal qty, String unit,
                                                boolean allowExpired, String movementType, String refNo)
            throws SQLException, StockException {
        Units u = units(c, medicineId);
        long n = wholeUnits(qty, unit);
        int per = u.stripsPerUnit(unit);
        lockMedicine(c, medicineId);
        BatchInfo b = lockBatch(c, medicineId, batchId);
        if (b == null) throw new StockException("batch was not found for this medicine");
        String name = b.batchNumber() == null || b.batchNumber().isBlank() ? "(no number)" : b.batchNumber();
        if (!allowExpired && b.expiry() != null && b.expiry().isBefore(LocalDate.now())) {
            throw new StockException("batch " + name + " EXPIRED on " + b.expiry() + " and cannot be sold or supplied");
        }
        long strips = SaleUnits.wholeStrips(b.quantity(), u.perPack());
        if (strips < n * per) {
            throw new StockException("batch " + name + " has only " + SaleUnits.describe(b.quantity(), u.perPack())
                    + " (needs " + SaleUnits.quantityText(qty, unit) + ")");
        }
        BigDecimal packs = BatchAllocator.packsTaken(b.quantity(), strips, n * per, u.perPack());
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE medicine_batches SET quantity = quantity - ? WHERE id = ?")) {
            ps.setBigDecimal(1, packs);
            ps.setLong(2, batchId);
            ps.executeUpdate();
        }
        record(c, medicineId, batchId, packs.negate(), movementType, refNo);
        sync(c, medicineId);
        return new Allocation(batchId, b.batchNumber(), b.expiry(), packs);
    }

    static String describeUnits(InsufficientStockException e, Mode mode, int perPack, String unit) {
        String need = SaleUnits.quantityText(
                e.requested.multiply(BigDecimal.valueOf(perPack))
                        .divide(BigDecimal.valueOf(SaleUnits.stripsPerUnit(unit, perPack)), 0, java.math.RoundingMode.HALF_UP),
                unit);
        String have = SaleUnits.describe(e.usable, perPack);
        if (mode == Mode.SALE) {
            if (e.usable.signum() == 0 && e.expired.signum() > 0) {
                return "is EXPIRED (all " + SaleUnits.describe(e.expired, perPack) + " in stock have expired) and cannot be sold";
            }
            if (e.usable.signum() == 0) {
                return SaleUnits.PACK.equals(SaleUnits.unit(unit)) && perPack > 1
                        ? "has no whole pack in stock (sell strips instead)" : "is out of stock";
            }
            return "has only " + have + " sellable in whole " + (SaleUnits.STRIP.equals(SaleUnits.unit(unit)) ? "strips" : "packs")
                    + " (needs " + need + ")"
                    + (e.expired.signum() > 0 ? "; " + SaleUnits.describe(e.expired, perPack) + " more are expired" : "");
        }
        return "has only " + have + " (needs " + need + ")";
    }

    /** A batch with its prices (no lock), or null. */
    public static BatchInfo batch(Connection c, long batchId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(BATCH_SELECT + "WHERE id = ?")) {
            ps.setLong(1, batchId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? info(rs) : null; }
        }
    }

    private static BatchInfo lockBatch(Connection c, long medicineId, long batchId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(BATCH_SELECT + "WHERE id = ? AND medicine_id = ? FOR UPDATE")) {
            ps.setLong(1, batchId);
            ps.setLong(2, medicineId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? info(rs) : null; }
        }
    }

    private static final String BATCH_SELECT =
        "SELECT id, medicine_id, batch_number, expiry_date, quantity, purchase_price, sale_price, " +
        "strip_price, mrp FROM medicine_batches ";

    private static BatchInfo info(ResultSet rs) throws SQLException {
        Date d = rs.getDate("expiry_date");
        return new BatchInfo(rs.getLong("id"), rs.getLong("medicine_id"), rs.getString("batch_number"),
                d == null ? null : d.toLocalDate(), rs.getBigDecimal("quantity"), rs.getBigDecimal("purchase_price"),
                rs.getBigDecimal("sale_price"), rs.getBigDecimal("strip_price"), rs.getBigDecimal("mrp"));
    }

    static String describe(InsufficientStockException e, Mode mode, String batchNumber) {
        String need = plain(e.requested);
        if (batchNumber != null && !batchNumber.isBlank()) {
            return "batch " + batchNumber + " has only " + plain(e.usable) + " in stock (needs " + need + ")";
        }
        if (mode == Mode.SALE) {
            if (e.usable.signum() == 0 && e.expired.signum() > 0) {
                return "is EXPIRED (all " + plain(e.expired) + " in stock have expired) and cannot be sold";
            }
            if (e.usable.signum() == 0) return "is out of stock";
            return "has only " + plain(e.usable) + " sellable in stock (needs " + need + ")"
                    + (e.expired.signum() > 0 ? "; " + plain(e.expired) + " more are expired" : "");
        }
        return "has only " + plain(e.usable) + " in stock (needs " + need + ")";
    }

    // ── Putting stock in ────────────────────────────────────────────────────

    /**
     * Adds {@code qty} to the batch with this number and expiry (created if new).
     * @return the batch id
     */
    public static long put(Connection c, long medicineId, BigDecimal qty, String batchNumber, LocalDate expiry,
                           BigDecimal purchasePrice, BigDecimal mrp, String movementType, String refNo)
            throws SQLException, StockException {
        return put(c, medicineId, qty, batchNumber, expiry, purchasePrice, mrp, Receipt.NONE, movementType, refNo);
    }

    /**
     * Adds {@code qty} to the batch with this number and expiry (created if new), storing the
     * batch's own selling prices, supplier and purchase reference. The batch number is trimmed
     * and upper-cased. With {@code r.correctExpiry()} an existing batch with the same number
     * but another expiry is corrected to {@code expiry} instead of a second batch being made.
     * A new batch with no selling price given takes the medicine's current (default) price.
     * @return the batch id
     */
    public static long put(Connection c, long medicineId, BigDecimal qty, String batchNumber, LocalDate expiry,
                           BigDecimal purchasePrice, BigDecimal mrp, Receipt r, String movementType, String refNo)
            throws SQLException, StockException {
        if (r == null) r = Receipt.NONE;
        lockMedicine(c, medicineId);
        String bn = BatchRules.normaliseBatchNo(batchNumber);
        Long batchId = null;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM medicine_batches WHERE medicine_id = ? AND batch_number = ? " +
                "AND expiry_date <=> ? ORDER BY id LIMIT 1 FOR UPDATE")) {
            ps.setLong(1, medicineId);
            ps.setString(2, bn);
            ps.setDate(3, expiry != null ? Date.valueOf(expiry) : null);
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) batchId = rs.getLong(1); }
        }
        if (batchId == null && r.correctExpiry() && !bn.isEmpty()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM medicine_batches WHERE medicine_id = ? AND batch_number = ? " +
                    "ORDER BY id LIMIT 1 FOR UPDATE")) {
                ps.setLong(1, medicineId);
                ps.setString(2, bn);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) batchId = rs.getLong(1); }
            }
            if (batchId != null) {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE medicine_batches SET expiry_date = ? WHERE id = ?")) {
                    ps.setDate(1, expiry != null ? Date.valueOf(expiry) : null);
                    ps.setLong(2, batchId);
                    ps.executeUpdate();
                }
            }
        }
        if (batchId != null) {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE medicine_batches SET quantity = quantity + ?, " +
                    " purchase_price = COALESCE(?, purchase_price), mrp = COALESCE(?, mrp), " +
                    " sale_price = COALESCE(?, sale_price), strip_price = COALESCE(?, strip_price), " +
                    " supplier_id = COALESCE(?, supplier_id), purchase_ref = COALESCE(?, purchase_ref) WHERE id = ?")) {
                ps.setBigDecimal(1, qty);
                ps.setBigDecimal(2, positiveOrNull(purchasePrice));
                ps.setBigDecimal(3, positiveOrNull(mrp));
                ps.setBigDecimal(4, positiveOrNull(r.salePrice()));
                ps.setBigDecimal(5, positiveOrNull(r.stripPrice()));
                if (r.supplierId() != null) ps.setLong(6, r.supplierId()); else ps.setNull(6, Types.BIGINT);
                ps.setString(7, r.purchaseRef());
                ps.setLong(8, batchId);
                ps.executeUpdate();
            }
        } else {
            BigDecimal sale = positiveOrNull(r.salePrice());
            BigDecimal strip = positiveOrNull(r.stripPrice());   // null = pack price / strips per pack
            if (sale == null) {
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT sale_price FROM medicines WHERE id = ?")) {
                    ps.setLong(1, medicineId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            if (sale == null)  sale = positiveOrNull(rs.getBigDecimal(1));
                        }
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO medicine_batches (medicine_id, branch_code, batch_number, expiry_date, quantity, " +
                    "purchase_price, mrp, source, sale_price, strip_price, supplier_id, purchase_ref) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, medicineId);
                ps.setString(2, BranchFilter.writeBranch());
                ps.setString(3, bn);
                ps.setDate(4, expiry != null ? Date.valueOf(expiry) : null);
                ps.setBigDecimal(5, qty);
                ps.setBigDecimal(6, positiveOrNull(purchasePrice));
                ps.setBigDecimal(7, positiveOrNull(mrp));
                ps.setString(8, movementType);
                ps.setBigDecimal(9, sale);
                ps.setBigDecimal(10, strip);
                if (r.supplierId() != null) ps.setLong(11, r.supplierId()); else ps.setNull(11, Types.BIGINT);
                ps.setString(12, r.purchaseRef());
                ps.executeUpdate();
                try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); batchId = gk.getLong(1); }
            }
        }
        record(c, medicineId, batchId, qty, movementType, refNo);
        sync(c, medicineId);
        return batchId;
    }

    /** Adds stock back into a specific existing batch (exact undo of a take). */
    public static void putBack(Connection c, long medicineId, long batchId, BigDecimal qty,
                               String movementType, String refNo) throws SQLException, StockException {
        lockMedicine(c, medicineId);
        int n;
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE medicine_batches SET quantity = quantity + ? WHERE id = ? AND medicine_id = ?")) {
            ps.setBigDecimal(1, qty);
            ps.setLong(2, batchId);
            ps.setLong(3, medicineId);
            n = ps.executeUpdate();
        }
        if (n == 0) {   // batch row was removed — recreate an unnamed batch
            put(c, medicineId, qty, "", null, null, null, movementType, refNo);
            return;
        }
        record(c, medicineId, batchId, qty, movementType, refNo);
        sync(c, medicineId);
    }

    /**
     * Returns stock whose source batch is unknown (documents from before batch tracking):
     * into the batch with the same number if there is one, else the latest-expiring batch,
     * else a new batch carrying the medicine's recorded expiry.
     */
    public static void putLegacy(Connection c, long medicineId, BigDecimal qty, String batchHint,
                                 String movementType, String refNo) throws SQLException, StockException {
        lockMedicine(c, medicineId);
        Long target = null;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM medicine_batches WHERE medicine_id = ? " +
                "ORDER BY (batch_number = ?) DESC, expiry_date IS NULL, expiry_date DESC, id DESC LIMIT 1")) {
            ps.setLong(1, medicineId);
            ps.setString(2, batchHint == null ? "" : batchHint.trim());
            try (ResultSet rs = ps.executeQuery()) { if (rs.next()) target = rs.getLong(1); }
        }
        if (target != null) {
            putBack(c, medicineId, target, qty, movementType, refNo);
            return;
        }
        LocalDate exp = null;
        try (PreparedStatement ps = c.prepareStatement("SELECT expiry_date FROM medicines WHERE id = ?")) {
            ps.setLong(1, medicineId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getDate(1) != null) exp = rs.getDate(1).toLocalDate();
            }
        }
        put(c, medicineId, qty, batchHint, exp, null, null, movementType, refNo);
    }

    // ── Undo ────────────────────────────────────────────────────────────────

    /** Movements recorded for a document (e.g. type SALE, ref = invoice number) in this branch. */
    public static List<Movement> movements(Connection c, String movementType, String refNo) throws SQLException {
        List<Movement> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, medicine_id, batch_id, qty_change FROM stock_movements " +
                "WHERE movement_type = ? AND ref_no = ? AND branch_code = ? ORDER BY id")) {
            ps.setString(1, movementType);
            ps.setString(2, refNo);
            ps.setString(3, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long b = rs.getLong("batch_id");
                    out.add(new Movement(rs.getLong("id"), rs.getLong("medicine_id"),
                            rs.wasNull() ? null : b, rs.getBigDecimal("qty_change")));
                }
            }
        }
        return out;
    }

    /**
     * Puts back everything a document took out (sale, transfer …), batch by batch.
     * @return false if the document has no recorded movements (created before batch tracking)
     */
    public static boolean reverse(Connection c, String originalType, String refNo, String reversalType)
            throws SQLException, StockException {
        List<Movement> moves = movements(c, originalType, refNo);
        if (moves.isEmpty()) return false;
        for (Movement m : moves) {
            if (m.qtyChange().signum() >= 0) continue;
            BigDecimal qty = m.qtyChange().negate();
            if (m.batchId() != null) putBack(c, m.medicineId(), m.batchId(), qty, reversalType, refNo);
            else put(c, m.medicineId(), qty, "", null, null, null, reversalType, refNo);
        }
        return true;
    }

    /**
     * Puts back what a document still has out of stock: for each batch, what its {@code takeType}
     * movements took minus what its {@code backTypes} movements already returned. Used when a
     * document that keeps its number is revised more than once, or cancelled after revisions.
     * @return false when the document never took stock
     */
    public static boolean reverseNet(Connection c, String takeType, List<String> backTypes, String refNo,
                                     String reversalType) throws SQLException, StockException {
        List<Movement> taken = movements(c, takeType, refNo);
        if (taken.isEmpty()) return false;
        java.util.Map<String, BigDecimal> out = new java.util.LinkedHashMap<>();
        java.util.Map<String, Movement> sample = new java.util.HashMap<>();
        for (Movement m : taken) {
            String k = m.medicineId() + ":" + m.batchId();
            out.merge(k, m.qtyChange().negate(), BigDecimal::add);
            sample.putIfAbsent(k, m);
        }
        for (String t : backTypes) {
            for (Movement m : movements(c, t, refNo)) {
                out.merge(m.medicineId() + ":" + m.batchId(), m.qtyChange().negate(), BigDecimal::add);
            }
        }
        for (var e : out.entrySet()) {
            BigDecimal qty = e.getValue();
            Movement m = sample.get(e.getKey());
            if (m == null || qty.signum() <= 0) continue;
            if (m.batchId() != null) putBack(c, m.medicineId(), m.batchId(), qty, reversalType, refNo);
            else put(c, m.medicineId(), qty, "", null, null, null, reversalType, refNo);
        }
        return true;
    }

    /**
     * Takes back out what a document still has in stock: for each batch, what its {@code inTypes}
     * movements added minus what its {@code outTypes} movements already removed. Refuses when part
     * of it has been sold or used since (the batch no longer holds it).
     */
    public static void takeBackNet(Connection c, List<String> inTypes, List<String> outTypes, String refNo,
                                   String reversalType) throws SQLException, StockException {
        java.util.Map<String, BigDecimal> in = new java.util.LinkedHashMap<>();
        java.util.Map<String, Movement> sample = new java.util.HashMap<>();
        for (String t : inTypes) {
            for (Movement m : movements(c, t, refNo)) {
                String k = m.medicineId() + ":" + m.batchId();
                in.merge(k, m.qtyChange(), BigDecimal::add);
                sample.putIfAbsent(k, m);
            }
        }
        for (String t : outTypes) {
            for (Movement m : movements(c, t, refNo)) in.merge(m.medicineId() + ":" + m.batchId(), m.qtyChange(), BigDecimal::add);
        }
        for (var e : in.entrySet()) {
            BigDecimal qty = e.getValue();
            Movement m = sample.get(e.getKey());
            if (m == null || m.batchId() == null || qty.signum() <= 0) continue;
            takeFromBatch(c, m.medicineId(), m.batchId(), qty, true, reversalType, refNo);
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    public static void sync(Connection c, long medicineId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(SYNC_TOTALS)) {
            setToday(ps);
            ps.setLong(5, medicineId);
            ps.executeUpdate();
        }
    }

    /**
     * Re-splits every medicine's stock into usable and expired (run nightly and at start-up,
     * so batches that passed their expiry overnight stop counting as stock).
     * @return medicines updated
     */
    public static int syncAll(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(SYNC_ALL)) {
            setToday(ps);
            return ps.executeUpdate();
        }
    }

    private static void setToday(PreparedStatement ps) throws SQLException {
        Date today = Date.valueOf(LocalDate.now());
        for (int i = 1; i <= 4; i++) ps.setDate(i, today);
    }

    /** Sets one batch to {@code newQty} packs (a recount), recording the difference. @return the change */
    public static BigDecimal setBatchQuantity(Connection c, long medicineId, long batchId, BigDecimal newQty,
                                              String movementType, String refNo) throws SQLException, StockException {
        if (newQty == null || newQty.signum() < 0) throw new StockException("stock cannot be negative");
        lockMedicine(c, medicineId);
        BatchInfo b = lockBatch(c, medicineId, batchId);
        if (b == null) throw new StockException("batch was not found for this medicine");
        BigDecimal change = newQty.subtract(b.quantity());
        if (change.signum() == 0) return change;
        try (PreparedStatement ps = c.prepareStatement("UPDATE medicine_batches SET quantity = ? WHERE id = ?")) {
            ps.setBigDecimal(1, newQty);
            ps.setLong(2, batchId);
            ps.executeUpdate();
        }
        record(c, medicineId, batchId, change, movementType, refNo);
        sync(c, medicineId);
        return change;
    }

    /**
     * Takes every expired batch of a medicine to zero (written off or sent back), recorded as
     * {@code movementType}. @return the quantity removed
     */
    public static BigDecimal removeExpired(Connection c, long medicineId, String movementType, String refNo)
            throws SQLException, StockException {
        lockMedicine(c, medicineId);
        BigDecimal total = BigDecimal.ZERO;
        LocalDate today = LocalDate.now();
        for (Batch b : lockBatches(c, medicineId)) {
            if (!b.isExpired(today)) continue;
            try (PreparedStatement ps = c.prepareStatement("UPDATE medicine_batches SET quantity = 0 WHERE id = ?")) {
                ps.setLong(1, b.id());
                ps.executeUpdate();
            }
            record(c, medicineId, b.id(), b.quantity().negate(), movementType, refNo);
            total = total.add(b.quantity());
        }
        sync(c, medicineId);
        return total;
    }

    private static void lockMedicine(Connection c, long medicineId) throws SQLException, StockException {
        try (PreparedStatement ps = c.prepareStatement(LOCK_MEDICINE)) {
            ps.setLong(1, medicineId);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new StockException("is not in this branch's stock");
            }
        }
    }

    private static List<Batch> lockBatches(Connection c, long medicineId) throws SQLException {
        List<Batch> list = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(LOCK_BATCHES)) {
            ps.setLong(1, medicineId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Date d = rs.getDate("expiry_date");
                    list.add(new Batch(rs.getLong("id"), rs.getString("batch_number"),
                            d == null ? null : d.toLocalDate(), rs.getBigDecimal("quantity")));
                }
            }
        }
        return list;
    }

    private static void record(Connection c, long medicineId, Long batchId, BigDecimal change,
                               String type, String refNo) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO stock_movements (branch_code, medicine_id, batch_id, qty_change, movement_type, ref_no, user_id) " +
                "VALUES (?,?,?,?,?,?,?)")) {
            ps.setString(1, BranchFilter.writeBranch());
            ps.setLong(2, medicineId);
            if (batchId != null) ps.setLong(3, batchId); else ps.setNull(3, Types.BIGINT);
            ps.setBigDecimal(4, change);
            ps.setString(5, type);
            ps.setString(6, refNo);
            ps.setString(7, SessionManager.getCurrentUser() != null ? SessionManager.getCurrentUser().getUserId() : null);
            ps.executeUpdate();
        }
    }

    private static BigDecimal positiveOrNull(BigDecimal v) {
        return v != null && v.signum() > 0 ? v : null;
    }

    static String plain(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    /** Batch numbers of an allocation, for the bill line ("B12" or "B12+B13"). */
    public static String batchLabel(List<Allocation> allocs) {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        for (Allocation a : allocs) {
            names.add(a.batchNumber() == null || a.batchNumber().isBlank() ? "-" : a.batchNumber());
        }
        String s = String.join("+", names);
        return s.length() > 50 ? s.substring(0, 50) : s;
    }
}
