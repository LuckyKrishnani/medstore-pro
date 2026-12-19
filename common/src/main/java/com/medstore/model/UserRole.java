package com.medstore.model;

import com.medstore.model.Permission.Access;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

import static com.medstore.model.Permission.*;
import static com.medstore.model.Permission.Access.*;

/**
 * The roles. Every user belongs to exactly one branch; the role decides what they may do there.
 * The table below is the permission matrix of the role access design; "Main" cells are
 * {@link #MAIN_ONLY} entries (full at the main branch, none elsewhere).
 */
public enum UserRole {
    /** Exactly one per branch. Approves with PIN. The main branch's head (owner) may view every branch. */
    BRANCH_HEAD("Branch Head"),
    /** One or more per branch, own branch only. */
    ADMINISTRATOR("Administrator"),
    /** One per counter, own branch and own counter. */
    SALESMAN("Salesman"),
    /** Main branch only: registers purchase orders for every branch; sees all branches' stock read-only. */
    ORDER_REGISTERER("Order Registerer"),
    /** Runs the hospital side only (hospitals, hospital invoices, receipts, quotations) with its own login. */
    HOSPITAL_OPERATOR("Hospital Operator");

    private final String label;
    private final Map<Permission, Access> access = new EnumMap<>(Permission.class);

    UserRole(String label) { this.label = label; }

    public String label() { return label; }

    /** Pseudo-level used only in the table: FULL at the main branch, NONE elsewhere. */
    private static final Access MAIN_ONLY = null;
    private static final Map<UserRole, java.util.Set<Permission>> MAIN_ONLY_CELLS = new EnumMap<>(UserRole.class);

    static {
        //            permission            Branch Head  Administrator  Salesman   Order Registerer
        row(BILLING_CREATE,      FULL,       FULL,          FULL,      NONE);
        row(BILLING_VIEW,        FULL,       FULL,          OWN,       NONE);
        row(BILLING_EDIT,        FULL,       APPROVAL,      APPROVAL,  NONE);
        row(BILLING_DISCOUNT,    FULL,       APPROVAL,      APPROVAL,  NONE);
        row(RETURNS_SALE,        FULL,       FULL,          APPROVAL,  NONE);
        row(CONTROLLED_DISPENSE, FULL,       FULL,          APPROVAL,  NONE);
        row(INVENTORY_VIEW,      FULL,       FULL,          VIEW,      VIEW);
        row(INVENTORY_EDIT,      FULL,       FULL,          NONE,      FULL);
        row(INVENTORY_PRICE,     FULL,       APPROVAL,      NONE,      NONE);
        row(INVENTORY_ADJUST,    FULL,       APPROVAL,      NONE,      NONE);
        row(ORDERS_REQUEST,      FULL,       FULL,          NONE,      VIEW);
        row(ORDERS_REGISTER,     MAIN_ONLY,  NONE,          NONE,      FULL);
        row(ORDERS_SMART,        FULL,       FULL,          NONE,      FULL);
        row(PURCHASE_RECEIVE,    FULL,       FULL,          NONE,      MAIN_ONLY);
        row(PURCHASE_SCAN,       FULL,       FULL,          NONE,      MAIN_ONLY);
        row(RETURNS_SUPPLIER,    FULL,       FULL,          NONE,      MAIN_ONLY);
        row(TRANSFERS_MANAGE,    FULL,       FULL,          NONE,      VIEW);
        row(MASTER_SUPPLIERS,    FULL,       VIEW,          NONE,      FULL);
        row(UDHAR_MANAGE,        FULL,       FULL,          OWN,       NONE);
        row(UDHAR_LIMIT,         FULL,       APPROVAL,      NONE,      NONE);
        row(HOSPITAL_MANAGE,     FULL,       FULL,          NONE,      NONE);
        row(HOSPITAL_APPROVE,    FULL,       APPROVAL,      NONE,      NONE);
        row(COUNTER_CLOSE,       FULL,       FULL,          OWN,       NONE);
        row(FINANCE_CASHFLOW,    FULL,       FULL,          NONE,      NONE);
        row(REPORTS_VIEW,        FULL,       FULL,          NONE,      NONE);
        row(REPORTS_PURCHASE,    FULL,       FULL,          NONE,      FULL);
        row(USERS_MANAGE,        FULL,       OWN,           NONE,      NONE);   // Administrator: Salesmen only
        row(AUDIT_VIEW,          FULL,       NONE,          NONE,      NONE);
        row(BRANCHES_MANAGE,     MAIN_ONLY,  NONE,          NONE,      NONE);
        row(SETTINGS_STORE,      MAIN_ONLY,  NONE,          NONE,      NONE);
        row(SETTINGS_BRANCH,     FULL,       FULL,          NONE,      NONE);
        row(ACCOUNT_SELF,        FULL,       FULL,          FULL,      FULL);

        // Hospital Operator: the hospital section only, plus a read-only look at stock for invoicing.
        for (Permission p : Permission.values()) set(HOSPITAL_OPERATOR, p, NONE);
        set(HOSPITAL_OPERATOR, HOSPITAL_MANAGE,  FULL);
        set(HOSPITAL_OPERATOR, HOSPITAL_APPROVE, APPROVAL);
        set(HOSPITAL_OPERATOR, INVENTORY_VIEW,   VIEW);
        set(HOSPITAL_OPERATOR, ACCOUNT_SELF,     FULL);
    }

