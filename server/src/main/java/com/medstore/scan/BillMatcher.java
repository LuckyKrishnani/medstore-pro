package com.medstore.scan;

import com.medstore.dao.PurchaseDAO;
import com.medstore.model.BatchRules;
import com.medstore.model.BillDraft;
import com.medstore.model.BillDraft.Choice;
import com.medstore.model.BillDraft.Line;
import com.medstore.model.BillNames;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Matches a read bill to the branch's records and fills in the facts the checks need.
 *
 * Distributor: NTN, then phone, then name. Never created here.
 * Medicine, in order: the name this distributor printed before (remembered alias), the item code /
 * barcode on the bill, then name + strength + pack (with the company as a check). A line is
 * MATCHED only with one clear winner; close calls are CHECK (shown, never picked); the rest NEW.
 */
public final class BillMatcher {

    /** At or above: a clear name match (if nothing else is close). */
    static final double SURE = 0.86;
    /** At or above: worth showing as a candidate. */
    static final double CANDIDATE = 0.55;
    /** A winner must lead the next candidate by this much. */
    static final double LEAD = 0.08;
    /**
     * Tie-breakers between equally good names (the same medicine entered twice): the record with stock,
     * and the one whose company agrees with the bill. Both together just make the lead.
     */
    static final double IN_USE = 0.05;
    static final double SAME_COMPANY = 0.03;

    private final Connection c;
    private final String branch;
    private List<Med> meds;

    record Med(long id, String name, String company, String barcode, int packSize, int stripsPerPack,
               BigDecimal mrp, BigDecimal salePrice, BigDecimal stock, BillNames.Parsed parsed) {}

    public BillMatcher(Connection c, String branch) {
        this.c = c;
        this.branch = branch;
    }

    // ── distributor ──────────────────────────────────────────────────────────

