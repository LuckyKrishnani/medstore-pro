package com.medstore.service;

import com.medstore.dao.MedicineDAO;
import com.medstore.dao.MedicineSupplierDAO;
import com.medstore.dao.PurchaseOrderDAO;
import com.medstore.model.Medicine;
import com.medstore.model.MedicineSupplier;
import com.medstore.model.PurchaseOrder;
import com.medstore.model.PurchaseOrderItem;
import com.medstore.util.SessionManager;
import com.medstore.config.AppConfig;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.*;

/**
 * Analyses current stock levels and generates draft purchase orders grouped by supplier.
 * Conflict = medicine has multiple suppliers with no preferred one set.
 */
public class SmartOrderService {

    public static class StockAnalysis {
        /** Medicine → chosen supplier (auto-resolved: 1 supplier or 1 preferred) */
        public final List<ResolvedItem> resolved   = new ArrayList<>();
        /** Medicine → all candidate suppliers (user must pick one) */
        public final List<ConflictItem> conflicts  = new ArrayList<>();
        /** Low-stock medicines with NO supplier mapped at all */
        public final List<Medicine>     noSupplier = new ArrayList<>();
    }

    public static class ResolvedItem {
        public final Medicine         medicine;
        public final MedicineSupplier supplier;
        public ResolvedItem(Medicine m, MedicineSupplier s) { medicine = m; supplier = s; }
    }

    public static class ConflictItem {
        public final Medicine               medicine;
        public final List<MedicineSupplier> suppliers;
        /** Mutable – set by the user in the UI before generating orders */
        public MedicineSupplier chosen;
        public ConflictItem(Medicine m, List<MedicineSupplier> s) { medicine = m; suppliers = s; }
    }

    private final MedicineDAO         medicineDAO  = new MedicineDAO();
    private final MedicineSupplierDAO msDAO        = new MedicineSupplierDAO();
    private final PurchaseOrderDAO    poDAO        = new PurchaseOrderDAO();

    // ── Public API ─────────────────────────────────────────────────────────────

    /** Scan all active medicines whose stock ≤ minimum_stock. */
    public StockAnalysis analyzeStock() throws SQLException {
        List<Medicine> all      = medicineDAO.findAll();
        StockAnalysis  result   = new StockAnalysis();

        for (Medicine m : all) {
            if (!m.isLowStock()) continue;

            List<MedicineSupplier> suppliers = msDAO.findByMedicineId(m.getId());

            if (suppliers.isEmpty()) {
                result.noSupplier.add(m);
            } else if (suppliers.size() == 1) {
                result.resolved.add(new ResolvedItem(m, suppliers.get(0)));
            } else {
                // Multiple suppliers — check if one is preferred
                Optional<MedicineSupplier> pref = suppliers.stream()
                    .filter(MedicineSupplier::isPreferred).findFirst();
                if (pref.isPresent()) {
                    result.resolved.add(new ResolvedItem(m, pref.get()));
                } else {
                    result.conflicts.add(new ConflictItem(m, suppliers));
                }
            }
        }

        // Sort for readability
        result.resolved.sort(Comparator.comparing(r -> r.supplier.getSupplierName()));
        result.conflicts.sort(Comparator.comparing(c -> c.medicine.getName()));
        result.noSupplier.sort(Comparator.comparing(Medicine::getName));

        return result;
    }

    /**
     * Build PurchaseOrder objects (one per supplier) from a list of resolved items.
     * Items whose conflict has been resolved (chosen != null) should be merged in
     * before calling this.
     */
    public List<PurchaseOrder> buildDraftOrders(List<ResolvedItem> items) {
        // Group by supplierId
        Map<Long, PurchaseOrder> orderMap = new LinkedHashMap<>();

        String branchCode = AppConfig.getActiveBranchCode().trim();
        String createdBy  = SessionManager.getCurrentUser() != null
                          ? SessionManager.getCurrentUser().getUserId() : "SYSTEM";

        for (ResolvedItem ri : items) {
            MedicineSupplier ms = ri.supplier;
            long supplierId     = ms.getSupplierId();

            PurchaseOrder po = orderMap.computeIfAbsent(supplierId, id -> {
                PurchaseOrder o = new PurchaseOrder();
                o.setSupplierId(supplierId);
                o.setSupplierName(ms.getSupplierName());
                o.setSupplierPhone(ms.getSupplierPhone());
                o.setStatus("DRAFT");
                o.setBranchCode(branchCode);
                o.setCreatedBy(createdBy);
                return o;
            });

            PurchaseOrderItem item = new PurchaseOrderItem();
            item.setMedicineId(ri.medicine.getId());
            item.setMedicineName(ri.medicine.getName());

            BigDecimal cur = ri.medicine.getStockQuantity() != null
                           ? ri.medicine.getStockQuantity() : BigDecimal.ZERO;
            BigDecimal min = ri.medicine.getMinimumStock() != null
                           ? ri.medicine.getMinimumStock()  : BigDecimal.ZERO;
            item.setCurrentStock(cur);
            item.setMinimumStock(min);

            // Suggested qty = shortfall (min*2 - current), rounded up to carton size if set
            BigDecimal shortfall = item.getShortfall();
            int carton = ri.medicine.getCartonSize();
            if (carton > 1 && shortfall.compareTo(BigDecimal.ZERO) > 0) {
                long units  = shortfall.longValue();
                long packs  = (units + carton - 1) / carton;
                shortfall   = BigDecimal.valueOf(packs * carton);
            }
            item.setOrderQty(shortfall.max(BigDecimal.ONE));

            BigDecimal price = ms.getEffectivePrice();
            if (price == null || price.compareTo(BigDecimal.ZERO) == 0) {
                // Fall back to medicine's default purchase price
                price = ri.medicine.getPurchasePrice() != null
                      ? ri.medicine.getPurchasePrice() : BigDecimal.ZERO;
            }
            item.setPurchasePrice(price);

            po.getItems().add(item);
        }

        List<PurchaseOrder> orders = new ArrayList<>(orderMap.values());
        orders.forEach(PurchaseOrder::recalcTotal);
        return orders;
    }

