package com.medstore.service;

import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.dao.AuditDAO;
import com.medstore.dao.BillDAO;
import com.medstore.dao.CashFlowDAO;
import com.medstore.dao.ControlledDrugDAO;
import com.medstore.dao.CustomerDAO;
import com.medstore.dao.SettingsDAO;
import com.medstore.model.*;
import com.medstore.stock.BatchAllocator;
import com.medstore.stock.StockLedger;
import com.medstore.util.Approvals;
import com.medstore.util.SessionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Core billing engine. Each operation runs in ONE database transaction; any error
 * rolls everything back — no partial bills, no phantom stock changes.
 *
 * Stock: every sale takes from batches first-expiry-first-out and never from an
 * expired batch or below zero ({@link StockLedger}). Cancelling or editing a bill
 * puts the stock back into the exact batches it came from.
 *
 * Control: voids, bill edits and line discounts above the limit need a manager
 * (an admin, or a manager PIN on the request) and are written to the audit log.
 * Controlled medicines need patient and prescriber details, kept in the register.
 */
public class BillingService {

    private static final Logger log = LoggerFactory.getLogger(BillingService.class);

    private final BillDAO              billDAO        = new BillDAO();
    private final CashFlowDAO          cashFlowDAO    = new CashFlowDAO();
    private final CustomerDAO          customerDAO    = new CustomerDAO();
    private final InvoiceNumberService invoiceService = new InvoiceNumberService();

    // ── Create ────────────────────────────────────────────────────────────────

    /** Bill without controlled medicines. */
    public Bill createBill(List<BillItem> items, Long customerId, String customerName,
                           BigDecimal amountPaid, String paymentMethod, String notes) throws BillingException {
        return createBill(items, customerId, customerName, amountPaid, paymentMethod, notes, null);
    }

    /**
     * @param items        line items (medicineId, qty, unitPrice, discountPercent, taxPercent, loose, packSize)
     * @param customerId   linked customer (may be null)
     * @param customerName walk-in name (may be null)
     * @param amountPaid   tendered amount
     * @param paymentMethod CASH | CARD | CREDIT | UPI
     * @param controlled   patient/prescriber details; required when any item is a controlled medicine
     */
    public Bill createBill(List<BillItem> items, Long customerId, String customerName,
                           BigDecimal amountPaid, String paymentMethod, String notes,
                           ControlledSaleInfo controlled) throws BillingException {
        if (items == null || items.isEmpty()) throw new BillingException("Bill must have at least one item.");
        for (BillItem item : items) item.recalculate();
        String invoiceNo = invoiceService.generate();

        Connection conn = null;
        try {
            conn = DatabaseConfig.getConnection();
            conn.setAutoCommit(false);

            DiscountCheck dc = checkDiscounts(conn, items);

            // Stock first: each line is priced from the batch it is sold from (and split per price)
            Sold sold = sellItems(conn, invoiceNo, items, controlled);
            items = sold.lines();
            Totals t = totals(items);
            if (amountPaid == null) amountPaid = t.total;
            BigDecimal change = checkPaid(t.total, amountPaid, paymentMethod);
            Bill bill = newBill(invoiceNo, LocalDateTime.now(), items, t, customerId, customerName,
                                amountPaid, change, paymentMethod, notes);

            long billId = billDAO.insertBill(conn, bill);
            billDAO.insertItems(conn, billId, items);
            insertItemBatches(conn, sold);

            cashFlowDAO.insert(conn, new CashFlowEntry("SALE", invoiceNo, "Sale to " + bill.getCustomerName(),
                    t.total, BigDecimal.ZERO, bill.getBranchCode(), bill.getSalesmanUserId()));
            addCredit(conn, paymentMethod, customerId, t.total, amountPaid, 1);
            if (dc.overLimit) {
                AuditDAO.log(conn, "DISCOUNT_OVER_LIMIT", "BILL", invoiceNo,
                        "limit " + plain(dc.limit) + "%", "given " + plain(dc.max) + "%",
                        "Bill total " + plain(t.total));
            }

            conn.commit();
            log.info("Bill created: {} | Total: {} | Payment: {}", invoiceNo, t.total, paymentMethod);
            return bill;
        } catch (BillingException be) {
            rollback(conn); throw be;
        } catch (SQLException se) {
            rollback(conn);
            log.error("DB error while creating bill {}", invoiceNo, se);
            throw new BillingException("Database error: " + se.getMessage(), se);
        } catch (RuntimeException re) {
            rollback(conn); throw re;
        } finally {
            restore(conn);
        }
    }

