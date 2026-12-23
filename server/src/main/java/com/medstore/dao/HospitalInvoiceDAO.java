package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.BatchRules;
import com.medstore.model.HospitalDocument;
import com.medstore.model.HospitalInvoice;
import com.medstore.model.HospitalInvoiceEvent;
import com.medstore.model.HospitalInvoiceItem;
import com.medstore.service.HospitalReceiptService;
import com.medstore.stock.StockLedger;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * Hospital supply invoices. Reads follow the branch view; changes only in the own branch.
 * Money (paid, deducted, written off, status PARTIAL / PAID / DISPUTED) is never set here: it is
 * worked out from the allocations by {@link HospitalLedger}. This class keeps the stage
 * (Delivered → Submitted → Under inspection → Approved), the documents and the follow-up log.
 */
public class HospitalInvoiceDAO {

    private static final String SELECT =
        "SELECT hi.*, hc.phone AS cust_phone, COALESCE(hi.customer_ntn, hc.ntn) AS bill_customer_ntn FROM hospital_invoices hi " +
        "LEFT JOIN hospital_customers hc ON hc.id = hi.customer_id ";

    private static final String SQL_ALL = SELECT + BranchFilter.viewWhere("hi.branch_code") + " ORDER BY hi.created_at DESC";
    private static final String SQL_BY_STATUS = SELECT + "WHERE hi.status = ?" + BranchFilter.view("hi.branch_code") + " ORDER BY hi.created_at DESC";
    private static final String SQL_BY_ID = SELECT + "WHERE hi.id = ?" + BranchFilter.view("hi.branch_code");
    private static final String SQL_BY_CUSTOMER = SELECT + "WHERE hi.customer_id = ?" + BranchFilter.view("hi.branch_code") + " ORDER BY hi.invoice_date DESC";

    /** Approved for payment but not yet paid: chase before the government year closes on 30 June. */
    private static final String SQL_YEAR_END = SELECT +
        "WHERE hi.stage = 'APPROVED' AND hi.status NOT IN ('PAID','CANCELLED','DRAFT')" + BranchFilter.view("hi.branch_code") +
        " ORDER BY hi.invoice_date";

    private static final String SQL_INSERT =
        "INSERT INTO hospital_invoices " +
        "(invoice_number,invoice_date,ref_number,customer_id,customer_name,customer_address," +
        "sub_total,discount_rate,discount_amount,tax_rate,tax_amount,total_amount,amount_paid," +
        "status,stage,challan_no,grn_no,due_date,notes,branch_code,created_by,hidden_columns,store_ntn,customer_ntn) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,0,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String SQL_ITEMS =
        "SELECT * FROM hospital_invoice_items WHERE invoice_id=? ORDER BY sort_order,id";

    private static final String SQL_INSERT_ITEM =
        "INSERT INTO hospital_invoice_items " +
        "(invoice_id,medicine_id,description,pak_size,mfg_comp,batch_no,mfg_date,exp_date,qty,rate,amount,sort_order,batch_id,sale_unit) " +
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String SQL_NEXT_NUMBER =
        "SELECT COALESCE(MAX(CAST(invoice_number AS UNSIGNED)),0)+1 FROM hospital_invoices";

    /** Allocations that still count or may count (a live cheque, or a write-off). */
    private static final String SQL_LIVE_ALLOCATIONS =
        "SELECT COUNT(*) FROM hospital_allocations a LEFT JOIN hospital_receipts r ON r.id = a.receipt_id " +
        "WHERE a.invoice_id = ? AND (a.receipt_id IS NULL OR r.status NOT IN ('BOUNCED','CANCELLED'))";

    static final int MAX_DOC_BYTES = 5 * 1024 * 1024;

    // ── Reading ───────────────────────────────────────────────────────────────

