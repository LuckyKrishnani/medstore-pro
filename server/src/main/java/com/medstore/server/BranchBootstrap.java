package com.medstore.server;

import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.dao.UserDAO;
import com.medstore.service.AuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Runs once at every server start (idempotent):
 *  1. makes sure the main branch exists in the branch registry and is flagged main;
 *  2. assigns every row that has no branch yet to the main branch (data from the
 *     old single-shop / LAN version keeps working, owned by head office);
 *  3. on a brand-new database, creates the first ADMIN from ADMIN_INITIAL_PASSWORD.
 */
final class BranchBootstrap {

    private static final Logger log = LoggerFactory.getLogger(BranchBootstrap.class);

    /** Tables whose rows belong to a branch. */
    private static final String[] BRANCH_TABLES = {
        "medicines", "bills", "bills_warm", "cash_flow", "purchases", "sale_returns",
        "supplier_returns", "purchase_orders", "hospital_invoices", "counter_closings",
        "udhar_payments", "hospital_payments", "users", "counter_status",
        "customers", "hospital_customers"
    };

    private BranchBootstrap() {}

    static void run() {
        String main = AppConfig.getMainBranchCode().trim().toUpperCase();
        try (Connection c = DatabaseConfig.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO branches (code, name, is_main, is_active) VALUES (?, ?, 1, 1) " +
                    "ON DUPLICATE KEY UPDATE is_main = 1, is_active = 1")) {
                ps.setString(1, main);
                ps.setString(2, AppConfig.get("main.branch.name", "Main Branch"));
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE branches SET is_main = 0 WHERE code <> ?")) {
                ps.setString(1, main);
                ps.executeUpdate();
            }
            for (String t : BRANCH_TABLES) {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE " + t + " SET branch_code = ? WHERE branch_code IS NULL OR branch_code = ''")) {
                    ps.setString(1, main);
                    int n = ps.executeUpdate();
                    if (n > 0) log.info("Assigned {} existing {} rows to main branch {}", n, t, main);
                } catch (SQLException e) {
                    log.debug("Skipping {}: {}", t, e.getMessage());   // table not present yet
                }
            }
            // Branches referenced by users/bills but missing from the registry (old LAN setups)
            try (Statement st = c.createStatement()) {
                st.executeUpdate(
                    "INSERT IGNORE INTO branches (code, name, is_main, is_active) " +
                    "SELECT DISTINCT u.branch_code, u.branch_code, 0, 1 FROM users u " +
                    "WHERE u.branch_code IS NOT NULL AND u.branch_code <> ''");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Branch bootstrap failed: " + e.getMessage(), e);
        }

        createFirstAdminIfEmpty(main);
    }

    private static void createFirstAdminIfEmpty(String mainBranch) {
        try {
            if (new UserDAO().anyUserExists()) return;
            String pw = AppConfig.get("admin.initial.password", "");
            if (pw.length() < 8) {
                log.warn("Database has no users. Set ADMIN_INITIAL_PASSWORD (8+ characters) and restart " +
                         "to create the first ADMIN login.");
                return;
            }
            new AuthService().createAdmin(pw, mainBranch);
            log.info("Created first ADMIN user for main branch {}. Change its password after first login, " +
                     "then remove ADMIN_INITIAL_PASSWORD.", mainBranch);
        } catch (SQLException e) {
            log.error("Could not create first ADMIN: {}", e.getMessage());
        }
    }
}