    // ── Edit ──────────────────────────────────────────────────────────────────

    /** Edit without controlled medicines on the new bill. */
    public Bill editBill(String originalInvoiceNumber, List<BillItem> newItems, Long customerId,
                         String customerName, BigDecimal amountPaid, String paymentMethod,
                         String notes) throws BillingException {
        return editBill(originalInvoiceNumber, newItems, customerId, customerName, amountPaid,
                        paymentMethod, notes, null);
    }

    /**
     * Replaces a COMPLETED bill with a new one (manager approval required):
     * puts the original's stock back into its batches, reverses its cash and credit,
     * marks it EDITED, then saves the new bill like {@link #createBill}.
     */
    public Bill editBill(String originalInvoiceNumber, List<BillItem> newItems, Long customerId,
                         String customerName, BigDecimal amountPaid, String paymentMethod,
                         String notes, ControlledSaleInfo controlled) throws BillingException {
        if (newItems == null || newItems.isEmpty()) throw new BillingException("Edited bill must have at least one item.");
        Approvals.require(com.medstore.model.Permission.BILLING_EDIT, "Editing bill " + originalInvoiceNumber);

        for (BillItem item : newItems) item.recalculate();

        String newInvoiceNo = invoiceService.generate();
        User currentUser = SessionManager.getCurrentUser();

        Connection conn = null;
        try {
            conn = DatabaseConfig.getConnection();
            conn.setAutoCommit(false);

            Bill original = billDAO.findByInvoice(conn, originalInvoiceNumber)
                .orElseThrow(() -> new BillingException("Bill not found: " + originalInvoiceNumber));
            if (!"COMPLETED".equals(original.getStatus())) {
                throw new BillingException("Bill " + originalInvoiceNumber +
                    " cannot be edited (current status: " + original.getStatus() + ").");
            }
            DiscountCheck dc = checkDiscounts(conn, newItems);

            // Undo the original. Units the customer already returned are back in stock (and any
            // cash refund already left the drawer), so only what is still out is undone.
            Returns rets = returnsOf(conn, original);
            if (rets.numbers().isEmpty()) restock(conn, original, StockLedger.SALE_EDIT_REVERSE);
            else restockNetOfReturns(conn, original, rets.numbers(), StockLedger.SALE_EDIT_REVERSE);
            addCredit(conn, original.getPaymentMethod(), original.getCustomerId(),
                      original.getTotalAmount(), original.getAmountPaid(), -1);
            ControlledDrugDAO.markInvoice(conn, originalInvoiceNumber, "EDITED");
            try (java.sql.PreparedStatement ps = conn.prepareStatement(
                    "UPDATE bills SET status='EDITED', notes=? WHERE invoice_number=?")) {
                ps.setString(1, "Edited → " + newInvoiceNo);
                ps.setString(2, originalInvoiceNumber);
                ps.executeUpdate();
            }
            cashFlowDAO.insert(conn, new CashFlowEntry("EDIT_REVERSAL", originalInvoiceNumber,
                    "Edit reversal of " + originalInvoiceNumber
                            + (rets.numbers().isEmpty() ? "" : " (after returns " + String.join(", ", rets.numbers()) + ")"),
                    BigDecimal.ZERO, original.getTotalAmount().subtract(rets.cashRefunded()).max(BigDecimal.ZERO),
                    original.getBranchCode(), currentUser != null ? currentUser.getUserId() : "ADMIN"));

            // Save the replacement (stock first, so lines carry their batch prices)
            Sold sold = sellItems(conn, newInvoiceNo, newItems, controlled);
            newItems = sold.lines();
            Totals t = totals(newItems);
            if (amountPaid == null) amountPaid = t.total;
            BigDecimal change = checkPaid(t.total, amountPaid, paymentMethod);
            Bill newBill = newBill(newInvoiceNo, LocalDateTime.now(), newItems, t, customerId, customerName,
                    amountPaid, change, paymentMethod,
                    "Edited from: " + originalInvoiceNumber + (notes != null && !notes.isBlank() ? " | " + notes : ""));
            long newBillId = billDAO.insertBill(conn, newBill);
            billDAO.insertItems(conn, newBillId, newItems);
            insertItemBatches(conn, sold);
            cashFlowDAO.insert(conn, new CashFlowEntry("SALE", newInvoiceNo, "Edited sale to " + newBill.getCustomerName(),
                    t.total, BigDecimal.ZERO, newBill.getBranchCode(), newBill.getSalesmanUserId()));
            addCredit(conn, paymentMethod, customerId, t.total, amountPaid, 1);

            AuditDAO.log(conn, "BILL_EDIT", "BILL", originalInvoiceNumber,
                    describe(original.getInvoiceNumber(), original.getTotalAmount(), original.getItems()),
                    describe(newInvoiceNo, t.total, newItems), notes);
            if (dc.overLimit) {
                AuditDAO.log(conn, "DISCOUNT_OVER_LIMIT", "BILL", newInvoiceNo,
                        "limit " + plain(dc.limit) + "%", "given " + plain(dc.max) + "%",
                        "Bill total " + plain(t.total));
            }

            conn.commit();
            log.info("Bill edited: {} → {} | Total: {}", originalInvoiceNumber, newInvoiceNo, t.total);
            return newBill;
        } catch (BillingException be) {
            rollback(conn); throw be;
        } catch (SQLException se) {
            rollback(conn);
            log.error("DB error while editing bill {}", originalInvoiceNumber, se);
            throw new BillingException("Database error: " + se.getMessage(), se);
        } catch (RuntimeException re) {
            rollback(conn); throw re;
        } finally {
            restore(conn);
        }
    }

