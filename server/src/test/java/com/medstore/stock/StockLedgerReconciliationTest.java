package com.medstore.stock;

import com.medstore.config.DatabaseConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * BT-22 — ledger reconciliation, run by every build (mvn test / install) against the database named
 * by the DB_HOST / DB_PORT / DB_NAME / DB_USER / DB_PASSWORD environment variables; SKIPPED when
 * they are not set or the database is not reachable.
 * <ul>
 *   <li>every batch's quantity equals the sum of its stock movements;</li>
 *   <li>no batch is negative;</li>
 *   <li>each medicine's usable + expired stock equals the sum of its batches, and the split
 *       matches the batches' expiry dates.</li>
 * </ul>
 */
@DisplayName("BT-22 stock ledger reconciliation")
class StockLedgerReconciliationTest {

    private static boolean db;

    @BeforeAll
    static void connect() {
        // Only against a database named in the environment (DB_HOST …), never implicitly against the live one
        if (System.getenv("DB_HOST") == null) {
            System.out.println("[StockLedgerReconciliationTest] DB_HOST not set — SKIPPED");
            return;
        }
        try {
            DatabaseConfig.init();
        } catch (Exception e) { /* already initialised or unreachable: checked below */ }
        try (Connection c = DatabaseConfig.getConnection()) {
            db = c != null && !c.isClosed();
        } catch (Exception e) {
            db = false;
            System.out.println("[StockLedgerReconciliationTest] Database not available — SKIPPED (" + e.getMessage() + ")");
        }
        // A throw-away database starts empty, and this test may be the first to use it
        String name = System.getenv("DB_NAME");
        if (db && name != null && name.endsWith("_test")) com.medstore.config.SchemaInitializer.run();
    }

    private static List<String> rows(String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            int n = rs.getMetaData().getColumnCount();
            while (rs.next() && out.size() < 20) {
                StringBuilder s = new StringBuilder();
                for (int i = 1; i <= n; i++) s.append(i > 1 ? ", " : "").append(rs.getMetaData().getColumnLabel(i)).append('=').append(rs.getString(i));
                out.add(s.toString());
            }
        }
        return out;
    }

    @Test
    @DisplayName("every batch equals the sum of its movements")
    void batchesMatchMovements() throws Exception {
        assumeTrue(db, "database not reachable");
        List<String> bad = rows(
            "SELECT b.id AS batch, b.medicine_id, b.batch_number, b.quantity, COALESCE(m.s,0) AS ledger " +
            "FROM medicine_batches b LEFT JOIN (SELECT batch_id, SUM(qty_change) s FROM stock_movements " +
            "  WHERE batch_id IS NOT NULL GROUP BY batch_id) m ON m.batch_id = b.id " +
            "WHERE ABS(b.quantity - COALESCE(m.s,0)) > 0.0001");
        assertTrue(bad.isEmpty(), "Batches out of step with the ledger:\n" + String.join("\n", bad));
    }

    @Test
    @DisplayName("no batch below zero")
    void noNegativeBatches() throws Exception {
        assumeTrue(db, "database not reachable");
        List<String> bad = rows("SELECT id, medicine_id, batch_number, quantity FROM medicine_batches WHERE quantity < 0");
        assertTrue(bad.isEmpty(), "Negative batches:\n" + String.join("\n", bad));
    }

    @Test
    @DisplayName("usable + expired stock equals the batches, split by expiry")
    void medicineTotalsMatchBatches() throws Exception {
        assumeTrue(db, "database not reachable");
        List<String> bad = rows(
            "SELECT m.id, m.name, m.stock_quantity, m.expired_quantity, " +
            "  COALESCE(SUM(CASE WHEN b.expiry_date IS NULL OR b.expiry_date >= CURDATE() THEN b.quantity END),0) AS usable, " +
            "  COALESCE(SUM(CASE WHEN b.expiry_date < CURDATE() THEN b.quantity END),0) AS expired " +
            "FROM medicines m JOIN medicine_batches b ON b.medicine_id = m.id " +
            "GROUP BY m.id, m.name, m.stock_quantity, m.expired_quantity " +
            "HAVING ABS(m.stock_quantity - usable) > 0.0001 OR ABS(m.expired_quantity - expired) > 0.0001");
        assertTrue(bad.isEmpty(), "Medicine totals out of step with their batches:\n" + String.join("\n", bad));
    }
}
