package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.BatchRules;
import com.medstore.model.Medicine;
import com.medstore.model.MedicineBatch;
import com.medstore.model.MedicineName;
import com.medstore.model.MedicinePage;
import com.medstore.model.MedicineQuery;
import com.medstore.stock.BatchAllocator;
import com.medstore.stock.StockLedger;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Medicines. Each branch has its own medicine rows (branch_code); each medicine has
 * batches (medicine_batches). Stock changes go through {@link StockLedger} only.
 *
 *  - Lists/reports (findAll, findLowStock, findExpiringSoon, findUnmapped) follow the
 *    request's branch view: own branch, or any/all branches for the main-branch admin.
 *  - Lookups that feed a sale or an edit (findById, findByBarcode, search*) and every
 *    write are always limited to the caller's own branch.
 */
public class MedicineDAO {

    /** Sellable = in batches that are not expired. */
    private static final String SELLABLE =
        " (b.expiry_date IS NULL OR b.expiry_date >= CURDATE()) ";

    private static final String SQL_BASE =
        "SELECT m.*, c.name AS category_name, s.name AS supplier_name, " +
        " (SELECT COALESCE(SUM(b.quantity),0) FROM medicine_batches b " +
        "   WHERE b.medicine_id = m.id AND b.quantity > 0 AND" + SELLABLE + ") AS sellable_qty, " +
        " (SELECT MIN(b.expiry_date) FROM medicine_batches b " +
        "   WHERE b.medicine_id = m.id AND b.quantity > 0 AND" + SELLABLE + ") AS next_expiry " +
        "FROM medicines m " +
        "LEFT JOIN categories c ON c.id = m.category_id " +
        "LEFT JOIN suppliers s ON s.id = m.supplier_id ";

    private static final String SQL_SEARCH_COND =
        " AND (m.name LIKE ? OR m.generic_name LIKE ? OR m.barcode LIKE ? " +
        " OR m.manufacturer LIKE ? OR c.name LIKE ?)";

    private static final String SQL_INSERT =
        "INSERT INTO medicines (barcode,name,generic_name,manufacturer,category_id,unit," +
        "purchase_price,sale_price,mrp,tax_percent,discount_percent,stock_quantity," +
        "minimum_stock,expiry_date,batch_number,rack_location,pack_size,strips_per_pack,sell_by_strip," +
        "supplier_id,is_fridge,carton_size,purchase_discount,bonus_threshold,bonus_qty,is_controlled,branch_code) " +
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    /** Stock and expiry are not here: they follow the batches. */
    private static final String SQL_UPDATE =
        "UPDATE medicines SET barcode=?,name=?,generic_name=?,manufacturer=?,category_id=?," +
        "unit=?,purchase_price=?,sale_price=?,mrp=?,tax_percent=?,discount_percent=?," +
        "minimum_stock=?,batch_number=?,rack_location=?," +
        "pack_size=?,strips_per_pack=?,sell_by_strip=?,units_per_strip=?,is_active=?," +
        "supplier_id=?,is_fridge=?,carton_size=?,purchase_discount=?,bonus_threshold=?,bonus_qty=?,is_controlled=? " +
        "WHERE id=? AND branch_code=?";

    // ── Public API ────────────────────────────────────────────────────────────

    public List<Medicine> findAll() throws SQLException {
        return list(SQL_BASE + "WHERE m.is_active = TRUE" + BranchFilter.and("m.branch_code")
                    + " ORDER BY m.name, m.branch_code", null);
    }

    /** Medicines this branch actually uses: everything except never-stocked old-catalogue entries
     *  (the shop's order-list medicines, from_catalog = 2, are shown). */
    public List<Medicine> findInUse() throws SQLException {
        return list(SQL_BASE + "WHERE m.is_active = TRUE AND m.from_catalog <> 1" + BranchFilter.and("m.branch_code")
                    + " ORDER BY m.name, m.branch_code", null);
    }

    /** Columns the Inventory list can be ordered by. */
    private static final java.util.Map<String, String> SORTS = java.util.Map.of(
        "name", "m.name", "generic", "m.generic_name", "company", "m.manufacturer", "distributor", "s.name",
        "stock", "m.stock_quantity", "price", "m.sale_price", "expiry", "COALESCE(m.expiry_date,'9999-12-31')",
        "batch", "m.batch_number", "barcode", "m.barcode");

    private static final String LOW_COND = "(m.from_catalog = 0 AND m.stock_quantity <= m.minimum_stock)";
    private static final String EXPIRING_COND =
        "(m.stock_quantity > 0 AND m.expiry_date >= CURDATE() AND m.expiry_date < DATE_ADD(CURDATE(), INTERVAL ? DAY))";
    /** Also medicines whose whole stock has expired: their usable stock is 0. */
    private static final String EXPIRED_COND =
        "(m.expired_quantity > 0 OR (m.stock_quantity > 0 AND m.expiry_date < CURDATE()))";

