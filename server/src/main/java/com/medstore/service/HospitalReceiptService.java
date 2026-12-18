package com.medstore.service;

import com.medstore.config.DatabaseConfig;
import com.medstore.dao.AuditDAO;
import com.medstore.dao.BranchFilter;
import com.medstore.dao.CashFlowDAO;
import com.medstore.dao.HospitalLedger;
import com.medstore.model.CashFlowEntry;
import com.medstore.model.HospitalAllocation;
import com.medstore.model.HospitalInvoice;
import com.medstore.model.HospitalLedgerMath;
import com.medstore.model.HospitalReceipt;
import com.medstore.model.HospitalReceipt.Status;
import com.medstore.model.Permission;
import com.medstore.util.Approvals;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Money received from hospitals: the cheque register, allocation of one receipt over many
 * invoices, tax withheld / penalties / disputes / write-offs, and the credit check before a
 * new invoice.
 *
 * <p>Only CLEARED money counts: an invoice's paid amount, the hospital's balance and Cash Flow
 * change when a cheque clears (cash and bank transfers clear when saved). A bounced cheque stops
 * counting, its Cash Flow entry is reversed and the hospital is flagged.
 *
 * <p>Every change happens in the caller's own branch. Rows that two users could change at the
 * same time (the hospital, the receipt, the invoices) are locked FOR UPDATE first, so a receipt
 * or an invoice can never be allocated twice.
 */
public class HospitalReceiptService {

    private static final String RECEIPT_SELECT =
        "SELECT r.*, c.name AS customer_name," +
        " (SELECT COALESCE(SUM(a.amount),0) FROM hospital_allocations a WHERE a.receipt_id = r.id) AS allocated" +
        " FROM hospital_receipts r JOIN hospital_customers c ON c.id = r.customer_id";

    private static final String ALLOC_SELECT =
        "SELECT a.*, r.receipt_no, r.cheque_no, r.status AS receipt_status, i.invoice_number, c.name AS customer_name," +
        " COALESCE(r.cleared_date, r.received_date, DATE(a.allocated_at)) AS receipt_date" +
        " FROM hospital_allocations a" +
        " JOIN hospital_invoices i ON i.id = a.invoice_id" +
        " JOIN hospital_customers c ON c.id = i.customer_id" +
        " LEFT JOIN hospital_receipts r ON r.id = a.receipt_id";

    /** Sum of allocations that still count or may count (live receipts, and write-offs). */
    private static final String LIVE_ALLOCATED =
        "(SELECT COALESCE(SUM(a.amount + a.wht_income + a.wht_sales + a.penalty + a.written_off),0)" +
        "   FROM hospital_allocations a LEFT JOIN hospital_receipts r ON r.id = a.receipt_id" +
        "  WHERE a.invoice_id = i.id AND (a.receipt_id IS NULL OR r.status NOT IN ('BOUNCED','CANCELLED')))";

    private static final String PENDING_ALLOCATED =
        "(SELECT COALESCE(SUM(a.amount + a.wht_income + a.wht_sales + a.penalty + a.written_off),0)" +
        "   FROM hospital_allocations a JOIN hospital_receipts r ON r.id = a.receipt_id" +
        "  WHERE a.invoice_id = i.id AND r.status IN ('RECEIVED','DEPOSITED'))";

    /** Setting keys (Settings → Hospital). */
    public static final String KEY_WHT_DEFAULT = "hospital_wht_rate";
    public static final String KEY_MAX_DUE_DAYS = "hospital_max_due_days";

    // ══ Reading ═════════════════════════════════════════════════════════════