    // ── Cancel (void) ─────────────────────────────────────────────────────────

    /** Voids a COMPLETED bill (manager approval required): stock back, cash refund, credit reversed. */
    public void cancelBill(String invoiceNumber) throws BillingException, SQLException {
        Approvals.require(com.medstore.model.Permission.BILLING_EDIT, "Cancelling bill " + invoiceNumber);
        Connection conn = null;
        try {
            conn = DatabaseConfig.getConnection();
            conn.setAutoCommit(false);

            Bill bill = billDAO.findByInvoice(conn, invoiceNumber)
                .orElseThrow(() -> new BillingException("Bill not found: " + invoiceNumber));
            if (!"COMPLETED".equals(bill.getStatus())) {
                throw new BillingException("Bill " + invoiceNumber + " is already " + bill.getStatus());
            }
            try (java.sql.PreparedStatement ps = conn.prepareStatement(
                    "UPDATE bills SET status='CANCELLED' WHERE invoice_number=? AND status='COMPLETED'")) {
                ps.setString(1, invoiceNumber);
                ps.executeUpdate();
            }
            Returns rets = returnsOf(conn, bill);
            if (rets.numbers().isEmpty()) restock(conn, bill, StockLedger.SALE_CANCEL);
            else restockNetOfReturns(conn, bill, rets.numbers(), StockLedger.SALE_CANCEL);
            addCredit(conn, bill.getPaymentMethod(), bill.getCustomerId(),
                      bill.getTotalAmount(), bill.getAmountPaid(), -1);
            ControlledDrugDAO.markInvoice(conn, invoiceNumber, "CANCELLED");
            cashFlowDAO.insert(conn, new CashFlowEntry("REFUND", invoiceNumber, "Refund/Cancel for " + invoiceNumber,
                    BigDecimal.ZERO, bill.getTotalAmount().subtract(rets.cashRefunded()).max(BigDecimal.ZERO), bill.getBranchCode(),
                    SessionManager.getCurrentUser() != null ? SessionManager.getCurrentUser().getUserId() : "ADMIN"));
            AuditDAO.log(conn, "BILL_CANCEL", "BILL", invoiceNumber,
                    describe(invoiceNumber, bill.getTotalAmount(), bill.getItems()), "CANCELLED", null);

            conn.commit();
            log.info("Bill cancelled: {}", invoiceNumber);
        } catch (BillingException be) {
            rollback(conn); throw be;
        } catch (SQLException se) {
            rollback(conn);
            throw new BillingException("DB error cancelling bill: " + se.getMessage(), se);
        } catch (RuntimeException re) {
            rollback(conn); throw re;
        } finally {
            restore(conn);
        }
    }

