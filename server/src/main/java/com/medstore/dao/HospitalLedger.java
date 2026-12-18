package com.medstore.dao;

import com.medstore.config.DatabaseConfig;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collection;

/**
 * Keeps the stored totals of hospital invoices and hospitals in step with the allocations.
 * Every figure is recomputed from the rows (never adjusted by a delta), so a bounced cheque,
 * a write-off or a repair always ends with the same numbers.
 *
 * <ul>
 *   <li>invoice paid / deducted / written off = allocations without a receipt or whose receipt is CLEARED</li>
 *   <li>invoice status = PAID / DISPUTED / PARTIAL from the money, else its stage (CANCELLED, DRAFT kept)</li>
 *   <li>hospital on-account = cleared receipts − what they allocated;
 *       balance = outstanding of its invoices − on-account</li>
 * </ul>
 * Not remote-callable (every method takes a Connection).
 */
public final class HospitalLedger {

    private HospitalLedger() {}

    private static final String COUNTED =
        " FROM hospital_allocations a LEFT JOIN hospital_receipts r ON r.id = a.receipt_id " +
        " WHERE a.invoice_id = i.id AND (a.receipt_id IS NULL OR r.status = 'CLEARED')";

    private static final String RECALC_INVOICES =
        "UPDATE hospital_invoices i SET " +
        " i.amount_paid = (SELECT COALESCE(SUM(a.amount),0)" + COUNTED + ")," +
        " i.deducted    = (SELECT COALESCE(SUM(a.wht_income + a.wht_sales + a.penalty),0)" + COUNTED + ")," +
        " i.written_off = (SELECT COALESCE(SUM(a.written_off),0)" + COUNTED + ")," +
        " i.disputed_amount = LEAST(i.disputed_amount, GREATEST(i.total_amount - i.amount_paid - i.deducted - i.written_off, 0))," +
        " i.status = CASE WHEN i.status IN ('CANCELLED','DRAFT') THEN i.status" +
        "                 WHEN i.total_amount - i.amount_paid - i.deducted - i.written_off <= 0 THEN 'PAID'" +
        "                 WHEN i.disputed_amount > 0 THEN 'DISPUTED'" +
        "                 WHEN i.amount_paid + i.deducted + i.written_off > 0 THEN 'PARTIAL'" +
        "                 ELSE i.stage END," +
        " i.ledger_v = 1";

    private static final String RECALC_CUSTOMERS =
        "UPDATE hospital_customers c SET " +
        " c.on_account = GREATEST(0," +
        "   (SELECT COALESCE(SUM(r.amount),0) FROM hospital_receipts r WHERE r.customer_id = c.id AND r.status = 'CLEARED')" +
        " - (SELECT COALESCE(SUM(a.amount),0) FROM hospital_allocations a JOIN hospital_receipts r ON r.id = a.receipt_id" +
        "     WHERE r.customer_id = c.id AND r.status = 'CLEARED'))," +
        " c.current_balance =" +
        "   (SELECT COALESCE(SUM(GREATEST(i.total_amount - i.amount_paid - i.deducted - i.written_off, 0)),0)" +
        "      FROM hospital_invoices i WHERE i.customer_id = c.id AND i.status NOT IN ('CANCELLED','DRAFT'))" +
        " - c.on_account";

    /** Recomputes the given invoices (and nothing else). */
    public static void recalcInvoices(Connection c, Collection<Long> invoiceIds) throws SQLException {
        if (invoiceIds == null || invoiceIds.isEmpty()) return;
        try (PreparedStatement ps = c.prepareStatement(RECALC_INVOICES + " WHERE i.id = ?")) {
            for (Long id : invoiceIds) { ps.setLong(1, id); ps.addBatch(); }
            ps.executeBatch();
        }
    }

    public static void recalcCustomer(Connection c, long customerId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(RECALC_CUSTOMERS + " WHERE c.id = ?")) {
            ps.setLong(1, customerId);
            ps.executeUpdate();
        }
    }

    /** Whole database: run at every server start after the migrations (cheap; repairs any drift). */
    public static void recalcAll() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection(); Statement st = c.createStatement()) {
            st.executeUpdate(RECALC_INVOICES);
            st.executeUpdate(RECALC_CUSTOMERS);
        }
    }
}