    /**
     * Receipts in the branch view, newest first.
     * @param customerId 0 for all hospitals
     * @param status     null / "ALL", a status, or "PENDING" (received or deposited)
     */
    public List<HospitalReceipt> findReceipts(long customerId, String status) throws SQLException {
        StringBuilder sql = new StringBuilder(RECEIPT_SELECT).append(" WHERE 1=1").append(BranchFilter.view("r.branch_code"));
        if (customerId > 0) sql.append(" AND r.customer_id = ?");
        boolean pending = "PENDING".equals(status);
        boolean one = status != null && !status.isBlank() && !"ALL".equals(status) && !pending;
        if (pending) sql.append(" AND r.status IN ('RECEIVED','DEPOSITED')");
        if (one) sql.append(" AND r.status = ?");
        sql.append(" ORDER BY r.received_date DESC, r.id DESC");
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
            int i = 1;
            if (customerId > 0) ps.setLong(i++, customerId);
            if (one) ps.setString(i, status);
            return receipts(ps);
        }
    }

    public HospitalReceipt findReceipt(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(RECEIPT_SELECT + " WHERE r.id = ?" + BranchFilter.view("r.branch_code"))) {
            ps.setLong(1, id);
            List<HospitalReceipt> l = receipts(ps);
            return l.isEmpty() ? null : l.get(0);
        }
    }

    /** "Cheques due to deposit": received but not deposited, by cheque date (post-dated ones included). */
    public List<HospitalReceipt> chequesDue() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(RECEIPT_SELECT + " WHERE r.status = 'RECEIVED'"
                     + BranchFilter.view("r.branch_code") + " ORDER BY COALESCE(r.cheque_date, r.received_date), r.id")) {
            return receipts(ps);
        }
    }

    /** The hospital's invoices that can still take money, oldest first (only its own branch's). */
    public List<HospitalInvoice> openInvoices(long customerId) throws SQLException {
        String sql = "SELECT i.*, " + PENDING_ALLOCATED + " AS pending, i.total_amount - " + LIVE_ALLOCATED + " AS open_amt" +
                     " FROM hospital_invoices i WHERE i.customer_id = ? AND i.branch_code = ?" +
                     " AND i.status NOT IN ('CANCELLED','DRAFT') HAVING open_amt > 0" +
                     " ORDER BY i.invoice_date, i.id";
        List<HospitalInvoice> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, customerId);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    HospitalInvoice inv = new HospitalInvoice();
                    inv.setId(rs.getLong("id"));
                    inv.setInvoiceNumber(rs.getString("invoice_number"));
                    inv.setInvoiceDate(rs.getDate("invoice_date").toLocalDate());
                    inv.setRefNumber(rs.getString("ref_number"));
                    inv.setCustomerId(customerId);
                    inv.setCustomerName(rs.getString("customer_name"));
                    inv.setTotalAmount(rs.getBigDecimal("total_amount"));
                    inv.setAmountPaid(rs.getBigDecimal("amount_paid"));
                    inv.setDeducted(rs.getBigDecimal("deducted"));
                    inv.setWrittenOff(rs.getBigDecimal("written_off"));
                    inv.setDisputedAmount(rs.getBigDecimal("disputed_amount"));
                    inv.setStatus(rs.getString("status"));
                    inv.setStage(rs.getString("stage"));
                    inv.setPendingAllocated(rs.getBigDecimal("pending"));
                    inv.setBranchCode(rs.getString("branch_code"));
                    list.add(inv);
                }
            }
        }
        return list;
    }

    /** Every allocation to one invoice, oldest first: which cheques paid it, how much, when. */
    public List<HospitalAllocation> invoiceHistory(long invoiceId) throws SQLException {
        return allocations(ALLOC_SELECT + " WHERE a.invoice_id = ?" + BranchFilter.view("i.branch_code")
                + " ORDER BY a.allocated_at, a.id", invoiceId);
    }

    public List<HospitalAllocation> receiptAllocations(long receiptId) throws SQLException {
        return allocations(ALLOC_SELECT + " WHERE a.receipt_id = ?" + BranchFilter.view("i.branch_code")
                + " ORDER BY a.id", receiptId);
    }

    /**
     * Tax withheld, penalties and write-offs that count (cleared, or write-offs), for the tax-credit
     * claim and the loss report. Dated by the clearing date (write-offs: the day written off).
     */
    public List<HospitalAllocation> deductionsReport(LocalDate from, LocalDate to) throws SQLException {
        String sql = ALLOC_SELECT + " WHERE (a.wht_income + a.wht_sales + a.penalty + a.written_off) > 0" +
                " AND (a.receipt_id IS NULL OR r.status = 'CLEARED')" + BranchFilter.view("i.branch_code") +
                " HAVING receipt_date BETWEEN ? AND ? ORDER BY receipt_date, a.id";
        List<HospitalAllocation> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setDate(1, Date.valueOf(from));
            ps.setDate(2, Date.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) list.add(mapAlloc(rs)); }
        }
        return list;
    }

    /**
     * Warnings before a new invoice for this hospital: over its credit limit, dues older than the
     * set age, a cheque bounced in the last 6 months. Empty when none. The invoice save asks for the
     * Branch Head's PIN when there are warnings (see {@link #requireCreditApproval}).
     */
    public List<String> creditCheck(long customerId, BigDecimal newAmount) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            return creditWarnings(c, customerId, newAmount == null ? BigDecimal.ZERO : newAmount);
        }
    }

    // ══ Recording money ═════════════════════════════════════════════════════

    /**
     * Records a receipt and (optionally) allocates it. Cash, bank transfer and "other" clear at once
     * and go to Cash Flow; cheques and pay orders wait as RECEIVED.
     * @return the new receipt id
     */
    public long saveReceipt(HospitalReceipt r, List<HospitalAllocation> allocations) throws SQLException {
        if (r == null) throw new IllegalArgumentException("No receipt given.");
        String mode = r.getMode() == null ? "CHEQUE" : r.getMode().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("CASH", "CHEQUE", "BANK_TRANSFER", "PAY_ORDER", "OTHER").contains(mode))
            throw new IllegalArgumentException("Unknown payment mode " + mode);
        if (r.getAmount() == null || r.getAmount().signum() <= 0)
            throw new IllegalArgumentException("Enter the amount received.");
        boolean instrument = !HospitalReceipt.clearsOnSave(mode);
        String chequeNo = trim(r.getChequeNo()), bank = trim(r.getBank());
        if (instrument && (chequeNo == null || bank == null || r.getChequeDate() == null))
            throw new IllegalArgumentException("A cheque or pay order needs its number, bank and date.");
        LocalDate received = r.getReceivedDate() != null ? r.getReceivedDate() : today();
        String branch = BranchFilter.writeBranch();

        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                lockCustomer(c, r.getCustomerId(), branch);
                if (instrument) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT receipt_no FROM hospital_receipts WHERE customer_id = ? AND cheque_no = ?" +
                            " AND COALESCE(bank,'') = ? AND status <> 'CANCELLED' LIMIT 1")) {
                        ps.setLong(1, r.getCustomerId()); ps.setString(2, chequeNo); ps.setString(3, bank);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) throw new IllegalArgumentException("Cheque " + chequeNo + " of " + bank
                                    + " is already recorded for this hospital (receipt " + rs.getString(1) + ").");
                        }
                    }
                }
                long id;
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO hospital_receipts (receipt_no, customer_id, branch_code, mode, cheque_no, bank," +
                        " cheque_date, received_date, deposit_date, cleared_date, amount, status, notes, created_by)" +
                        " VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, "TMP" + UUID.randomUUID().toString().replace("-", "").substring(0, 24));
                    ps.setLong(2, r.getCustomerId());
                    ps.setString(3, branch);
                    ps.setString(4, mode);
                    ps.setString(5, instrument ? chequeNo : null);
                    ps.setString(6, bank);
                    ps.setDate(7, r.getChequeDate() != null ? Date.valueOf(r.getChequeDate()) : null);
                    ps.setDate(8, Date.valueOf(received));
                    ps.setDate(9, instrument ? null : Date.valueOf(received));
                    ps.setDate(10, instrument ? null : Date.valueOf(received));
                    ps.setBigDecimal(11, r.getAmount());
                    ps.setString(12, instrument ? "RECEIVED" : "CLEARED");
                    ps.setString(13, trim(r.getNotes()));
                    ps.setString(14, userId());
                    ps.executeUpdate();
                    try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); id = gk.getLong(1); }
                }
                String no = String.format("HR%06d", id);
                try (PreparedStatement ps = c.prepareStatement("UPDATE hospital_receipts SET receipt_no = ? WHERE id = ?")) {
                    ps.setString(1, no); ps.setLong(2, id); ps.executeUpdate();
                }
                Set<Long> touched = insertAllocations(c, id, r.getCustomerId(), r.getAmount(), BigDecimal.ZERO, allocations);
                if (!instrument) cashFlow(c, "HOSPITAL_RECEIPT", no, r.getAmount(), BigDecimal.ZERO,
                        "Hospital receipt " + no + " (" + mode + ") — " + customerName(c, r.getCustomerId()));
                HospitalLedger.recalcInvoices(c, touched);
                HospitalLedger.recalcCustomer(c, r.getCustomerId());
                AuditDAO.log(c, "HOSP_RECEIPT", "hospital_receipt", no, null, r.getAmount().toPlainString(),
                        mode + (instrument ? " " + chequeNo + " " + bank : "") + ", allocated to " + touched.size() + " invoice(s)");
                c.commit();
                return id;
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Allocates (more of) an existing receipt, e.g. on-account money once the hospital's payment advice arrives. */
    public void allocate(long receiptId, List<HospitalAllocation> allocations) throws SQLException {
        if (allocations == null || allocations.isEmpty()) throw new IllegalArgumentException("Nothing to allocate.");
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                LockedReceipt r = lockReceipt(c, receiptId);
                if (!r.status.isLive()) throw new IllegalArgumentException("Receipt " + r.no + " is " + r.status + ".");
                lockCustomer(c, r.customerId, r.branch);
                BigDecimal already;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT COALESCE(SUM(amount),0) FROM hospital_allocations WHERE receipt_id = ?")) {
                    ps.setLong(1, receiptId);
                    try (ResultSet rs = ps.executeQuery()) { rs.next(); already = rs.getBigDecimal(1); }
                }
                Set<Long> touched = insertAllocations(c, receiptId, r.customerId, r.amount, already, allocations);
                HospitalLedger.recalcInvoices(c, touched);
                HospitalLedger.recalcCustomer(c, r.customerId);
                AuditDAO.log(c, "HOSP_ALLOCATE", "hospital_receipt", r.no, null, null,
                        "Allocated to " + touched.size() + " invoice(s)");
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Cheque handed to the bank. Not before the cheque's own date. */
    public void deposit(long receiptId, LocalDate date) throws SQLException {
        LocalDate d = date != null ? date : today();
        changeStatus(receiptId, Status.DEPOSITED, d, null);
    }

    /** Cheque cleared: from now on it settles its invoices and is in Cash Flow. */
    public void clear(long receiptId, LocalDate date) throws SQLException {
        LocalDate d = date != null ? date : today();
        changeStatus(receiptId, Status.CLEARED, d, null);
    }

    /** Cheque returned unpaid: everything it settled reopens, Cash Flow is reversed, the hospital is flagged. */
    public void bounce(long receiptId, LocalDate date, String returnMemo) throws SQLException {
        if (trim(returnMemo) == null) throw new IllegalArgumentException("Enter the bank's return memo reference.");
        changeStatus(receiptId, Status.BOUNCED, date != null ? date : today(), returnMemo.trim());
    }

    /** Cancels a receipt entered by mistake (only while still RECEIVED, i.e. not at the bank). */
    public void cancel(long receiptId, String reason) throws SQLException {
        changeStatus(receiptId, Status.CANCELLED, today(), trim(reason));
    }

    // ══ Disputes and write-offs ═════════════════════════════════════════════

    /**
     * Marks part of an invoice as refused by the hospital (0 removes the dispute). The amount stays
     * outstanding but the invoice shows as DISPUTED until it is paid or written off.
     */
    public void markDisputed(long invoiceId, BigDecimal amount, String reason) throws SQLException {
        BigDecimal amt = amount == null ? BigDecimal.ZERO : amount;
        if (amt.signum() < 0) throw new IllegalArgumentException("Amount cannot be negative.");
        if (amt.signum() > 0 && trim(reason) == null) throw new IllegalArgumentException("Enter the reason for the dispute.");
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                LockedInvoice inv = lockInvoice(c, invoiceId);
                BigDecimal outstanding = inv.total.subtract(inv.settled);
                if (amt.compareTo(outstanding) > 0)
                    throw new IllegalArgumentException("Only Rs " + fmt(outstanding) + " of invoice " + inv.no + " is outstanding.");
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE hospital_invoices SET disputed_amount = ?, dispute_reason = ? WHERE id = ?")) {
                    ps.setBigDecimal(1, amt); ps.setString(2, amt.signum() > 0 ? trim(reason) : null); ps.setLong(3, invoiceId);
                    ps.executeUpdate();
                }
                event(c, invoiceId, "DISPUTE", fmt(inv.disputed), fmt(amt), null, null, reason);
                HospitalLedger.recalcInvoices(c, List.of(invoiceId));
                HospitalLedger.recalcCustomer(c, inv.customerId);
                AuditDAO.log(c, "HOSP_DISPUTE", "hospital_invoice", inv.no, fmt(inv.disputed), fmt(amt), reason);
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /** Writes off part of an invoice (usually the disputed part). Needs the Branch Head (or their PIN). */
    public void writeOff(long invoiceId, BigDecimal amount, String reason) throws SQLException {
        if (amount == null || amount.signum() <= 0) throw new IllegalArgumentException("Enter the amount to write off.");
        if (trim(reason) == null) throw new IllegalArgumentException("Enter the reason for the write-off.");
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                LockedInvoice inv = lockInvoice(c, invoiceId);
                if (amount.compareTo(inv.open) > 0)
                    throw new IllegalArgumentException("Only Rs " + fmt(inv.open) + " of invoice " + inv.no
                            + " is open (cheques not yet cleared are counted as paying it).");
                String approver = Approvals.require(Permission.HOSPITAL_APPROVE,
                        "Writing off Rs " + fmt(amount) + " on hospital invoice " + inv.no);
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO hospital_allocations (receipt_id, invoice_id, written_off, note, allocated_by) VALUES (NULL,?,?,?,?)")) {
                    ps.setLong(1, invoiceId); ps.setBigDecimal(2, amount);
                    ps.setString(3, cut("Write-off: " + reason.trim(), 200)); ps.setString(4, userId());
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE hospital_invoices SET disputed_amount = GREATEST(disputed_amount - ?, 0) WHERE id = ?")) {
                    ps.setBigDecimal(1, amount); ps.setLong(2, invoiceId); ps.executeUpdate();
                }
                event(c, invoiceId, "WRITE_OFF", null, fmt(amount), null, null, reason + " (approved by " + approver + ")");
                HospitalLedger.recalcInvoices(c, List.of(invoiceId));
                HospitalLedger.recalcCustomer(c, inv.customerId);
                AuditDAO.log(c, "HOSP_WRITE_OFF", "hospital_invoice", inv.no, null, fmt(amount),
                        reason + ", approved by " + approver);
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    // ══ Credit check, used by HospitalInvoiceDAO.save ═══════════════════════

    /** Throws ApprovalRequired (or refuses) when the hospital has credit warnings, unless approved. */
    public static void requireCreditApproval(Connection c, long customerId, BigDecimal newAmount) throws SQLException {
        List<String> w = creditWarnings(c, customerId, newAmount);
        if (w.isEmpty()) return;
        String approver = Approvals.require(Permission.HOSPITAL_APPROVE, "New invoice despite: " + String.join("; ", w));
        AuditDAO.log(c, "HOSP_CREDIT_OVERRIDE", "hospital_customer", String.valueOf(customerId), null,
                newAmount == null ? null : newAmount.toPlainString(), String.join("; ", w) + ", approved by " + approver);
    }

    static List<String> creditWarnings(Connection c, long customerId, BigDecimal newAmount) throws SQLException {
        List<String> out = new ArrayList<>();
        int maxDays = intSetting(c, KEY_MAX_DUE_DAYS, 120);
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT h.name, h.credit_limit, h.current_balance, h.last_bounce_date," +
                " (SELECT MIN(i.invoice_date) FROM hospital_invoices i WHERE i.customer_id = h.id" +
                "   AND i.status NOT IN ('CANCELLED','DRAFT','PAID')" +
                "   AND i.total_amount - i.amount_paid - i.deducted - i.written_off > 0) AS oldest" +
                " FROM hospital_customers h WHERE h.id = ?" + BranchFilter.view("h.branch_code"))) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return out;
                BigDecimal limit = rs.getBigDecimal("credit_limit");
                BigDecimal bal = rs.getBigDecimal("current_balance");
                BigDecimal after = (bal == null ? BigDecimal.ZERO : bal).add(newAmount == null ? BigDecimal.ZERO : newAmount);
                if (limit != null && limit.signum() > 0 && after.compareTo(limit) > 0)
                    out.add("over its credit limit (owes Rs " + fmt(bal) + ", limit Rs " + fmt(limit)
                            + ", Rs " + fmt(after) + " with this invoice)");
                Date oldest = rs.getDate("oldest");
                if (oldest != null) {
                    long days = java.time.temporal.ChronoUnit.DAYS.between(oldest.toLocalDate(), today());
                    if (days > maxDays) out.add("has dues " + days + " days old (limit " + maxDays + " days)");
                }
                Date bounce = rs.getDate("last_bounce_date");
                if (bounce != null && !bounce.toLocalDate().isBefore(today().minusMonths(6)))
                    out.add("had a cheque bounce on " + bounce.toLocalDate());
            }
        }
        return out;
    }

    // ══ Internals ═══════════════════════════════════════════════════════════

    private void changeStatus(long receiptId, Status to, LocalDate date, String memo) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                LockedReceipt r = lockReceipt(c, receiptId);
                if (!r.status.canMoveTo(to)) throw new IllegalArgumentException("Receipt " + r.no + " is "
                        + r.status + " and cannot be marked " + to + ".");
                if ((to == Status.DEPOSITED || to == Status.CLEARED) && r.chequeDate != null && date.isBefore(r.chequeDate))
                    throw new IllegalArgumentException("Cheque " + r.chequeNo + " is dated " + r.chequeDate
                            + "; it cannot be " + to.name().toLowerCase() + " before that date.");
                if (to == Status.CLEARED && r.depositDate != null && date.isBefore(r.depositDate))
                    throw new IllegalArgumentException("The clearing date is before the deposit date " + r.depositDate + ".");
                if (date.isAfter(today())) throw new IllegalArgumentException("The date cannot be in the future.");

                String set = switch (to) {
                    case DEPOSITED -> "deposit_date = ?";
                    case CLEARED   -> "cleared_date = ?";
                    case BOUNCED   -> "return_memo = ?, notes = CONCAT(COALESCE(notes,''), ?)";
                    case CANCELLED -> "notes = CONCAT(COALESCE(notes,''), ?)";
                    default -> throw new IllegalStateException();
                };
                try (PreparedStatement ps = c.prepareStatement("UPDATE hospital_receipts SET status = ?, " + set + " WHERE id = ?")) {
                    int i = 1;
                    ps.setString(i++, to.name());
                    switch (to) {
                        case DEPOSITED, CLEARED -> ps.setDate(i++, Date.valueOf(date));
                        case BOUNCED -> { ps.setString(i++, cut(memo, 100)); ps.setString(i++, " [Bounced " + date + "]"); }
                        case CANCELLED -> ps.setString(i++, " [Cancelled: " + (memo == null ? "no reason given" : memo) + "]");
                        default -> { }
                    }
                    ps.setLong(i, receiptId);
                    ps.executeUpdate();
                }
                String who = customerName(c, r.customerId);
                if (to == Status.CLEARED)
                    cashFlow(c, "HOSPITAL_RECEIPT", r.no, r.amount, BigDecimal.ZERO,
                            "Hospital cheque " + r.chequeNo + " cleared (" + r.no + ") — " + who);
                if (to == Status.BOUNCED) {
                    if (r.status == Status.CLEARED)
                        cashFlow(c, "HOSPITAL_BOUNCE", r.no, BigDecimal.ZERO, r.amount,
                                "Hospital cheque " + r.chequeNo + " bounced (" + r.no + ", memo " + memo + ") — " + who);
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE hospital_customers SET last_bounce_date = GREATEST(COALESCE(last_bounce_date, ?), ?) WHERE id = ?")) {
                        ps.setDate(1, Date.valueOf(date)); ps.setDate(2, Date.valueOf(date)); ps.setLong(3, r.customerId);
                        ps.executeUpdate();
                    }
                }
                List<Long> invoices = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT invoice_id FROM hospital_allocations WHERE receipt_id = ?")) {
                    ps.setLong(1, receiptId);
                    try (ResultSet rs = ps.executeQuery()) { while (rs.next()) invoices.add(rs.getLong(1)); }
                }
                HospitalLedger.recalcInvoices(c, invoices);
                HospitalLedger.recalcCustomer(c, r.customerId);
                AuditDAO.log(c, "HOSP_RECEIPT_" + to.name(), "hospital_receipt", r.no, r.status.name(), to.name(),
                        "Rs " + fmt(r.amount) + (r.chequeNo != null ? ", cheque " + r.chequeNo : "")
                        + (memo != null ? ", " + memo : "") + (invoices.isEmpty() ? "" : ", " + invoices.size() + " invoice(s)"));
                c.commit();
            } catch (SQLException | RuntimeException e) { c.rollback(); throw e; }
        }
    }

    /**
     * Validates and inserts allocations for a receipt (locked by the caller). Invoices are locked in
     * id order, then checked against what is still open on them.
     * @return the invoice ids touched
     */
    private Set<Long> insertAllocations(Connection c, long receiptId, long customerId, BigDecimal receiptAmount,
                                        BigDecimal alreadyAllocated, List<HospitalAllocation> allocations) throws SQLException {
        Set<Long> ids = new TreeSet<>();
        if (allocations == null) return ids;
        for (HospitalAllocation a : allocations) if (a != null && a.settles().signum() != 0) ids.add(a.getInvoiceId());
        if (ids.isEmpty()) return ids;

        Map<Long, BigDecimal> open = new HashMap<>();
        Map<Long, String> numbers = new HashMap<>();
        String in = String.join(",", Collections.nCopies(ids.size(), "?"));
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT i.id, i.invoice_number, i.total_amount - " + LIVE_ALLOCATED + " AS open_amt FROM hospital_invoices i" +
                " WHERE i.id IN (" + in + ") AND i.customer_id = ? AND i.branch_code = ?" +
                " AND i.status NOT IN ('CANCELLED','DRAFT') ORDER BY i.id FOR UPDATE")) {
            int k = 1;
            for (Long id : ids) ps.setLong(k++, id);
            ps.setLong(k++, customerId);
            ps.setString(k, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    open.put(rs.getLong(1), rs.getBigDecimal(3));
                    numbers.put(rs.getLong(1), rs.getString(2));
                }
            }
        }
        HospitalLedgerMath.validate(receiptAmount.subtract(alreadyAllocated), allocations, open, numbers);

        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO hospital_allocations (receipt_id, invoice_id, amount, wht_income, wht_sales, penalty," +
                " tax_certificate, note, allocated_by) VALUES (?,?,?,?,?,?,?,?,?)")) {
            for (HospitalAllocation a : allocations) {
                if (a == null || a.settles().signum() == 0) continue;
                if (a.getWrittenOff().signum() != 0)
                    throw new IllegalArgumentException("Write-offs are recorded with the Write-off button, not on a receipt.");
                ps.setLong(1, receiptId);
                ps.setLong(2, a.getInvoiceId());
                ps.setBigDecimal(3, a.getAmount());
                ps.setBigDecimal(4, a.getWhtIncome());
                ps.setBigDecimal(5, a.getWhtSales());
                ps.setBigDecimal(6, a.getPenalty());
                ps.setString(7, trim(a.getTaxCertificate()));
                ps.setString(8, cut(trim(a.getNote()), 200));
                ps.setString(9, userId());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return ids;
    }

    private record LockedReceipt(String no, long customerId, String branch, Status status, BigDecimal amount,
                                 String chequeNo, LocalDate chequeDate, LocalDate depositDate) {}

    private LockedReceipt lockReceipt(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM hospital_receipts WHERE id = ? AND branch_code = ? FOR UPDATE")) {
            ps.setLong(1, id);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("That receipt does not exist in your branch.");
                return new LockedReceipt(rs.getString("receipt_no"), rs.getLong("customer_id"), rs.getString("branch_code"),
                        Status.valueOf(rs.getString("status")), rs.getBigDecimal("amount"), rs.getString("cheque_no"),
                        date(rs, "cheque_date"), date(rs, "deposit_date"));
            }
        }
    }

    private record LockedInvoice(String no, long customerId, BigDecimal total, BigDecimal settled,
                                 BigDecimal open, BigDecimal disputed) {}

    private LockedInvoice lockInvoice(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT i.*, i.total_amount - " + LIVE_ALLOCATED + " AS open_amt FROM hospital_invoices i" +
                " WHERE i.id = ? AND i.branch_code = ? AND i.status NOT IN ('CANCELLED','DRAFT') FOR UPDATE")) {
            ps.setLong(1, id);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("That invoice is not an open invoice of your branch.");
                BigDecimal settled = rs.getBigDecimal("amount_paid").add(rs.getBigDecimal("deducted")).add(rs.getBigDecimal("written_off"));
                return new LockedInvoice(rs.getString("invoice_number"), rs.getLong("customer_id"),
                        rs.getBigDecimal("total_amount"), settled, rs.getBigDecimal("open_amt"), rs.getBigDecimal("disputed_amount"));
            }
        }
    }

    private static void lockCustomer(Connection c, long customerId, String branch) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM hospital_customers WHERE id = ? AND branch_code = ? FOR UPDATE")) {
            ps.setLong(1, customerId); ps.setString(2, branch);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("That hospital is not a customer of your branch.");
            }
        }
    }

    public static void event(Connection c, long invoiceId, String kind, String from, String to,
                      String contact, LocalDate promise, String note) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO hospital_invoice_events (invoice_id, kind, from_value, to_value, contact_person, promise_date, note, user_id)" +
                " VALUES (?,?,?,?,?,?,?,?)")) {
            ps.setLong(1, invoiceId); ps.setString(2, kind); ps.setString(3, cut(from, 30)); ps.setString(4, cut(to, 30));
            ps.setString(5, cut(contact, 100)); ps.setDate(6, promise != null ? Date.valueOf(promise) : null);
            ps.setString(7, cut(note, 500)); ps.setString(8, userId());
            ps.executeUpdate();
        }
    }

    private static void cashFlow(Connection c, String type, String ref, BigDecimal credit, BigDecimal debit, String desc)
            throws SQLException {
        CashFlowEntry e = new CashFlowEntry();
        e.setEntryType(type);
        e.setReferenceNumber(ref);
        e.setDescription(cut(desc, 500));
        e.setCreditAmount(credit);
        e.setDebitAmount(debit);
        new CashFlowDAO().insert(c, e);
    }

    private static String customerName(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT name FROM hospital_customers WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : "#" + id; }
        }
    }

    static int intSetting(Connection c, String key, int def) {
        try (PreparedStatement ps = c.prepareStatement("SELECT setting_value FROM app_settings WHERE setting_key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null && !rs.getString(1).isBlank()) return Integer.parseInt(rs.getString(1).trim());
            }
        } catch (Exception ignored) { }
        return def;
    }

    private List<HospitalReceipt> receipts(PreparedStatement ps) throws SQLException {
        List<HospitalReceipt> list = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                HospitalReceipt r = new HospitalReceipt();
                r.setId(rs.getLong("id"));
                r.setReceiptNo(rs.getString("receipt_no"));
                r.setCustomerId(rs.getLong("customer_id"));
                r.setCustomerName(rs.getString("customer_name"));
                r.setBranchCode(rs.getString("branch_code"));
                r.setMode(rs.getString("mode"));
                r.setChequeNo(rs.getString("cheque_no"));
                r.setBank(rs.getString("bank"));
                r.setChequeDate(date(rs, "cheque_date"));
                r.setReceivedDate(date(rs, "received_date"));
                r.setDepositDate(date(rs, "deposit_date"));
                r.setClearedDate(date(rs, "cleared_date"));
                r.setAmount(rs.getBigDecimal("amount"));
                r.setAllocated(rs.getBigDecimal("allocated"));
                r.setStatus(rs.getString("status"));
                r.setReturnMemo(rs.getString("return_memo"));
                r.setNotes(rs.getString("notes"));
                r.setCreatedBy(rs.getString("created_by"));
                Timestamp ts = rs.getTimestamp("created_at");
                if (ts != null) r.setCreatedAt(ts.toLocalDateTime());
                list.add(r);
            }
        }
        return list;
    }

    private List<HospitalAllocation> allocations(String sql, long id) throws SQLException {
        List<HospitalAllocation> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) list.add(mapAlloc(rs)); }
        }
        return list;
    }

    private static HospitalAllocation mapAlloc(ResultSet rs) throws SQLException {
        HospitalAllocation a = new HospitalAllocation();
        a.setId(rs.getLong("id"));
        long rid = rs.getLong("receipt_id");
        a.setReceiptId(rs.wasNull() ? null : rid);
        a.setReceiptNo(rs.getString("receipt_no"));
        a.setChequeNo(rs.getString("cheque_no"));
        a.setReceiptStatus(rs.getString("receipt_status"));
        a.setInvoiceId(rs.getLong("invoice_id"));
        a.setInvoiceNumber(rs.getString("invoice_number"));
        a.setCustomerName(rs.getString("customer_name"));
        a.setReceiptDate(date(rs, "receipt_date"));
        a.setAmount(rs.getBigDecimal("amount"));
        a.setWhtIncome(rs.getBigDecimal("wht_income"));
        a.setWhtSales(rs.getBigDecimal("wht_sales"));
        a.setPenalty(rs.getBigDecimal("penalty"));
        a.setWrittenOff(rs.getBigDecimal("written_off"));
        a.setTaxCertificate(rs.getString("tax_certificate"));
        a.setNote(rs.getString("note"));
        a.setAllocatedBy(rs.getString("allocated_by"));
        Timestamp ts = rs.getTimestamp("allocated_at");
        if (ts != null) a.setAllocatedAt(ts.toLocalDateTime());
        return a;
    }

    private static LocalDate date(ResultSet rs, String col) throws SQLException {
        Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    static LocalDate today() {
        String tz = System.getenv("STORE_TIMEZONE");
        try { return LocalDate.now(tz == null || tz.isBlank() ? ZoneId.systemDefault() : ZoneId.of(tz)); }
        catch (Exception e) { return LocalDate.now(); }
    }

    private static String userId() {
        return SessionManager.getCurrentUser() != null ? SessionManager.getCurrentUser().getUserId() : "SYSTEM";
    }

    private static String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static String cut(String s, int max) { return s == null ? null : s.length() <= max ? s : s.substring(0, max); }
    static String fmt(BigDecimal v) { return String.format("%,.2f", v == null ? BigDecimal.ZERO : v); }
}
