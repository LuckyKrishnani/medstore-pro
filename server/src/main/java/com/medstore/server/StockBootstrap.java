package com.medstore.server;

import com.medstore.config.DatabaseConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.Statement;

/**
 * Runs at every server start, after {@link BranchBootstrap} (idempotent):
 *  1. gives every medicine that has stock but no batch rows an OPENING batch
 *     (its current stock, batch number and expiry), recorded in the stock ledger;
 *  2. resets negative stock left by the old version (which allowed it) to zero,
 *     with a ledger entry and an audit-log line so the correction is visible.
 */
final class StockBootstrap {

    private static final Logger log = LoggerFactory.getLogger(StockBootstrap.class);

    private StockBootstrap() {}

    static void run() {
        try (Connection c = DatabaseConfig.getConnection(); Statement st = c.createStatement()) {
            c.setAutoCommit(false);
            try {
                int opened = st.executeUpdate(
                    "INSERT INTO medicine_batches (medicine_id, branch_code, batch_number, expiry_date, quantity, " +
                    "purchase_price, mrp, source, sale_price) " +
                    "SELECT m.id, m.branch_code, COALESCE(m.batch_number,''), m.expiry_date, m.stock_quantity, " +
                    "       m.purchase_price, m.mrp, 'OPENING', m.sale_price " +
                    "FROM medicines m WHERE m.stock_quantity > 0 AND m.branch_code IS NOT NULL " +
                    "AND NOT EXISTS (SELECT 1 FROM medicine_batches b WHERE b.medicine_id = m.id)");
                st.executeUpdate(
                    "INSERT INTO stock_movements (branch_code, medicine_id, batch_id, qty_change, movement_type, ref_no, user_id) " +
                    "SELECT b.branch_code, b.medicine_id, b.id, b.quantity, 'OPENING', 'MIGRATION', 'SYSTEM' " +
                    "FROM medicine_batches b WHERE b.source = 'OPENING' " +
                    "AND NOT EXISTS (SELECT 1 FROM stock_movements s WHERE s.batch_id = b.id)");

                st.executeUpdate(
                    "INSERT INTO stock_movements (branch_code, medicine_id, batch_id, qty_change, movement_type, ref_no, user_id) " +
                    "SELECT m.branch_code, m.id, NULL, -m.stock_quantity, 'ADJUST', 'MIGRATION-NEGATIVE', 'SYSTEM' " +
                    "FROM medicines m WHERE m.stock_quantity < 0 AND m.branch_code IS NOT NULL");
                st.executeUpdate(
                    "INSERT INTO audit_log (branch_code, user_id, action, entity, entity_ref, old_value, new_value, details) " +
                    "SELECT m.branch_code, 'SYSTEM', 'STOCK_ADJUST', 'MEDICINE', CONCAT(m.id, ' ', m.name), " +
                    "       CAST(m.stock_quantity AS CHAR), '0', 'Negative stock from the old version reset to zero' " +
                    "FROM medicines m WHERE m.stock_quantity < 0 AND m.branch_code IS NOT NULL");
                int negatives = st.executeUpdate(
                    "UPDATE medicines SET stock_quantity = 0 WHERE stock_quantity < 0 AND branch_code IS NOT NULL");
                c.commit();
                if (opened > 0)    log.info("Created opening batches for {} medicines", opened);
                if (negatives > 0) log.warn("Reset negative stock to zero for {} medicines (see audit log)", negatives);
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        } catch (Exception e) {
            log.error("Stock bootstrap failed: {}", e.getMessage(), e);
        }
    }
}