    private static void row(Permission p, Access head, Access admin, Access salesman, Access registerer) {
        set(BRANCH_HEAD, p, head);
        set(ADMINISTRATOR, p, admin);
        set(SALESMAN, p, salesman);
        set(ORDER_REGISTERER, p, registerer);
    }

    private static void set(UserRole r, Permission p, Access a) {
        if (a == MAIN_ONLY) {
            MAIN_ONLY_CELLS.computeIfAbsent(r, k -> java.util.EnumSet.noneOf(Permission.class)).add(p);
            a = FULL;
        }
        r.access.put(p, a);
    }

    /**
     * What this role may do with {@code p}.
     * @param atMainBranch whether the user belongs to the main branch ("Main" cells)
     */
    public Access access(Permission p, boolean atMainBranch) {
        Access a = access.getOrDefault(p, NONE);
        if (!atMainBranch && MAIN_ONLY_CELLS.getOrDefault(this, java.util.Set.of()).contains(p)) return NONE;
        return a;
    }

    /** The whole row set for one user, e.g. to send to the desktop at login. */
    public Map<Permission, Access> accessMap(boolean atMainBranch) {
        Map<Permission, Access> m = new EnumMap<>(Permission.class);
        for (Permission p : Permission.values()) m.put(p, access(p, atMainBranch));
        return Collections.unmodifiableMap(m);
    }

    /** Only a Branch Head approves other people's actions with a PIN. */
    public boolean canApprove() { return this == BRANCH_HEAD; }

    /** May pick another branch or "All branches" for reads. */
    public boolean canViewAllBranches(boolean atMainBranch) {
        return atMainBranch && (this == BRANCH_HEAD || this == ORDER_REGISTERER);
    }

    /** Roles this role may create (and deactivate) in their own branch; the main-branch head may do more. */
    public java.util.Set<UserRole> canCreate(boolean atMainBranch) {
        return switch (this) {
            case BRANCH_HEAD -> atMainBranch
                    ? java.util.EnumSet.of(BRANCH_HEAD, ADMINISTRATOR, SALESMAN, ORDER_REGISTERER, HOSPITAL_OPERATOR)
                    : java.util.EnumSet.of(ADMINISTRATOR, SALESMAN, HOSPITAL_OPERATOR);
            case ADMINISTRATOR -> java.util.EnumSet.of(SALESMAN, HOSPITAL_OPERATOR);
            default -> java.util.EnumSet.noneOf(UserRole.class);
        };
    }

    /** Legacy names stored before the four roles ("ADMIN" became Branch Head). */
    public static UserRole parse(String s) {
        if (s == null) return null;
        String v = s.trim().toUpperCase();
        if (v.equals("ADMIN")) return BRANCH_HEAD;
        return valueOf(v);
    }

    /** Kept for old call sites: true for the roles that run a branch (Branch Head, Administrator). */
    public boolean isAdmin() { return this == BRANCH_HEAD || this == ADMINISTRATOR; }
}
