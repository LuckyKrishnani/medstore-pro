package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.Quotation;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Quick quotations (design of 18-Dec-2026, "Quotation format").
 * Reads follow the branch view; saving and deleting only in the own branch.
 */
public class QuotationDAO {

    private static final String HEADER =
        "SELECT q.*, u.full_name AS created_by_name, " +
        "(SELECT COUNT(*) FROM quotation_items i WHERE i.quotation_id=q.id) AS item_count " +
        "FROM quotations q LEFT JOIN users u ON u.user_id=q.created_by ";

    /** The number the next save will get (not reserved). */
    public String nextNumber(LocalDate date) throws SQLException {
        String branch = BranchFilter.writeBranch();
        int year = (date != null ? date : today()).getYear();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT last_no FROM quotation_counters WHERE branch_code=? AND year=?")) {
            ps.setString(1, branch);
            ps.setInt(2, year);
            try (ResultSet rs = ps.executeQuery()) {
                return Quotation.number(branch, year, (rs.next() ? rs.getLong(1) : 0) + 1);
            }
        }
    }

    /** Saved quotations, newest first; {@code q} matches number, hospital or reference (blank = all). */
    public List<Quotation> search(String q) throws SQLException {
        String like = "%" + (q == null ? "" : q.trim()) + "%";
        List<Quotation> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(HEADER +
                 "WHERE (q.quotation_no LIKE ? OR IFNULL(q.customer_name,'') LIKE ? OR IFNULL(q.reference,'') LIKE ?)" +
                 BranchFilter.view("q.branch_code") + " ORDER BY q.quotation_date DESC, q.id DESC LIMIT 500")) {
            ps.setString(1, like); ps.setString(2, like); ps.setString(3, like);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(header(rs));
            }
        }
        return list;
    }

    /** Customer names used on earlier quotations (for the To box, together with hospital customers). */
    public List<String> recentCustomers() throws SQLException {
        List<String> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT customer_name FROM quotations WHERE customer_name IS NOT NULL AND customer_name<>''" +
                 BranchFilter.view("branch_code") + " GROUP BY customer_name ORDER BY MAX(id) DESC LIMIT 200");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) list.add(rs.getString(1));
        }
        return list;
    }

    public Quotation findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            Quotation q;
            try (PreparedStatement ps = c.prepareStatement(HEADER + "WHERE q.id=?" + BranchFilter.view("q.branch_code"))) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    q = header(rs);
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                     "SELECT line_no, medicine_name, price, pak_size FROM quotation_items WHERE quotation_id=? ORDER BY line_no, id")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Quotation.Item it = new Quotation.Item(rs.getString(2), rs.getString(4), rs.getBigDecimal(3));
                        it.lineNo = rs.getInt(1);
                        q.items.add(it);
                    }
                }
            }
            q.itemCount = q.items.size();
            return q;
        }
    }

    /**
     * Saves a new quotation (id 0: gets the next number of its year) or replaces an existing one of
     * the own branch. Returns the saved quotation as stored.
     */
    public Quotation save(Quotation q) throws SQLException {
        validate(q);
        String branch = BranchFilter.writeBranch();
        String user = SessionManager.getCurrentUser() != null ? SessionManager.getCurrentUser().getUserId() : null;
        q.renumber();
        long id;
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                if (q.id <= 0) {
                    String no = takeNumber(c, branch, q.quotationDate.getYear());
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO quotations (quotation_no,branch_code,quotation_date,valid_days,customer_name,reference,created_by) " +
                            "VALUES (?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                        ps.setString(1, no);
                        ps.setString(2, branch);
                        setCommon(ps, 3, q);
                        ps.setString(7, user);
                        ps.executeUpdate();
                        try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); id = gk.getLong(1); }
                    }
                    AuditDAO.log(c, "QUOTATION_CREATE", "QUOTATION", no, null, null,
                        q.items.size() + " items" + (blank(q.customerName) ? "" : " for " + q.customerName.trim()));
                } else {
                    id = q.id;
                    String no;
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT quotation_no FROM quotations WHERE id=? AND branch_code=? FOR UPDATE")) {
                        ps.setLong(1, id);
                        ps.setString(2, branch);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next()) throw new IllegalArgumentException("That quotation belongs to another branch or was deleted.");
                            no = rs.getString(1);
                        }
                    }
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE quotations SET quotation_date=?,valid_days=?,customer_name=?,reference=? WHERE id=?")) {
                        setCommon(ps, 1, q);
                        ps.setLong(5, id);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = c.prepareStatement("DELETE FROM quotation_items WHERE quotation_id=?")) {
                        ps.setLong(1, id);
                        ps.executeUpdate();
                    }
                    AuditDAO.log(c, "QUOTATION_EDIT", "QUOTATION", no, null, null, q.items.size() + " items");
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO quotation_items (quotation_id,line_no,medicine_name,pak_size,price) VALUES (?,?,?,?,?)")) {
                    for (Quotation.Item it : q.items) {
                        ps.setLong(1, id);
                        ps.setInt(2, it.lineNo);
                        ps.setString(3, it.medicineName);
                        ps.setString(4, it.pakSize);
                        ps.setBigDecimal(5, it.price);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
        return findById(id);
    }

    /** Deletes a quotation of the own branch. Its number is not given out again. */
    public void delete(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            String no = null;
            try (PreparedStatement ps = c.prepareStatement("SELECT quotation_no FROM quotations WHERE id=? AND branch_code=?")) {
                ps.setLong(1, id);
                ps.setString(2, BranchFilter.writeBranch());
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) no = rs.getString(1); }
            }
            if (no == null) throw new IllegalArgumentException("That quotation belongs to another branch or was already deleted.");
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM quotations WHERE id=?")) {
                ps.setLong(1, id);
                ps.executeUpdate();
            }
            AuditDAO.log(c, "QUOTATION_DELETE", "QUOTATION", no, null, null, null);
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** Takes the next number of the branch and year inside the caller's transaction. */
    private static String takeNumber(Connection c, String branch, int year) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO quotation_counters (branch_code, year, last_no) VALUES (?,?,1) " +
                "ON DUPLICATE KEY UPDATE last_no = last_no + 1")) {
            ps.setString(1, branch);
            ps.setInt(2, year);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT last_no FROM quotation_counters WHERE branch_code=? AND year=?")) {
            ps.setString(1, branch);
            ps.setInt(2, year);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return Quotation.number(branch, year, rs.getLong(1));
            }
        }
    }

    static void validate(Quotation q) {
        if (q == null) throw new IllegalArgumentException("Nothing to save.");
        if (q.quotationDate == null) q.quotationDate = today();
        if (q.validDays < 1 || q.validDays > 365) throw new IllegalArgumentException("Valid for must be between 1 and 365 days.");
        if (q.items == null || q.items.isEmpty()) throw new IllegalArgumentException("Add at least one medicine before saving.");
        if (q.items.size() > 1000) throw new IllegalArgumentException("A quotation can have at most 1000 lines.");
        for (int i = 0; i < q.items.size(); i++) {
            Quotation.Item it = q.items.get(i);
            if (it == null || blank(it.medicineName))
                throw new IllegalArgumentException("Line " + (i + 1) + " has no medicine name.");
            if (it.medicineName.trim().length() > 200)
                throw new IllegalArgumentException("Line " + (i + 1) + ": the medicine name is longer than 200 letters.");
            it.medicineName = Quotation.titleCase(it.medicineName);
            it.pakSize = cut(it.pakSize, 40);
            if (it.price == null || it.price.signum() <= 0 || it.price.compareTo(new BigDecimal("9999999999")) > 0)
                throw new IllegalArgumentException("Line " + (i + 1) + " (" + it.medicineName.trim() + ") needs a price above 0.");
        }
        q.customerName = cut(q.customerName, 150);
        q.reference = cut(q.reference, 100);
    }

    private static void setCommon(PreparedStatement ps, int i, Quotation q) throws SQLException {
        ps.setDate(i, Date.valueOf(q.quotationDate));
        ps.setInt(i + 1, q.validDays);
        ps.setString(i + 2, q.customerName);
        ps.setString(i + 3, q.reference);
    }

    private static Quotation header(ResultSet rs) throws SQLException {
        Quotation q = new Quotation();
        q.id = rs.getLong("id");
        q.quotationNo = rs.getString("quotation_no");
        q.branchCode = rs.getString("branch_code");
        q.quotationDate = rs.getDate("quotation_date").toLocalDate();
        q.validDays = rs.getInt("valid_days");
        q.customerName = rs.getString("customer_name");
        q.reference = rs.getString("reference");
        q.createdBy = rs.getString("created_by");
        q.createdByName = rs.getString("created_by_name");
        Timestamp t = rs.getTimestamp("created_at");
        q.createdAt = t == null ? null : t.toLocalDateTime();
        q.itemCount = rs.getInt("item_count");
        return q;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }

    private static String cut(String s, int max) {
        if (blank(s)) return null;
        s = s.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    static LocalDate today() {
        String tz = System.getenv("STORE_TIMEZONE");
        try { return LocalDate.now(tz == null || tz.isBlank() ? ZoneId.systemDefault() : ZoneId.of(tz)); }
        catch (Exception e) { return LocalDate.now(); }
    }
}
