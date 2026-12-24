package com.medstore.server;

import com.medstore.model.Permission;
import com.medstore.model.Permission.Access;
import com.medstore.model.UserRole;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static com.medstore.model.Permission.*;

/**
 * Which remote operations each role may call: every "Target.method" maps to one permission of the
 * role matrix (see {@link UserRole}) and is either a read or a write.
 *
 * <ul>
 *   <li>Read: allowed with any access but NONE.</li>
 *   <li>Write: FULL and OWN are allowed (OWN is narrowed further by the DAO, e.g. own counter);
 *       APPROVAL needs a Branch Head's PIN on the request; VIEW and NONE are refused.</li>
 *   <li>{@link #LOOKUP}: names and settings every screen needs for its pickers (distributor and company
 *       lists, branch names, store header) — any logged-in user may read them.</li>
 *   <li>Anything not listed here is refused (safe default for methods added later).</li>
 * </ul>
 *
 * Some rules are finer than one operation and are checked inside the service with
 * {@code Approvals.require(...)}: discounts above the limit, controlled sales, price and stock
 * changes in a medicine edit, credit-limit changes, which roles a user may create.
 *
 * Not reachable remotely at all (see RpcDispatcher): UserDAO, and any method whose
 * parameters include a java.sql.Connection.
 */
public final class AccessPolicy {

    private AccessPolicy() {}

    public enum Decision { ALLOW, NEEDS_APPROVAL, DENY }

    /** One operation's rule. {@code permission == null} means any logged-in user may call it. */
    public record Rule(Permission permission, boolean write) {}

    private static final Rule LOOKUP = new Rule(null, false);
    private static final Map<String, Rule> RULES = new HashMap<>();

    private static void read(Permission p, String target, String... methods)  { put(target, new Rule(p, false), methods); }
    private static void write(Permission p, String target, String... methods) { put(target, new Rule(p, true), methods); }
    private static void lookup(String target, String... methods)              { put(target, LOOKUP, methods); }

    private static void put(String target, Rule r, String... methods) {
        for (String m : methods) {
            if (RULES.put(target + "." + m, r) != null) throw new IllegalStateException("Duplicate rule " + target + "." + m);
        }
    }