    // ── Stock ─────────────────────────────────────────────────────────────────

    /** Part of a bill line taken from one batch: quantity in packs and in the line's own unit. */
    record Portion(long batchId, String batchNumber, LocalDate expiry, BigDecimal packs, BigDecimal saleQty,
                   BigDecimal unitPrice) {}

    /** The bill's final lines (split per batch price) and the batch portions behind each line. */
    record Sold(List<BillItem> lines, Map<BillItem, List<Portion>> portions) {}

    /**
     * Takes each line from its batches and prices it from them:
     * <ul>
     *   <li>a line with a batchId (the cashier's pick) comes only from that batch;</li>
     *   <li>otherwise first-expiry-first-out over batches that are not expired;</li>
     *   <li>each batch is charged its own selling price (unless the cashier typed a price);
     *       a line over batches with different prices becomes one line per price;</li>
     *   <li>no batch may be sold above its MRP.</li>
     * </ul>
     * Also writes the controlled-drug register lines.
     */
    private Sold sellItems(Connection conn, String invoiceNo, List<BillItem> items,
                           ControlledSaleInfo controlled) throws SQLException, BillingException {
        Set<Long> controlledIds = ControlledDrugDAO.controlledIds(conn,
                items.stream().map(BillItem::getMedicineId).collect(Collectors.toSet()));
        List<BillItem> lines = new ArrayList<>();
        Map<BillItem, List<Portion>> portions = new IdentityHashMap<>();
        for (BillItem item : items) {
            if (controlledIds.contains(item.getMedicineId())) {
                ControlledDrugDAO.validate(controlled, item.getMedicineName());
                Approvals.require(com.medstore.model.Permission.CONTROLLED_DISPENSE,
                        "Selling the controlled medicine \"" + item.getMedicineName() + "\"");
            }
            // Whole strips or packs only; strips per pack comes from the medicine, never from the PC
            StockLedger.Units units = StockLedger.units(conn, item.getMedicineId());
            item.setLoose(item.isStrip());
            item.setPackSize(units.perPack());
            List<BatchAllocator.Allocation> allocs;
            try {
                if (item.getBatchId() != null && item.getBatchId() > 0) {
                    allocs = List.of(StockLedger.takeUnitsFromBatch(conn, item.getMedicineId(), item.getBatchId(),
                            item.getQuantity(), item.getSaleUnit(), false, StockLedger.SALE, invoiceNo));
                } else {
                    allocs = StockLedger.takeUnits(conn, item.getMedicineId(), item.getQuantity(), item.getSaleUnit(),
                            BatchAllocator.Mode.SALE, StockLedger.SALE, invoiceNo);
                }
            } catch (StockLedger.StockException e) {
                throw new BillingException("\"" + item.getMedicineName() + "\" " + e.getMessage() + ". Bill not saved.");
            }
            List<BigDecimal> saleQty = splitQuantity(item, allocs);
            List<Portion> parts = new ArrayList<>();
            for (int i = 0; i < allocs.size(); i++) {
                BatchAllocator.Allocation a = allocs.get(i);
                StockLedger.BatchInfo b = StockLedger.batch(conn, a.batchId());
                BigDecimal price = batchPrice(item, b == null ? null : b.salePrice(),
                        b == null ? null : SaleUnits.stripPrice(b.salePrice(), b.stripPrice(), b.mrp(), units.perPack()));
                BigDecimal mrp = b == null ? null : b.mrp();
                if (aboveMrp(item, price, mrp)) {
                    throw new BillingException("\"" + item.getMedicineName() + "\" batch " + label(a.batchNumber())
                            + ": price " + plain(price) + " is above its MRP " + plain(mrp)
                            + (item.isStrip() ? " (strip MRP = pack MRP / " + item.getPackSize() + " strips)" : "")
                            + ". Bill not saved.");
                }
                parts.add(new Portion(a.batchId(), a.batchNumber(), a.expiry(), a.quantity(), saleQty.get(i), price));
            }
            for (Map.Entry<BillItem, List<Portion>> e : priceLines(item, parts).entrySet()) {
                BillItem line = e.getKey();
                lines.add(line);
                portions.put(line, e.getValue());
                if (controlledIds.contains(line.getMedicineId())) {
                    ControlledDrugDAO.insert(conn, invoiceNo, line.getMedicineId(), line.getMedicineName(),
                            line.getBatchNumber(), line.getQuantity(), controlled);
                }
            }
        }
        return new Sold(lines, portions);
    }