    public List<HospitalInvoice> findAll() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(SQL_ALL)) {
            return headers(ps);
        }
    }

    public List<HospitalInvoice> findByStatus(String status) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(SQL_BY_STATUS)) {
            ps.setString(1, status);
            return headers(ps);
        }
    }

    public List<HospitalInvoice> findByCustomer(long customerId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(SQL_BY_CUSTOMER)) {
            ps.setLong(1, customerId);
            return headers(ps);
        }
    }

    /** The "before 30 June" list: approved for payment, not yet paid. */
    public List<HospitalInvoice> findYearEndChaseList() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(SQL_YEAR_END)) {
            return headers(ps);
        }
    }

    public Optional<HospitalInvoice> findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BY_ID)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return Optional.empty();
                HospitalInvoice inv = mapHeader(rs);
                inv.setItems(loadItems(id, c));
                return Optional.of(inv);
            }
        }
    }

    // ── New invoice ───────────────────────────────────────────────────────────

    /**
     * Saves a new invoice in the caller's branch. If the hospital is over its credit limit, has
     * old dues or a recent bounced cheque, an Administrator needs the Branch Head's PIN.
     * The invoice raises the hospital's balance.
     */
    public long save(HospitalInvoice inv) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                String branch = BranchFilter.writeBranch();
                int creditDays, minExpiryDays;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT credit_days, min_expiry_days FROM hospital_customers WHERE id = ? AND branch_code = ? FOR UPDATE")) {
                    ps.setLong(1, inv.getCustomerId()); ps.setString(2, branch);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("That hospital is not a customer of your branch.");
                        creditDays = rs.getInt(1);
                        minExpiryDays = rs.getInt(2);
                    }
                }
                inv.recalcTotals();
                HospitalReceiptService.requireCreditApproval(c, inv.getCustomerId(), inv.getTotalAmount());

                String num = nextInvoiceNumber(c);
                inv.setInvoiceNumber(num);
                LocalDate date = inv.getInvoiceDate() != null ? inv.getInvoiceDate() : LocalDate.now();
                inv.setInvoiceDate(date);
                String stage = "DRAFT".equals(inv.getStatus()) ? "DELIVERED" : stageOrDefault(inv.getStage());
                String status = "DRAFT".equals(inv.getStatus()) ? "DRAFT" : stage;
                LocalDate due = inv.getDueDate() != null ? inv.getDueDate() : date.plusDays(Math.max(creditDays, 0));

                long id;
                try (PreparedStatement ps = c.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1,      num);
                    ps.setDate(2,        Date.valueOf(date));
                    ps.setString(3,      inv.getRefNumber());
                    ps.setLong(4,        inv.getCustomerId());
                    ps.setString(5,      inv.getCustomerName());
                    ps.setString(6,      inv.getCustomerAddress());
                    ps.setBigDecimal(7,  inv.getSubTotal());
                    ps.setBigDecimal(8,  inv.getDiscountRate());
                    ps.setBigDecimal(9,  inv.getDiscountAmount());
                    ps.setBigDecimal(10, inv.getTaxRate());
                    ps.setBigDecimal(11, inv.getTaxAmount());
                    ps.setBigDecimal(12, inv.getTotalAmount());
                    ps.setString(13,     status);
                    ps.setString(14,     stage);
                    ps.setString(15,     blank(inv.getChallanNo()));
                    ps.setString(16,     blank(inv.getGrnNo()));
                    ps.setDate(17,       Date.valueOf(due));
                    ps.setString(18,     inv.getNotes());
                    inv.setBranchCode(branch);
                    ps.setString(19,     branch);
                    ps.setString(20,     userId());
                    ps.setString(21,     inv.getHiddenColumns());
                    ps.setString(22,     inv.getStoreNtn());
                    ps.setString(23,     inv.getCustomerNtn());
                    ps.executeUpdate();
                    try (ResultSet gk = ps.getGeneratedKeys()) {
                        id = gk.next() ? gk.getLong(1) : -1;
                    }
                }
                inv.setId(id);

                int order = 1;
                for (HospitalInvoiceItem item : inv.getItems()) {
                    item.setInvoiceId(id);
                    item.setSortOrder(order++);
                    supplyStock(c, num, item, minExpiryDays);
                    insertItem(item, c);
                }
                HospitalReceiptService.event(c, id, "STAGE", null, stage, null, null, "Invoice created");
                HospitalLedger.recalcCustomer(c, inv.getCustomerId());
                c.commit();
                return id;
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /**
     * Revises a saved invoice under the same number: its lines are replaced (medicines added,
     * changed or removed), the old lines' stock goes back and the new lines are supplied, the
     * totals and the hospital's balance follow. Refused for a cancelled invoice, and when the new
     * total would be below what has already been received against it.
     */
    public void revise(HospitalInvoice inv) throws SQLException {
        if (inv.getItems() == null || inv.getItems().isEmpty())
            throw new IllegalArgumentException("Keep at least one line on the invoice (cancel it instead).");
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                long customerId = lockOwn(c, inv.getId());
                String num, status;
                BigDecimal oldTotal, settled;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT invoice_number, status, total_amount, amount_paid + deducted + written_off FROM hospital_invoices WHERE id=?")) {
                    ps.setLong(1, inv.getId());
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        num = rs.getString(1); status = rs.getString(2);
                        oldTotal = rs.getBigDecimal(3); settled = rs.getBigDecimal(4);
                    }
                }
                if ("CANCELLED".equals(status)) throw new IllegalArgumentException("Invoice " + num + " is cancelled; it cannot be changed.");
                int minExpiryDays;
                try (PreparedStatement ps = c.prepareStatement("SELECT min_expiry_days FROM hospital_customers WHERE id=?")) {
                    ps.setLong(1, customerId);
                    try (ResultSet rs = ps.executeQuery()) { minExpiryDays = rs.next() ? rs.getInt(1) : 0; }
                }
                inv.recalcTotals();
                if (settled != null && inv.getTotalAmount().compareTo(settled) < 0)
                    throw new IllegalArgumentException("Rs " + settled.toPlainString() + " has already been received or settled against invoice "
                            + num + "; the new total Rs " + inv.getTotalAmount().toPlainString() + " cannot be lower. Cancel the receipt first.");
                BigDecimal increase = inv.getTotalAmount().subtract(oldTotal == null ? BigDecimal.ZERO : oldTotal);
                if (increase.signum() > 0) HospitalReceiptService.requireCreditApproval(c, customerId, increase);

                List<HospitalInvoiceItem> before = loadItems(inv.getId(), c);
                // Old lines back into their batches (net of earlier revisions), then the new lines out
                try {
                    StockLedger.reverseNet(c, StockLedger.HOSPITAL_SUPPLY, List.of(StockLedger.HOSPITAL_EDIT_REVERSE),
                            num, StockLedger.HOSPITAL_EDIT_REVERSE);
                } catch (StockLedger.StockException e) {
                    throw new IllegalArgumentException("Could not put the old lines' stock back: " + e.getMessage());
                }
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM hospital_invoice_items WHERE invoice_id=?")) {
                    ps.setLong(1, inv.getId()); ps.executeUpdate();
                }
                int order = 1;
                for (HospitalInvoiceItem item : inv.getItems()) {
                    item.setInvoiceId(inv.getId());
                    item.setSortOrder(order++);
                    supplyStock(c, num, item, minExpiryDays);
                    insertItem(item, c);
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE hospital_invoices SET ref_number=?, sub_total=?, discount_rate=?, discount_amount=?, tax_rate=?, " +
                        "tax_amount=?, total_amount=?, notes=?, hidden_columns=?, store_ntn=?, customer_ntn=?, updated_at=NOW() WHERE id=?")) {
                    ps.setString(1, inv.getRefNumber());
                    ps.setBigDecimal(2, inv.getSubTotal());
                    ps.setBigDecimal(3, inv.getDiscountRate());
                    ps.setBigDecimal(4, inv.getDiscountAmount());
                    ps.setBigDecimal(5, inv.getTaxRate());
                    ps.setBigDecimal(6, inv.getTaxAmount());
                    ps.setBigDecimal(7, inv.getTotalAmount());
                    ps.setString(8, inv.getNotes());
                    ps.setString(9, inv.getHiddenColumns());
                    ps.setString(10, inv.getStoreNtn());
                    ps.setString(11, inv.getCustomerNtn());
                    ps.setLong(12, inv.getId());
                    ps.executeUpdate();
                }
                String change = before.size() + " line(s), Rs " + (oldTotal == null ? "0" : oldTotal.toPlainString())
                        + " → " + inv.getItems().size() + " line(s), Rs " + inv.getTotalAmount().toPlainString();
                HospitalReceiptService.event(c, inv.getId(), "EDIT", null, null, null, null, "Invoice revised: " + change);
                AuditDAO.log(c, "HOSP_INVOICE_EDIT", "hospital_invoice", String.valueOf(inv.getId()),
                        "Rs " + (oldTotal == null ? "0" : oldTotal.toPlainString()), "Rs " + inv.getTotalAmount().toPlainString(), change);
                HospitalLedger.recalcCustomer(c, customerId);
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    // ── Changes ───────────────────────────────────────────────────────────────

    /** Only cancelling is done through this: the other statuses follow from the stage and the money. */
    public void updateStatus(long id, String status) throws SQLException {
        if (!"CANCELLED".equals(status))
            throw new IllegalArgumentException("Use the stage buttons; paid / partly paid / disputed follow from the receipts.");
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                long customerId = lockOwn(c, id);
                if (hasLiveAllocations(c, id))
                    throw new IllegalArgumentException("This invoice has receipts or write-offs allocated to it. "
                            + "Cancel or bounce those receipts first.");
                try (PreparedStatement ps = c.prepareStatement("UPDATE hospital_invoices SET status='CANCELLED', updated_at=NOW() WHERE id=?")) {
                    ps.setLong(1, id); ps.executeUpdate();
                }
                returnStock(c, id);
                HospitalReceiptService.event(c, id, "STAGE", null, "CANCELLED", null, null, "Invoice cancelled");
                AuditDAO.log(c, "HOSP_INVOICE_CANCEL", "hospital_invoice", String.valueOf(id), null, "CANCELLED", null);
                HospitalLedger.recalcCustomer(c, customerId);
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Moves the invoice to a stage (Delivered, Submitted, Under inspection, Approved), with date and user logged. */
    public void setStage(long id, String stage, String note) throws SQLException {
        String s = stage == null ? "" : stage.trim().toUpperCase();
        if (!Arrays.asList(HospitalInvoice.STAGES).contains(s))
            throw new IllegalArgumentException("Unknown stage " + stage);
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                long customerId = lockOwn(c, id);
                String old;
                try (PreparedStatement ps = c.prepareStatement("SELECT stage, status FROM hospital_invoices WHERE id=?")) {
                    ps.setLong(1, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next(); old = rs.getString(1);
                        if ("CANCELLED".equals(rs.getString(2))) throw new IllegalArgumentException("The invoice is cancelled.");
                    }
                }
                if (s.equals(old)) { c.rollback(); return; }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE hospital_invoices SET stage=?, status=IF(status='DRAFT', status, ?)," +
                        " submitted_on = IF(? = 'SUBMITTED' AND submitted_on IS NULL, CURDATE(), submitted_on), updated_at=NOW() WHERE id=?")) {
                    ps.setString(1, s); ps.setString(2, s); ps.setString(3, s); ps.setLong(4, id);
                    ps.executeUpdate();
                }
                HospitalReceiptService.event(c, id, "STAGE", old, s, null, null, note);
                HospitalLedger.recalcInvoices(c, List.of(id));      // PARTIAL / PAID / DISPUTED win over the stage
                HospitalLedger.recalcCustomer(c, customerId);
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Delivery challan no., receiving note (GRN) no., submission date and due date. */
    public void updateDocuments(long id, String challanNo, String grnNo, LocalDate submittedOn, LocalDate dueDate) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                lockOwn(c, id);
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE hospital_invoices SET challan_no=?, grn_no=?, submitted_on=?, due_date=COALESCE(?, due_date), updated_at=NOW() WHERE id=?")) {
                    ps.setString(1, blank(challanNo)); ps.setString(2, blank(grnNo));
                    ps.setDate(3, submittedOn != null ? Date.valueOf(submittedOn) : null);
                    ps.setDate(4, dueDate != null ? Date.valueOf(dueDate) : null);
                    ps.setLong(5, id);
                    ps.executeUpdate();
                }
                HospitalReceiptService.event(c, id, "DOCUMENT", null, null, null, null,
                        "Challan " + nz(challanNo) + ", receiving note " + nz(grnNo)
                        + (submittedOn != null ? ", submitted " + submittedOn : ""));
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Follow-up log: who was contacted and when they promised to pay. */
    public void addFollowUp(long id, String contactPerson, LocalDate promiseDate, String note) throws SQLException {
        if (blank(contactPerson) == null && blank(note) == null)
            throw new IllegalArgumentException("Enter who was contacted or a note.");
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                lockOwn(c, id);
                HospitalReceiptService.event(c, id, "FOLLOW_UP", null, null, blank(contactPerson), promiseDate, blank(note));
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** History of the invoice: stage changes, follow-ups, disputes, write-offs, documents. Newest last. */
    public List<HospitalInvoiceEvent> findEvents(long id) throws SQLException {
        List<HospitalInvoiceEvent> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT e.* FROM hospital_invoice_events e JOIN hospital_invoices hi ON hi.id = e.invoice_id" +
                     " WHERE e.invoice_id = ?" + BranchFilter.view("hi.branch_code") + " ORDER BY e.created_at, e.id")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    HospitalInvoiceEvent e = new HospitalInvoiceEvent();
                    e.setId(rs.getLong("id"));
                    e.setInvoiceId(rs.getLong("invoice_id"));
                    e.setKind(rs.getString("kind"));
                    e.setFromValue(rs.getString("from_value"));
                    e.setToValue(rs.getString("to_value"));
                    e.setContactPerson(rs.getString("contact_person"));
                    Date pd = rs.getDate("promise_date");
                    if (pd != null) e.setPromiseDate(pd.toLocalDate());
                    e.setNote(rs.getString("note"));
                    e.setUserId(rs.getString("user_id"));
                    Timestamp ts = rs.getTimestamp("created_at");
                    if (ts != null) e.setCreatedAt(ts.toLocalDateTime());
                    list.add(e);
                }
            }
        }
        return list;
    }

    // ── Scanned documents ─────────────────────────────────────────────────────

    /** Attaches a scanned copy (PDF / image, up to 5 MB) to the invoice. */
    public long addDocument(long invoiceId, String fileName, String contentBase64) throws SQLException {
        byte[] bytes;
        try { bytes = Base64.getDecoder().decode(contentBase64 == null ? "" : contentBase64); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("The file could not be read."); }
        if (bytes.length == 0) throw new IllegalArgumentException("The file is empty.");
        if (bytes.length > MAX_DOC_BYTES) throw new IllegalArgumentException("The file is larger than 5 MB; scan at a lower resolution.");
        String name = blank(fileName) == null ? "document" : fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (name.length() > 200) name = name.substring(name.length() - 200);
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                lockOwn(c, invoiceId);
                long id;
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO hospital_invoice_docs (invoice_id, file_name, size_bytes, content, uploaded_by) VALUES (?,?,?,?,?)",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps.setLong(1, invoiceId); ps.setString(2, name); ps.setInt(3, bytes.length);
                    ps.setBytes(4, bytes); ps.setString(5, userId());
                    ps.executeUpdate();
                    try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); id = gk.getLong(1); }
                }
                HospitalReceiptService.event(c, invoiceId, "DOCUMENT", null, null, null, null, "Scanned copy attached: " + name);
                c.commit();
                return id;
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Documents of an invoice, without their content. */
    public List<HospitalDocument> listDocuments(long invoiceId) throws SQLException {
        List<HospitalDocument> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT d.id, d.invoice_id, d.file_name, d.size_bytes, d.uploaded_by, d.uploaded_at" +
                     " FROM hospital_invoice_docs d JOIN hospital_invoices hi ON hi.id = d.invoice_id" +
                     " WHERE d.invoice_id = ?" + BranchFilter.view("hi.branch_code") + " ORDER BY d.id")) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) list.add(mapDoc(rs, false)); }
        }
        return list;
    }

    /** One document with its content (Base64). */
    public HospitalDocument getDocument(long documentId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT d.* FROM hospital_invoice_docs d JOIN hospital_invoices hi ON hi.id = d.invoice_id" +
                     " WHERE d.id = ?" + BranchFilter.view("hi.branch_code"))) {
            ps.setLong(1, documentId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? mapDoc(rs, true) : null; }
        }
    }

    public void delete(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                long customerId = lockOwn(c, id);
                if (hasLiveAllocations(c, id)) throw new IllegalArgumentException("This invoice has receipts allocated to it.");
                returnStock(c, id);
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM hospital_allocations WHERE invoice_id=?")) {
                    ps.setLong(1, id); ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM hospital_invoices WHERE id=?")) {
                    ps.setLong(1, id); ps.executeUpdate();
                }
                HospitalLedger.recalcCustomer(c, customerId);
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    // ── Stock ─────────────────────────────────────────────────────────────────

    /**
     * Takes a line's quantity out of stock: from its chosen batch (never an expired one), or
     * first-expiry-first-out when no batch was picked. A hospital with a minimum shelf life
     * refuses batches that expire sooner. Free-text lines (no medicine) take no stock.
     * The line keeps the batch number and expiry it was supplied from.
     */
    private static void supplyStock(Connection c, String invoiceNo, HospitalInvoiceItem item, int minExpiryDays)
            throws SQLException {
        if (item.getMedicineId() <= 0 || item.getQty() == null || item.getQty().signum() <= 0) return;
        String what = "\"" + (item.getDescription() != null ? item.getDescription() : "medicine " + item.getMedicineId()) + "\" ";
        List<com.medstore.stock.BatchAllocator.Allocation> allocs;
        try {
            if (item.getBatchId() != null && item.getBatchId() > 0) {
                allocs = List.of(StockLedger.takeUnitsFromBatch(c, item.getMedicineId(), item.getBatchId(), item.getQty(),
                        item.getSaleUnit(), false, StockLedger.HOSPITAL_SUPPLY, invoiceNo));
            } else {
                allocs = StockLedger.takeUnits(c, item.getMedicineId(), item.getQty(), item.getSaleUnit(),
                        com.medstore.stock.BatchAllocator.Mode.SALE, StockLedger.HOSPITAL_SUPPLY, invoiceNo);
            }
        } catch (StockLedger.StockException e) {
            throw new IllegalArgumentException(what + e.getMessage() + ". Invoice not saved.");
        }
        LocalDate today = LocalDate.now();
        LocalDate earliest = null;
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        for (var a : allocs) {
            if (BatchRules.shortForHospital(a.expiry(), today, minExpiryDays)) {
                throw new IllegalArgumentException(what + "batch " + a.batchNumber() + " expires on " + a.expiry()
                        + "; this hospital accepts only stock with at least " + minExpiryDays
                        + " days of shelf life. Pick a later batch. Invoice not saved.");
            }
            if (a.expiry() != null && (earliest == null || a.expiry().isBefore(earliest))) earliest = a.expiry();
            names.add(a.batchNumber() == null || a.batchNumber().isBlank() ? "-" : a.batchNumber());
        }
        item.setBatchId(allocs.size() == 1 ? allocs.get(0).batchId() : null);
        item.setBatchNo(String.join("+", names));
        if (earliest != null) item.setExpDate(BatchRules.formatMonthYear(earliest));
    }

    /** Puts a cancelled or deleted invoice's stock back into its batches (once). */
    private static void returnStock(Connection c, long id) throws SQLException {
        String num;
        try (PreparedStatement ps = c.prepareStatement("SELECT invoice_number FROM hospital_invoices WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return;
                num = rs.getString(1);
            }
        }
        if (!StockLedger.movements(c, StockLedger.HOSPITAL_SUPPLY_CANCEL, num).isEmpty()) return;  // already returned
        try {
            StockLedger.reverseNet(c, StockLedger.HOSPITAL_SUPPLY, List.of(StockLedger.HOSPITAL_EDIT_REVERSE), num,
                    StockLedger.HOSPITAL_SUPPLY_CANCEL);
        } catch (StockLedger.StockException e) {
            throw new IllegalArgumentException("Could not put the stock back: " + e.getMessage());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Locks an invoice of the caller's branch; returns its hospital id. */
    private static long lockOwn(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT customer_id FROM hospital_invoices WHERE id=? AND branch_code=? FOR UPDATE")) {
            ps.setLong(1, id); ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("That invoice does not exist in your branch.");
                return rs.getLong(1);
            }
        }
    }

    private static boolean hasLiveAllocations(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(SQL_LIVE_ALLOCATIONS)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1) > 0; }
        }
    }

    private static String stageOrDefault(String s) {
        return s != null && Arrays.asList(HospitalInvoice.STAGES).contains(s) ? s : "DELIVERED";
    }

    private List<HospitalInvoice> headers(PreparedStatement ps) throws SQLException {
        List<HospitalInvoice> list = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) { while (rs.next()) list.add(mapHeader(rs)); }
        return list;
    }

    private void insertItem(HospitalInvoiceItem item, Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(SQL_INSERT_ITEM)) {
            ps.setLong(1,       item.getInvoiceId());
            ps.setObject(2,     item.getMedicineId() > 0 ? item.getMedicineId() : null);
            ps.setString(3,     item.getDescription());
            ps.setString(4,     item.getPakSize());
            ps.setString(5,     item.getMfgComp());
            ps.setString(6,     item.getBatchNo());
            ps.setString(7,     item.getMfgDate());
            ps.setString(8,     item.getExpDate());
            ps.setBigDecimal(9, item.getQty());
            ps.setBigDecimal(10,item.getRate());
            ps.setBigDecimal(11,item.calcAmount());
            ps.setInt(12,       item.getSortOrder());
            if (item.getBatchId() != null) ps.setLong(13, item.getBatchId()); else ps.setNull(13, Types.BIGINT);
            ps.setString(14, item.getSaleUnit());
            ps.executeUpdate();
        }
    }

    private List<HospitalInvoiceItem> loadItems(long invoiceId, Connection c) throws SQLException {
        List<HospitalInvoiceItem> list = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(SQL_ITEMS)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapItem(rs));
            }
        }
        return list;
    }

    private String nextInvoiceNumber(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_NEXT_NUMBER)) {
            return rs.next() ? String.valueOf(rs.getLong(1)) : "1";
        }
    }

    private HospitalInvoice mapHeader(ResultSet rs) throws SQLException {
        HospitalInvoice inv = new HospitalInvoice();
        inv.setId(rs.getLong("id"));
        inv.setInvoiceNumber(rs.getString("invoice_number"));
        Date d = rs.getDate("invoice_date");
        if (d != null) inv.setInvoiceDate(d.toLocalDate());
        inv.setRefNumber(rs.getString("ref_number"));
        inv.setCustomerId(rs.getLong("customer_id"));
        inv.setCustomerName(rs.getString("customer_name"));
        inv.setCustomerAddress(rs.getString("customer_address"));
        inv.setSubTotal(rs.getBigDecimal("sub_total"));
        inv.setDiscountRate(rs.getBigDecimal("discount_rate"));
        inv.setDiscountAmount(rs.getBigDecimal("discount_amount"));
        inv.setTaxRate(rs.getBigDecimal("tax_rate"));
        inv.setTaxAmount(rs.getBigDecimal("tax_amount"));
        inv.setTotalAmount(rs.getBigDecimal("total_amount"));
        inv.setAmountPaid(rs.getBigDecimal("amount_paid"));
        inv.setStatus(rs.getString("status"));
        inv.setNotes(rs.getString("notes"));
        inv.setBranchCode(rs.getString("branch_code"));
        inv.setCreatedBy(rs.getString("created_by"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) inv.setCreatedAt(ca.toLocalDateTime());
        inv.setStage(rs.getString("stage"));
        inv.setChallanNo(rs.getString("challan_no"));
        inv.setGrnNo(rs.getString("grn_no"));
        inv.setHiddenColumns(rs.getString("hidden_columns"));
        inv.setStoreNtn(rs.getString("store_ntn"));
        inv.setCustomerNtn(rs.getString("bill_customer_ntn"));
        Date so = rs.getDate("submitted_on");
        if (so != null) inv.setSubmittedOn(so.toLocalDate());
        Date dd = rs.getDate("due_date");
        if (dd != null) inv.setDueDate(dd.toLocalDate());
        inv.setDeducted(rs.getBigDecimal("deducted"));
        inv.setWrittenOff(rs.getBigDecimal("written_off"));
        inv.setDisputedAmount(rs.getBigDecimal("disputed_amount"));
        inv.setDisputeReason(rs.getString("dispute_reason"));
        return inv;
    }

    private HospitalInvoiceItem mapItem(ResultSet rs) throws SQLException {
        HospitalInvoiceItem item = new HospitalInvoiceItem();
        item.setId(rs.getLong("id"));
        item.setInvoiceId(rs.getLong("invoice_id"));
        item.setMedicineId(rs.getLong("medicine_id"));
        item.setDescription(rs.getString("description"));
        item.setPakSize(rs.getString("pak_size"));
        item.setMfgComp(rs.getString("mfg_comp"));
        item.setBatchNo(rs.getString("batch_no"));
        item.setMfgDate(rs.getString("mfg_date"));
        item.setExpDate(rs.getString("exp_date"));
        item.setQty(rs.getBigDecimal("qty"));
        item.setRate(rs.getBigDecimal("rate"));
        item.setAmount(rs.getBigDecimal("amount"));
        item.setSortOrder(rs.getInt("sort_order"));
        try { item.setSaleUnit(rs.getString("sale_unit")); } catch (SQLException ignored) { }
        long bid = rs.getLong("batch_id");
        if (!rs.wasNull()) item.setBatchId(bid);
        return item;
    }

    private static HospitalDocument mapDoc(ResultSet rs, boolean withContent) throws SQLException {
        HospitalDocument d = new HospitalDocument();
        d.setId(rs.getLong("id"));
        d.setInvoiceId(rs.getLong("invoice_id"));
        d.setFileName(rs.getString("file_name"));
        d.setSizeBytes(rs.getInt("size_bytes"));
        d.setUploadedBy(rs.getString("uploaded_by"));
        Timestamp ts = rs.getTimestamp("uploaded_at");
        if (ts != null) d.setUploadedAt(ts.toLocalDateTime());
        if (withContent) d.setContentBase64(Base64.getEncoder().encodeToString(rs.getBytes("content")));
        return d;
    }

    private static String userId() {
        return SessionManager.getCurrentUser() != null ? SessionManager.getCurrentUser().getUserId() : "SYSTEM";
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static String nz(String s) { return s == null || s.isBlank() ? "—" : s.trim(); }
}
