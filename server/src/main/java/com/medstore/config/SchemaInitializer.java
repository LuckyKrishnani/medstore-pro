package com.medstore.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs schema.sql and migration scripts on every startup.
 * All CREATE TABLE / ALTER TABLE use IF NOT EXISTS so they are safe to re-run.
 * Individual statement errors are logged as warnings (never fatal) so the app
 * can still start even if some optional DDL fails (e.g. duplicate index).
 */
public final class SchemaInitializer {

    private static final Logger log = LoggerFactory.getLogger(SchemaInitializer.class);

    private SchemaInitializer() {}

    /**
     * Runs all bundled SQL scripts in order.
     * Call once after DatabaseConfig.init().
     */
    public static void run() {
        log.info("Running schema initializer…");
        executeScript("/sql/schema.sql");
        executeScript("/sql/migrate_new_tables.sql");
        executeScript("/sql/migrate_supplier_returns.sql");
        executeScript("/sql/migrate_smart_orders.sql");
        executeScript("/sql/migrate_hospital_supply.sql");
        executeScript("/sql/migrate_multi_branch.sql");
        executeScript("/sql/migrate_phase2.sql");
        executeScript("/sql/migrate_rbac.sql");
        executeScript("/sql/migrate_hospital_receipts.sql");
        executeScript("/sql/migrate_batches.sql");
        executeScript("/sql/migrate_strips.sql");
        executeScript("/sql/migrate_returns.sql");
        executeScript("/sql/migrate_releases.sql");
        executeScript("/sql/migrate_bill_scans.sql");
        executeScript("/sql/migrate_quotations.sql");
        executeScript("/sql/migrate_revisions.sql");
        executeScript("/sql/migrate_lists.sql");
        runInlineAlters();
        try { com.medstore.dao.HospitalLedger.recalcAll(); }
        catch (Exception e) { log.warn("Hospital ledger recalculation failed: {}", e.getMessage()); }
        log.info("Schema initializer complete.");
    }

    // ── Execute a classpath SQL script ───────────────────────────────────────

    private static void executeScript(String resourcePath) {
        InputStream is = SchemaInitializer.class.getResourceAsStream(resourcePath);
        if (is == null) {
            log.warn("SQL script not found on classpath: {}", resourcePath);
            return;
        }
        List<String> statements = splitStatements(is, resourcePath);
        int ok = 0, skip = 0;
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement()) {
            for (String sql : statements) {
                try {
                    st.execute(sql);
                    ok++;
                } catch (SQLException e) {
                    // Ignore "already exists" and "Duplicate column" errors — safe to skip
                    String msg = e.getMessage();
                    if (msg != null && (
                            msg.contains("already exists") ||
                            msg.contains("Duplicate column") ||
                            msg.contains("Duplicate key name") ||
                            msg.contains("Multiple primary key") ||
                            msg.contains("Can't DROP") ||
                            msg.contains("doesn't exist") ||
                            e.getErrorCode() == 1060 ||   // Duplicate column name
                            e.getErrorCode() == 1061 ||   // Duplicate key name
                            e.getErrorCode() == 1050 ||   // Table already exists
                            e.getErrorCode() == 1091)) {  // Can't DROP ... check that it exists
                        skip++;
                    } else {
                        log.warn("[{}] Statement failed ({}): {}", resourcePath, e.getErrorCode(), msg);
                        skip++;
                    }
                }
            }
        } catch (Exception e) {
            log.error("Failed to execute script {}: {}", resourcePath, e.getMessage());
        }
        log.info("[{}] {} executed, {} skipped/ignored", resourcePath, ok, skip);
    }

    // ── Inline alters for columns added after the original scripts ────────────

    private static void runInlineAlters() {
        String[] alters = {
            // suppliers: company name (distributor's registered company)
            "ALTER TABLE suppliers ADD COLUMN company_name    VARCHAR(200) NULL",
            // purchase_items: sale_price + mrp for inventory price update on purchase
            "ALTER TABLE purchase_items ADD COLUMN sale_price DECIMAL(10,2) NULL",
            "ALTER TABLE purchase_items ADD COLUMN mrp        DECIMAL(10,2) NULL",
            // bills: the POS offers EasyPaisa; the original enum did not allow it (bills failed to save)
            "ALTER TABLE bills MODIFY COLUMN payment_method ENUM('CASH','CARD','CREDIT','UPI','EASYPAISA') DEFAULT 'CASH'",
            // counter_closings (added by CounterClosingDAO if it exists)
            // invoice_number_seq (added by InvoiceNumberService)
        };
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement()) {
            for (String sql : alters) {
                try { st.execute(sql); }
                catch (SQLException e) {
                    if (e.getErrorCode() != 1060 && e.getErrorCode() != 1061) {
                        log.debug("Inline alter skipped: {}", e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Inline alters failed: {}", e.getMessage());
        }
    }

    /**
     * The scripts can also be run by hand in a MySQL client, so they start with
     * {@code CREATE DATABASE medstore; USE medstore;}. Run here they would send every
     * table to a database called "medstore" whatever DB_NAME says, and a server set up
     * with another name would start with no tables. The server is already connected to
     * the database it should use, so those statements are left out.
     */
    static boolean switchesDatabase(String stmt) {
        String s = stmt.trim().toUpperCase(java.util.Locale.ROOT);
        return s.startsWith("USE ") || s.equals("USE")
            || s.startsWith("CREATE DATABASE") || s.startsWith("CREATE SCHEMA");
    }

    // ── Split SQL file into individual statements on `;` boundaries ──────────

    private static List<String> splitStatements(InputStream is, String resourcePath) {
        List<String> result = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder current = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                // Skip full-line comments
                if (trimmed.startsWith("--") || trimmed.startsWith("#") || trimmed.isEmpty()) {
                    continue;
                }
                // Strip inline comments
                int commentIdx = trimmed.indexOf("--");
                if (commentIdx > 0) trimmed = trimmed.substring(0, commentIdx).trim();

                current.append(trimmed).append(' ');

                if (trimmed.endsWith(";")) {
                    String stmt = current.toString().trim();
                    // Remove trailing semicolon — JDBC doesn't need it
                    stmt = stmt.substring(0, stmt.length() - 1).trim();
                    if (!stmt.isEmpty() && !switchesDatabase(stmt)) result.add(stmt);
                    current.setLength(0);
                }
            }
            // Any remaining non-empty statement without trailing semicolon
            String remaining = current.toString().trim();
            if (!remaining.isEmpty()) result.add(remaining);
        } catch (Exception e) {
            log.error("Failed to read SQL script {}: {}", resourcePath, e.getMessage());
        }
        return result;
    }
}