    /**
     * One part of the Inventory list. The branch may hold ten thousand medicines; the screen shows a
     * few dozen, so filtering and ordering happen here and only the asked-for rows travel.
     */
    public MedicinePage findPage(MedicineQuery q) throws SQLException {
        if (q == null) q = new MedicineQuery();
        int days = Math.max(0, Math.min(q.expiringDays, 3650));
        StringBuilder where = new StringBuilder("WHERE m.is_active = TRUE AND m.from_catalog <> 1");
        List<Object> params = new ArrayList<>();
        if (BranchFilter.current() != null) { where.append(" AND m.branch_code = ?"); params.add(BranchFilter.current()); }
        String t = q.text == null ? "" : likeEscape(q.text.trim());
        if (!t.isEmpty()) {
            where.append(" AND (m.name LIKE ? OR m.generic_name LIKE ? OR m.barcode LIKE ? OR m.manufacturer LIKE ? OR s.name LIKE ?)");
            for (int i = 0; i < 5; i++) params.add("%" + t + "%");
        }
        if (q.company != null && !q.company.isBlank()) { where.append(" AND m.manufacturer = ?"); params.add(q.company); }
        if (q.supplierId > 0) { where.append(" AND m.supplier_id = ?"); params.add(q.supplierId); }
        if (MedicineQuery.LOW.equals(q.status)) where.append(" AND ").append(LOW_COND);
        else if (MedicineQuery.EXPIRED.equals(q.status)) where.append(" AND ").append(EXPIRED_COND);
        else if (MedicineQuery.EXPIRING.equals(q.status)) { where.append(" AND ").append(EXPIRING_COND); params.add(days); }

        // m.id last: rows with equal values must not move between one part and the next
        String column = q.sort == null ? null : SORTS.get(q.sort);
        List<Object> orderParams = List.of();
        String order;
        if (column != null) order = column + (q.descending ? " DESC" : " ASC") + ", m.name, m.id";
        else if (!t.isEmpty()) { order = SQL_RANK + ", m.name, m.id"; orderParams = rankParams(t); }
        else order = "m.name, m.id";

        String from = "FROM medicines m LEFT JOIN suppliers s ON s.id = m.supplier_id ";
        MedicinePage page = new MedicinePage();
        try (Connection c = DatabaseConfig.getConnection()) {
            page.total = count(c, "SELECT COUNT(*) " + from + where, params)[0];
            if (q.withCounts) {
                List<Object> cp = new ArrayList<>(List.of(days));
                if (BranchFilter.current() != null) cp.add(BranchFilter.current());
                int[] n = count(c, "SELECT COUNT(*), COALESCE(SUM(" + LOW_COND + "),0), COALESCE(SUM(" + EXPIRING_COND
                        + "),0), COALESCE(SUM(" + EXPIRED_COND + "),0) FROM medicines m "
                        + "WHERE m.is_active = TRUE AND m.from_catalog <> 1" + BranchFilter.and("m.branch_code"), cp);
                page.counts = new MedicinePage.Counts();
                page.counts.all = n[0]; page.counts.low = n[1]; page.counts.expiring = n[2]; page.counts.expired = n[3];
            }
        }
        // Pick the rows first, then work out batch figures for those rows only
        List<Object> all = new ArrayList<>(params);
        all.addAll(orderParams);
        all.add(Math.max(1, Math.min(q.limit, MedicineQuery.MAX_LIMIT)));
        all.add(Math.max(0, q.offset));
        all.addAll(orderParams);
        page.rows = list(SQL_BASE + "JOIN (SELECT m.id " + from + where + " ORDER BY " + order + " LIMIT ? OFFSET ?) p ON p.id = m.id "
                         + "ORDER BY " + order, all);
        return page;
    }