    /** Persist all draft orders (single DB transaction). Returns generated IDs. */
    public List<Long> saveDraftOrders(List<PurchaseOrder> orders) throws SQLException {
        return poDAO.saveAll(orders);
    }

    /** Fetch all existing orders for the "Existing Orders" tab. */
    public List<PurchaseOrder> loadAllOrders() throws SQLException {
        return poDAO.findAll();
    }

    public void updateOrderStatus(long orderId, String status) throws SQLException {
        poDAO.updateStatus(orderId, status);
    }

    /**
     * The branch the stock was ordered for confirms it arrived: the PO becomes RECEIVED and its
     * requirements RECEIVED too. The stock itself is booked through that branch's Purchase screen.
     */
    public void markOrderReceived(long orderId) throws SQLException {
        poDAO.markReceivedByDestination(orderId);
    }

    public void deleteOrder(long orderId) throws SQLException {
        poDAO.delete(orderId);
    }

    // ── Order requirements: branches → main branch ────────────────────────────

    private final com.medstore.dao.OrderRequirementDAO reqDAO = new com.medstore.dao.OrderRequirementDAO();

    /** A branch sends what it needs to the main branch. Returns how many lines were recorded. */
    public int sendRequirements(List<com.medstore.model.OrderRequirement> items) throws SQLException {
        return reqDAO.insertAll(items);
    }

    /** Own branch's requirements; every branch's for whoever registers orders. Status null = all. */
    public List<com.medstore.model.OrderRequirement> findRequirements(String status) throws SQLException {
        return reqDAO.find(status);
    }

    public void cancelRequirement(long id) throws SQLException {
        reqDAO.cancel(id);
    }

    /**
     * Main branch: registers the chosen requirements in purchase orders with one distributor, one
     * order per branch the stock is for. The requirements become ORDERED.
     * @return the new order numbers
     */
    public List<String> registerRequirements(List<Long> requirementIds, long supplierId) throws SQLException {
        if (requirementIds == null || requirementIds.isEmpty()) throw new IllegalArgumentException("Select at least one requirement.");
        if (!SessionManager.isAtMainBranch()) {
            throw new SecurityException("Purchase orders are registered only at the main branch.");
        }
        List<String> numbers = new ArrayList<>();
        try (java.sql.Connection c = com.medstore.config.DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                String supplierName;
                try (java.sql.PreparedStatement ps = c.prepareStatement("SELECT name FROM suppliers WHERE id = ?")) {
                    ps.setLong(1, supplierId);
                    try (java.sql.ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Choose a distributor.");
                        supplierName = rs.getString(1);
                    }
                }
                List<com.medstore.model.OrderRequirement> reqs =
                        reqDAO.lockRequested(c, new java.util.LinkedHashSet<>(requirementIds));
                Map<String, List<com.medstore.model.OrderRequirement>> byBranch = new LinkedHashMap<>();
                for (var r : reqs) byBranch.computeIfAbsent(r.getBranchCode(), k -> new ArrayList<>()).add(r);

                for (var e : byBranch.entrySet()) {
                    PurchaseOrder po = new PurchaseOrder();
                    po.setSupplierId(supplierId);
                    po.setSupplierName(supplierName);
                    po.setStatus("SENT");
                    po.setForBranch(e.getKey());
                    po.setCreatedBy(SessionManager.getCurrentUser().getUserId());
                    po.setNotes("For branch " + e.getKey());
                    for (var r : e.getValue()) {
                        PurchaseOrderItem item = new PurchaseOrderItem();
                        item.setMedicineId(r.getMedicineId());
                        item.setMedicineName(r.getMedicineName());
                        item.setCurrentStock(r.getCurrentStock() == null ? BigDecimal.ZERO : r.getCurrentStock());
                        item.setMinimumStock(BigDecimal.ZERO);
                        item.setOrderQty(r.getQuantity());
                        item.setPurchasePrice(purchasePrice(c, r.getMedicineId(), supplierId));
                        po.getItems().add(item);
                    }
                    long id = poDAO.insert(c, po);
                    reqDAO.markOrdered(c, e.getValue().stream().map(com.medstore.model.OrderRequirement::getId).toList(), id);
                    numbers.add(po.getOrderNumber());
                }
                com.medstore.dao.AuditDAO.log(c, "ORDER_REGISTER", "PURCHASE_ORDER", String.join(",", numbers), null,
                        supplierName, reqs.size() + " requirement(s) for " + String.join(",", byBranch.keySet()));
                c.commit();
            } catch (SQLException | RuntimeException ex) {
                c.rollback();
                throw ex;
            } finally {
                c.setAutoCommit(true);
            }
        }
        return numbers;
    }

    /** The distributor's price for the medicine, else the medicine's own purchase price. */
    private static BigDecimal purchasePrice(java.sql.Connection c, long medicineId, long supplierId) throws SQLException {
        try (java.sql.PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(NULLIF(ms.purchase_price, 0), m.purchase_price, 0) FROM medicines m " +
                "LEFT JOIN medicine_suppliers ms ON ms.medicine_id = m.id AND ms.supplier_id = ? WHERE m.id = ?")) {
            ps.setLong(1, supplierId);
            ps.setLong(2, medicineId);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBigDecimal(1) != null ? rs.getBigDecimal(1) : BigDecimal.ZERO;
            }
        }
    }
}