    public void matchDistributor(BillDraft d) throws SQLException {
        d.supplierChoices = new ArrayList<>();
        record Sup(long id, String name, String company, String phone, String ntn) {}
        List<Sup> all = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, name, company_name, phone, ntn FROM suppliers WHERE is_active = TRUE");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) all.add(new Sup(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)));
        }
        String ntn = digits(d.distributorNtn);
        if (ntn.length() >= 5) {
            for (Sup s : all) if (ntn.equals(digits(s.ntn()))) { pickSupplier(d, s.id(), s.name(), "NTN"); return; }
        }
        String phone = lastDigits(d.distributorPhone, 10);
        if (phone.length() >= 7) {
            List<Sup> hits = all.stream().filter(s -> phone.equals(lastDigits(s.phone(), 10))).toList();
            if (hits.size() == 1) { pickSupplier(d, hits.get(0).id(), hits.get(0).name(), "PHONE"); return; }
        }
        String bill = companyKey(d.distributorName);
        List<Choice> scored = new ArrayList<>();
        for (Sup s : all) {
            double sc = Math.max(BillNames.dice(bill, companyKey(s.name())), BillNames.dice(bill, companyKey(s.company())));
            if (!bill.isEmpty() && sc >= 0.5) scored.add(new Choice(s.id(), s.name(), s.phone(), sc));
        }
        scored.sort(Comparator.comparingDouble((Choice x) -> -x.score));
        d.supplierChoices = new ArrayList<>(scored.subList(0, Math.min(5, scored.size())));
        if (!scored.isEmpty() && scored.get(0).score >= 0.9
                && (scored.size() == 1 || scored.get(0).score - scored.get(1).score >= LEAD)) {
            pickSupplier(d, scored.get(0).id, scored.get(0).name, "NAME");
        } else {
            d.supplierId = 0;
            d.supplierName = null;
            d.distributorMatch = scored.isEmpty() ? BillDraft.NEW : BillDraft.CHECK;
        }
    }

    private static void pickSupplier(BillDraft d, long id, String name, String by) {
        d.supplierId = id;
        d.supplierName = name;
        d.distributorMatch = BillDraft.MATCHED;
        d.distributorMatchedBy = by;
    }

    // ── medicines ────────────────────────────────────────────────────────────

    /** Matches every line that has no medicine chosen yet. */
    public void matchLines(BillDraft d) throws SQLException {
        for (Line l : d.lines) {
            if (l.medicineId > 0) continue;
            matchLine(l, d.supplierId);
        }
    }

    void matchLine(Line l, long supplierId) throws SQLException {
        l.candidates = new ArrayList<>();
        // 1. remembered alias for this distributor
        if (supplierId > 0 && l.nameOnBill != null) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT a.medicine_id FROM supplier_item_alias a JOIN medicines m ON m.id = a.medicine_id " +
                    "WHERE a.branch_code = ? AND a.supplier_id = ? AND a.name_on_bill = ? AND m.is_active = TRUE AND m.branch_code = ?")) {
                ps.setString(1, branch);
                ps.setLong(2, supplierId);
                ps.setString(3, aliasKey(l.nameOnBill));
                ps.setString(4, branch);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { choose(l, med(rs.getLong(1)), "ALIAS"); return; }
                }
            }
        }
        // 1b. distributor not known (no name on the bill): the same printed name settled on any distributor's
        // bill, when every one of them pointed at the same medicine. Known, but new to this name: only what was
        // remembered before a distributor was chosen (supplier 0)
        if (l.nameOnBill != null && !aliasKey(l.nameOnBill).isEmpty()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT DISTINCT a.medicine_id FROM supplier_item_alias a JOIN medicines m ON m.id = a.medicine_id " +
                    "WHERE a.branch_code = ? AND a.name_on_bill = ? AND m.is_active = TRUE AND m.branch_code = ?" +
                    (supplierId > 0 ? " AND a.supplier_id = 0" : "") + " LIMIT 2")) {
                ps.setString(1, branch);
                ps.setString(2, aliasKey(l.nameOnBill));
                ps.setString(3, branch);
                List<Long> ids = new ArrayList<>();
                try (ResultSet rs = ps.executeQuery()) { while (rs.next()) ids.add(rs.getLong(1)); }
                if (ids.size() == 1) { choose(l, med(ids.get(0)), "ALIAS"); return; }
            }
        }
        // 2. barcode / item code printed on the bill
        if (l.itemCode != null && l.itemCode.replaceAll("\\s", "").length() >= 6) {
            String code = l.itemCode.replaceAll("\\s", "");
            for (Med m : meds()) {
                if (m.barcode() != null && code.equalsIgnoreCase(m.barcode().trim())) { choose(l, m, "BARCODE"); return; }
            }
        }
        // 3. name + strength + pack, company as a check
        BillNames.Parsed bill = BillNames.parse(l.nameOnBill);
        int billPack = BillNames.packUnits(l.pack);
        // x = {medicine, name score, rank}: the rank adds small tie-breakers for catalogues that hold the same
        // medicine twice: the record in use (has stock) and the one whose company agrees with the bill
        List<Object[]> scored = new ArrayList<>();
        for (Med m : meds()) {
            double s = BillNames.score(bill, billPack, m.parsed(), m.packSize());
            if (s <= 0) continue;
            s *= BillNames.companyFactor(l.company, m.company());
            if (s < 0.35) continue;
            double rank = s;
            if (m.stock() != null && m.stock().signum() > 0) rank += IN_USE;
            if (l.company != null && !l.company.isBlank() && m.company() != null && !m.company().isBlank()
                    && BillNames.companyAgrees(l.company, m.company())) rank += SAME_COMPANY;
            scored.add(new Object[]{m, s, rank});
        }
        scored.sort(Comparator.comparingDouble((Object[] x) -> -(double) x[2]));
        for (int i = 0; i < Math.min(5, scored.size()); i++) {
            Med m = (Med) scored.get(i)[0];
            l.candidates.add(new Choice(m.id(), m.name(), detail(m), round((double) scored.get(i)[1])));
        }
        double best = scored.isEmpty() ? 0 : (double) scored.get(0)[1];
        double second = scored.size() > 1 ? (double) scored.get(1)[2] : 0;
        double bestRank = scored.isEmpty() ? 0 : (double) scored.get(0)[2];
        // the bill prints no strength but close candidates differ in strength: a person must choose
        boolean strengthUnknown = false;
        if (bill.strengths.isEmpty()) {
            java.util.Set<java.util.Set<String>> seen = new java.util.HashSet<>();
            for (Object[] x : scored) if ((double) x[1] >= CANDIDATE) seen.add(((Med) x[0]).parsed().strengths);
            strengthUnknown = seen.size() > 1;
        }
        if (best >= SURE && bestRank - second >= LEAD && !strengthUnknown) {
            choose(l, (Med) scored.get(0)[0], "NAME");
        } else if (best >= CANDIDATE) {
            l.match = BillDraft.CHECK;
            l.candidates.removeIf(ch -> ch.score < CANDIDATE);
        } else {
            l.match = BillDraft.NEW;
            prefillNew(l, bill, billPack);
        }
    }

    private void choose(Line l, Med m, String by) {
        if (m == null) { l.match = BillDraft.NEW; return; }
        l.match = BillDraft.MATCHED;
        l.matchedBy = by;
        describe(l, m);
    }

    private static void describe(Line l, Med m) {
        l.medicineId = m.id();
        l.medicineName = m.name();
        l.medicineCompany = m.company();
        l.packSize = m.packSize();
        l.stripsPerPack = m.stripsPerPack();
    }

    /** The new-medicine form starts from what the bill says. */
    private static void prefillNew(Line l, BillNames.Parsed bill, int billPack) {
        if (l.newName == null) l.newName = l.nameOnBill == null ? null : l.nameOnBill.trim().toUpperCase();
        if (l.newCompany == null) l.newCompany = l.company;
        if (l.newPackSize <= 0) l.newPackSize = billPack > 0 ? billPack : (bill.pack > 0 ? bill.pack : 1);
        if (l.newStripsPerPack <= 0) l.newStripsPerPack = 1;
    }

    // ── facts for the checks ─────────────────────────────────────────────────

    /**
     * Fills what the checks compare against: an earlier purchase of this invoice, the medicine's
     * last purchase price, the same batch already on the shelf with another expiry; and the
     * chosen medicine's name, company and pack.
     */
    public void facts(BillDraft d) throws SQLException {
        d.duplicateOf = PurchaseDAO.duplicatePurchase(c, d.supplierId, d.invoiceNo, 0);
        if (d.supplierId > 0 && (d.supplierName == null || d.supplierName.isBlank())) {
            try (PreparedStatement ps = c.prepareStatement("SELECT name FROM suppliers WHERE id = ?")) {
                ps.setLong(1, d.supplierId);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) d.supplierName = rs.getString(1); }
            }
        }
        for (Line l : d.lines) {
            l.lastPrice = null;
            l.lastPurchaseNo = null;
            l.stockBatchExpiry = null;
            if (l.medicineId <= 0) {
                if (BillDraft.NEW.equals(l.match)) prefillNew(l, BillNames.parse(l.nameOnBill), BillNames.packUnits(l.pack));
                continue;
            }
            Med m = med(l.medicineId);
            if (m == null) {   // not this branch's medicine, or switched off
                l.medicineId = 0;
                l.medicineName = null;
                l.match = l.candidates == null || l.candidates.isEmpty() ? BillDraft.NEW : BillDraft.CHECK;
                continue;
            }
            describe(l, m);
            boolean fromOldRecord = l.mrpFromRecord && !l.isConfirmed(BillDraft.Field.MRP);
            if (fromOldRecord && l.salePrice != null && l.salePrice.equals(l.mrp)) l.salePrice = null;
            if ((l.mrp == null || l.mrp.signum() <= 0 || fromOldRecord) && m.mrp() != null && m.mrp().signum() > 0) {
                l.mrp = m.mrp();                                   // not printed: the MRP on record
                l.mrpFromRecord = true;
            }
            if (l.salePrice == null || l.salePrice.signum() <= 0) l.salePrice = l.mrp;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT pi.purchase_price, p.purchase_number FROM purchase_items pi JOIN purchases p ON p.id = pi.purchase_id " +
                    "WHERE pi.medicine_id = ? AND pi.purchase_price > 0 ORDER BY p.purchase_date DESC, pi.id DESC LIMIT 1")) {
                ps.setLong(1, l.medicineId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { l.lastPrice = rs.getBigDecimal(1); l.lastPurchaseNo = rs.getString(2); }
                }
            }
            String batch = BatchRules.normaliseBatchNo(l.batch);
            if (!batch.isEmpty() && l.expiry != null) {
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT expiry_date FROM medicine_batches WHERE medicine_id = ? AND batch_number = ? " +
                        "AND quantity > 0 AND expiry_date IS NOT NULL AND expiry_date <> ? ORDER BY id LIMIT 1")) {
                    ps.setLong(1, l.medicineId);
                    ps.setString(2, batch);
                    ps.setDate(3, Date.valueOf(BatchRules.monthEnd(l.expiry)));
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) l.stockBatchExpiry = rs.getDate(1).toLocalDate();
                    }
                }
            }
        }
        for (Line l : d.lines) {
            if (l.medicineId <= 0 && (l.salePrice == null || l.salePrice.signum() <= 0)) l.salePrice = l.mrp;
        }
    }

    // ── learning ─────────────────────────────────────────────────────────────

    /** Remembers what this distributor printed for each medicine the person settled on. */
    public void remember(BillDraft d) throws SQLException {
        if (d.supplierId <= 0) return;
        rememberNames(d.supplierId, d.lines);
    }

    /** Remembers one line's printed name; supplier 0 while the distributor is not chosen yet. */
    public void rememberName(long supplierId, Line l) throws SQLException {
        rememberNames(Math.max(0, supplierId), List.of(l));
    }

    private void rememberNames(long supplierId, List<Line> lines) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO supplier_item_alias (branch_code, supplier_id, name_on_bill, medicine_id, times_used) " +
                "VALUES (?, ?, ?, ?, 1) ON DUPLICATE KEY UPDATE " +
                "times_used = IF(medicine_id = VALUES(medicine_id), times_used + 1, 1), medicine_id = VALUES(medicine_id)")) {
            for (Line l : lines) {
                String key = aliasKey(l.nameOnBill);
                if (key.isEmpty() || l.medicineId <= 0) continue;
                ps.setString(1, branch);
                ps.setLong(2, supplierId);
                ps.setString(3, key);
                ps.setLong(4, l.medicineId);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** "Panadol  500mg TAB." and "PANADOL 500MG TAB" are the same printed name. */
    public static String aliasKey(String nameOnBill) {
        String k = BillNames.normalise(nameOnBill);
        return k.length() > 255 ? k.substring(0, 255) : k;
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private List<Med> meds() throws SQLException {
        if (meds != null) return meds;
        meds = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, name, manufacturer, barcode, pack_size, strips_per_pack, mrp, sale_price, stock_quantity " +
                "FROM medicines WHERE branch_code = ? AND is_active = TRUE")) {
            ps.setString(1, branch);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(2);
                    meds.add(new Med(rs.getLong(1), name, rs.getString(3), rs.getString(4), rs.getInt(5), rs.getInt(6),
                            rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), BillNames.parse(name)));
                }
            }
        }
        return meds;
    }

    private final Map<Long, Med> byId = new HashMap<>();

    private Med med(long id) throws SQLException {
        if (byId.isEmpty()) for (Med m : meds()) byId.put(m.id(), m);
        return byId.get(id);
    }

    private static String detail(Med m) {
        StringBuilder sb = new StringBuilder();
        if (m.company() != null && !m.company().isBlank()) sb.append(m.company().trim());
        if (m.packSize() > 1) sb.append(sb.length() > 0 ? " · " : "").append("pack ").append(m.packSize());
        if (m.stock() != null && m.stock().signum() > 0) {
            sb.append(sb.length() > 0 ? " · " : "").append("stock ").append(m.stock().stripTrailingZeros().toPlainString());
        }
        return sb.toString();
    }

    private static String digits(String s) { return s == null ? "" : s.replaceAll("\\D", ""); }

    private static String lastDigits(String s, int n) {
        String d = digits(s);
        return d.length() > n ? d.substring(d.length() - n) : d;
    }

    private static String companyKey(String s) {
        if (s == null) return "";
        return s.toUpperCase().replaceAll("\\b(PVT|PRIVATE|LTD|LIMITED|M/S|MS|AND|&|CO|COMPANY|THE)\\b", " ")
                .replaceAll("[^A-Z0-9]", "");
    }

    private static double round(double v) { return Math.round(v * 100) / 100.0; }
}
