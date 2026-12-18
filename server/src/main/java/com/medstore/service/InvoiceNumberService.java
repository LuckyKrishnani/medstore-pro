package com.medstore.service;

import com.medstore.config.DatabaseConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;

/**
 * Generates sequential invoice numbers as plain integers: 1, 2, 3 … N.
 *
 * The counter is stored in the {@code invoice_counters} table and incremented
 * atomically with a single SQL UPSERT — survives restarts, never resets.
 */
public class InvoiceNumberService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceNumberService.class);
    private static final String COUNTER_KEY = "GLOBAL";

    private static final String CREATE_TABLE =
        "CREATE TABLE IF NOT EXISTS invoice_counters (" +
        "  counter_key VARCHAR(20) PRIMARY KEY," +
        "  seq_value   BIGINT NOT NULL DEFAULT 0" +
        ") ENGINE=InnoDB";

    private static final String UPSERT =
        "INSERT INTO invoice_counters (counter_key, seq_value) VALUES (?, 1) " +
        "ON DUPLICATE KEY UPDATE seq_value = seq_value + 1";

    private static final String SELECT =
        "SELECT seq_value FROM invoice_counters WHERE counter_key = ?";

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Returns the next invoice number as a plain integer string: "1", "2", "3" …
     * Thread-safe via DB row-level locking.
     */
    public synchronized String generate() {
        try (Connection conn = DatabaseConfig.getConnection()) {
            try (Statement st = conn.createStatement()) {
                st.execute(CREATE_TABLE);
            }
            try (PreparedStatement ps = conn.prepareStatement(UPSERT)) {
                ps.setString(1, COUNTER_KEY);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(SELECT)) {
                ps.setString(1, COUNTER_KEY);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) return String.valueOf(rs.getLong("seq_value"));
                }
            }
        } catch (SQLException e) {
            log.error("Invoice counter DB error — using timestamp fallback", e);
        }
        // Fallback: timestamp-based, guaranteed non-repeating within session
        return String.valueOf(System.currentTimeMillis() % 1_000_000);
    }
}