    /** Records which batch (number, expiry, quantity, price) each saved bill line came from. */
    private static void insertItemBatches(Connection conn, Sold sold) throws SQLException {
        try (java.sql.PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO bill_item_batches (bill_item_id, batch_id, batch_number, expiry_date, quantity, unit_price) " +
                "VALUES (?,?,?,?,?,?)")) {
            for (BillItem line : sold.lines()) {
                for (Portion p : sold.portions().getOrDefault(line, List.of())) {
                    ps.setLong(1, line.getId());
                    ps.setLong(2, p.batchId());
                    ps.setString(3, p.batchNumber());
                    ps.setDate(4, p.expiry() == null ? null : java.sql.Date.valueOf(p.expiry()));
                    ps.setBigDecimal(5, p.packs());
                    ps.setBigDecimal(6, p.unitPrice());
                    ps.addBatch();
                }
            }
            ps.executeBatch();
        }
    }

    /** The price charged for a batch: the cashier's typed price, else the batch's own pack or strip price, else the line's. */
    static BigDecimal batchPrice(BillItem item, BigDecimal batchSale, BigDecimal batchStrip) {
        if (item.isManualPrice() && item.getUnitPrice() != null) return item.getUnitPrice();
        BigDecimal own = item.isStrip() ? batchStrip : batchSale;
        return own != null && own.signum() > 0 ? own : item.getUnitPrice();
    }

    /** True if the price is above the batch MRP (a strip is checked against pack MRP / strips per pack). */
    static boolean aboveMrp(BillItem item, BigDecimal price, BigDecimal mrp) {
        if (mrp == null || mrp.signum() <= 0 || price == null) return false;
        BigDecimal limit = item.isStrip() ? SaleUnits.stripMrp(mrp, item.getPackSize()) : mrp;
        return BatchRules.aboveMrp(price, limit);
    }

    /**
     * The line's quantity (strips or packs) split over its allocations (which are in packs);
     * the last share takes the remainder so the parts always add up exactly.
     */
    static List<BigDecimal> splitQuantity(BillItem item, List<BatchAllocator.Allocation> allocs) {
        List<BigDecimal> out = new ArrayList<>();
        boolean loose = item.isStrip() && item.getPackSize() > 1;
        BigDecimal left = item.getQuantity();
        for (int i = 0; i < allocs.size(); i++) {
            if (i == allocs.size() - 1) { out.add(left); break; }
            BigDecimal q = loose
                    ? allocs.get(i).quantity().multiply(BigDecimal.valueOf(item.getPackSize()))
                          .setScale(0, RoundingMode.HALF_UP)
                    : allocs.get(i).quantity().setScale(0, RoundingMode.HALF_UP);
            q = q.min(left);
            out.add(q);
            left = left.subtract(q);
        }
        return out;
    }

    /**
     * One bill line per distinct price (in batch order). A line keeps a batchId and expiry
     * when it comes from one batch; its batch text lists every batch it came from.
     */
    static Map<BillItem, List<Portion>> priceLines(BillItem item, List<Portion> parts) {
        Map<BigDecimal, List<Portion>> byPrice = new LinkedHashMap<>();
        for (Portion p : parts) {
            BigDecimal key = p.unitPrice() == null ? null : p.unitPrice().stripTrailingZeros();
            byPrice.computeIfAbsent(key, k -> new ArrayList<>()).add(p);
        }
        Map<BillItem, List<Portion>> out = new LinkedHashMap<>();
        for (List<Portion> group : byPrice.values()) {
            BillItem line = copyOf(item);
            BigDecimal qty = BigDecimal.ZERO;
            LocalDate expiry = null;
            java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
            for (Portion p : group) {
                qty = qty.add(p.saleQty());
                if (p.expiry() != null && (expiry == null || p.expiry().isBefore(expiry))) expiry = p.expiry();
                names.add(label(p.batchNumber()));
            }
            String text = String.join("+", names);
            line.setQuantity(qty);
            line.setUnitPrice(group.get(0).unitPrice());
            line.setBatchNumber(text.length() > 50 ? text.substring(0, 50) : text);
            line.setBatchId(group.size() == 1 ? group.get(0).batchId() : null);
            line.setExpiryDate(expiry);
            line.recalculate();
            out.put(line, group);
        }
        return out;
    }

    private static BillItem copyOf(BillItem s) {
        BillItem c = new BillItem();
        c.setMedicineId(s.getMedicineId());
        c.setMedicineName(s.getMedicineName());
        c.setBarcode(s.getBarcode());
        c.setDiscountPercent(s.getDiscountPercent());
        c.setTaxPercent(s.getTaxPercent());
        c.setSaleUnit(s.getSaleUnit());
        c.setLoose(s.isLoose());
        c.setPackSize(s.getPackSize());
        c.setManualPrice(s.isManualPrice());
        return c;
    }

    private static String label(String batchNumber) {
        return batchNumber == null || batchNumber.isBlank() ? "-" : batchNumber;
    }

    /** Puts a bill's stock back into the batches it came from. */
    private void restock(Connection conn, Bill bill, String movementType) throws SQLException, BillingException {
        try {
            if (StockLedger.reverse(conn, StockLedger.SALE, bill.getInvoiceNumber(), movementType)) return;
            // Bill made before batch tracking: return each line to its batch (best match)
            for (BillItem item : bill.getItems()) {
                StockLedger.putLegacy(conn, item.getMedicineId(), packsOf(item), item.getBatchNumber(),
                        movementType, bill.getInvoiceNumber());
            }
        } catch (StockLedger.StockException e) {
            throw new BillingException("Cannot restock bill " + bill.getInvoiceNumber() + ": " + e.getMessage());
        }
    }

    /** Sale returns made against a bill: their numbers and the cash already refunded. */
    record Returns(List<String> numbers, BigDecimal cashRefunded) {}

    private static Returns returnsOf(Connection conn, Bill bill) throws SQLException {
        List<String> nos = new ArrayList<>();
        BigDecimal cash = BigDecimal.ZERO;
        try (java.sql.PreparedStatement ps = conn.prepareStatement(
                "SELECT return_number, total_amount, refund_method FROM sale_returns " +
                "WHERE (bill_id = ? OR original_invoice = ?) AND status <> 'CANCELLED' ORDER BY id")) {
            ps.setLong(1, bill.getId());
            ps.setString(2, bill.getInvoiceNumber());
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    nos.add(rs.getString(1));
                    if ("CASH".equals(rs.getString(3)) && rs.getBigDecimal(2) != null) cash = cash.add(rs.getBigDecimal(2));
                }
            }
        }
        return new Returns(nos, cash);
    }

    /** Puts back what a bill took from each batch, less what its returns already put back. */
    private void restockNetOfReturns(Connection conn, Bill bill, List<String> returnNos, String movementType)
            throws SQLException, BillingException {
        String inv = bill.getInvoiceNumber();
        List<StockLedger.Movement> sold = StockLedger.movements(conn, StockLedger.SALE, inv);
        if (sold.isEmpty()) {
            throw new BillingException("Bill " + inv + " was made before batch tracking and has returns, so it cannot be "
                    + "revised. Make a new bill for the extra medicines.");
        }
        Map<String, BigDecimal> back = new java.util.HashMap<>();
        for (String rn : returnNos) {
            for (StockLedger.Movement m : StockLedger.movements(conn, StockLedger.SALE_RETURN, rn)) {
                if (m.qtyChange().signum() > 0) back.merge(m.medicineId() + ":" + m.batchId(), m.qtyChange(), BigDecimal::add);
            }
        }
        try {
            for (StockLedger.Movement m : sold) {
                if (m.qtyChange().signum() >= 0) continue;
                String key = m.medicineId() + ":" + m.batchId();
                BigDecimal qty = m.qtyChange().negate();
                BigDecimal already = back.getOrDefault(key, BigDecimal.ZERO).min(qty);
                back.put(key, back.getOrDefault(key, BigDecimal.ZERO).subtract(already));
                qty = qty.subtract(already);
                if (qty.signum() <= 0) continue;
                if (m.batchId() != null) StockLedger.putBack(conn, m.medicineId(), m.batchId(), qty, movementType, inv);
                else StockLedger.put(conn, m.medicineId(), qty, "", null, null, null, movementType, inv);
            }
        } catch (StockLedger.StockException e) {
            throw new BillingException("Cannot restock bill " + inv + ": " + e.getMessage());
        }
    }

    /** Line quantity in packs: loose lines are entered in tablets. */
    static BigDecimal packsOf(BillItem item) {
        return item.isLoose() && item.getPackSize() > 1
            ? item.getQuantity().divide(BigDecimal.valueOf(item.getPackSize()), 4, RoundingMode.HALF_UP)
            : item.getQuantity();
    }

    // ── Discounts ─────────────────────────────────────────────────────────────

    record DiscountCheck(boolean overLimit, BigDecimal max, BigDecimal limit) {}

    /** Line discounts above the limit need a manager. */
    private DiscountCheck checkDiscounts(Connection conn, List<BillItem> items) throws SQLException {
        BigDecimal limit = SettingsDAO.maxDiscountPercent(conn);
        BigDecimal max = maxDiscount(items);
        boolean over = max.compareTo(limit) > 0;
        if (over) Approvals.require(com.medstore.model.Permission.BILLING_DISCOUNT, "A discount of " + plain(max) + "% (limit " + plain(limit) + "%)");
        return new DiscountCheck(over, max, limit);
    }

    static BigDecimal maxDiscount(List<BillItem> items) {
        BigDecimal max = BigDecimal.ZERO;
        for (BillItem i : items) {
            if (i.getDiscountPercent() != null && i.getDiscountPercent().compareTo(max) > 0) max = i.getDiscountPercent();
        }
        return max;
    }

    // ── Totals and bill header ────────────────────────────────────────────────

    record Totals(BigDecimal subtotal, BigDecimal discount, BigDecimal tax, BigDecimal total) {}

    /** Subtotal, discount, tax and total (rounded to the nearest 10). */
    static Totals totals(List<BillItem> items) {
        BigDecimal subtotal = BigDecimal.ZERO, discount = BigDecimal.ZERO, tax = BigDecimal.ZERO;
        BigDecimal hundred = BigDecimal.valueOf(100);
        for (BillItem i : items) {
            BigDecimal base = i.getUnitPrice().multiply(i.getQuantity());
            BigDecimal d = i.getDiscountPercent() != null ? i.getDiscountPercent() : BigDecimal.ZERO;
            BigDecimal disc = base.multiply(d).divide(hundred, 2, RoundingMode.HALF_UP);
            BigDecimal tp = i.getTaxPercent() != null ? i.getTaxPercent() : BigDecimal.ZERO;
            subtotal = subtotal.add(base);
            discount = discount.add(disc);
            tax = tax.add(base.subtract(disc).multiply(tp).divide(hundred, 2, RoundingMode.HALF_UP));
        }
        subtotal = subtotal.setScale(2, RoundingMode.HALF_UP);
        discount = discount.setScale(2, RoundingMode.HALF_UP);
        tax = tax.setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = subtotal.subtract(discount).add(tax)
            .divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP).multiply(BigDecimal.TEN)
            .setScale(2, RoundingMode.HALF_UP);
        return new Totals(subtotal, discount, tax, total);
    }

    private static BigDecimal checkPaid(BigDecimal total, BigDecimal paid, String method) throws BillingException {
        BigDecimal change = paid.subtract(total).setScale(2, RoundingMode.HALF_UP);
        if (change.signum() < 0 && !"CREDIT".equals(method)) {
            throw new BillingException("Amount paid is less than total. Shortfall: " + change.abs().toPlainString());
        }
        return change;
    }

    private static Bill newBill(String invoiceNo, LocalDateTime now, List<BillItem> items, Totals t,
                                Long customerId, String customerName, BigDecimal amountPaid, BigDecimal change,
                                String paymentMethod, String notes) {
        User u = SessionManager.getCurrentUser();
        Bill b = new Bill();
        b.setInvoiceNumber(invoiceNo);
        b.setBillYearMonth(now.getYear() * 100 + now.getMonthValue());
        b.setBillDate(now);
        b.setCustomerId(customerId);
        b.setCustomerName(customerName != null && !customerName.isBlank() ? customerName : "Walk-in");
        b.setSalesmanId(u != null ? u.getId() : null);
        b.setSalesmanUserId(u != null ? u.getUserId() : "UNKNOWN");
        b.setBranchCode(AppConfig.getActiveBranchCode().trim());
        b.setSubtotal(t.subtotal);
        b.setDiscountAmount(t.discount);
        b.setTaxAmount(t.tax);
        b.setTotalAmount(t.total);
        b.setAmountPaid(amountPaid);
        b.setChangeAmount(change.max(BigDecimal.ZERO));
        b.setPaymentMethod(paymentMethod != null ? paymentMethod : "CASH");
        b.setStatus("COMPLETED");
        b.setNotes(notes);
        b.setItems(items);
        return b;
    }

    /** sign = +1 adds the unpaid part of a CREDIT bill to the customer's balance, -1 removes it. */
    private void addCredit(Connection conn, String method, Long customerId, BigDecimal total,
                           BigDecimal paid, int sign) throws SQLException {
        if (!"CREDIT".equals(method) || customerId == null || customerId <= 0 || total == null) return;
        BigDecimal outstanding = total.subtract(paid == null ? BigDecimal.ZERO : paid).max(BigDecimal.ZERO);
        if (outstanding.signum() > 0) {
            customerDAO.adjustBalance(conn, customerId, sign > 0 ? outstanding : outstanding.negate());
        }
    }

    private static String describe(String invoice, BigDecimal total, List<BillItem> items) {
        int n = items == null ? 0 : items.size();
        return "invoice " + invoice + ", total " + plain(total) + ", " + n + " item" + (n == 1 ? "" : "s");
    }

    private static String plain(BigDecimal v) { return v == null ? "0" : v.stripTrailingZeros().toPlainString(); }

    // ── Transactions ──────────────────────────────────────────────────────────

    private void rollback(Connection conn) {
        if (conn != null) {
            try { conn.rollback(); }
            catch (SQLException e) { log.error("Rollback failed", e); }
        }
    }

    /**
     * Returns the connection to the pool. Work not explicitly committed is rolled back
     * first — setAutoCommit(true) would otherwise COMMIT a half-finished bill.
     */
    private void restore(Connection conn) {
        if (conn != null) {
            try { if (!conn.getAutoCommit()) conn.rollback(); }
            catch (SQLException e) { log.warn("Rollback before release failed", e); }
            try { conn.setAutoCommit(true); conn.close(); }
            catch (SQLException e) { log.warn("Could not close connection", e); }
        }
    }

    public static class BillingException extends Exception {
        public BillingException(String msg)               { super(msg); }
        public BillingException(String msg, Throwable t)  { super(msg, t); }
    }
}
