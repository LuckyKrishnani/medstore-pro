package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.HospitalAgeingRow;
import com.medstore.model.HospitalDuesSummary;
import com.medstore.model.HospitalLedgerMath;
import com.medstore.model.HospitalStatementLine;

import java.math.BigDecimal;
import java.sql.*;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Hospital dues: ageing per hospital, statement of account, the dashboard card.
 * All figures follow the branch view and use only money that has cleared.
 */
public class HospitalReportsDAO {

    /** Outstanding part of each open invoice, with the hospital's terms. */
    private static final String OPEN_INVOICES =
        "SELECT i.id, i.customer_id, i.invoice_date, i.due_date, i.disputed_amount," +
        " GREATEST(i.total_amount - i.amount_paid - i.deducted - i.written_off, 0) AS outstanding," +
        " h.name, h.branch_code, h.hospital_type, h.credit_days, h.on_account, h.last_bounce_date" +
        " FROM hospital_invoices i JOIN hospital_customers h ON h.id = i.customer_id" +
        " WHERE i.status NOT IN ('CANCELLED','DRAFT','PAID')" + BranchFilter.view("i.branch_code") +
        " HAVING outstanding > 0";

    /**
     * Ageing of every hospital with something outstanding (or on-account / pending cheques),
     * by invoice age: 0–30, 31–60, 61–90, 91–180, over 180 days. "Overdue" = past the invoice's
     * due date (invoice date + the hospital's credit days unless set on the invoice).
     */
    public List<HospitalAgeingRow> ageing() throws SQLException {
        LocalDate today = today();
        Map<Long, HospitalAgeingRow> rows = new LinkedHashMap<>();
        try (Connection c = DatabaseConfig.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement(OPEN_INVOICES + " ORDER BY h.name, i.invoice_date");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    HospitalAgeingRow r = rows.computeIfAbsent(rs.getLong("customer_id"), k -> new HospitalAgeingRow());
                    fillHeader(r, rs);
                    LocalDate inv = rs.getDate("invoice_date").toLocalDate();
                    long days = Math.max(0, ChronoUnit.DAYS.between(inv, today));
                    BigDecimal out = rs.getBigDecimal("outstanding");
                    r.add(HospitalLedgerMath.bucket(days), out);
                    r.setOldestDays((int) Math.max(r.getOldestDays(), days));
                    Date dd = rs.getDate("due_date");
                    LocalDate due = dd != null ? dd.toLocalDate() : inv.plusDays(r.getCreditDays());
                    if (due.isBefore(today)) r.setOverdue(r.getOverdue().add(out));
                    r.setDisputed(r.getDisputed().add(rs.getBigDecimal("disputed_amount")));
                }
            }
            // Hospitals with only on-account money or cheques waiting
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT h.id, h.name, h.branch_code, h.hospital_type, h.credit_days, h.on_account, h.last_bounce_date," +
                    " (SELECT COALESCE(SUM(r.amount),0) FROM hospital_receipts r WHERE r.customer_id = h.id" +
                    "   AND r.status IN ('RECEIVED','DEPOSITED')) AS pending" +
                    " FROM hospital_customers h WHERE h.is_active = 1" + BranchFilter.view("h.branch_code"));
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BigDecimal pending = rs.getBigDecimal("pending");
                    BigDecimal onAcc = rs.getBigDecimal("on_account");
                    long id = rs.getLong("id");
                    if (!rows.containsKey(id) && pending.signum() == 0 && onAcc.signum() == 0) continue;
                    HospitalAgeingRow r = rows.computeIfAbsent(id, k -> new HospitalAgeingRow());
                    r.setCustomerId(id);
                    r.setCustomerName(rs.getString("name"));
                    r.setBranchCode(rs.getString("branch_code"));
                    r.setHospitalType(rs.getString("hospital_type"));
                    r.setCreditDays(rs.getInt("credit_days"));
                    r.setOnAccount(onAcc);
                    r.setPendingCheques(pending);
                    Date lb = rs.getDate("last_bounce_date");
                    if (lb != null) r.setLastBounceDate(lb.toLocalDate());
                }
            }
        }
        List<HospitalAgeingRow> list = new ArrayList<>(rows.values());
        list.sort(Comparator.comparing(HospitalAgeingRow::getTotal).reversed());
        return list;
    }

    /** Dashboard card: total hospital dues, amount over 90 days, disputed, cheques waiting to clear. */
    public HospitalDuesSummary duesSummary() throws SQLException {
        HospitalDuesSummary s = new HospitalDuesSummary();
        LocalDate today = today();
        try (Connection c = DatabaseConfig.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement(OPEN_INVOICES); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BigDecimal out = rs.getBigDecimal("outstanding");
                    s.setTotalDues(s.getTotalDues().add(out));
                    if (ChronoUnit.DAYS.between(rs.getDate("invoice_date").toLocalDate(), today) > 90)
                        s.setOver90(s.getOver90().add(out));
                    s.setDisputed(s.getDisputed().add(rs.getBigDecimal("disputed_amount")));
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT COUNT(*), COALESCE(SUM(amount),0)," +
                    " SUM(status = 'RECEIVED' AND COALESCE(cheque_date, received_date) <= ?)" +
                    " FROM hospital_receipts WHERE status IN ('RECEIVED','DEPOSITED')" + BranchFilter.view("branch_code"))) {
                ps.setDate(1, Date.valueOf(today));
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        s.setChequesToClear(rs.getInt(1));
                        s.setChequesToClearAmount(rs.getBigDecimal(2));
                        s.setChequesDueToday(rs.getInt(3));
                    }
                }
            }
        }
        return s;
    }

    /**
     * Statement of account of one hospital for a period: opening balance, invoices (debit),
     * cleared receipts, tax withheld, penalties and write-offs (credit), closing balance.
     * Bounced cheques are listed for information with no amount (they never counted).
     */
    public List<HospitalStatementLine> statement(long customerId, LocalDate from, LocalDate to) throws SQLException {
        if (from == null || to == null || to.isBefore(from)) throw new IllegalArgumentException("Choose a valid date range.");
        List<HospitalStatementLine> all = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM hospital_customers WHERE id = ?" + BranchFilter.view("branch_code"))) {
                ps.setLong(1, customerId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("That hospital is not in your branch view.");
                }
            }
            // Invoices
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT invoice_number, invoice_date, ref_number, total_amount FROM hospital_invoices" +
                    " WHERE customer_id = ? AND status NOT IN ('CANCELLED','DRAFT')")) {
                ps.setLong(1, customerId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) all.add(new HospitalStatementLine(rs.getDate(2).toLocalDate(), "INVOICE",
                            "Inv " + rs.getString(1), "Invoice" + (rs.getString(3) != null && !rs.getString(3).isBlank()
                            ? " (PO " + rs.getString(3) + ")" : ""), rs.getBigDecimal(4), BigDecimal.ZERO));
                }
            }
            // Cleared receipts (whole amount, on-account part included)
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT receipt_no, cleared_date, mode, cheque_no, bank, amount FROM hospital_receipts" +
                    " WHERE customer_id = ? AND status = 'CLEARED'")) {
                ps.setLong(1, customerId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String mode = rs.getString(3);
                        String desc = "CHEQUE".equals(mode) || "PAY_ORDER".equals(mode)
                                ? label(mode) + " " + rs.getString(4) + " " + nz(rs.getString(5)) : label(mode);
                        all.add(new HospitalStatementLine(rs.getDate(2).toLocalDate(), "RECEIPT", rs.getString(1),
                                desc.trim(), BigDecimal.ZERO, rs.getBigDecimal(6)));
                    }
                }
            }
            // Deductions on cleared receipts, write-offs and old amounts without a receipt
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT a.*, i.invoice_number, r.receipt_no, COALESCE(r.cleared_date, DATE(a.allocated_at)) AS d" +
                    " FROM hospital_allocations a JOIN hospital_invoices i ON i.id = a.invoice_id" +
                    " LEFT JOIN hospital_receipts r ON r.id = a.receipt_id" +
                    " WHERE i.customer_id = ? AND (a.receipt_id IS NULL OR r.status = 'CLEARED')")) {
                ps.setLong(1, customerId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        LocalDate d = rs.getDate("d").toLocalDate();
                        String inv = "Inv " + rs.getString("invoice_number");
                        String rno = rs.getString("receipt_no");
                        String cert = rs.getString("tax_certificate");
                        addIf(all, d, "TAX", inv, "Income tax withheld" + (cert != null ? ", cert " + cert : "")
                                + (rno != null ? " (" + rno + ")" : ""), rs.getBigDecimal("wht_income"));
                        addIf(all, d, "TAX", inv, "Sales tax withheld" + (rno != null ? " (" + rno + ")" : ""), rs.getBigDecimal("wht_sales"));
                        addIf(all, d, "PENALTY", inv, "Penalty deducted" + (rno != null ? " (" + rno + ")" : ""), rs.getBigDecimal("penalty"));
                        addIf(all, d, "WRITE_OFF", inv, nz(rs.getString("note")), rs.getBigDecimal("written_off"));
                        if (rno == null) addIf(all, d, "RECEIPT", inv, nz(rs.getString("note")), rs.getBigDecimal("amount"));
                    }
                }
            }
            // Bounced cheques, for the record
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT receipt_no, received_date, cheque_no, bank, amount, return_memo FROM hospital_receipts" +
                    " WHERE customer_id = ? AND status = 'BOUNCED'")) {
                ps.setLong(1, customerId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) all.add(new HospitalStatementLine(rs.getDate(2).toLocalDate(), "BOUNCE", rs.getString(1),
                            "Cheque " + rs.getString(3) + " " + nz(rs.getString(4)) + " Rs " + String.format("%,.2f", rs.getBigDecimal(5))
                            + " returned unpaid (memo " + nz(rs.getString(6)) + ") — not counted", BigDecimal.ZERO, BigDecimal.ZERO));
                }
            }
        }
        all.sort(Comparator.comparing(HospitalStatementLine::getDate)
                .thenComparing(l -> "INVOICE".equals(l.getType()) ? 0 : 1));

        BigDecimal opening = BigDecimal.ZERO;
        List<HospitalStatementLine> out = new ArrayList<>();
        for (HospitalStatementLine l : all) if (l.getDate().isBefore(from)) opening = opening.add(l.getDebit()).subtract(l.getCredit());
        HospitalStatementLine open = new HospitalStatementLine(from, "OPENING", "", "Opening balance", BigDecimal.ZERO, BigDecimal.ZERO);
        open.setBalance(opening);
        out.add(open);
        BigDecimal bal = opening;
        for (HospitalStatementLine l : all) {
            if (l.getDate().isBefore(from) || l.getDate().isAfter(to)) continue;
            bal = bal.add(l.getDebit()).subtract(l.getCredit());
            l.setBalance(bal);
            out.add(l);
        }
        HospitalStatementLine close = new HospitalStatementLine(to, "CLOSING", "", "Closing balance", BigDecimal.ZERO, BigDecimal.ZERO);
        close.setBalance(bal);
        out.add(close);
        return out;
    }

    private static void addIf(List<HospitalStatementLine> l, LocalDate d, String type, String ref, String desc, BigDecimal credit) {
        if (credit != null && credit.signum() != 0) l.add(new HospitalStatementLine(d, type, ref, desc, BigDecimal.ZERO, credit));
    }

    private static void fillHeader(HospitalAgeingRow r, ResultSet rs) throws SQLException {
        if (r.getCustomerName() != null) return;
        r.setCustomerId(rs.getLong("customer_id"));
        r.setCustomerName(rs.getString("name"));
        r.setBranchCode(rs.getString("branch_code"));
        r.setHospitalType(rs.getString("hospital_type"));
        r.setCreditDays(rs.getInt("credit_days"));
        r.setOnAccount(rs.getBigDecimal("on_account"));
        Date lb = rs.getDate("last_bounce_date");
        if (lb != null) r.setLastBounceDate(lb.toLocalDate());
    }

    private static String label(String mode) {
        return switch (mode) {
            case "CHEQUE" -> "Cheque";
            case "PAY_ORDER" -> "Pay order";
            case "BANK_TRANSFER" -> "Bank transfer";
            case "CASH" -> "Cash";
            default -> "Payment";
        };
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private static LocalDate today() {
        String tz = System.getenv("STORE_TIMEZONE");
        try { return LocalDate.now(tz == null || tz.isBlank() ? ZoneId.systemDefault() : ZoneId.of(tz)); }
        catch (Exception e) { return LocalDate.now(); }
    }
}
