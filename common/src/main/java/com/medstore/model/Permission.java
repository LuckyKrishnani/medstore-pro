package com.medstore.model;

/**
 * One permission key per row of the role matrix ("MedStore Pro — Branch-based role access design").
 * The server checks these on every call; the desktop only uses them to hide what a role cannot use.
 */
public enum Permission {
    BILLING_CREATE("billing.create", "POS Billing"),
    BILLING_VIEW("billing.view", "Bill Lookup"),
    BILLING_EDIT("billing.edit", "Edit / cancel bill"),
    BILLING_DISCOUNT("billing.discount", "Discount above limit"),
    RETURNS_SALE("returns.sale", "Sale Return"),
    CONTROLLED_DISPENSE("controlled.dispense", "Controlled drug sale + register"),
    INVENTORY_VIEW("inventory.view", "Inventory / stock view"),
    INVENTORY_EDIT("inventory.edit", "Add / edit medicine"),
    INVENTORY_PRICE("inventory.price", "Change sale price"),
    INVENTORY_ADJUST("inventory.adjust", "Stock adjustment / write-off"),
    ORDERS_REQUEST("orders.request", "Order requirement to main"),
    ORDERS_REGISTER("orders.register", "Register purchase order with distributor"),
    ORDERS_SMART("orders.smart", "Smart Orders suggestions"),
    PURCHASE_RECEIVE("purchase.receive", "Receive stock / purchase entry"),
    PURCHASE_SCAN("purchase.scan", "Scan distributor bill into a purchase"),
    RETURNS_SUPPLIER("returns.supplier", "Supplier Return"),
    TRANSFERS_MANAGE("transfers.manage", "Stock Transfers"),
    MASTER_SUPPLIERS("master.suppliers", "Distributors, Companies"),
    UDHAR_MANAGE("udhar.manage", "Udhar customers + payments"),
    UDHAR_LIMIT("udhar.limit", "Credit limit change"),
    HOSPITAL_MANAGE("hospital.manage", "Hospital customers, invoices"),
    HOSPITAL_APPROVE("hospital.approve", "Hospital write-off, credit-limit override"),
    COUNTER_CLOSE("counter.close", "Counter open / close"),
    FINANCE_CASHFLOW("finance.cashflow", "Cash Flow"),
    REPORTS_VIEW("reports.view", "Sales reports"),
    REPORTS_PURCHASE("reports.purchase", "Purchase Analytics"),
    USERS_MANAGE("users.manage", "Users of branch"),
    AUDIT_VIEW("audit.view", "Audit Log"),
    BRANCHES_MANAGE("branches.manage", "Branches"),
    SETTINGS_STORE("settings.store", "Store settings, header"),
    SETTINGS_BRANCH("settings.branch", "Branch settings: printer, counters"),
    ACCOUNT_SELF("account.self", "Change own password");

    private final String key;
    private final String label;

    Permission(String key, String label) { this.key = key; this.label = label; }

    public String key()   { return key; }
    public String label() { return label; }

    /** How far a role may use a permission. */
    public enum Access {
        /** No access: the server refuses, the menu is hidden. */
        NONE,
        /** Read only. */
        VIEW,
        /** Only the user's own counter or records (the server narrows what they see and change). */
        OWN,
        /** Allowed after a Branch Head enters their PIN. */
        APPROVAL,
        /** View, add, edit. */
        FULL;

        public boolean canRead()  { return this != NONE; }
        /** May write without anyone's PIN. */
        public boolean canWrite() { return this == FULL || this == OWN; }
    }
}
