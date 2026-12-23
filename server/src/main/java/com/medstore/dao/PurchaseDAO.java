package com.medstore.dao;

import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.model.BatchRules;
import com.medstore.model.Purchase;
import com.medstore.model.PurchaseItem;
import com.medstore.stock.StockLedger;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class PurchaseDAO {

    static {
        try (java.sql.Connection c = com.medstore.config.DatabaseConfig.getConnection();
             java.sql.Statement st = c.createStatement()) {
            st.executeUpdate("ALTER TABLE purchase_items ADD COLUMN sale_price DECIMAL(10,2) NULL");
        } catch (Exception ignored) {}
        try (java.sql.Connection c = com.medstore.config.DatabaseConfig.getConnection();
             java.sql.Statement st = c.createStatement()) {
            st.executeUpdate("ALTER TABLE purchase_items ADD COLUMN mrp DECIMAL(10,2) NULL");
        } catch (Exception ignored) {}
        try (java.sql.Connection c = com.medstore.config.DatabaseConfig.getConnection();
             java.sql.Statement st = c.createStatement()) {
            st.executeUpdate("ALTER TABLE purchase_items ADD COLUMN mfg_date VARCHAR(20) NULL");
        } catch (Exception ignored) {}
        // Sales Tax stays in tax_percent; Further Tax %, and both taxes in rupees as on the bill
        for (String col : new String[]{"further_tax_percent DECIMAL(7,4) NULL",
                                       "sales_tax_amount DECIMAL(12,2) NULL",
                                       "further_tax_amount DECIMAL(12,2) NULL",
                                       "discount_amount DECIMAL(12,2) NULL",
                                       "advance_tax_percent DECIMAL(7,4) NULL",
                                       "advance_tax_amount DECIMAL(12,2) NULL"}) {
            try (java.sql.Connection c = com.medstore.config.DatabaseConfig.getConnection();
                 java.sql.Statement st = c.createStatement()) {
                st.executeUpdate("ALTER TABLE purchase_items ADD COLUMN " + col);
            } catch (Exception ignored) {}
        }
    }

    private static final String SQL_FIND_ALL =
        "SELECT p.*, s.name AS supplier_name FROM purchases p " +
        "LEFT JOIN suppliers s ON s.id = p.supplier_id " +
        "WHERE (@view_branch IS NULL OR p.branch_code = @view_branch) " +
        "ORDER BY p.purchase_date DESC LIMIT 200";

    private static final String SQL_FIND_BY_ID =
        "SELECT p.*, s.name AS supplier_name FROM purchases p " +
        "LEFT JOIN suppliers s ON s.id = p.supplier_id WHERE p.id = ? AND (@view_branch IS NULL OR p.branch_code = @view_branch)";

    private static final String SQL_FIND_ITEMS =
        "SELECT * FROM purchase_items WHERE purchase_id = ? ORDER BY id";

    private static final String SQL_SEARCH =
        "SELECT p.*, s.name AS supplier_name FROM purchases p " +
        "LEFT JOIN suppliers s ON s.id = p.supplier_id " +
        "WHERE (p.purchase_number LIKE ? OR s.name LIKE ? OR p.invoice_ref LIKE ?) AND (@view_branch IS NULL OR p.branch_code = @view_branch) " +
        "ORDER BY p.purchase_date DESC LIMIT 100";

    // Search by distributor (supplier) name
    private static final String SQL_BY_DISTRIBUTOR =
        "SELECT p.*, s.name AS supplier_name FROM purchases p " +
        "LEFT JOIN suppliers s ON s.id = p.supplier_id " +
        "WHERE s.name LIKE ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) ORDER BY p.purchase_date DESC LIMIT 200";

    // Search by company name (supplier's registered company)
    private static final String SQL_BY_COMPANY =
        "SELECT p.*, s.name AS supplier_name FROM purchases p " +
        "LEFT JOIN suppliers s ON s.id = p.supplier_id " +
        "WHERE s.company_name LIKE ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) ORDER BY p.purchase_date DESC LIMIT 200";

    // Search by product/medicine name inside purchase items
    private static final String SQL_BY_PRODUCT =
        "SELECT DISTINCT p.*, s.name AS supplier_name FROM purchases p " +
        "LEFT JOIN suppliers s ON s.id = p.supplier_id " +
        "JOIN purchase_items pi ON pi.purchase_id = p.id " +
        "WHERE pi.medicine_name LIKE ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) ORDER BY p.purchase_date DESC LIMIT 200";

    private static final String SQL_BY_DATE_RANGE =
        "SELECT p.*, s.name AS supplier_name FROM purchases p " +
        "LEFT JOIN suppliers s ON s.id = p.supplier_id " +
        "WHERE DATE(p.purchase_date) BETWEEN ? AND ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) ORDER BY p.purchase_date DESC";

    // ── Public API ────────────────────────────────────────────────────────────

    public List<Purchase> findAll() throws SQLException {
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_FIND_ALL)) {
            while (rs.next()) list.add(mapHeader(rs));
        }
        return list;
    }

    public Optional<Purchase> findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            Purchase p = null;
            try (PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_ID)) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) p = mapHeader(rs);
                }
            }
            if (p != null) {
                try (PreparedStatement ps = c.prepareStatement(SQL_FIND_ITEMS)) {
                    ps.setLong(1, p.getId());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) p.getItems().add(mapItem(rs));
                    }
                }
            }
            return Optional.ofNullable(p);
        }
    }

    public List<Purchase> search(String term) throws SQLException {
        String q = "%" + term + "%";
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_SEARCH)) {
            ps.setString(1, q); ps.setString(2, q); ps.setString(3, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    public List<Purchase> findByDateRange(java.time.LocalDate from, java.time.LocalDate to) throws SQLException {
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BY_DATE_RANGE)) {
            ps.setDate(1, Date.valueOf(from));
            ps.setDate(2, Date.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    /**
     * Saves a full purchase: inserts header + items + updates medicine stock
     * + adjusts supplier balance — all in one transaction.
     */
    public long save(Purchase purchase) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                long pid = saveIn(c, purchase);
                c.commit();
                return pid;
            } catch (Exception ex) {
                c.rollback();
                throw ex;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /**
     * The purchase save inside the caller's transaction (used by {@link #save} and by the bill
     * scan, which also creates new medicines and records aliases in the same transaction).
     */
    public long saveIn(Connection c, Purchase purchase) throws SQLException {
        purchase.setInvoiceRef(cleanRef(purchase.getInvoiceRef()));
        String dup = duplicatePurchase(c, purchase.getSupplierId(), purchase.getInvoiceRef(), 0);
        if (dup != null) {
            throw new SQLException("Invoice " + purchase.getInvoiceRef() + " from "
                    + (purchase.getSupplierName() != null ? purchase.getSupplierName() : "this distributor")
                    + " is already entered as purchase " + dup + ".");
        }

        // 1. Generate purchase number
        String pNum = generatePurchaseNumber(c);
        purchase.setPurchaseNumber(pNum);
        purchase.setBranchCode(BranchFilter.writeBranch());   // from the login token
        purchase.setCreatedBy(SessionManager.getCurrentUser().getUserId());

        // 2. Insert header
        long pid = insertHeader(c, purchase);
        purchase.setId(pid);

        // 3. Insert items + update stock
        for (PurchaseItem item : purchase.getItems()) {
            checkBatchLine(item);
            item.setPurchaseId(pid);
            insertItem(c, item);
            // Add qty to stock (qty + bonus) as its own batch, with this purchase's prices
            BigDecimal totalQty = item.getTotalReceivedQty();
            addMedicineStock(c, pNum, item.getMedicineId(), totalQty,
                             item.getBatchNumber(), item.getExpiryDate(),
                             item.getPurchasePrice(), item.getSalePrice(), item.getMrp(),
                             new StockLedger.Receipt(item.getSalePrice(), item.getStripPrice(),
                                     purchase.getSupplierId() > 0 ? purchase.getSupplierId() : null,
                                     pNum, item.isCorrectExpiry()));
        }

        // 4. Adjust supplier balance (credit purchase → we owe supplier)
        if (purchase.getSupplierId() > 0) {
            BigDecimal balance = purchase.getTotalAmount()
                .subtract(purchase.getAmountPaid() != null ? purchase.getAmountPaid() : BigDecimal.ZERO);
            new SupplierDAO().adjustBalance(c, purchase.getSupplierId(), balance);
        }

        // 5. Cash flow entry if any cash paid now
        if (purchase.getAmountPaid() != null && purchase.getAmountPaid().compareTo(BigDecimal.ZERO) > 0
                && "CASH".equals(purchase.getPaymentMethod())) {
            insertCashFlow(c, purchase);
        }
        return pid;
    }

    /**
     * The purchase number already entered for this distributor's invoice, or null. Case and
     * surrounding spaces are ignored; purchases without a distributor or invoice number never clash.
     */
    public static String duplicatePurchase(Connection c, long supplierId, String invoiceRef, long exceptPurchaseId)
            throws SQLException {
        String ref = cleanRef(invoiceRef);
        if (supplierId <= 0 || ref == null) return null;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT purchase_number FROM purchases WHERE supplier_id = ? AND UPPER(TRIM(invoice_ref)) = UPPER(?) " +
                "AND id <> ? ORDER BY id LIMIT 1")) {
            ps.setLong(1, supplierId);
            ps.setString(2, ref);
            ps.setLong(3, exceptPurchaseId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    /** Blank invoice numbers are stored as NULL (so they never collide in the unique index). */
    static String cleanRef(String ref) {
        return ref == null || ref.isBlank() ? null : ref.trim();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private long insertHeader(Connection c, Purchase p) throws SQLException {
        String sql = "INSERT INTO purchases (purchase_number,purchase_date,supplier_id,supplier_name," +
                     "subtotal,discount_amount,tax_amount,total_amount,amount_paid,payment_method," +
                     "status,invoice_ref,notes,branch_code,created_by) " +
                     "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, p.getPurchaseNumber());
            ps.setTimestamp(2, Timestamp.valueOf(
                p.getPurchaseDate() != null ? p.getPurchaseDate() : LocalDateTime.now()));
            if (p.getSupplierId() > 0) ps.setLong(3, p.getSupplierId());
            else ps.setNull(3, Types.BIGINT);
            ps.setString(4, p.getSupplierName());
            ps.setBigDecimal(5, orZero(p.getSubtotal()));
            ps.setBigDecimal(6, orZero(p.getDiscountAmount()));
            ps.setBigDecimal(7, orZero(p.getTaxAmount()));
            ps.setBigDecimal(8, orZero(p.getTotalAmount()));
            ps.setBigDecimal(9, orZero(p.getAmountPaid()));
            ps.setString(10, p.getPaymentMethod() != null ? p.getPaymentMethod() : "CREDIT");
            ps.setString(11, p.getStatus() != null ? p.getStatus() : "RECEIVED");
            ps.setString(12, p.getInvoiceRef());
            ps.setString(13, p.getNotes());
            ps.setString(14, p.getBranchCode());
            ps.setString(15, p.getCreatedBy());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) return gk.getLong(1);
            }
        }
        throw new SQLException("Failed to insert purchase header");
    }

    private void insertItem(Connection c, PurchaseItem item) throws SQLException {
        String sql = "INSERT INTO purchase_items (purchase_id,medicine_id,medicine_name,batch_number," +
                     "expiry_date,quantity,bonus_quantity,purchase_price,discount_percent,tax_percent,total_amount,sale_price,mrp,mfg_date," +
                     "further_tax_percent,sales_tax_amount,further_tax_amount,discount_amount,advance_tax_percent,advance_tax_amount) " +
                     "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, item.getPurchaseId());
            ps.setLong(2, item.getMedicineId());
            ps.setString(3, item.getMedicineName());
            ps.setString(4, item.getBatchNumber());
            ps.setDate(5, item.getExpiryDate() != null ? Date.valueOf(item.getExpiryDate()) : null);
            ps.setBigDecimal(6, orZero(item.getQuantity()));
            ps.setBigDecimal(7, orZero(item.getBonusQuantity()));
            ps.setBigDecimal(8, orZero(item.getPurchasePrice()));
            ps.setBigDecimal(9, orZero(item.getDiscountPercent()));
            ps.setBigDecimal(10, orZero(item.getTaxPercent()));
            ps.setBigDecimal(11, orZero(item.getTotalAmount()));
            ps.setBigDecimal(12, orZero(item.getSalePrice()));
            ps.setBigDecimal(13, orZero(item.getMrp()));
            ps.setString(14, item.getMfgDate());
            ps.setBigDecimal(15, item.getFurtherTaxPercent());
            ps.setBigDecimal(16, item.getSalesTaxAmount());
            ps.setBigDecimal(17, item.getFurtherTaxAmount());
            ps.setBigDecimal(18, item.getDiscountAmount());
            ps.setBigDecimal(19, item.getAdvanceTaxPercent());
            ps.setBigDecimal(20, item.getAdvanceTaxAmount());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) item.setId(gk.getLong(1));
            }
        }
    }

    /**
     * Received goods become (or top up) a batch with the invoice's batch number and expiry;
     * the medicine's current prices and "latest batch" label follow the purchase.
     */
    /**
     * Purchase entry rules: batch number trimmed and upper-cased; expiry required, kept as the
     * last day of its month, and never already past; selling price not above the MRP.
     */
    static void checkBatchLine(PurchaseItem item) throws SQLException {
        String name = item.getMedicineName() != null ? item.getMedicineName() : "medicine " + item.getMedicineId();
        item.setBatchNumber(BatchRules.normaliseBatchNo(item.getBatchNumber()));
        item.setExpiryDate(BatchRules.monthEnd(item.getExpiryDate()));
        switch (BatchRules.checkPurchaseExpiry(item.getExpiryDate(), java.time.LocalDate.now())) {
            case MISSING -> throw new SQLException("\"" + name + "\": enter the expiry (month/year) printed on the pack.");
            case PAST -> throw new SQLException("\"" + name + "\": expiry " + BatchRules.formatMonthYear(item.getExpiryDate())
                    + " has already passed. Expired stock cannot be purchased.");
            default -> { }
        }
        if (BatchRules.aboveMrp(item.getSalePrice(), item.getMrp())) {
            throw new SQLException("\"" + name + "\": sale price " + item.getSalePrice().stripTrailingZeros().toPlainString()
                    + " is above the MRP " + item.getMrp().stripTrailingZeros().toPlainString() + ".");
        }
    }

    private void addMedicineStock(Connection c, String purchaseNo, long medicineId, BigDecimal qty,
                                   String batch, java.time.LocalDate expiry,
                                   BigDecimal purchasePrice, BigDecimal salePrice, BigDecimal mrp,
                                   StockLedger.Receipt receipt) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE medicines SET " +
                "batch_number = COALESCE(?, batch_number), " +
                "purchase_price = COALESCE(?, purchase_price), " +
                "sale_price = CASE WHEN ? > 0 THEN ? ELSE sale_price END, " +
                "mrp        = CASE WHEN ? > 0 THEN ? ELSE mrp END " +
                "WHERE id = ? AND branch_code = @write_branch")) {
            ps.setString(1, batch);
            ps.setBigDecimal(2, purchasePrice);
            ps.setBigDecimal(3, salePrice != null ? salePrice : BigDecimal.ZERO);
            ps.setBigDecimal(4, salePrice != null ? salePrice : BigDecimal.ZERO);
            ps.setBigDecimal(5, mrp != null ? mrp : BigDecimal.ZERO);
            ps.setBigDecimal(6, mrp != null ? mrp : BigDecimal.ZERO);
            ps.setLong(7, medicineId);
            if (ps.executeUpdate() == 0) {
                throw new SQLException("Medicine " + medicineId + " is not in your branch — cannot add purchase stock");
            }
        }
        if (qty == null || qty.signum() <= 0) return;
        try {
            StockLedger.put(c, medicineId, qty, batch, expiry, purchasePrice, mrp, receipt,
                    StockLedger.PURCHASE, purchaseNo);
        } catch (StockLedger.StockException e) {
            throw new SQLException("Medicine " + medicineId + " " + e.getMessage());
        }
    }

    private void insertCashFlow(Connection c, Purchase p) throws SQLException {
        String sql = "INSERT INTO cash_flow (entry_date,entry_type,reference_number,description," +
                     "debit_amount,branch_code,user_id) VALUES (?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now()));
            ps.setString(2, "PURCHASE");
            ps.setString(3, p.getPurchaseNumber());
            ps.setString(4, "Purchase from " + p.getSupplierName());
            ps.setBigDecimal(5, p.getAmountPaid());
            ps.setString(6, p.getBranchCode());
            ps.setString(7, p.getCreatedBy());
            ps.executeUpdate();
        }
    }

    private String generatePurchaseNumber(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                 "SELECT COALESCE(MAX(CAST(SUBSTRING(purchase_number,5) AS UNSIGNED)),0)+1 " +
                 "FROM purchases WHERE purchase_number LIKE 'PUR-%'")) {
            int next = rs.next() ? rs.getInt(1) : 1;
            return String.format("PUR-%06d", next);
        }
    }

    private Purchase mapHeader(ResultSet rs) throws SQLException {
        Purchase p = new Purchase();
        p.setId(rs.getLong("id"));
        p.setPurchaseNumber(rs.getString("purchase_number"));
        Timestamp pd = rs.getTimestamp("purchase_date");
        if (pd != null) p.setPurchaseDate(pd.toLocalDateTime());
        p.setSupplierId(rs.getLong("supplier_id"));
        p.setSupplierName(rs.getString("supplier_name"));
        p.setSubtotal(rs.getBigDecimal("subtotal"));
        p.setDiscountAmount(rs.getBigDecimal("discount_amount"));
        p.setTaxAmount(rs.getBigDecimal("tax_amount"));
        p.setTotalAmount(rs.getBigDecimal("total_amount"));
        p.setAmountPaid(rs.getBigDecimal("amount_paid"));
        p.setPaymentMethod(rs.getString("payment_method"));
        p.setStatus(rs.getString("status"));
        p.setInvoiceRef(rs.getString("invoice_ref"));
        p.setNotes(rs.getString("notes"));
        p.setBranchCode(rs.getString("branch_code"));
        p.setCreatedBy(rs.getString("created_by"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) p.setCreatedAt(ca.toLocalDateTime());
        return p;
    }

    private PurchaseItem mapItem(ResultSet rs) throws SQLException {
        PurchaseItem item = new PurchaseItem();
        item.setId(rs.getLong("id"));
        item.setPurchaseId(rs.getLong("purchase_id"));
        item.setMedicineId(rs.getLong("medicine_id"));
        item.setMedicineName(rs.getString("medicine_name"));
        item.setBatchNumber(rs.getString("batch_number"));
        Date ed = rs.getDate("expiry_date");
        if (ed != null) item.setExpiryDate(ed.toLocalDate());
        item.setQuantity(rs.getBigDecimal("quantity"));
        item.setBonusQuantity(rs.getBigDecimal("bonus_quantity"));
        item.setPurchasePrice(rs.getBigDecimal("purchase_price"));
        item.setDiscountPercent(rs.getBigDecimal("discount_percent"));
        item.setTaxPercent(rs.getBigDecimal("tax_percent"));
        item.setTotalAmount(rs.getBigDecimal("total_amount"));
        try { item.setSalePrice(rs.getBigDecimal("sale_price")); } catch (SQLException ignored) {}
        try { item.setMrp(rs.getBigDecimal("mrp")); } catch (SQLException ignored) {}
        try { item.setMfgDate(rs.getString("mfg_date")); } catch (SQLException ignored) {}
        try {
            item.setFurtherTaxPercent(rs.getBigDecimal("further_tax_percent"));
            item.setSalesTaxAmount(rs.getBigDecimal("sales_tax_amount"));
            item.setFurtherTaxAmount(rs.getBigDecimal("further_tax_amount"));
            item.setDiscountAmount(rs.getBigDecimal("discount_amount"));
            item.setAdvanceTaxPercent(rs.getBigDecimal("advance_tax_percent"));
            item.setAdvanceTaxAmount(rs.getBigDecimal("advance_tax_amount"));
        } catch (SQLException ignored) {}
        return item;
    }

    public List<Purchase> searchByDistributor(String term) throws SQLException {
        String q = "%" + term + "%";
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BY_DISTRIBUTOR)) {
            ps.setString(1, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    public List<Purchase> searchByCompany(String term) throws SQLException {
        String q = "%" + term + "%";
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BY_COMPANY)) {
            ps.setString(1, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    public List<Purchase> searchByProduct(String term) throws SQLException {
        String q = "%" + term + "%";
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BY_PRODUCT)) {
            ps.setString(1, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    public List<Purchase> findBySupplierId(long supplierId) throws SQLException {
        String sql = "SELECT p.*, s.name AS supplier_name FROM purchases p " +
                     "LEFT JOIN suppliers s ON s.id = p.supplier_id " +
                     "WHERE p.supplier_id = ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) ORDER BY p.purchase_date DESC LIMIT 200";
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, supplierId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    public List<Purchase> findByCompanyName(String company) throws SQLException {
        String sql = "SELECT p.*, s.name AS supplier_name FROM purchases p " +
                     "LEFT JOIN suppliers s ON s.id = p.supplier_id " +
                     "WHERE s.company_name LIKE ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) ORDER BY p.purchase_date DESC LIMIT 200";
        String q = "%" + company + "%";
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    /** Updates the header fields of an existing purchase (does NOT touch items). */
    public void updateHeader(Purchase p) throws SQLException {
        String sql = "UPDATE purchases SET supplier_name=?, invoice_ref=?, payment_method=?, " +
                     "status=?, amount_paid=?, notes=? WHERE id=? AND branch_code = @write_branch";
        p.setInvoiceRef(cleanRef(p.getInvoiceRef()));
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            long supplierId = 0;
            try (PreparedStatement q = c.prepareStatement("SELECT COALESCE(supplier_id,0) FROM purchases WHERE id = ?")) {
                q.setLong(1, p.getId());
                try (ResultSet rs = q.executeQuery()) { if (rs.next()) supplierId = rs.getLong(1); }
            }
            String dup = duplicatePurchase(c, supplierId, p.getInvoiceRef(), p.getId());
            if (dup != null) {
                throw new SQLException("Invoice " + p.getInvoiceRef() + " from this distributor is already entered as purchase " + dup + ".");
            }
            ps.setString(1, p.getSupplierName());
            ps.setString(2, p.getInvoiceRef());
            ps.setString(3, p.getPaymentMethod());
            ps.setString(4, p.getStatus());
            ps.setBigDecimal(5, orZero(p.getAmountPaid()));
            ps.setString(6, p.getNotes());
            ps.setLong(7, p.getId());
            ps.executeUpdate();
        }
    }

    /**
     * Revises a saved purchase under the same number: lines added, changed or removed. Only the
     * differences move stock (a batch that gets more is topped up, one that gets less gives the
     * difference back, refused when that stock has already been sold), lines are rewritten, the
     * totals and amount paid replace the old ones and the distributor's balance moves by the
     * change in what is owed. The distributor and the date stay as they were.
     */
    public void revise(Purchase p) throws SQLException {
        if (p.getItems() == null || p.getItems().isEmpty())
            throw new SQLException("Keep at least one line on the purchase.");
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                Purchase old;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT * FROM purchases WHERE id = ? AND branch_code = @write_branch FOR UPDATE")) {
                    ps.setLong(1, p.getId());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new SQLException("That purchase does not exist in your branch.");
                        old = mapHeader(rs);
                    }
                }
                if ("CANCELLED".equals(old.getStatus())) throw new SQLException("Purchase " + old.getPurchaseNumber() + " is cancelled.");
                String pNum = old.getPurchaseNumber();
                if (StockLedger.movements(c, StockLedger.PURCHASE, pNum).isEmpty()) {
                    throw new SQLException("Purchase " + pNum + " was entered before batch tracking, so its lines cannot be "
                            + "changed. Enter the extra medicines as a new purchase.");
                }
                String ref = cleanRef(p.getInvoiceRef());
                String dup = duplicatePurchase(c, old.getSupplierId(), ref, old.getId());
                if (dup != null) throw new SQLException("Invoice " + ref + " from this distributor is already entered as purchase " + dup + ".");
                for (PurchaseItem item : p.getItems()) checkBatchLine(item);

                List<PurchaseItem> before = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(SQL_FIND_ITEMS)) {
                    ps.setLong(1, old.getId());
                    try (ResultSet rs = ps.executeQuery()) { while (rs.next()) before.add(mapItem(rs)); }
                }

                // Stock this purchase still holds, per batch (receipts less earlier revisions)
                java.util.Map<String, BigDecimal> held = new java.util.LinkedHashMap<>();
                java.util.Map<String, StockLedger.Movement> batchOf = new java.util.HashMap<>();
                for (String t : List.of(StockLedger.PURCHASE, StockLedger.PURCHASE_EDIT_REVERSE)) {
                    for (StockLedger.Movement m : StockLedger.movements(c, t, pNum)) {
                        if (m.batchId() == null) continue;
                        StockLedger.BatchInfo b = StockLedger.batch(c, m.batchId());
                        if (b == null) continue;
                        String k = stockKey(m.medicineId(), b.batchNumber(), b.expiry());
                        held.merge(k, m.qtyChange(), BigDecimal::add);
                        batchOf.putIfAbsent(k, m);
                    }
                }
                // Stock the revised lines should hold, per batch
                java.util.Map<String, BigDecimal> wanted = new java.util.LinkedHashMap<>();
                java.util.Map<String, PurchaseItem> lineOf = new java.util.LinkedHashMap<>();
                for (PurchaseItem item : p.getItems()) {
                    String k = stockKey(item.getMedicineId(), item.getBatchNumber(), item.getExpiryDate());
                    wanted.merge(k, item.getTotalReceivedQty(), BigDecimal::add);
                    lineOf.put(k, item);
                }
                // Less first (so a corrected expiry can reuse its batch number), then more
                java.util.Set<String> keys = new java.util.LinkedHashSet<>(held.keySet());
                keys.addAll(wanted.keySet());
                for (String k : keys) {
                    BigDecimal diff = wanted.getOrDefault(k, BigDecimal.ZERO).subtract(held.getOrDefault(k, BigDecimal.ZERO));
                    if (diff.signum() >= 0) continue;
                    StockLedger.Movement m = batchOf.get(k);
                    try {
                        StockLedger.takeFromBatch(c, m.medicineId(), m.batchId(), diff.negate(), true,
                                StockLedger.PURCHASE_EDIT_REVERSE, pNum);
                    } catch (StockLedger.StockException e) {
                        throw new SQLException("\"" + medicineName(before, m.medicineId()) + "\": cannot take "
                                + diff.negate().stripTrailingZeros().toPlainString() + " back off purchase " + pNum + " — "
                                + e.getMessage() + ". It has been sold or returned since; enter a supplier return instead.");
                    }
                }
                for (String k : keys) {
                    PurchaseItem item = lineOf.get(k);
                    if (item == null) continue;
                    BigDecimal diff = wanted.get(k).subtract(held.getOrDefault(k, BigDecimal.ZERO));
                    StockLedger.Receipt receipt = new StockLedger.Receipt(item.getSalePrice(), item.getStripPrice(),
                            old.getSupplierId() > 0 ? old.getSupplierId() : null, pNum, false);
                    // Medicine prices follow the line; the batch gets the extra quantity (if any)
                    addMedicineStock(c, pNum, item.getMedicineId(), diff.signum() > 0 ? diff : BigDecimal.ZERO,
                            item.getBatchNumber(), item.getExpiryDate(), item.getPurchasePrice(),
                            item.getSalePrice(), item.getMrp(), receipt);
                    StockLedger.Movement m = batchOf.get(k);
                    if (m != null) {
                        try (PreparedStatement ps = c.prepareStatement(
                                "UPDATE medicine_batches SET purchase_price = ?, " +
                                "sale_price = CASE WHEN ? > 0 THEN ? ELSE sale_price END, " +
                                "mrp = CASE WHEN ? > 0 THEN ? ELSE mrp END WHERE id = ?")) {
                            BigDecimal sp = orZero(item.getSalePrice()), mrp = orZero(item.getMrp());
                            ps.setBigDecimal(1, orZero(item.getPurchasePrice()));
                            ps.setBigDecimal(2, sp); ps.setBigDecimal(3, sp);
                            ps.setBigDecimal(4, mrp); ps.setBigDecimal(5, mrp);
                            ps.setLong(6, m.batchId());
                            ps.executeUpdate();
                        }
                    }
                }

                // Lines rewritten
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM purchase_items WHERE purchase_id = ?")) {
                    ps.setLong(1, old.getId()); ps.executeUpdate();
                }
                for (PurchaseItem item : p.getItems()) {
                    item.setPurchaseId(old.getId());
                    insertItem(c, item);
                }

                // Header and money
                BigDecimal paid = orZero(p.getAmountPaid());
                BigDecimal total = orZero(p.getTotalAmount());
                String status = paid.compareTo(total) >= 0 ? "RECEIVED" : "PARTIAL";
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE purchases SET invoice_ref=?, subtotal=?, discount_amount=?, tax_amount=?, total_amount=?, " +
                        "amount_paid=?, payment_method=?, status=?, notes=? WHERE id=?")) {
                    ps.setString(1, ref);
                    ps.setBigDecimal(2, orZero(p.getSubtotal()));
                    ps.setBigDecimal(3, orZero(p.getDiscountAmount()));
                    ps.setBigDecimal(4, orZero(p.getTaxAmount()));
                    ps.setBigDecimal(5, total);
                    ps.setBigDecimal(6, paid);
                    ps.setString(7, p.getPaymentMethod() != null ? p.getPaymentMethod() : old.getPaymentMethod());
                    ps.setString(8, status);
                    ps.setString(9, p.getNotes());
                    ps.setLong(10, old.getId());
                    ps.executeUpdate();
                }
                BigDecimal owedBefore = orZero(old.getTotalAmount()).subtract(orZero(old.getAmountPaid()));
                BigDecimal owedNow = total.subtract(paid);
                if (old.getSupplierId() > 0 && owedNow.compareTo(owedBefore) != 0) {
                    new SupplierDAO().adjustBalance(c, old.getSupplierId(), owedNow.subtract(owedBefore));
                }
                BigDecimal morePaid = paid.subtract(orZero(old.getAmountPaid()));
                if (morePaid.signum() != 0 && "CASH".equals(p.getPaymentMethod())) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO cash_flow (entry_date,entry_type,reference_number,description," +
                            "debit_amount,credit_amount,branch_code,user_id) VALUES (?,?,?,?,?,?,?,?)")) {
                        ps.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now()));
                        ps.setString(2, "PURCHASE");
                        ps.setString(3, pNum);
                        ps.setString(4, (morePaid.signum() > 0 ? "Further payment" : "Payment reduced") + " on revised purchase from "
                                + old.getSupplierName());
                        ps.setBigDecimal(5, morePaid.max(BigDecimal.ZERO));
                        ps.setBigDecimal(6, morePaid.negate().max(BigDecimal.ZERO));
                        ps.setString(7, old.getBranchCode());
                        ps.setString(8, SessionManager.getCurrentUser().getUserId());
                        ps.executeUpdate();
                    }
                }
                AuditDAO.log(c, "PURCHASE_EDIT", "PURCHASE", pNum,
                        before.size() + " line(s), Rs " + orZero(old.getTotalAmount()).toPlainString(),
                        p.getItems().size() + " line(s), Rs " + total.toPlainString(), p.getNotes());
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    private static String stockKey(long medicineId, String batch, java.time.LocalDate expiry) {
        return medicineId + "|" + BatchRules.normaliseBatchNo(batch) + "|" + BatchRules.monthEnd(expiry);
    }

    private static String medicineName(List<PurchaseItem> lines, long medicineId) {
        for (PurchaseItem i : lines) if (i.getMedicineId() == medicineId && i.getMedicineName() != null) return i.getMedicineName();
        return "medicine " + medicineId;
    }

    /** Updates price/qty/name fields of one purchase item row. */
    public void updateItem(PurchaseItem item) throws SQLException {
        String sql = "UPDATE purchase_items SET medicine_name=?, batch_number=?, expiry_date=?, " +
                     "quantity=?, bonus_quantity=?, purchase_price=?, sale_price=?, mrp=?, " +
                     "discount_percent=?, tax_percent=?, further_tax_percent=?, sales_tax_amount=?, further_tax_amount=?, discount_amount=?, advance_tax_percent=?, advance_tax_amount=? WHERE id=? " +
                     "AND purchase_id IN (SELECT id FROM purchases WHERE branch_code = @write_branch)";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, item.getMedicineName());
            ps.setString(2, item.getBatchNumber());
            ps.setDate(3, item.getExpiryDate() != null ? Date.valueOf(item.getExpiryDate()) : null);
            ps.setBigDecimal(4, orZero(item.getQuantity()));
            ps.setBigDecimal(5, orZero(item.getBonusQuantity()));
            ps.setBigDecimal(6, orZero(item.getPurchasePrice()));
            ps.setBigDecimal(7, orZero(item.getSalePrice()));
            ps.setBigDecimal(8, orZero(item.getMrp()));
            ps.setBigDecimal(9, orZero(item.getDiscountPercent()));
            ps.setBigDecimal(10, orZero(item.getTaxPercent()));
            ps.setBigDecimal(11, item.getFurtherTaxPercent());
            ps.setBigDecimal(12, item.getSalesTaxAmount());
            ps.setBigDecimal(13, item.getFurtherTaxAmount());
            ps.setBigDecimal(14, item.getDiscountAmount());
            ps.setBigDecimal(15, item.getAdvanceTaxPercent());
            ps.setBigDecimal(16, item.getAdvanceTaxAmount());
            ps.setLong(17, item.getId());
            ps.executeUpdate();
        }
    }

    private BigDecimal orZero(BigDecimal v) { return v != null ? v : BigDecimal.ZERO; }

    // ═══════════════════════════════════════════════════════════════════════════
    // ── ANALYTICS DTOs ────────────────────────────────────────────────────────
    // ═══════════════════════════════════════════════════════════════════════════

    public static class PurchaseSummary {
        public int        totalInvoices;
        public BigDecimal totalAmount      = BigDecimal.ZERO;
        public BigDecimal thisMonthAmount  = BigDecimal.ZERO;
        public int        thisMonthCount;
        public BigDecimal avgInvoice       = BigDecimal.ZERO;
        public String     topDistributor   = "—";
        public int        expiringIn30Days;
    }

    public static class DistributorSummary {
        public long       supplierId;
        public String     supplierName   = "";
        public int        invoiceCount;
        public BigDecimal totalAmount    = BigDecimal.ZERO;
        public BigDecimal amountPaid     = BigDecimal.ZERO;
        public BigDecimal balance        = BigDecimal.ZERO;
        public String     lastInvoice    = "";
        public String     topMedicine    = "";
    }

    public static class MedicineSummary {
        public long       medicineId;
        public String     medicineName  = "";
        public String     companyName   = "";
        public BigDecimal totalQty      = BigDecimal.ZERO;
        public BigDecimal bonusQty      = BigDecimal.ZERO;
        public BigDecimal totalPacks    = BigDecimal.ZERO;
        public BigDecimal totalAmount   = BigDecimal.ZERO;
        public BigDecimal avgPrice      = BigDecimal.ZERO;
        public int        purchaseCount;
        public String     lastBatch     = "";
        public java.time.LocalDate lastExpiry;
    }

    public static class ExpiryAlert {
        public String              medicineName  = "";
        public String              batchNumber   = "";
        public java.time.LocalDate expiryDate;
        public BigDecimal          quantity      = BigDecimal.ZERO;
        public String              supplierName  = "";
        public int                 daysRemaining;
    }

    public static class MonthlyTotal {
        public int        year;
        public int        month;
        public String     label = "";    // "Jan 2026"
        public BigDecimal amount = BigDecimal.ZERO;
        public int        count;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // ── ANALYTICS QUERIES ─────────────────────────────────────────────────────
    // ═══════════════════════════════════════════════════════════════════════════

    /** Overall summary card data for a date range. */
    public PurchaseSummary getSummary(java.time.LocalDate from, java.time.LocalDate to) throws SQLException {
        PurchaseSummary s = new PurchaseSummary();
        String sql = "SELECT COUNT(*) AS cnt, COALESCE(SUM(total_amount),0) AS tot, " +
                     "COALESCE(AVG(total_amount),0) AS avg_amt, " +
                     "COALESCE(SUM(CASE WHEN DATE(purchase_date)>=DATE_FORMAT(NOW(),'%Y-%m-01') " +
                     "  AND DATE(purchase_date)<=LAST_DAY(NOW()) THEN total_amount ELSE 0 END),0) AS month_amt, " +
                     "SUM(CASE WHEN DATE(purchase_date)>=DATE_FORMAT(NOW(),'%Y-%m-01') " +
                     "  AND DATE(purchase_date)<=LAST_DAY(NOW()) THEN 1 ELSE 0 END) AS month_cnt " +
                     "FROM purchases WHERE DATE(purchase_date) BETWEEN ? AND ? AND (@view_branch IS NULL OR branch_code = @view_branch)";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(from));
            ps.setDate(2, Date.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    s.totalInvoices   = rs.getInt("cnt");
                    s.totalAmount     = rs.getBigDecimal("tot");
                    s.avgInvoice      = rs.getBigDecimal("avg_amt");
                    s.thisMonthAmount = rs.getBigDecimal("month_amt");
                    s.thisMonthCount  = rs.getInt("month_cnt");
                }
            }
        }
        // Top distributor
        String topSql = "SELECT s.name, COUNT(*) AS cnt FROM purchases p " +
                        "LEFT JOIN suppliers s ON s.id=p.supplier_id " +
                        "WHERE DATE(p.purchase_date) BETWEEN ? AND ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) " +
                        "GROUP BY s.id ORDER BY cnt DESC LIMIT 1";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(topSql)) {
            ps.setDate(1, Date.valueOf(from));
            ps.setDate(2, Date.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) s.topDistributor = rs.getString(1) != null ? rs.getString(1) : "—";
            }
        }
        // Expiring in 30 days (from purchase_items)
        String expSql = "SELECT COUNT(DISTINCT pi.id) FROM purchase_items pi " +
                        "JOIN purchases p ON p.id = pi.purchase_id " +
                        "WHERE pi.expiry_date BETWEEN CURDATE() AND DATE_ADD(CURDATE(), INTERVAL 30 DAY) AND (@view_branch IS NULL OR p.branch_code = @view_branch)";
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(expSql)) {
            if (rs.next()) s.expiringIn30Days = rs.getInt(1);
        }
        return s;
    }

    /** Per-distributor purchase totals for a date range. */
    public List<DistributorSummary> getDistributorTotals(java.time.LocalDate from, java.time.LocalDate to) throws SQLException {
        List<DistributorSummary> list = new ArrayList<>();
        String sql = "SELECT p.supplier_id, COALESCE(s.name,'Unknown') AS sname, " +
                     "COUNT(*) AS inv_cnt, COALESCE(SUM(p.total_amount),0) AS tot, " +
                     "COALESCE(SUM(p.amount_paid),0) AS paid, " +
                     "MAX(p.purchase_number) AS last_inv " +
                     "FROM purchases p LEFT JOIN suppliers s ON s.id=p.supplier_id " +
                     "WHERE DATE(p.purchase_date) BETWEEN ? AND ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) " +
                     "GROUP BY p.supplier_id, sname ORDER BY tot DESC";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(from));
            ps.setDate(2, Date.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    DistributorSummary d = new DistributorSummary();
                    d.supplierId   = rs.getLong("supplier_id");
                    d.supplierName = rs.getString("sname");
                    d.invoiceCount = rs.getInt("inv_cnt");
                    d.totalAmount  = rs.getBigDecimal("tot");
                    d.amountPaid   = rs.getBigDecimal("paid");
                    d.balance      = d.totalAmount.subtract(d.amountPaid);
                    d.lastInvoice  = rs.getString("last_inv");
                    list.add(d);
                }
            }
        }
        // Fetch top medicine per distributor
        for (DistributorSummary d : list) {
            if (d.supplierId <= 0) continue;
            String mSql = "SELECT pi.medicine_name FROM purchase_items pi " +
                          "JOIN purchases p ON p.id=pi.purchase_id " +
                          "WHERE p.supplier_id=? AND DATE(p.purchase_date) BETWEEN ? AND ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) " +
                          "GROUP BY pi.medicine_name ORDER BY SUM(pi.quantity) DESC LIMIT 1";
            try (Connection c = DatabaseConfig.getConnection();
                 PreparedStatement ps = c.prepareStatement(mSql)) {
                ps.setLong(1, d.supplierId);
                ps.setDate(2, Date.valueOf(from));
                ps.setDate(3, Date.valueOf(to));
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) d.topMedicine = rs.getString(1);
                }
            }
        }
        return list;
    }

    /** Per-medicine purchase totals for a date range. */
    public List<MedicineSummary> getMedicineTotals(java.time.LocalDate from, java.time.LocalDate to) throws SQLException {
        List<MedicineSummary> list = new ArrayList<>();
        String sql = "SELECT pi.medicine_id, pi.medicine_name, " +
                     "COALESCE(m.manufacturer,'') AS company, " +
                     "COALESCE(SUM(pi.quantity),0) AS tot_qty, " +
                     "COALESCE(SUM(pi.bonus_quantity),0) AS bon_qty, " +
                     "COALESCE(SUM(pi.quantity+pi.bonus_quantity),0) AS tot_packs, " +
                     "COALESCE(SUM(pi.total_amount),0) AS tot_amt, " +
                     "COALESCE(AVG(pi.purchase_price),0) AS avg_price, " +
                     "COUNT(*) AS pur_cnt, " +
                     "MAX(pi.batch_number) AS last_batch, MAX(pi.expiry_date) AS last_exp " +
                     "FROM purchase_items pi " +
                     "JOIN purchases p ON p.id=pi.purchase_id " +
                     "LEFT JOIN medicines m ON m.id=pi.medicine_id " +
                     "WHERE DATE(p.purchase_date) BETWEEN ? AND ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) " +
                     "GROUP BY pi.medicine_id, pi.medicine_name, company " +
                     "ORDER BY tot_amt DESC";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(from));
            ps.setDate(2, Date.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    MedicineSummary m = new MedicineSummary();
                    m.medicineId   = rs.getLong("medicine_id");
                    m.medicineName = rs.getString("medicine_name");
                    m.companyName  = rs.getString("company");
                    m.totalQty     = rs.getBigDecimal("tot_qty");
                    m.bonusQty     = rs.getBigDecimal("bon_qty");
                    m.totalPacks   = rs.getBigDecimal("tot_packs");
                    m.totalAmount  = rs.getBigDecimal("tot_amt");
                    m.avgPrice     = rs.getBigDecimal("avg_price");
                    m.purchaseCount= rs.getInt("pur_cnt");
                    m.lastBatch    = rs.getString("last_batch");
                    Date ed = rs.getDate("last_exp");
                    if (ed != null) m.lastExpiry = ed.toLocalDate();
                    list.add(m);
                }
            }
        }
        return list;
    }

    /** Items expiring within the given number of days. */
    public List<ExpiryAlert> getExpiringItems(int daysAhead) throws SQLException {
        List<ExpiryAlert> list = new ArrayList<>();
        String sql = "SELECT pi.medicine_name, pi.batch_number, pi.expiry_date, " +
                     "SUM(pi.quantity+pi.bonus_quantity) AS qty, " +
                     "COALESCE(s.name,'') AS sname, " +
                     "DATEDIFF(pi.expiry_date, CURDATE()) AS days_left " +
                     "FROM purchase_items pi " +
                     "JOIN purchases p ON p.id=pi.purchase_id " +
                     "LEFT JOIN suppliers s ON s.id=p.supplier_id " +
                     "WHERE pi.expiry_date BETWEEN CURDATE() AND DATE_ADD(CURDATE(), INTERVAL ? DAY) AND (@view_branch IS NULL OR p.branch_code = @view_branch) " +
                     "GROUP BY pi.medicine_name, pi.batch_number, pi.expiry_date, sname " +
                     "ORDER BY pi.expiry_date ASC";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, daysAhead);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ExpiryAlert a = new ExpiryAlert();
                    a.medicineName  = rs.getString("medicine_name");
                    a.batchNumber   = rs.getString("batch_number");
                    Date ed = rs.getDate("expiry_date");
                    if (ed != null) a.expiryDate = ed.toLocalDate();
                    a.quantity      = rs.getBigDecimal("qty");
                    a.supplierName  = rs.getString("sname");
                    a.daysRemaining = rs.getInt("days_left");
                    list.add(a);
                }
            }
        }
        return list;
    }

    /** Monthly purchase totals for a given year. */
    public List<MonthlyTotal> getMonthlyTrends(int year) throws SQLException {
        List<MonthlyTotal> list = new ArrayList<>();
        String sql = "SELECT YEAR(purchase_date) AS yr, MONTH(purchase_date) AS mo, " +
                     "COALESCE(SUM(total_amount),0) AS amt, COUNT(*) AS cnt " +
                     "FROM purchases WHERE YEAR(purchase_date)=? AND (@view_branch IS NULL OR branch_code = @view_branch) " +
                     "GROUP BY yr, mo ORDER BY yr, mo";
        String[] months = {"Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec"};
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, year);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    MonthlyTotal mt = new MonthlyTotal();
                    mt.year   = rs.getInt("yr");
                    mt.month  = rs.getInt("mo");
                    mt.label  = months[mt.month - 1] + " " + mt.year;
                    mt.amount = rs.getBigDecimal("amt");
                    mt.count  = rs.getInt("cnt");
                    list.add(mt);
                }
            }
        }
        return list;
    }

    /** Universal smart search: across purchase#, supplier, medicine, batch, invoice ref, date. */
    public List<Purchase> searchAdvanced(String term, java.time.LocalDate from, java.time.LocalDate to) throws SQLException {
        String q = "%" + term.trim() + "%";
        String sql = "SELECT DISTINCT p.*, s.name AS supplier_name FROM purchases p " +
                     "LEFT JOIN suppliers s ON s.id=p.supplier_id " +
                     "LEFT JOIN purchase_items pi ON pi.purchase_id=p.id " +
                     "WHERE DATE(p.purchase_date) BETWEEN ? AND ? AND (@view_branch IS NULL OR p.branch_code = @view_branch) " +
                     "  AND (p.purchase_number LIKE ? OR s.name LIKE ? " +
                     "    OR s.company_name LIKE ? OR p.invoice_ref LIKE ? " +
                     "    OR pi.medicine_name LIKE ? OR pi.batch_number LIKE ? " +
                     "    OR DATE_FORMAT(p.purchase_date,'%d/%m/%Y') LIKE ?) " +
                     "ORDER BY p.purchase_date DESC LIMIT 300";
        List<Purchase> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(from));
            ps.setDate(2, Date.valueOf(to));
            for (int i = 3; i <= 11; i++) ps.setString(i, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }
}