    static {
        // ── shared look-ups for pickers ───────────────────────────────────────
        lookup("BranchDAO", "findAll");
        lookup("CategoryDAO", "findAllNames");
        lookup("CompanyDAO", "findAll", "findAllNames", "countMedicines");
        lookup("SupplierDAO", "findAll", "findById", "search", "searchByCompany");
        lookup("SettingsDAO", "getAll", "getReminderLastSent");
        lookup("CounterClosingDAO", "getStatusByCounter");
        lookup("ReportsDAO", "getDashboardSummary");   // finance figures are blanked without permission

        // ── billing ───────────────────────────────────────────────────────────
        write(BILLING_CREATE, "BillingService", "createBill");
        write(BILLING_EDIT,   "BillingService", "editBill", "cancelBill");
        read(BILLING_VIEW, "BillDAO", "findByCustomerId", "findByCustomerName", "findByCustomerPhone",
                "findByDateRange", "findByInvoiceStandalone", "findByInvoicePrefix", "findForRevision", "getLastBill");

        read(RETURNS_SALE,  "SaleReturnDAO", "findAll", "findById", "search", "soldBatches", "billForReturn");
        write(RETURNS_SALE, "SaleReturnDAO", "save");
        read(CONTROLLED_DISPENSE, "ControlledDrugDAO", "findByDateRange");

        // ── inventory ─────────────────────────────────────────────────────────
        read(INVENTORY_VIEW, "MedicineDAO", "findAll", "findPage", "findNames", "findBatches", "findRecountList", "findByBarcode", "findById",
                "findExpiringBatches", "findExpiringSoon", "findInUse", "findLowStock", "findUnmapped",
                "search", "searchFiltered", "findBatchesByNumber");
        write(INVENTORY_EDIT,   "MedicineDAO", "insert", "update");     // price / stock changes checked inside
        write(INVENTORY_ADJUST, "MedicineDAO", "deleteAll", "writeOffExpired", "recountBatch");
        write(INVENTORY_EDIT,   "MedicineDAO", "updateBatch");   // expiry / price changes checked inside
        read(INVENTORY_VIEW, "ExportDAO", "getInventoryRows");
        read(INVENTORY_VIEW, "MedicineSupplierDAO", "findAll", "search", "findByMedicineId", "findBySupplierId",
                "findCheapestForMedicine", "findPreferredForMedicine");
        write(MASTER_SUPPLIERS, "MedicineSupplierDAO", "save", "delete", "deleteByMedicineAndSupplier", "setPreferred");

        // ── orders ────────────────────────────────────────────────────────────
        read(ORDERS_SMART, "SmartOrderService", "analyzeStock", "buildDraftOrders");
        read(ORDERS_REQUEST, "SmartOrderService", "loadAllOrders", "findRequirements");
        write(ORDERS_REQUEST, "SmartOrderService", "sendRequirements", "cancelRequirement");
        write(ORDERS_REGISTER, "SmartOrderService", "saveDraftOrders", "updateOrderStatus", "deleteOrder",
                "registerRequirements");
        write(PURCHASE_RECEIVE, "SmartOrderService", "markOrderReceived");
        write(PURCHASE_RECEIVE, "PurchaseOrderDAO", "markReceivedByDestination");
        read(ORDERS_REQUEST, "PurchaseOrderDAO", "findAll", "findById", "findByStatus");
        write(ORDERS_REGISTER, "PurchaseOrderDAO", "saveAll", "updateStatus", "delete");

        // ── purchases ─────────────────────────────────────────────────────────
        read(PURCHASE_RECEIVE, "PurchaseDAO", "findAll", "findById", "findByDateRange", "findBySupplierId",
                "findByCompanyName", "search");
        write(PURCHASE_RECEIVE, "PurchaseDAO", "save", "revise", "updateHeader", "updateItem");
        // ── scanned distributor bills (drafts until Save) ──────────────────────
        read(PURCHASE_SCAN, "PurchaseScanService", "findDraft", "findOpenDrafts", "pageImage", "readerStatus");
        write(SETTINGS_STORE, "PurchaseScanService", "saveReader", "switchReaderOff");   // Settings → Bill scan (head office)
        read(SETTINGS_STORE, "PurchaseScanService", "readerModels");
        write(PURCHASE_SCAN, "PurchaseScanService", "scan", "refresh", "confirm", "addMedicine", "deleteDraft", "enterByHand", "retryNow", "rotatePage");
        read(REPORTS_PURCHASE, "PurchaseDAO", "getDistributorTotals", "getExpiringItems", "getMedicineTotals",
                "getMonthlyTrends", "getSummary", "searchAdvanced", "searchByCompany", "searchByDistributor",
                "searchByProduct");
        read(RETURNS_SUPPLIER,  "SupplierReturnDAO", "findAll", "findById", "search");
        write(RETURNS_SUPPLIER, "SupplierReturnDAO", "save");

        read(TRANSFERS_MANAGE,  "TransferService", "findByDateRange", "findById", "findIncoming");
        write(TRANSFERS_MANAGE, "TransferService", "dispatch", "receive", "cancel");

        write(MASTER_SUPPLIERS, "SupplierDAO", "insert", "update");
        write(MASTER_SUPPLIERS, "CompanyDAO", "insert", "update", "delete");

        // ── customers ─────────────────────────────────────────────────────────
        read(UDHAR_MANAGE, "CustomerDAO", "findAll", "findById", "findWithOutstanding",
                "getOutstandingCustomerCount", "getTotalOutstanding", "search");
        write(UDHAR_MANAGE, "CustomerDAO", "insert", "update", "receivePayment");   // credit limit checked inside
        read(UDHAR_MANAGE, "UdharPaymentDAO", "findAllRecent", "findByCustomer", "findByDate",
                "getCountOnDate", "getTotalReceivedOnDate");
        write(UDHAR_MANAGE, "UdharPaymentDAO", "insert");
        write(UDHAR_MANAGE, "SettingsDAO", "markReminderSent");

        read(HOSPITAL_MANAGE, "HospitalCustomerDAO", "findAll", "findById", "search");
        write(HOSPITAL_MANAGE, "HospitalCustomerDAO", "save", "delete");
        read(HOSPITAL_MANAGE, "QuotationDAO", "nextNumber", "search", "recentCustomers", "findById");
        write(HOSPITAL_MANAGE, "QuotationDAO", "save", "delete");
        read(HOSPITAL_MANAGE, "HospitalInvoiceDAO", "findAll", "findByCustomer", "findById", "findByStatus",
                "findYearEndChaseList", "findEvents", "listDocuments", "getDocument");
        write(HOSPITAL_MANAGE, "HospitalInvoiceDAO", "save", "revise", "delete", "updateStatus", "setStage",
                "updateDocuments", "addFollowUp", "addDocument");   // save: credit override checked inside
        read(HOSPITAL_MANAGE, "HospitalReceiptService", "findReceipts", "findReceipt", "chequesDue", "openInvoices",
                "invoiceHistory", "receiptAllocations", "deductionsReport", "creditCheck");
        write(HOSPITAL_MANAGE, "HospitalReceiptService", "saveReceipt", "allocate", "deposit", "clear", "bounce",
                "cancel", "markDisputed", "writeOff");             // writeOff: HOSPITAL_APPROVE checked inside
        read(HOSPITAL_MANAGE, "HospitalReportsDAO", "ageing", "statement", "duesSummary");

        // ── counter, money, reports ───────────────────────────────────────────
        read(COUNTER_CLOSE, "CounterClosingDAO", "findTodaysClosingByShift", "getAllRecentClosings",
                "getLastActualCash", "getRecentClosings", "getUserIdForCounter", "getUserNameForCounter",
                "loadTodaySummary");
        write(COUNTER_CLOSE, "CounterClosingDAO", "openCounterByNumber", "closeCounterByNumber", "save");

        read(FINANCE_CASHFLOW,  "CashFlowDAO", "findByDateRange", "getDailySummary");
        write(FINANCE_CASHFLOW, "CashFlowDAO", "insert");

        read(REPORTS_VIEW, "ReportsDAO", "getBranchComparison", "getCustomerTrends", "getDeadStock",
                "getExpiryReport", "getInventoryValuation", "getLowStockReport", "getProfitLoss",
                "getSalesSummaryByDay", "getSalesmanPerformance", "getTopSellingMedicines",
                "getBatchRecall", "getReturnToDistributor");
        read(REPORTS_VIEW, "ExportDAO", "getSalesRows");

        // ── administration ────────────────────────────────────────────────────
        read(AUDIT_VIEW, "AuditDAO", "search");
        write(BRANCHES_MANAGE, "BranchDAO", "insert", "update");
        read(BRANCHES_MANAGE,  "AppReleaseDAO", "findAll", "findClients");
        write(BRANCHES_MANAGE, "AppReleaseDAO", "setActive", "setRollout", "setMinVersion", "rescan");
        write(SETTINGS_STORE, "SettingsDAO", "putAll");

        write(ACCOUNT_SELF, "AccountService", "changeOwnPassword", "setOwnApprovalPin");
        read(ACCOUNT_SELF, "AccountService", "hasApprovalPin");
        read(USERS_MANAGE, "AccountService", "listUsers", "nextSalesmanId");
        write(USERS_MANAGE, "AccountService", "createUser", "createSalesman", "createBranchAdmin",
                "updateUser", "resetPassword");   // which roles each caller may manage: AccountService
    }

    /** The rule for an operation, or null when it is not mapped (refused). */
    public static Rule rule(String target, String method) {
        return RULES.get(target + "." + method);
    }

    /** Every mapped operation (for tests: each must exist on its target). */
    static Set<String> mappedOperations() { return RULES.keySet(); }

    /**
     * @param atMainBranch whether the caller belongs to the main branch
     * @param approved     whether a valid Branch Head PIN came with the request
     */
    public static Decision decide(String target, String method, UserRole role, boolean atMainBranch, boolean approved) {
        if (role == null) return Decision.DENY;
        Rule r = rule(target, method);
        if (r == null) return Decision.DENY;
        if (r.permission() == null) return Decision.ALLOW;
        Access a = role.access(r.permission(), atMainBranch);
        if (!r.write()) return a.canRead() ? Decision.ALLOW : Decision.DENY;
        if (a.canWrite()) return Decision.ALLOW;
        if (a == Access.APPROVAL) return approved ? Decision.ALLOW : Decision.NEEDS_APPROVAL;
        return Decision.DENY;
    }
}
