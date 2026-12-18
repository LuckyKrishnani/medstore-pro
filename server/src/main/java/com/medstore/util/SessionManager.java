package com.medstore.util;

import com.medstore.config.AppConfig;
import com.medstore.model.Permission;
import com.medstore.model.User;
import com.medstore.model.UserRole;

/**
 * Server-side, per-request session.
 *
 * The API layer sets this from the verified login token before a DAO/service runs and
 * clears it afterwards, so existing DAO code that calls
 * {@code SessionManager.getCurrentUser()} keeps working, but now sees the user
 * behind the current HTTP request rather than a desktop-wide static.
 */
public final class SessionManager {

    /** Who is calling and which branch(es) they may see. */
    public static final class RequestScope {
        public final User    user;
        /** Branch whose records reads are limited to; null = all branches (main-branch head / order registerer). */
        public final String  viewBranch;
        /** May pick another branch or "All branches" for reads (main-branch Branch Head, Order Registerer). */
        public final boolean mainBranchAdmin;
        /** Manager who approved this request with their PIN, or null. */
        public final String  approvedBy;

        public RequestScope(User user, String viewBranch, boolean mainBranchAdmin) {
            this(user, viewBranch, mainBranchAdmin, null);
        }

        public RequestScope(User user, String viewBranch, boolean mainBranchAdmin, String approvedBy) {
            this.user = user;
            this.viewBranch = viewBranch;
            this.mainBranchAdmin = mainBranchAdmin;
            this.approvedBy = approvedBy;
        }
    }

    /** Manager who approved the current request with a PIN, or null. */
    public static String approvedBy() {
        RequestScope s = CURRENT.get();
        return s == null ? null : s.approvedBy;
    }

    private static final ThreadLocal<RequestScope> CURRENT = new ThreadLocal<>();

    private SessionManager() {}

    public static void begin(RequestScope scope) { CURRENT.set(scope); }
    public static void end()                     { CURRENT.remove(); }

    public static RequestScope scope() { return CURRENT.get(); }

    public static User getCurrentUser() {
        RequestScope s = CURRENT.get();
        return s == null ? null : s.user;
    }

    public static boolean isLoggedIn() { return getCurrentUser() != null; }

    /** Branch Head or Administrator (the roles that run a branch). */
    public static boolean isAdmin() {
        User u = getCurrentUser();
        return u != null && u.getRole() != null && u.getRole().isAdmin();
    }

    public static UserRole role() {
        User u = getCurrentUser();
        return u == null ? null : u.getRole();
    }

    /** Whether {@code u} belongs to the main branch (head office). */
    public static boolean atMainBranch(User u) {
        return u != null && u.getBranchCode() != null
                && u.getBranchCode().trim().equalsIgnoreCase(AppConfig.getMainBranchCode());
    }

    public static boolean isAtMainBranch() { return atMainBranch(getCurrentUser()); }

    /** How far the caller may use {@code p} (see the role matrix in UserRole). */
    public static Permission.Access access(Permission p) {
        User u = getCurrentUser();
        if (u == null || u.getRole() == null) return Permission.Access.NONE;
        return u.getRole().access(p, atMainBranch(u));
    }

    /** May write with {@code p} without anyone's PIN. */
    public static boolean can(Permission p) { return access(p).canWrite(); }

    /** The main branch's Branch Head (the owner): branches, store settings, every branch's data. */
    public static boolean isMainBranchAdmin() {
        return role() == UserRole.BRANCH_HEAD && isAtMainBranch();
    }

    /** May read another branch or all branches (main-branch Branch Head, Order Registerer). */
    public static boolean canViewAllBranches() {
        RequestScope s = CURRENT.get();
        return s != null && s.mainBranchAdmin;
    }

    /** Branch new records are written to. Always the caller's own branch. */
    public static String writeBranch() {
        User u = getCurrentUser();
        if (u == null || u.getBranchCode() == null || u.getBranchCode().isBlank()) {
            throw new IllegalStateException("No branch in request context");
        }
        return u.getBranchCode().trim();
    }

    /**
     * Branch filter for reads: the caller's own branch, or for a main-branch admin
     * the branch they picked (null when they picked "all branches").
     */
    public static String viewBranch() {
        RequestScope s = CURRENT.get();
        if (s == null) throw new IllegalStateException("No request context");
        return s.viewBranch;
    }
}
