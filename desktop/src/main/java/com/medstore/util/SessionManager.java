package com.medstore.util;

import com.medstore.model.Branch;
import com.medstore.model.Permission;
import com.medstore.model.User;
import com.medstore.model.UserRole;
import com.medstore.remote.Remote;
import com.medstore.rpc.RpcProtocol;

import java.util.List;

/**
 * Holds the logged-in user for this desktop session, plus the branch information the
 * cloud server sent at login. The server re-checks everything on every call; this class
 * only drives what the UI shows.
 */
public final class SessionManager {

    private static volatile User         currentUser = null;
    private static volatile List<Branch> branches = List.of();
    private static volatile String       mainBranchCode = "";
    private static volatile boolean      canViewAllBranches = false;
    private static volatile java.util.Map<Permission, Permission.Access> permissions = java.util.Map.of();

    private SessionManager() {}

    public static void login(User user) {
        currentUser = user;
    }

    /** Stores the full login result (user + branch info). */
    public static void login(RpcProtocol.LoginResponse resp) {
        currentUser        = resp.user;
        branches           = resp.branches == null ? List.of() : List.copyOf(resp.branches);
        mainBranchCode     = resp.mainBranchCode == null ? "" : resp.mainBranchCode;
        canViewAllBranches = resp.canViewAllBranches;
        permissions        = resp.permissions != null ? java.util.Map.copyOf(resp.permissions)
                : (resp.user != null && resp.user.getRole() != null
                   ? resp.user.getRole().accessMap(resp.user.getBranchCode() != null
                         && resp.user.getBranchCode().trim().equalsIgnoreCase(mainBranchCode))
                   : java.util.Map.of());
    }

    public static void logout() {
        currentUser = null;
        branches = List.of();
        mainBranchCode = "";
        canViewAllBranches = false;
        permissions = java.util.Map.of();
        Remote.logout();
    }

    public static User getCurrentUser() {
        return currentUser;
    }

    public static boolean isLoggedIn() {
        return currentUser != null;
    }

    /** Branch Head or Administrator (the roles that run a branch). Prefer {@link #can} / {@link #canSee}. */
    public static boolean isAdmin() {
        return currentUser != null && currentUser.getRole() != null && currentUser.getRole().isAdmin();
    }

    public static UserRole role() { return currentUser == null ? null : currentUser.getRole(); }

    /** What the server said this user may do with {@code p} (the server re-checks every call). */
    public static Permission.Access access(Permission p) {
        return permissions.getOrDefault(p, Permission.Access.NONE);
    }

    /** May open / read what {@code p} covers (menus are hidden otherwise). */
    public static boolean canSee(Permission p) { return access(p).canRead(); }

    /** May change it, possibly after a Branch Head's PIN (Approval). */
    public static boolean canChange(Permission p) {
        Permission.Access a = access(p);
        return a.canWrite() || a == Permission.Access.APPROVAL;
    }

    /** May change it without anyone's PIN. */
    public static boolean can(Permission p) { return access(p).canWrite(); }

    public static boolean isSalesman() {
        return currentUser != null && currentUser.getRole() == UserRole.SALESMAN;
    }

    // ── Branches ─────────────────────────────────────────────────────────────

    public static List<Branch> getBranches()  { return branches; }
    public static void setBranches(List<Branch> list) { branches = list == null ? List.of() : List.copyOf(list); }
    public static String getMainBranchCode()  { return mainBranchCode; }

    /** Main-branch Branch Head or Order Registerer: may pick another branch or "All branches". */
    public static boolean canViewAllBranches() { return canViewAllBranches; }

    /** Branch name for display, falling back to the code. */
    public static String branchLabel(String code) {
        if (code == null) return "";
        for (Branch b : branches) if (code.equalsIgnoreCase(b.getCode())) return b.toString();
        return code;
    }

    /**
     * Head office only: which branch's records the screens show —
     * a branch code, {@link RpcProtocol#ALL_BRANCHES}, or null for the own branch.
     */
    public static void setViewBranch(String codeOrAll) {
        if (!canViewAllBranches) return;
        Remote.setViewBranch(codeOrAll);
    }

    public static String getViewBranch() { return Remote.getViewBranch(); }
}
