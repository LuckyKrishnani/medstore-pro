package com.medstore.dao;

import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.stock.StockLedger;
import com.medstore.model.BatchRules;
import com.medstore.model.MedicineBatch;
import com.medstore.model.SaleReturn;
import com.medstore.model.SaleReturnItem;
import com.medstore.model.ReturnableBill;
import com.medstore.model.SaleUnits;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class SaleReturnDAO {

    private static final String SQL_FIND_ALL =
        "SELECT * FROM sale_returns WHERE (@view_branch IS NULL OR branch_code = @view_branch) ORDER BY return_date DESC LIMIT 200";

    private static final String SQL_FIND_BY_ID =
        "SELECT * FROM sale_returns WHERE id = ? AND (@view_branch IS NULL OR branch_code = @view_branch)";

    private static final String SQL_FIND_ITEMS =
        "SELECT * FROM sale_return_items WHERE return_id = ? ORDER BY id";

    private static final String SQL_SEARCH =
        "SELECT * FROM sale_returns " +
        "WHERE (return_number LIKE ? OR original_invoice LIKE ? OR customer_name LIKE ?) AND (@view_branch IS NULL OR branch_code = @view_branch) " +
        "ORDER BY return_date DESC LIMIT 100";

    public List<SaleReturn> findAll() throws SQLException {
        List<SaleReturn> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_FIND_ALL)) {
            while (rs.next()) list.add(mapHeader(rs));
        }
        return list;
    }

    public Optional<SaleReturn> findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            SaleReturn ret = null;
            try (PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_ID)) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) ret = mapHeader(rs);
                }
            }
            if (ret != null) {
                try (PreparedStatement ps = c.prepareStatement(SQL_FIND_ITEMS)) {
                    ps.setLong(1, ret.getId());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) ret.getItems().add(mapItem(rs));
                    }
                }
            }
            return Optional.ofNullable(ret);
        }
    }

    public List<SaleReturn> search(String term) throws SQLException {
        String q = "%" + term + "%";
        List<SaleReturn> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_SEARCH)) {
            ps.setString(1, q); ps.setString(2, q); ps.setString(3, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(mapHeader(rs));
            }
        }
        return list;
    }

    // ── Return policy ─────────────────────────────────────────────────────────

    /**
     * The bill the customer brought back, checked against the return policy: it exists in
     * this branch, is not cancelled and is inside the return period (setting return.days;
     * day 0 = the bill date). Lists each line with what can still be returned.
     */
    public ReturnableBill billForReturn(String invoice) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            return loadReturnable(c, invoice, false);
        }
    }

    private ReturnableBill loadReturnable(Connection c, String invoice, boolean lock) throws SQLException {
        String inv = invoice == null ? "" : invoice.trim();
        if (inv.isEmpty()) throw new IllegalArgumentException("Scan or enter the bill number. Medicines are returned only with their bill.");
        ReturnableBill rb = new ReturnableBill();
        String status;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, invoice_number, bill_date, customer_id, customer_name, payment_method, status, total_amount " +
                "FROM bills WHERE invoice_number = ? AND branch_code = ?" + (lock ? " FOR UPDATE" : ""))) {
            ps.setString(1, inv);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("Bill " + inv + " was not found in this branch. "
                            + "Medicines are returned only with a bill from this branch.");
                }
                rb.setBillId(rs.getLong("id"));
                rb.setInvoiceNumber(rs.getString("invoice_number"));
                Timestamp bd = rs.getTimestamp("bill_date");
                rb.setBillDate(bd == null ? LocalDateTime.now() : bd.toLocalDateTime());
                rb.setCustomerId(rs.getLong("customer_id"));
                rb.setCustomerName(rs.getString("customer_name"));
                rb.setPaymentMethod(rs.getString("payment_method"));
                status = rs.getString("status");
            }
        }
        if ("CANCELLED".equalsIgnoreCase(status)) {
            throw new IllegalArgumentException("Bill " + inv + " is cancelled; nothing on it can be returned.");
        }
        int days = SettingsDAO.returnDays(c);
        long old = java.time.temporal.ChronoUnit.DAYS.between(rb.getBillDate().toLocalDate(), java.time.LocalDate.now());
        rb.setReturnDays(days);
        rb.setDaysOld(old);
        if (old > days) {
            throw new IllegalArgumentException("Return period of " + days + " days has ended (bill dated "
                    + rb.getBillDate().toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd-MMM-yyyy")) + ").");
        }

        // Share of the bill's rounded total paid for each line (discounts and rounding included)
        BigDecimal lineSum = BigDecimal.ZERO, billTotal;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(SUM(line_total),0), (SELECT total_amount FROM bills WHERE id = ?) FROM bill_items WHERE bill_id = ?")) {
            ps.setLong(1, rb.getBillId());
            ps.setLong(2, rb.getBillId());
            try (ResultSet rs = ps.executeQuery()) { rs.next(); lineSum = rs.getBigDecimal(1); billTotal = rs.getBigDecimal(2); }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT bi.id, bi.medicine_id, bi.medicine_name, bi.quantity, bi.line_total, bi.sale_unit, bi.batch_number, " +
                " (SELECT COALESCE(SUM(r.quantity),0) FROM sale_return_items r JOIN sale_returns sr ON sr.id = r.return_id " +
                "   WHERE r.bill_item_id = bi.id AND sr.status <> 'CANCELLED') AS returned " +
                "FROM bill_items bi WHERE bi.bill_id = ? ORDER BY bi.id")) {
            ps.setLong(1, rb.getBillId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ReturnableBill.Line l = new ReturnableBill.Line();
                    l.setBillItemId(rs.getLong("id"));
                    l.setMedicineId(rs.getLong("medicine_id"));
                    l.setMedicineName(rs.getString("medicine_name"));
                    l.setSoldQty(rs.getBigDecimal("quantity"));
                    l.setSaleUnit(rs.getString("sale_unit"));
                    l.setBatchNumber(rs.getString("batch_number"));
                    l.setReturnedQty(rs.getBigDecimal("returned"));
                    BigDecimal lt = rs.getBigDecimal("line_total");
                    l.setPaidTotal(lineSum != null && lineSum.signum() > 0 && billTotal != null
                            ? lt.multiply(billTotal).divide(lineSum, 2, java.math.RoundingMode.HALF_UP) : lt);
                    rb.getLines().add(l);
                }
            }
        }
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT batch_id, batch_number, expiry_date, quantity FROM bill_item_batches WHERE bill_item_id = ? ORDER BY id")) {
            for (ReturnableBill.Line l : rb.getLines()) {
                ps.setLong(1, l.getBillItemId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        MedicineBatch b = new MedicineBatch();
                        b.setId(rs.getLong(1));
                        b.setMedicineId(l.getMedicineId());
                        b.setBatchNumber(rs.getString(2));
                        java.sql.Date d = rs.getDate(3);
                        if (d != null) b.setExpiryDate(d.toLocalDate());
                        b.setQuantity(rs.getBigDecimal(4));   // packs taken from this batch
                        l.getBatches().add(b);
                    }
                }
            }
        }
        return rb;
    }

    /** Refund already given for a bill line. */
    private static BigDecimal refundedSoFar(Connection c, long billItemId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(SUM(r.total_amount),0) FROM sale_return_items r JOIN sale_returns sr ON sr.id = r.return_id " +
                "WHERE r.bill_item_id = ? AND sr.status <> 'CANCELLED'")) {
            ps.setLong(1, billItemId);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getBigDecimal(1); }
        }
    }

    /**
     * Saves a return under the return policy. Everything is checked here, whatever the PC sends:
     * the bill (exists, this branch, not cancelled, inside return.days), each line (from that bill,
     * whole units, not more than sold minus already returned, condition check passed), the refund
     * (worked out from what was paid on the bill) and the batch the stock goes back into.
     */
    public long save(SaleReturn ret) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                ReturnableBill rb = loadReturnable(c, ret.getOriginalInvoice(), true);
                if (ret.getItems() == null || ret.getItems().isEmpty()) {
                    throw new IllegalArgumentException("Add at least one line to return.");
                }
                String rNum = generateReturnNumber(c);
                ret.setReturnNumber(rNum);
                ret.setOriginalInvoice(rb.getInvoiceNumber());
                ret.setBillId(rb.getBillId());
                ret.setBillDate(rb.getBillDate());
                ret.setCustomerId(rb.getCustomerId());
                ret.setCustomerName(rb.getCustomerName());
                ret.setReturnDate(LocalDateTime.now());
                ret.setBranchCode(BranchFilter.writeBranch());   // from the login token
                ret.setCreatedBy(SessionManager.getCurrentUser().getUserId());

                java.util.Map<Long, ReturnableBill.Line> byId = new java.util.HashMap<>();
                for (ReturnableBill.Line l : rb.getLines()) byId.put(l.getBillItemId(), l);
                java.util.Map<Long, BigDecimal> inThisReturn = new java.util.HashMap<>();
                BigDecimal total = BigDecimal.ZERO;
                for (SaleReturnItem item : ret.getItems()) {
                    ReturnableBill.Line l = item.getBillItemId() == null ? null : byId.get(item.getBillItemId());
                    String what = "\"" + (l != null ? l.getMedicineName() : item.getMedicineName()) + "\" ";
                    if (l == null || l.getMedicineId() != item.getMedicineId()) {
                        throw new IllegalArgumentException(what + "is not a line of bill " + rb.getInvoiceNumber() + ". Return not saved.");
                    }
                    item.setSaleUnit(l.getSaleUnit());
                    item.setMedicineName(l.getMedicineName());
                    if (!SaleUnits.isWholePositive(item.getQuantity())) {
                        throw new IllegalArgumentException(what + "can only be returned in whole "
                                + (SaleUnits.STRIP.equals(l.getSaleUnit()) ? "strips" : "packs") + ". Return not saved.");
                    }
                    if (!item.isConditionOk()) {
                        throw new IllegalArgumentException(what + "did not pass the condition check (not cut, not opened, "
                                + "not damaged, batch and expiry readable, not expired). It cannot be returned. Return not saved.");
                    }
                    BigDecimal already = inThisReturn.getOrDefault(l.getBillItemId(), BigDecimal.ZERO);
                    BigDecimal left = l.getReturnable().subtract(already);
                    if (item.getQuantity().compareTo(left) > 0) {
                        throw new IllegalArgumentException(what + "sold " + SaleUnits.quantityText(l.getSoldQty(), l.getSaleUnit())
                                + " on this bill, " + SaleUnits.quantityText(l.getReturnedQty().add(already), l.getSaleUnit())
                                + " already returned; only " + SaleUnits.quantityText(left, l.getSaleUnit())
                                + " can come back. Return not saved.");
                    }
                    inThisReturn.put(l.getBillItemId(), already.add(item.getQuantity()));

                    // Refund = what the customer paid for these units (the last units take the rest exactly)
                    BigDecimal refund = item.getQuantity().compareTo(l.getReturnable()) == 0 && already.signum() == 0
                            ? l.getPaidTotal().subtract(refundedSoFar(c, l.getBillItemId()))
                            : l.getPaidTotal().multiply(item.getQuantity()).divide(l.getSoldQty(), 2, java.math.RoundingMode.HALF_UP);
                    if (refund.signum() < 0) refund = BigDecimal.ZERO;
                    item.setTotalAmount(refund.setScale(2, java.math.RoundingMode.HALF_UP));
                    item.setSalePrice(refund.divide(item.getQuantity(), 2, java.math.RoundingMode.HALF_UP));
                    total = total.add(item.getTotalAmount());
                }
                ret.setTotalAmount(total);

                long rid = insertHeader(c, ret);
                ret.setId(rid);

                for (SaleReturnItem item : ret.getItems()) {
                    item.setReturnId(rid);
                    item.setBatchId(restock(c, rb, byId.get(item.getBillItemId()), item, rNum));
                    insertItem(c, item);
                }
                AuditDAO.log(c, "SALE_RETURN", "BILL", ret.getOriginalInvoice(),
                        "return " + rNum,
                        "refund " + (ret.getTotalAmount() == null ? "0" : ret.getTotalAmount().toPlainString())
                                + " (" + ret.getRefundMethod() + ")",
                        ret.getReason());

                if ("CASH".equals(ret.getRefundMethod()) &&
                        ret.getTotalAmount() != null && ret.getTotalAmount().compareTo(BigDecimal.ZERO) > 0) {
                    insertCashFlow(c, ret);
                }

                c.commit();
                return rid;
            } catch (Exception ex) {
                c.rollback();
                throw ex;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /**
     * Puts a returned line back into the batch the bill took it from: the line's only batch, or the
     * batch printed on the pack when it came from several. Lines from before batch tracking use the
     * old rules (batch on the bill, else the expiry on the pack).
     */
    private Long restock(Connection c, ReturnableBill rb, ReturnableBill.Line l, SaleReturnItem item, String returnNo)
            throws SQLException {
        List<MedicineBatch> batches = l.getBatches();
        if (batches.isEmpty()) return returnToStock(c, rb.getInvoiceNumber(), item, returnNo);
        String what = "\"" + l.getMedicineName() + "\" ";
        MedicineBatch target = null;
        if (batches.size() == 1) {
            target = batches.get(0);
        } else if (item.getBatchId() != null) {
            for (MedicineBatch b : batches) if (b.getId() == item.getBatchId()) target = b;
        }
        if (target == null) {
            StringBuilder names = new StringBuilder();
            for (MedicineBatch b : batches) {
                if (names.length() > 0) names.append(", ");
                names.append(b.getBatchNumber()).append(" (exp ").append(BatchRules.formatMonthYear(b.getExpiryDate())).append(')');
            }
            throw new IllegalArgumentException(what + "was sold on bill " + rb.getInvoiceNumber() + " from several batches: "
                    + names + ". Choose the batch printed on the returned pack. Return not saved.");
        }
        // Packs per sale unit as sold on this bill (not today's strips-per-pack, which may have changed)
        BigDecimal soldPacks = BigDecimal.ZERO;
        for (MedicineBatch b : batches) soldPacks = soldPacks.add(b.getQuantity());
        BigDecimal packs = soldPacks.multiply(item.getQuantity()).divide(l.getSoldQty(), 4, java.math.RoundingMode.HALF_UP);
        try {
            StockLedger.putBack(c, l.getMedicineId(), target.getId(), packs, StockLedger.SALE_RETURN, returnNo);
        } catch (StockLedger.StockException e) {
            throw new IllegalArgumentException(what + e.getMessage() + ". Return not saved.");
        }
        return target.getId();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private long insertHeader(Connection c, SaleReturn r) throws SQLException {
        String sql = "INSERT INTO sale_returns (return_number,return_date,original_invoice," +
                     "customer_id,customer_name,total_amount,refund_method,reason,status," +
                     "branch_code,created_by,bill_id,bill_date) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, r.getReturnNumber());
            ps.setTimestamp(2, Timestamp.valueOf(r.getReturnDate() != null ? r.getReturnDate() : LocalDateTime.now()));
            ps.setString(3, r.getOriginalInvoice());
            if (r.getCustomerId() > 0) ps.setLong(4, r.getCustomerId());
            else ps.setNull(4, Types.BIGINT);
            ps.setString(5, r.getCustomerName());
            ps.setBigDecimal(6, r.getTotalAmount() != null ? r.getTotalAmount() : BigDecimal.ZERO);
            ps.setString(7, r.getRefundMethod() != null ? r.getRefundMethod() : "CASH");
            ps.setString(8, r.getReason());
            ps.setString(9, r.getStatus() != null ? r.getStatus() : "COMPLETED");
            ps.setString(10, r.getBranchCode());
            ps.setString(11, r.getCreatedBy());
            if (r.getBillId() > 0) ps.setLong(12, r.getBillId()); else ps.setNull(12, Types.BIGINT);
            ps.setTimestamp(13, r.getBillDate() == null ? null : Timestamp.valueOf(r.getBillDate()));
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) return gk.getLong(1);
            }
        }
        throw new SQLException("Failed to insert sale return header");
    }

    private void insertItem(Connection c, SaleReturnItem item) throws SQLException {
        String sql = "INSERT INTO sale_return_items (return_id,medicine_id,medicine_name," +
                     "quantity,sale_price,total_amount,batch_id,bill_item_id,sale_unit,condition_ok,condition_notes) VALUES (?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, item.getReturnId());
            ps.setLong(2, item.getMedicineId());
            ps.setString(3, item.getMedicineName());
            ps.setBigDecimal(4, item.getQuantity());
            ps.setBigDecimal(5, item.getSalePrice());
            ps.setBigDecimal(6, item.getTotalAmount());
            if (item.getBatchId() != null) ps.setLong(7, item.getBatchId()); else ps.setNull(7, Types.BIGINT);
            if (item.getBillItemId() != null) ps.setLong(8, item.getBillItemId()); else ps.setNull(8, Types.BIGINT);
            ps.setString(9, item.getSaleUnit());
            ps.setBoolean(10, item.isConditionOk());
            String notes = item.getConditionNotes();
            ps.setString(11, notes == null ? null : notes.length() > 200 ? notes.substring(0, 200) : notes);
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) item.setId(gk.getLong(1));
            }
        }
    }

    /**
     * Puts returned goods back into the batch they were sold from. Never guesses:
     * <ol>
     *   <li>the batch chosen on the return line;</li>
     *   <li>else the bill's only batch of this medicine;</li>
     *   <li>a bill that sold it from several batches needs the batch chosen;</li>
     *   <li>a bill with no batch record (older bills) needs the expiry printed on the pack:
     *       the batch with that expiry month, or a new batch with that expiry.</li>
     * </ol>
     * @return the batch the stock went into
     */
    private Long returnToStock(Connection c, String invoice, SaleReturnItem item, String returnNo) throws SQLException {
        String what = "\"" + item.getMedicineName() + "\" ";
        try {
            if (item.getBatchId() != null && item.getBatchId() > 0) {
                StockLedger.BatchInfo b = StockLedger.batch(c, item.getBatchId());
                if (b == null || b.medicineId() != item.getMedicineId()) {
                    throw new IllegalArgumentException(what + "the chosen batch does not belong to this medicine. Return not saved.");
                }
                StockLedger.putBack(c, item.getMedicineId(), b.id(), item.getQuantity(), StockLedger.SALE_RETURN, returnNo);
                return b.id();
            }
            java.util.LinkedHashSet<Long> sold = new java.util.LinkedHashSet<>();
            if (invoice != null && !invoice.isBlank()) {
                for (StockLedger.Movement m : StockLedger.movements(c, StockLedger.SALE, invoice.trim())) {
                    if (m.medicineId() == item.getMedicineId() && m.batchId() != null) sold.add(m.batchId());
                }
            }
            if (sold.size() == 1) {
                long id = sold.iterator().next();
                StockLedger.putBack(c, item.getMedicineId(), id, item.getQuantity(), StockLedger.SALE_RETURN, returnNo);
                return id;
            }
            if (sold.size() > 1) {
                StringBuilder names = new StringBuilder();
                for (Long id : sold) {
                    StockLedger.BatchInfo b = StockLedger.batch(c, id);
                    if (b == null) continue;
                    if (names.length() > 0) names.append(", ");
                    names.append(b.batchNumber()).append(" (exp ").append(BatchRules.formatMonthYear(b.expiry())).append(')');
                }
                throw new IllegalArgumentException(what + "was sold on bill " + invoice + " from several batches: "
                        + names + ". Choose the batch printed on the returned pack. Return not saved.");
            }
            // No batch record for this sale (bill from before batch tracking, or no bill)
            if (item.getExpiryDate() == null) {
                throw new IllegalArgumentException(what + "has no batch record on this bill. Enter the batch or the "
                        + "expiry printed on the returned pack. Return not saved.");
            }
            java.time.LocalDate exp = BatchRules.monthEnd(item.getExpiryDate());
            Long target = null;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM medicine_batches WHERE medicine_id = ? AND branch_code = ? " +
                    "AND YEAR(expiry_date) = ? AND MONTH(expiry_date) = ? ORDER BY quantity DESC, id LIMIT 1")) {
                ps.setLong(1, item.getMedicineId());
                ps.setString(2, BranchFilter.writeBranch());
                ps.setInt(3, exp.getYear());
                ps.setInt(4, exp.getMonthValue());
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) target = rs.getLong(1); }
            }
            if (target != null) {
                StockLedger.putBack(c, item.getMedicineId(), target, item.getQuantity(), StockLedger.SALE_RETURN, returnNo);
                return target;
            }
            return StockLedger.put(c, item.getMedicineId(), item.getQuantity(), "", exp, null, null,
                    StockLedger.SALE_RETURN, returnNo);
        } catch (StockLedger.StockException e) {
            throw new IllegalArgumentException(what + e.getMessage() + ". Return not saved.");
        }
    }

    /**
     * The batches a bill sold a medicine from (number, expiry, quantity), so the return screen
     * can ask which one is coming back. Empty for bills from before batch tracking.
     */
    public List<MedicineBatch> soldBatches(String invoice, long medicineId) throws SQLException {
        List<MedicineBatch> out = new ArrayList<>();
        if (invoice == null || invoice.isBlank()) return out;
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT b.id, b.batch_number, b.expiry_date, -SUM(s.qty_change) AS sold " +
                     "FROM stock_movements s JOIN medicine_batches b ON b.id = s.batch_id " +
                     "WHERE s.movement_type = 'SALE' AND s.ref_no = ? AND s.medicine_id = ? AND s.branch_code = ? " +
                     "GROUP BY b.id, b.batch_number, b.expiry_date ORDER BY b.expiry_date")) {
            ps.setString(1, invoice.trim());
            ps.setLong(2, medicineId);
            ps.setString(3, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    MedicineBatch b = new MedicineBatch();
                    b.setId(rs.getLong(1));
                    b.setMedicineId(medicineId);
                    b.setBatchNumber(rs.getString(2));
                    java.sql.Date d = rs.getDate(3);
                    if (d != null) b.setExpiryDate(d.toLocalDate());
                    b.setQuantity(rs.getBigDecimal(4));
                    out.add(b);
                }
            }
        }
        return out;
    }

    private void insertCashFlow(Connection c, SaleReturn r) throws SQLException {
        String sql = "INSERT INTO cash_flow (entry_date,entry_type,reference_number,description," +
                     "debit_amount,branch_code,user_id) VALUES (?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now()));
            ps.setString(2, "REFUND");
            ps.setString(3, r.getReturnNumber());
            ps.setString(4, "Sale return - " + (r.getCustomerName() != null ? r.getCustomerName() : "Walk-in"));
            ps.setBigDecimal(5, r.getTotalAmount());
            ps.setString(6, r.getBranchCode());
            ps.setString(7, r.getCreatedBy());
            ps.executeUpdate();
        }
    }

    private String generateReturnNumber(Connection c) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                 "SELECT COALESCE(MAX(CAST(SUBSTRING(return_number,5) AS UNSIGNED)),0)+1 " +
                 "FROM sale_returns WHERE return_number LIKE 'RET-%'")) {
            int next = rs.next() ? rs.getInt(1) : 1;
            return String.format("RET-%06d", next);
        }
    }

    private SaleReturn mapHeader(ResultSet rs) throws SQLException {
        SaleReturn r = new SaleReturn();
        r.setId(rs.getLong("id"));
        r.setReturnNumber(rs.getString("return_number"));
        Timestamp rd = rs.getTimestamp("return_date");
        if (rd != null) r.setReturnDate(rd.toLocalDateTime());
        r.setOriginalInvoice(rs.getString("original_invoice"));
        r.setCustomerId(rs.getLong("customer_id"));
        r.setCustomerName(rs.getString("customer_name"));
        r.setTotalAmount(rs.getBigDecimal("total_amount"));
        r.setRefundMethod(rs.getString("refund_method"));
        r.setReason(rs.getString("reason"));
        r.setStatus(rs.getString("status"));
        r.setBranchCode(rs.getString("branch_code"));
        r.setCreatedBy(rs.getString("created_by"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) r.setCreatedAt(ca.toLocalDateTime());
        return r;
    }

    private SaleReturnItem mapItem(ResultSet rs) throws SQLException {
        SaleReturnItem i = new SaleReturnItem();
        i.setId(rs.getLong("id"));
        i.setReturnId(rs.getLong("return_id"));
        i.setMedicineId(rs.getLong("medicine_id"));
        i.setMedicineName(rs.getString("medicine_name"));
        i.setQuantity(rs.getBigDecimal("quantity"));
        i.setSalePrice(rs.getBigDecimal("sale_price"));
        i.setTotalAmount(rs.getBigDecimal("total_amount"));
        long bid = rs.getLong("batch_id");
        if (!rs.wasNull()) i.setBatchId(bid);
        try {
            long bi = rs.getLong("bill_item_id");
            if (!rs.wasNull()) i.setBillItemId(bi);
            i.setSaleUnit(rs.getString("sale_unit"));
            i.setConditionOk(rs.getBoolean("condition_ok"));
            i.setConditionNotes(rs.getString("condition_notes"));
        } catch (SQLException ignored) { }
        return i;
    }
}