    private static int[] count(Connection c, String sql, List<Object> params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                int[] n = new int[rs.getMetaData().getColumnCount()];
                for (int i = 0; i < n.length; i++) n[i] = rs.getInt(i + 1);
                return n;
            }
        }
    }

    /** Names and pack sizes only, for name suggestions (the full rows are twenty times larger). */
    public List<MedicineName> findNames() throws SQLException {
        List<MedicineName> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT m.name, MAX(m.pack_size) FROM medicines m " +
                     "WHERE m.is_active = TRUE AND m.from_catalog <> 1" + BranchFilter.and("m.branch_code") +
                     " GROUP BY m.name ORDER BY m.name")) {
            BranchFilter.bind(ps, 1);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(new MedicineName(rs.getString(1), rs.getInt(2)));
            }
        }
        return out;
    }

    /** Returns active medicines that have no entry in medicine_suppliers. */
    public List<Medicine> findUnmapped() throws SQLException {
        return list(SQL_BASE + "WHERE m.is_active = TRUE AND m.from_catalog = 0 " +
                    "AND m.id NOT IN (SELECT medicine_id FROM medicine_suppliers)" +
                    BranchFilter.and("m.branch_code") + " ORDER BY m.name", null);
    }

    public Optional<Medicine> findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BASE + "WHERE m.id = ? AND m.branch_code = ?")) {
            ps.setLong(1, id);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    public Optional<Medicine> findByBarcode(String barcode) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BASE + "WHERE m.barcode = ? AND m.branch_code = ?")) {
            ps.setString(1, barcode);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    public List<Medicine> search(String term) throws SQLException {
        String t = likeEscape(term == null ? "" : term.trim());
        String q = "%" + t + "%";
        List<Object> params = new ArrayList<>(List.of(BranchFilter.writeBranch(), q, q, q, q, q));
        params.addAll(rankParams(t));
        return list(SQL_BASE + "WHERE m.is_active = TRUE AND m.branch_code = ?" + SQL_SEARCH_COND +
                    " ORDER BY " + SQL_RANK + ", m.name LIMIT 50", params);
    }

    /**
     * Best matches first: names that start with the typed text, then names with a word that starts
     * with it, then generic names that start with it, then everything else that contains it.
     * Without this, a common text such as "pan" filled the 50 results with names that merely
     * contain it, and the medicine the user meant was cut off.
     */
    static final String SQL_RANK =
        "CASE WHEN m.name LIKE ? THEN 0 WHEN m.name LIKE ? THEN 1 WHEN m.generic_name LIKE ? THEN 2 ELSE 3 END";

    static List<Object> rankParams(String escapedTerm) {
        return List.of(escapedTerm + "%", "% " + escapedTerm + "%", escapedTerm + "%");
    }

    /** Typed % and _ are searched for as themselves, not as LIKE wildcards. */
    static String likeEscape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * Search with optional company (manufacturer) and supplierId filters.
     * Pass null/blank company and supplierId=0 to skip those filters.
     */
    public List<Medicine> searchFiltered(String term, String company, long supplierId) throws SQLException {
        StringBuilder sql = new StringBuilder(SQL_BASE + "WHERE m.is_active = TRUE AND m.branch_code = ?");
        List<Object> params = new ArrayList<>();
        params.add(BranchFilter.writeBranch());

        String t = term == null ? "" : likeEscape(term.trim());
        if (!t.isEmpty()) {
            String q = "%" + t + "%";
            sql.append(SQL_SEARCH_COND);
            params.add(q); params.add(q); params.add(q); params.add(q); params.add(q);
        }
        if (company != null && !company.isBlank()) {
            sql.append(" AND m.manufacturer = ?");
            params.add(company);
        }
        if (supplierId > 0) {
            sql.append(" AND m.supplier_id = ?");
            params.add(supplierId);
        }
        if (t.isEmpty()) sql.append(" ORDER BY m.name LIMIT 100");
        else { sql.append(" ORDER BY ").append(SQL_RANK).append(", m.name LIMIT 100"); params.addAll(rankParams(t)); }
        return list(sql.toString(), params);
    }

    public List<Medicine> findLowStock() throws SQLException {
        return list(SQL_BASE + "WHERE m.is_active = TRUE AND m.from_catalog = 0 AND m.stock_quantity <= m.minimum_stock" +
                    BranchFilter.and("m.branch_code") + " ORDER BY m.stock_quantity", null);
    }

    public List<Medicine> findExpiringSoon(int days) throws SQLException {
        String sql = SQL_BASE + "WHERE m.is_active = TRUE " +
                     "AND EXISTS (SELECT 1 FROM medicine_batches b WHERE b.medicine_id = m.id AND b.quantity > 0 " +
                     "  AND b.expiry_date BETWEEN CURDATE() AND DATE_ADD(CURDATE(), INTERVAL ? DAY))" +
                     BranchFilter.and("m.branch_code") + " ORDER BY m.expiry_date";
        List<Medicine> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, days);
            BranchFilter.bind(ps, 2);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    /** Deletes the caller's own branch's medicines and their batches (head office / admin only). */
    public void deleteAll() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                int n;
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM medicine_batches WHERE branch_code = ?")) {
                    ps.setString(1, BranchFilter.writeBranch());
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM medicines WHERE branch_code = ?")) {
                    ps.setString(1, BranchFilter.writeBranch());
                    n = ps.executeUpdate();
                }
                AuditDAO.log(c, "INVENTORY_CLEAR", "MEDICINE", BranchFilter.writeBranch(),
                        n + " medicines", "0", "All medicines of the branch deleted");
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /**
     * Adds a medicine. Opening stock (if any) becomes its first batch. Only an admin
     * can create stock; others may add the medicine with zero stock.
     */
    public long insert(Medicine m) throws SQLException {
        BigDecimal opening = m.getStockQuantity() == null ? BigDecimal.ZERO : m.getStockQuantity();
        if (opening.signum() < 0) throw new IllegalArgumentException("Stock cannot be negative.");
        checkUnits(m);
        if (opening.signum() > 0 && !com.medstore.model.SaleUnits.onGrid(opening, m.perPack())) {
            throw new IllegalArgumentException("Opening stock must be whole " + (m.perPack() > 1 ? "strips" : "packs") + ".");
        }
        if (opening.signum() > 0) {
            com.medstore.util.Approvals.require(com.medstore.model.Permission.INVENTORY_ADJUST,
                    "Opening stock for \"" + m.getName() + "\" (save it with stock 0 and enter stock through a Purchase instead)");
        }
        if (!SessionManager.isAdmin()) m.setControlled(false);
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                long id;
                try (PreparedStatement ps = c.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
                    setInsertParams(ps, m);
                    ps.setBigDecimal(12, BigDecimal.ZERO);          // stock comes from the batch below
                    ps.setBoolean(26, m.isControlled());
                    ps.setString(27, BranchFilter.writeBranch());
                    ps.executeUpdate();
                    try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); id = gk.getLong(1); }
                }
                m.setId(id);
                if (opening.signum() > 0) {
                    StockLedger.put(c, id, opening, m.getBatchNumber(), m.getExpiryDate(),
                            m.getPurchasePrice(), m.getMrp(), StockLedger.OPENING, "MED-" + id);
                    AuditDAO.log(c, "STOCK_ADJUST", "MEDICINE", "MED-" + id + " " + m.getName(),
                            "0", plain(opening), "New medicine with opening stock");
                }
                c.commit();
                return id;
            } catch (StockLedger.StockException e) {
                c.rollback();
                throw new IllegalArgumentException("\"" + m.getName() + "\" " + e.getMessage());
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /**
     * Saves an Inventory edit.
     *  - A changed stock figure is a stock adjustment (permission inventory.adjust; an Administrator needs
     *    the Branch Head's PIN), applied to batches
     *    (increase → the batch/expiry on the form; decrease → oldest expiry first) and audited.
     *  - Changed prices need inventory.price (Administrator: Branch Head's PIN) and are audited.
     *  - With exactly one batch on the shelf, a changed batch number / expiry corrects that batch.
     */
    public void update(Medicine m) throws SQLException {
        boolean admin = SessionManager.isAdmin();
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                Medicine old = lockForEdit(c, m.getId());
                if (!admin) m.setControlled(old.isControlled());

                BigDecimal oldStock = old.getStockQuantity() == null ? BigDecimal.ZERO : old.getStockQuantity();
                BigDecimal newStock = m.getStockQuantity() == null ? oldStock : m.getStockQuantity();
                BigDecimal asLoaded = m.getStockAsLoaded();
                if (asLoaded != null && asLoaded.compareTo(oldStock) != 0) {
                    // Stock moved (sale, purchase…) after the form was opened.
                    if (newStock.compareTo(asLoaded) == 0) {
                        newStock = oldStock;              // stock field untouched: keep the live figure
                    } else {
                        throw new IllegalArgumentException("The stock of \"" + m.getName()
                                + "\" changed to " + plain(oldStock) + " while you were editing. "
                                + "Reopen it and enter the stock again.");
                    }
                }
                checkUnits(m);
                if (newStock.signum() < 0) throw new IllegalArgumentException("Stock cannot be negative.");
                int cmp = newStock.compareTo(oldStock);
                if (cmp != 0 && !com.medstore.model.SaleUnits.onGrid(newStock.subtract(oldStock).abs(), m.perPack())) {
                    throw new IllegalArgumentException("Stock can only change by whole " + (m.perPack() > 1 ? "strips" : "packs")
                            + ". Use the recount list to correct part strips.");
                }
                if (cmp != 0) {
                    com.medstore.util.Approvals.require(com.medstore.model.Permission.INVENTORY_ADJUST,
                            "Changing the stock of \"" + m.getName() + "\" from " + plain(oldStock) + " to " + plain(newStock));
                }
                if (salePriceChanged(old, m)) {
                    com.medstore.util.Approvals.require(com.medstore.model.Permission.INVENTORY_PRICE,
                            "Changing the price of \"" + m.getName() + "\"");
                }

                try (PreparedStatement ps = c.prepareStatement(SQL_UPDATE)) {
                    bindUpdate(ps, m);
                    ps.executeUpdate();
                }

                String ref = "MED-" + m.getId();
                String who = ref + " " + m.getName();
                if (cmp > 0) {
                    StockLedger.put(c, m.getId(), newStock.subtract(oldStock), m.getBatchNumber(), m.getExpiryDate(),
                            m.getPurchasePrice(), m.getMrp(), StockLedger.ADJUST, ref);
                } else if (cmp < 0) {
                    StockLedger.take(c, m.getId(), oldStock.subtract(newStock), BatchAllocator.Mode.SALE,
                            null, StockLedger.ADJUST, ref);
                }
                fillMissingBatchPrices(c, m);
                if (cmp != 0) {
                    AuditDAO.log(c, "STOCK_ADJUST", "MEDICINE", who, plain(oldStock), plain(newStock),
                            "Stock changed in Inventory");
                }
                String[] prices = priceChanges(old, m);
                if (prices != null) AuditDAO.log(c, "PRICE_CHANGE", "MEDICINE", who, prices[0], prices[1], null);
                if (old.isControlled() != m.isControlled()) {
                    AuditDAO.log(c, "CONTROLLED_FLAG", "MEDICINE", who, String.valueOf(old.isControlled()),
                            String.valueOf(m.isControlled()), "Controlled-drug flag changed");
                }
                StockLedger.sync(c, m.getId());
                c.commit();
            } catch (StockLedger.StockException e) {
                c.rollback();
                throw new IllegalArgumentException("\"" + m.getName() + "\" " + e.getMessage());
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /** Selling by strip needs at least 2 strips in a pack. */
    private static void checkUnits(Medicine m) {
        if (m.isSellByStrip() && m.getStripsPerPack() < 2) {
            throw new IllegalArgumentException("\"" + m.getName() + "\": enter how many strips are in one pack (2 or more) to sell it by strip.");
        }
    }

    private Medicine lockForEdit(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM medicines m WHERE m.id = ? AND m.branch_code = ? FOR UPDATE")) {
            ps.setLong(1, id);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new SQLException("Medicine not found in your branch (id " + id + ")");
                return map(rs);
            }
        }
    }

    /**
     * The medicine's prices are the defaults for new stock. Batches that have no price or MRP of
     * their own (stock from before batch prices) take them; batches with their own prices keep them.
     */
    private static void fillMissingBatchPrices(Connection c, Medicine m) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE medicine_batches SET " +
                " sale_price = IF(sale_price IS NULL OR sale_price <= 0, ?, sale_price), " +
                " mrp = IF(mrp IS NULL OR mrp <= 0, ?, mrp) WHERE medicine_id = ?")) {
            ps.setBigDecimal(1, positiveOrNull(m.getSalePrice()));
            ps.setBigDecimal(2, positiveOrNull(m.getMrp()));
            ps.setLong(3, m.getId());
            ps.executeUpdate();
        }
    }

    private static BigDecimal positiveOrNull(BigDecimal v) { return v != null && v.signum() > 0 ? v : null; }

    /**
     * Corrects one batch from the Inventory batch list: its number and expiry (expiry kept as the
     * month's last day) and its own selling price / MRP. Needs inventory.adjust (an expiry change can
     * make stock sellable again); a price change also needs inventory.price. Audited.
     */
    public void updateBatch(long batchId, String batchNumber, LocalDate expiry,
                            BigDecimal salePrice, BigDecimal mrp) throws SQLException {
        String bn = BatchRules.normaliseBatchNo(batchNumber);
        LocalDate exp = BatchRules.monthEnd(expiry);
        if (exp == null) throw new IllegalArgumentException("Enter the batch's expiry (month/year).");
        if (BatchRules.aboveMrp(salePrice, mrp)) {
            throw new IllegalArgumentException("Sale price " + plain(salePrice) + " is above the MRP " + plain(mrp) + ".");
        }
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                long medId;
                String oldNo, medName;
                LocalDate oldExp;
                BigDecimal oldSale, oldMrp;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT b.medicine_id, b.batch_number, b.expiry_date, b.sale_price, b.mrp, m.name " +
                        "FROM medicine_batches b JOIN medicines m ON m.id = b.medicine_id " +
                        "WHERE b.id = ? AND b.branch_code = ? FOR UPDATE")) {
                    ps.setLong(1, batchId);
                    ps.setString(2, BranchFilter.writeBranch());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("That batch is not in your branch's stock.");
                        medId = rs.getLong(1);
                        oldNo = rs.getString(2);
                        Date d = rs.getDate(3);
                        oldExp = d == null ? null : d.toLocalDate();
                        oldSale = rs.getBigDecimal(4);
                        oldMrp = rs.getBigDecimal(5);
                        medName = rs.getString(6);
                    }
                }
                boolean idChanged = !bn.equals(nz(oldNo)) || !java.util.Objects.equals(exp, oldExp);
                boolean priceChanged = (salePrice != null && !same(salePrice, oldSale)) || (mrp != null && !same(mrp, oldMrp));
                if (!idChanged && !priceChanged) { c.rollback(); return; }
                String who = "MED-" + medId + " " + medName;
                if (idChanged) {
                    com.medstore.util.Approvals.require(com.medstore.model.Permission.INVENTORY_ADJUST,
                            "Correcting batch " + nz(oldNo) + " of \"" + medName + "\"");
                }
                if (priceChanged) {
                    com.medstore.util.Approvals.require(com.medstore.model.Permission.INVENTORY_PRICE,
                            "Changing the price of batch " + nz(oldNo) + " of \"" + medName + "\"");
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE medicine_batches SET batch_number = ?, expiry_date = ?, " +
                        " sale_price = COALESCE(?, sale_price), mrp = COALESCE(?, mrp) WHERE id = ?")) {
                    ps.setString(1, bn);
                    ps.setDate(2, Date.valueOf(exp));
                    ps.setBigDecimal(3, positiveOrNull(salePrice));
                    ps.setBigDecimal(4, positiveOrNull(mrp));
                    ps.setLong(5, batchId);
                    ps.executeUpdate();
                }
                if (idChanged) {
                    AuditDAO.log(c, "BATCH_EDIT", "MEDICINE", who,
                            nz(oldNo) + " exp " + BatchRules.formatMonthYear(oldExp),
                            bn + " exp " + BatchRules.formatMonthYear(exp), "Batch corrected in Inventory (batch id " + batchId + ")");
                }
                if (priceChanged) {
                    AuditDAO.log(c, "PRICE_CHANGE", "MEDICINE", who,
                            "batch " + nz(oldNo) + " sale " + plain(oldSale) + "; MRP " + plain(oldMrp),
                            "batch " + bn + " sale " + plain(salePrice != null ? salePrice : oldSale)
                                    + "; MRP " + plain(mrp != null ? mrp : oldMrp), "Batch price (batch id " + batchId + ")");
                }
                StockLedger.sync(c, medId);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /**
     * Writes off all expired stock of a medicine (destroyed, or handed back without a supplier
     * return). Needs inventory.adjust; audited. @return packs written off
     */
    public BigDecimal writeOffExpired(long medicineId, String reason) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                Medicine m = lockForEdit(c, medicineId);
                com.medstore.util.Approvals.require(com.medstore.model.Permission.INVENTORY_ADJUST,
                        "Writing off the expired stock of \"" + m.getName() + "\"");
                BigDecimal n = StockLedger.removeExpired(c, medicineId, StockLedger.EXPIRED_WRITE_OFF, "MED-" + medicineId);
                if (n.signum() > 0) {
                    AuditDAO.log(c, "EXPIRED_WRITE_OFF", "MEDICINE", "MED-" + medicineId + " " + m.getName(),
                            plain(n) + " expired", "0", reason == null || reason.isBlank() ? "Expired stock written off" : reason);
                }
                c.commit();
                return n;
            } catch (StockLedger.StockException e) {
                c.rollback();
                throw new IllegalArgumentException(e.getMessage());
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /** Strips per pack used for stock (1 = pack only), as SQL over medicines m. */
    private static final String PER_PACK_SQL = "IF(m.sell_by_strip = 1 AND m.strips_per_pack > 1, m.strips_per_pack, 1)";

    /**
     * Recount list: batches in the caller's branch that are not a whole number of strips
     * (or packs, for pack-only medicines) — left over from the old loose-tablet sales.
     */
    public List<MedicineBatch> findRecountList() throws SQLException {
        List<MedicineBatch> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT b.*, m.name AS medicine_name, s.name AS supplier_name, " + PER_PACK_SQL + " AS per_pack " +
                     "FROM medicine_batches b JOIN medicines m ON m.id = b.medicine_id " +
                     "LEFT JOIN suppliers s ON s.id = b.supplier_id " +
                     "WHERE b.branch_code = ? AND b.quantity > 0 " +
                     "AND ABS(b.quantity * " + PER_PACK_SQL + " - ROUND(b.quantity * " + PER_PACK_SQL + ")) > 0.01 " +
                     "ORDER BY m.name, b.expiry_date")) {
            ps.setString(1, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    MedicineBatch b = mapBatch(rs);
                    out.add(b);
                }
            }
        }
        return out;
    }

    /**
     * Corrects a batch on the recount list to the counted number of whole strips (whole packs for a
     * pack-only medicine). Needs inventory.adjust; audited. @return the change in packs
     */
    public BigDecimal recountBatch(long batchId, long countedStrips, String reason) throws SQLException {
        if (countedStrips < 0) throw new IllegalArgumentException("The count cannot be negative.");
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                long medicineId;
                BigDecimal before;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT medicine_id, quantity FROM medicine_batches WHERE id = ? AND branch_code = ?")) {
                    ps.setLong(1, batchId);
                    ps.setString(2, BranchFilter.writeBranch());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Batch not found in your branch.");
                        medicineId = rs.getLong(1);
                        before = rs.getBigDecimal(2);
                    }
                }
                Medicine m = lockForEdit(c, medicineId);
                int per = m.perPack();
                com.medstore.util.Approvals.require(com.medstore.model.Permission.INVENTORY_ADJUST,
                        "Recounting \"" + m.getName() + "\" to " + countedStrips + (per > 1 ? " strips" : " packs"));
                BigDecimal after = com.medstore.model.SaleUnits.packs(countedStrips, per);
                BigDecimal change = StockLedger.setBatchQuantity(c, medicineId, batchId, after, StockLedger.ADJUST,
                        "RECOUNT-" + batchId);
                AuditDAO.log(c, "STOCK_RECOUNT", "MEDICINE", "MED-" + medicineId + " " + m.getName() + " batch " + batchId,
                        com.medstore.model.SaleUnits.describe(before, per), com.medstore.model.SaleUnits.describe(after, per),
                        reason == null || reason.isBlank() ? "Part strip from old loose sales recounted" : reason);
                c.commit();
                return change;
            } catch (StockLedger.StockException e) {
                c.rollback();
                throw new IllegalArgumentException(e.getMessage());
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /** Batches of a medicine in the caller's branch with this batch number (any quantity), for purchase checks. */
    public List<MedicineBatch> findBatchesByNumber(long medicineId, String batchNumber) throws SQLException {
        String bn = BatchRules.normaliseBatchNo(batchNumber);
        if (bn.isEmpty()) return new ArrayList<>();
        List<MedicineBatch> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(BATCH_SELECT +
                     "WHERE b.medicine_id = ? AND b.batch_number = ? AND b.branch_code = ? ORDER BY b.id")) {
            ps.setLong(1, medicineId);
            ps.setString(2, bn);
            ps.setString(3, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(mapBatch(rs)); }
        }
        return out;
    }

    private static final String BATCH_SELECT =
        "SELECT b.*, m.name AS medicine_name, s.name AS supplier_name, " +
        "IF(m.sell_by_strip = 1 AND m.strips_per_pack > 1, m.strips_per_pack, 1) AS per_pack FROM medicine_batches b " +
        "JOIN medicines m ON m.id = b.medicine_id LEFT JOIN suppliers s ON s.id = b.supplier_id ";

    /** {old, new} description of changed prices, or null when none changed. */
    /** Selling prices (sale, MRP, strips per pack — which sets the strip price) — what permission inventory.price protects. */
    static boolean salePriceChanged(Medicine old, Medicine m) {
        return !same(old.getSalePrice(), m.getSalePrice()) || !same(old.getMrp(), m.getMrp())
                || old.perPack() != m.perPack();
    }

    private static boolean same(BigDecimal a, BigDecimal b) {
        return (a == null ? BigDecimal.ZERO : a).compareTo(b == null ? BigDecimal.ZERO : b) == 0;
    }

    static String[] priceChanges(Medicine old, Medicine m) {
        StringBuilder o = new StringBuilder(), n = new StringBuilder();
        diff(o, n, "purchase", old.getPurchasePrice(), m.getPurchasePrice());
        diff(o, n, "sale",     old.getSalePrice(),     m.getSalePrice());
        diff(o, n, "MRP",      old.getMrp(),           m.getMrp());
        diff(o, n, "strips/pack", BigDecimal.valueOf(old.perPack()), BigDecimal.valueOf(m.perPack()));
        return o.length() == 0 ? null : new String[] { o.toString(), n.toString() };
    }

    private static void diff(StringBuilder o, StringBuilder n, String label, BigDecimal a, BigDecimal b) {
        BigDecimal x = a == null ? BigDecimal.ZERO : a, y = b == null ? BigDecimal.ZERO : b;
        if (x.compareTo(y) == 0) return;
        if (o.length() > 0) { o.append("; "); n.append("; "); }
        o.append(label).append(' ').append(plain(x));
        n.append(label).append(' ').append(plain(y));
    }

    /**
     * Creates a new minimal medicine record during a purchase flow.
     * Stock starts at 0 — the purchase transaction adds a batch separately.
     * Returns the generated medicine ID.
     */
    public long insertFromPurchase(Connection conn, String name, String manufacturer,
                                    BigDecimal purchasePrice, BigDecimal salePrice,
                                    BigDecimal mrp, int packSize, long supplierId) throws SQLException {
        String sql = "INSERT INTO medicines (name, manufacturer, purchase_price, sale_price, mrp, " +
                     "pack_size, stock_quantity, minimum_stock, supplier_id, is_active, unit, branch_code) " +
                     "VALUES (?, ?, ?, ?, ?, ?, 0, 5, ?, TRUE, 'PCS', ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setString(2, manufacturer != null ? manufacturer : "");
            ps.setBigDecimal(3, purchasePrice != null ? purchasePrice : BigDecimal.ZERO);
            ps.setBigDecimal(4, salePrice    != null ? salePrice    : BigDecimal.ZERO);
            ps.setBigDecimal(5, mrp          != null ? mrp          : BigDecimal.ZERO);
            ps.setInt(6, packSize > 0 ? packSize : 1);
            if (supplierId > 0) ps.setLong(7, supplierId); else ps.setNull(7, Types.BIGINT);
            ps.setString(8, BranchFilter.writeBranch());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) return gk.getLong(1);
            }
        }
        throw new SQLException("Failed to create medicine record");
    }

    // ── Batches ───────────────────────────────────────────────────────────────

    /** Batches of one medicine that still hold stock, earliest expiry first. Follows the branch view. */
    public List<MedicineBatch> findBatches(long medicineId) throws SQLException {
        return batches(BATCH_SELECT + "WHERE b.medicine_id = ? AND b.quantity > 0" +
                BranchFilter.view("b.branch_code") +
                " ORDER BY b.expiry_date IS NULL, b.expiry_date, b.id", medicineId);
    }

    /**
     * Batches on the shelf that are expired or expire within {@code days} days,
     * earliest first. Follows the branch view.
     */
    public List<MedicineBatch> findExpiringBatches(int days) throws SQLException {
        return batches(BATCH_SELECT + "WHERE b.quantity > 0 " +
                "AND b.expiry_date <= DATE_ADD(CURDATE(), INTERVAL ? DAY)" + BranchFilter.view("b.branch_code") +
                " ORDER BY b.expiry_date, m.name", (long) days);
    }

    private List<MedicineBatch> batches(String sql, long param) throws SQLException {
        List<MedicineBatch> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(mapBatch(rs));
            }
        }
        return out;
    }

    private static MedicineBatch mapBatch(ResultSet rs) throws SQLException {
        MedicineBatch b = new MedicineBatch();
        b.setId(rs.getLong("id"));
        b.setMedicineId(rs.getLong("medicine_id"));
        b.setMedicineName(rs.getString("medicine_name"));
        try { b.setPerPack(rs.getInt("per_pack")); } catch (SQLException ignored) { }
        b.setBranchCode(rs.getString("branch_code"));
        b.setBatchNumber(rs.getString("batch_number"));
        Date d = rs.getDate("expiry_date");
        if (d != null) b.setExpiryDate(d.toLocalDate());
        b.setQuantity(rs.getBigDecimal("quantity"));
        b.setPurchasePrice(rs.getBigDecimal("purchase_price"));
        b.setMrp(rs.getBigDecimal("mrp"));
        b.setSource(rs.getString("source"));
        b.setSalePrice(rs.getBigDecimal("sale_price"));
        b.setStripPrice(rs.getBigDecimal("strip_price"));
        long sid = rs.getLong("supplier_id");
        if (!rs.wasNull()) b.setSupplierId(sid);
        b.setSupplierName(rs.getString("supplier_name"));
        b.setPurchaseRef(rs.getString("purchase_ref"));
        Timestamp t = rs.getTimestamp("received_at");
        if (t != null) b.setReceivedAt(t.toLocalDateTime());
        return b;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static String plain(BigDecimal v) { return v == null ? "0" : v.stripTrailingZeros().toPlainString(); }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Runs a medicine query. params == null means "bind the branch view filter only". */
    private List<Medicine> list(String sql, List<Object> params) throws SQLException {
        List<Medicine> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            if (params == null) {
                BranchFilter.bind(ps, 1);
            } else {
                for (int i = 0; i < params.size(); i++) {
                    ps.setObject(i + 1, params.get(i));
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }


    private void bindUpdate(PreparedStatement ps, Medicine m) throws SQLException {
        int i = 1;
        ps.setString(i++, m.getBarcode());
        ps.setString(i++, m.getName());
        ps.setString(i++, m.getGenericName());
        ps.setString(i++, m.getManufacturer());
        ps.setInt(i++, m.getCategoryId());
        ps.setString(i++, m.getUnit());
        ps.setBigDecimal(i++, m.getPurchasePrice());
        ps.setBigDecimal(i++, m.getSalePrice());
        ps.setBigDecimal(i++, m.getMrp());
        ps.setBigDecimal(i++, m.getTaxPercent() != null ? m.getTaxPercent() : BigDecimal.ZERO);
        ps.setBigDecimal(i++, m.getDiscountPercent() != null ? m.getDiscountPercent() : BigDecimal.ZERO);
        ps.setBigDecimal(i++, m.getMinimumStock() != null ? m.getMinimumStock() : BigDecimal.TEN);
        ps.setString(i++, m.getBatchNumber());
        ps.setString(i++, m.getRackLocation());
        ps.setInt(i++, m.getPackSize() <= 0 ? 1 : m.getPackSize());
        ps.setInt(i++, Math.max(1, m.getStripsPerPack()));
        ps.setBoolean(i++, m.isSellByStrip());
        if (m.getUnitsPerStrip() != null && m.getUnitsPerStrip() > 0) ps.setInt(i++, m.getUnitsPerStrip()); else ps.setNull(i++, Types.INTEGER);
        ps.setBoolean(i++, m.isActive());
        if (m.getSupplierId() > 0) ps.setLong(i++, m.getSupplierId()); else ps.setNull(i++, Types.BIGINT);
        ps.setBoolean(i++, m.isFridge());
        ps.setInt(i++, m.getCartonSize());
        ps.setBigDecimal(i++, m.getPurchaseDiscount() != null ? m.getPurchaseDiscount() : BigDecimal.ZERO);
        ps.setInt(i++, m.getBonusThreshold());
        ps.setInt(i++, m.getBonusQty());
        ps.setBoolean(i++, m.isControlled());
        ps.setLong(i++, m.getId());
        ps.setString(i, BranchFilter.writeBranch());
    }

    private void setInsertParams(PreparedStatement ps, Medicine m) throws SQLException {
        ps.setString(1, m.getBarcode());
        ps.setString(2, m.getName());
        ps.setString(3, m.getGenericName());
        ps.setString(4, m.getManufacturer());
        ps.setInt(5, m.getCategoryId());
        ps.setString(6, m.getUnit());
        ps.setBigDecimal(7, m.getPurchasePrice());
        ps.setBigDecimal(8, m.getSalePrice());
        ps.setBigDecimal(9, m.getMrp());
        ps.setBigDecimal(10, m.getTaxPercent() != null ? m.getTaxPercent() : BigDecimal.ZERO);
        ps.setBigDecimal(11, m.getDiscountPercent() != null ? m.getDiscountPercent() : BigDecimal.ZERO);
        ps.setBigDecimal(12, m.getStockQuantity() != null ? m.getStockQuantity() : BigDecimal.ZERO);
        ps.setBigDecimal(13, m.getMinimumStock() != null ? m.getMinimumStock() : BigDecimal.TEN);
        ps.setDate(14, m.getExpiryDate() != null ? Date.valueOf(m.getExpiryDate()) : null);
        ps.setString(15, m.getBatchNumber());
        ps.setString(16, m.getRackLocation());
        ps.setInt(17, m.getPackSize() <= 0 ? 1 : m.getPackSize());
        ps.setInt(18, Math.max(1, m.getStripsPerPack()));
        ps.setBoolean(19, m.isSellByStrip());
        // new fields 20-25 (used only in INSERT; UPDATE has them at 21-26 after is_active)
        if (m.getSupplierId() > 0) ps.setLong(20, m.getSupplierId());
        else ps.setNull(20, Types.BIGINT);
        ps.setBoolean(21, m.isFridge());
        ps.setInt(22, m.getCartonSize());
        ps.setBigDecimal(23, m.getPurchaseDiscount() != null ? m.getPurchaseDiscount() : BigDecimal.ZERO);
        ps.setInt(24, m.getBonusThreshold());
        ps.setInt(25, m.getBonusQty());
    }

    private Medicine map(ResultSet rs) throws SQLException {
        Medicine m = new Medicine();
        m.setId(rs.getLong("id"));
        m.setBarcode(rs.getString("barcode"));
        m.setName(rs.getString("name"));
        m.setGenericName(rs.getString("generic_name"));
        m.setManufacturer(rs.getString("manufacturer"));
        m.setCategoryId(rs.getInt("category_id"));
        try { m.setCategoryName(rs.getString("category_name")); } catch (SQLException ignored) {}
        m.setUnit(rs.getString("unit"));
        m.setPurchasePrice(rs.getBigDecimal("purchase_price"));
        m.setSalePrice(rs.getBigDecimal("sale_price"));
        m.setMrp(rs.getBigDecimal("mrp"));
        m.setTaxPercent(rs.getBigDecimal("tax_percent"));
        m.setDiscountPercent(rs.getBigDecimal("discount_percent"));
        m.setStockQuantity(rs.getBigDecimal("stock_quantity"));
        m.setExpiredQuantity(rs.getBigDecimal("expired_quantity"));
        m.setMinimumStock(rs.getBigDecimal("minimum_stock"));
        Date ed = rs.getDate("expiry_date");
        if (ed != null) m.setExpiryDate(ed.toLocalDate());
        m.setBatchNumber(rs.getString("batch_number"));
        m.setRackLocation(rs.getString("rack_location"));
        try { m.setBranchCode(rs.getString("branch_code")); } catch (SQLException ignored) {}
        m.setActive(rs.getBoolean("is_active"));
        m.setPackSize(rs.getInt("pack_size"));
        m.setLooseSalePrice(rs.getBigDecimal("loose_sale_price"));
        m.setLoose(rs.getBoolean("is_loose"));
        try {
            m.setStripsPerPack(rs.getInt("strips_per_pack"));
            m.setSellByStrip(rs.getBoolean("sell_by_strip"));
            int ups = rs.getInt("units_per_strip");
            m.setUnitsPerStrip(rs.wasNull() ? null : ups);
        } catch (SQLException ignored) {}
        // new fields — safe to try; old rows will have NULL / 0
        try { m.setSupplierId(rs.getLong("supplier_id")); } catch (SQLException ignored) {}
        try { m.setSupplierName(rs.getString("supplier_name")); } catch (SQLException ignored) {}
        try { m.setFridge(rs.getBoolean("is_fridge")); } catch (SQLException ignored) {}
        try { m.setCartonSize(rs.getInt("carton_size")); } catch (SQLException ignored) {}
        try { m.setPurchaseDiscount(rs.getBigDecimal("purchase_discount")); } catch (SQLException ignored) {}
        try { m.setBonusThreshold(rs.getInt("bonus_threshold")); } catch (SQLException ignored) {}
        try { m.setBonusQty(rs.getInt("bonus_qty")); } catch (SQLException ignored) {}
        try { m.setControlled(rs.getBoolean("is_controlled")); } catch (SQLException ignored) {}
        // 1 = old online catalogue ("Catalogue" in Inventory); 2 = from the shop's order lists, shown as normal
        try { m.setFromCatalog(rs.getInt("from_catalog") == 1); } catch (SQLException ignored) {}
        try {
            m.setSellableQuantity(rs.getBigDecimal("sellable_qty"));
            Date ne = rs.getDate("next_expiry");
            if (ne != null) m.setNextSellableExpiry(ne.toLocalDate());
        } catch (SQLException ignored) {}   // not in every query
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) m.setCreatedAt(ca.toLocalDateTime());
        return m;
    }
}
