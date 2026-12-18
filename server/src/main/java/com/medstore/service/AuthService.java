package com.medstore.service;

import com.medstore.dao.UserDAO;
import com.medstore.model.User;
import com.medstore.model.UserRole;
import org.mindrot.jbcrypt.BCrypt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.Optional;

/**
 * Authentication service — all passwords stored as BCrypt hashes (cost=12).
 */
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int BCRYPT_COST = 12;

    private final UserDAO userDAO = new UserDAO();

    // ── Login ──────────────────────────────────────────────────────────────────

    /**
     * Authenticates a user.
     * @param userId  e.g. "ADMIN" or "SM-001"
     * @param rawPass plain-text password
     * @return the authenticated User, or empty on failure
     */
    public Optional<User> login(String userId, String rawPass) {
        if (userId == null || userId.isBlank() || rawPass == null || rawPass.isEmpty()) {
            return Optional.empty();
        }
        try {
            Optional<User> opt = userDAO.findByUserId(userId.trim().toUpperCase());
            if (opt.isEmpty()) {
                log.warn("Login attempt: user '{}' not found", userId);
                return Optional.empty();
            }
            User user = opt.get();
            if (!user.isActive()) {
                log.warn("Login attempt: user '{}' is inactive", userId);
                return Optional.empty();
            }
            if (!BCrypt.checkpw(rawPass, user.getPasswordHash())) {
                log.warn("Login attempt: wrong password for '{}'", userId);
                return Optional.empty();
            }
            userDAO.updateLastLogin(user.getUserId());
            log.info("Successful login: {}", user);
            return Optional.of(user);
        } catch (SQLException e) {
            log.error("DB error during login for '{}'", userId, e);
            return Optional.empty();
        }
    }

    // ── Password management ────────────────────────────────────────────────────

    public String hashPassword(String rawPass) {
        return BCrypt.hashpw(rawPass, BCrypt.gensalt(BCRYPT_COST));
    }

    public boolean checkPassword(String rawPass, String hash) {
        return BCrypt.checkpw(rawPass, hash);
    }

    public void changePassword(String userId, String newRawPass) throws SQLException {
        Optional<User> opt = userDAO.findByUserId(userId);
        if (opt.isEmpty()) throw new IllegalArgumentException("User not found: " + userId);
        User user = opt.get();
        user.setPasswordHash(hashPassword(newRawPass));
        userDAO.update(user);
        log.info("Password changed for {}", userId);
    }

    // ── User management (admin only) ──────────────────────────────────────────

    public User createSalesman(String fullName, String rawPass, String branchCode,
                               int counterNumber) throws SQLException {
        String salesmanId = userDAO.nextSalesmanId();
        String hash       = hashPassword(rawPass);
        User u = new User(salesmanId, fullName, hash, UserRole.SALESMAN, branchCode, counterNumber);
        userDAO.insert(u);
        log.info("Created salesman: {}", u);
        return u;
    }

    public User createAdmin(String rawPass, String branchCode) throws SQLException {
        String hash = hashPassword(rawPass);
        User u = new User("ADMIN", "Administrator", hash, UserRole.BRANCH_HEAD, branchCode, 0);
        userDAO.insert(u);
        log.info("Created ADMIN user");
        return u;
    }

    public boolean adminExists() {
        try {
            return userDAO.findByUserId("ADMIN").isPresent();
        } catch (SQLException e) {
            return false;
        }
    }
}
