package com.medstore.util;

import com.medstore.model.Permission;

/**
 * Branch Head approval for actions the role matrix marks "Approval" (bill edits and voids, large
 * discounts, price changes, stock adjustments, credit limits, a salesman's returns and controlled
 * sales …).
 *
 * A role with full access approves itself. Anyone with "Approval" access needs a Branch Head's ID
 * and PIN sent with the request ({@code X-Manager-Approval}); the API checks the PIN (same branch,
 * or the main branch's head) before the call runs.
 */
public final class Approvals {

    /** The request needs a Branch Head's PIN. The desktop asks for one and retries. */
    public static final class ApprovalRequiredException extends RuntimeException {
        public ApprovalRequiredException(String msg) { super(msg); }
    }

    private Approvals() {}

    /**
     * @param p    the permission being used
     * @param what what is being approved, e.g. "Cancelling bill 1042"
     * @return user id of whoever approved (the caller themselves when they have full access)
     * @throws ApprovalRequiredException when a PIN is needed and none was given
     * @throws SecurityException         when the role may not do this at all
     */
    public static String require(Permission p, String what) {
        Permission.Access a = SessionManager.access(p);
        if (a == Permission.Access.FULL || a == Permission.Access.OWN) return SessionManager.getCurrentUser().getUserId();
        if (a == Permission.Access.APPROVAL) {
            String approver = SessionManager.approvedBy();
            if (approver != null) return approver;
            throw new ApprovalRequiredException(what + " needs the Branch Head's approval.");
        }
        throw new SecurityException("Your role may not do this: " + what + " (" + p.label() + ").");
    }

    /** Approver to record without demanding one (self with full access, the PIN approver, or null). */
    public static String current() {
        String approver = SessionManager.approvedBy();
        if (approver != null) return approver;
        return SessionManager.isAdmin() ? SessionManager.getCurrentUser().getUserId() : null;
    }
}
