package com.medstore.service;

import com.medstore.dao.UserDAO;
import com.medstore.model.User;
import com.medstore.model.UserRole;
import com.medstore.util.SessionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.List;

/**
 * User management, done entirely on the server so password hashes never leave it.
 * Remote target "AccountService". Creation rules (role access design):
 * <ul>
 *   <li>the main-branch Branch Head creates Branch Heads of other branches and the Order Registerer;</li>
 *   <li>each Branch Head creates and deactivates Administrators and Salesmen in their own branch;</li>
 *   <li>an Administrator creates and deactivates Salesmen in their own branch only;</li>
 *   <li>one Branch Head per branch; the Order Registerer only in the main branch;</li>
 *   <li>no one changes their own role or branch (role and branch are never edited after creation).</li>
 * </ul>
 */
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    private static final int MIN_PASSWORD = 6;

    private final UserDAO     userDAO = new UserDAO();
    private final AuthService auth    = new AuthService();

    /** Users the caller may manage (own branch, or the viewed branch / all for the main admin). */
    public List<User> listUsers() throws SQLException {
        String branch = SessionManager.isMainBranchAdmin()
                ? SessionManager.viewBranch()
                : SessionManager.writeBranch();
        return userDAO.findByBranch(branch);
    }

    public String nextSalesmanId() throws SQLException {
        return userDAO.nextSalesmanId();
    }

    /**
     * Creates a user. {@code branchCode} is only used by the main-branch Branch Head; everyone else
     * creates users in their own branch. A blank {@code userId} for a Salesman gets the next SM-nnn.
     */
    public User createUser(String roleName, String userId, String fullName, String rawPassword,
                           String branchCode, int counterNumber) throws SQLException {
        requirePassword(rawPassword);
        UserRole role = UserRole.parse(roleName);
        if (role == null) throw new IllegalArgumentException("Role is required");
        User me = SessionManager.getCurrentUser();
        boolean atMain = SessionManager.isAtMainBranch();
        if (!me.getRole().canCreate(atMain).contains(role)) {
            throw new SecurityException("Your role (" + me.getRole().label() + ") cannot create a " + role.label() + " account");
        }
        String branch = SessionManager.isMainBranchAdmin() && branchCode != null && !branchCode.isBlank()
                ? branchCode.trim().toUpperCase() : SessionManager.writeBranch();
        String main = com.medstore.config.AppConfig.getMainBranchCode();
        if (role == UserRole.ORDER_REGISTERER && !branch.equalsIgnoreCase(main)) {
            throw new IllegalArgumentException("The Order Registerer can only belong to the main branch (" + main + ")");
        }
        if (role == UserRole.BRANCH_HEAD && userDAO.findByBranch(branch).stream()
                .anyMatch(u -> u.getRole() == UserRole.BRANCH_HEAD && u.isActive())) {
            throw new IllegalArgumentException("Branch " + branch + " already has a Branch Head");
        }
        if (fullName == null || fullName.isBlank()) throw new IllegalArgumentException("Name is required");

        String id;
        if (role == UserRole.SALESMAN && (userId == null || userId.isBlank())) {
            id = userDAO.nextSalesmanId();
        } else {
            if (userId == null || !userId.trim().toUpperCase().matches("[A-Z0-9-]{3,20}")) {
                throw new IllegalArgumentException("User ID must be 3–20 letters, digits or dashes");
            }
            id = userId.trim().toUpperCase();
        }
        if (userDAO.findAnyByUserId(id).isPresent()) throw new IllegalArgumentException("User ID already exists: " + id);

        User u = new User(id, fullName.trim(), auth.hashPassword(rawPassword), role, branch,
                          role == UserRole.SALESMAN ? Math.max(1, counterNumber) : 0);
        userDAO.insert(u);
        log.info("{} {} created for {} by {}", role, id, branch, me.getUserId());
        com.medstore.dao.AuditDAO.log("USER_CHANGE", "USER", id, null, role.name() + "@" + branch, "Created");
        u.setPasswordHash(null);
        return u;
    }

    /** New salesman in the caller's own branch (older desktop builds). */
    public User createSalesman(String fullName, String rawPassword, int counterNumber) throws SQLException {
        return createUser(UserRole.SALESMAN.name(), null, fullName, rawPassword, null, counterNumber);
    }

    /** Branch Head of another branch (older desktop builds). */
    public User createBranchAdmin(String branchCode, String userId, String fullName, String rawPassword) throws SQLException {
        if (branchCode == null || branchCode.isBlank()) throw new IllegalArgumentException("Branch is required");
        return createUser(UserRole.BRANCH_HEAD.name(), userId,
                fullName == null || fullName.isBlank() ? userId : fullName, rawPassword, branchCode, 0);
    }

    /** Name, counter and active flag. Role, branch and password are not changed here. */
    public void updateUser(String userId, String fullName, int counterNumber, boolean active) throws SQLException {
        User target = managed(userId);
        if (target.getUserId().equals(SessionManager.getCurrentUser().getUserId()) && !active) {
            throw new IllegalArgumentException("You cannot deactivate your own account");
        }
        userDAO.updateProfile(target.getUserId(),
                fullName == null || fullName.isBlank() ? target.getFullName() : fullName.trim(),
                counterNumber, active);
        if (target.isActive() != active) {
            com.medstore.dao.AuditDAO.log("USER_CHANGE", "USER", target.getUserId(),
                    target.isActive() ? "active" : "inactive", active ? "active" : "inactive", null);
        }
    }

    /** Admin sets a new password for a user they manage. */
    public void resetPassword(String userId, String newRawPassword) throws SQLException {
        requirePassword(newRawPassword);
        User target = managed(userId);
        userDAO.updatePasswordHash(target.getUserId(), auth.hashPassword(newRawPassword));
        log.info("Password reset for {} by {}", userId, SessionManager.getCurrentUser().getUserId());
        com.medstore.dao.AuditDAO.log("PASSWORD_RESET", "USER", target.getUserId(), null, null, null);
    }

    /** Any user changes their own password (current password required). */
    public void changeOwnPassword(String currentRawPassword, String newRawPassword) throws SQLException {
        requirePassword(newRawPassword);
        String me = SessionManager.getCurrentUser().getUserId();
        User stored = userDAO.findAnyByUserId(me).orElseThrow(() -> new IllegalStateException("User not found"));
        if (currentRawPassword == null || !auth.checkPassword(currentRawPassword, stored.getPasswordHash())) {
            throw new IllegalArgumentException("Current password is incorrect");
        }
        userDAO.updatePasswordHash(me, auth.hashPassword(newRawPassword));
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    /** The user, if the caller is allowed to manage them; otherwise throws. */
    /**
     * An admin sets (or changes) their manager-approval PIN, 4–8 digits. The PIN lets a
     * salesman's void, bill edit or large discount go through when the admin types it
     * at the counter. Current password required.
     */
    public void setOwnApprovalPin(String currentRawPassword, String newPin) throws SQLException {
        if (!SessionManager.role().canApprove()) throw new SecurityException("Only a Branch Head approves with a PIN");
        if (newPin == null || !newPin.matches("\\d{4,8}")) {
            throw new IllegalArgumentException("The PIN must be 4 to 8 digits");
        }
        String me = SessionManager.getCurrentUser().getUserId();
        User stored = userDAO.findAnyByUserId(me).orElseThrow(() -> new IllegalStateException("User not found"));
        if (currentRawPassword == null || !auth.checkPassword(currentRawPassword, stored.getPasswordHash())) {
            throw new IllegalArgumentException("Current password is incorrect");
        }
        userDAO.setApprovalPinHash(me, auth.hashPassword(newPin));
        com.medstore.dao.AuditDAO.log("PIN_SET", "USER", me, null, null, "Approval PIN set");
    }

    /** True if the signed-in admin has an approval PIN. */
    public boolean hasApprovalPin() throws SQLException {
        return userDAO.getApprovalPinHash(SessionManager.getCurrentUser().getUserId()) != null;
    }

    private User managed(String userId) throws SQLException {
        User target = userDAO.findAnyByUserId(userId == null ? "" : userId.trim().toUpperCase())
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));
        if (!SessionManager.isMainBranchAdmin()
                && !SessionManager.writeBranch().equalsIgnoreCase(target.getBranchCode().trim())) {
            throw new SecurityException("That user belongs to another branch");
        }
        User me = SessionManager.getCurrentUser();
        boolean self = target.getUserId().equalsIgnoreCase(me.getUserId());
        if (!self && !me.getRole().canCreate(SessionManager.isAtMainBranch()).contains(target.getRole())) {
            throw new SecurityException("Your role (" + me.getRole().label() + ") cannot manage a " + target.getRole().label() + " account");
        }
        return target;
    }

    private static void requirePassword(String p) {
        if (p == null || p.length() < MIN_PASSWORD) {
            throw new IllegalArgumentException("Password must be at least " + MIN_PASSWORD + " characters");
        }
    }
}
