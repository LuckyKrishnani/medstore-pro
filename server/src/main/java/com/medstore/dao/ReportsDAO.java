package com.medstore.dao;

import com.medstore.config.DatabaseConfig;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Read-only queries powering the Reports window.
 * Returns plain Map lists that controllers bind to TableViews.
 */
public class ReportsDAO {

    // ── Sales Summary ─────────────────────────────────────────────────────────

    public List<Map<String, Object>> getSalesSummaryByDay(LocalDateTime from, LocalDateTime to) throws SQLException {
        String sql =
            "SELECT DATE(bill_date) AS sale_date, COUNT(*) AS bill_count, " +
            "SUM(total_amount) AS total_sales, SUM(discount_amount) AS total_discount " +
            "FROM bills WHERE bill_date BETWEEN ? AND ? AND status='COMPLETED' AND (@view_branch IS NULL OR branch_code = @view_branch) " +
            "GROUP BY DATE(bill_date) ORDER BY sale_date";
        return queryToList(sql, from, to);
    }

    public List<Map<String, Object>> getTopSellingMedicines(LocalDateTime from, LocalDateTime to, int limit) throws SQLException {
        String sql =
            "SELECT bi.medicine_name, SUM(bi.quantity) AS total_qty, " +
            "SUM(bi.line_total) AS total_revenue " +
            "FROM bill_items bi JOIN bills b ON b.id = bi.bill_id " +
            "WHERE b.bill_date BETWEEN ? AND ? AND b.status='COMPLETED' AND (@view_branch IS NULL OR b.branch_code = @view_branch) " +
            "GROUP BY bi.medicine_name ORDER BY total_qty DESC LIMIT " + limit;
        return queryToList(sql, from, to);
    }

    public List<Map<String, Object>> getSalesmanPerformance(LocalDateTime from, LocalDateTime to) throws SQLException {
        String sql =
            "SELECT b.salesman_user_id, u.full_name, COUNT(*) AS bill_count, " +
            "SUM(b.total_amount) AS total_sales " +
            "FROM bills b LEFT JOIN users u ON u.user_id = b.salesman_user_id " +
            "WHERE b.bill_date BETWEEN ? AND ? AND b.status='COMPLETED' AND (@view_branch IS NULL OR b.branch_code = @view_branch) " +
            "GROUP BY b.salesman_user_id, u.full_name ORDER BY total_sales DESC";
        return queryToList(sql, from, to);
    }

    /** Stock value batch by batch: usable quantity x the batch's own cost and selling price. */
    public List<Map<String, Object>> getInventoryValuation() throws SQLException {
        String sql =
            "SELECT m.name, b.batch_number, b.expiry_date, b.quantity AS stock_quantity, " +
            "COALESCE(b.purchase_price, m.purchase_price) AS purchase_price, " +
            "COALESCE(b.sale_price, m.sale_price) AS sale_price, " +
            "(b.quantity * COALESCE(b.purchase_price, m.purchase_price, 0)) AS purchase_value, " +
            "(b.quantity * COALESCE(b.sale_price, m.sale_price, 0)) AS sale_value, " +
            "c.name AS category " +
            "FROM medicine_batches b JOIN medicines m ON m.id = b.medicine_id " +
            "LEFT JOIN categories c ON c.id = m.category_id " +
            "WHERE m.is_active = TRUE AND b.quantity > 0 AND (b.expiry_date IS NULL OR b.expiry_date >= CURDATE()) " +
            "AND (@view_branch IS NULL OR b.branch_code = @view_branch) ORDER BY purchase_value DESC";
        return queryToList(sql);
    }

    /**
     * Dashboard figures. Readable by everyone (every role has a dashboard), so the money figures a
     * role may not see are blanked: month sales need reports.view, the cash balance finance.cashflow.
     */
    public Map<String, BigDecimal> getDashboardSummary() throws SQLException {
        Map<String, BigDecimal> m = dashboardSummary();
        if (com.medstore.util.SessionManager.scope() != null) {
            if (!com.medstore.util.SessionManager.access(com.medstore.model.Permission.REPORTS_VIEW).canRead()) {
                m.put("monthSales", BigDecimal.ZERO);
                m.put("lastMonthToDate", BigDecimal.ZERO);
            }
            if (!com.medstore.util.SessionManager.access(com.medstore.model.Permission.UDHAR_MANAGE).canRead()) {
                m.put("udharDue", BigDecimal.ZERO);
                m.put("udharCustomers", BigDecimal.ZERO);
            }
            if (!com.medstore.util.SessionManager.access(com.medstore.model.Permission.FINANCE_CASHFLOW).canRead()) {
                m.put("cashBalance", BigDecimal.ZERO);
            }
        }
        return m;
    }

    private Map<String, BigDecimal> dashboardSummary() throws SQLException {
        Map<String, BigDecimal> summary = new LinkedHashMap<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement()) {

            try (ResultSet rs = st.executeQuery(
                "SELECT COALESCE(SUM(total_amount),0) FROM bills WHERE DATE(bill_date)=CURDATE() AND status='COMPLETED' AND (@view_branch IS NULL OR branch_code = @view_branch)")) {
                summary.put("todaySales", rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO);
            }
            try (ResultSet rs = st.executeQuery(
                "SELECT COALESCE(SUM(total_amount),0) FROM bills " +
                "WHERE MONTH(bill_date)=MONTH(CURDATE()) AND YEAR(bill_date)=YEAR(CURDATE()) AND status='COMPLETED' AND (@view_branch IS NULL OR branch_code = @view_branch)")) {
                summary.put("monthSales", rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO);
            }
            try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(*) FROM medicines WHERE is_active=TRUE AND from_catalog=0 AND stock_quantity<=minimum_stock AND (@view_branch IS NULL OR branch_code = @view_branch)")) {
                summary.put("lowStockCount", rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO);
            }
            try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(DISTINCT b.medicine_id) FROM medicine_batches b WHERE b.quantity>0 AND b.expiry_date BETWEEN CURDATE() AND DATE_ADD(CURDATE(),INTERVAL 60 DAY) AND (@view_branch IS NULL OR b.branch_code = @view_branch)")) {
                summary.put("expiringSoonCount", rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO);
            }
            try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(*) FROM medicines WHERE is_active=TRUE AND expired_quantity>0 AND (@view_branch IS NULL OR branch_code = @view_branch)")) {
                summary.put("expiredCount", rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO);
            }
            try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(*) FROM bills WHERE DATE(bill_date)=CURDATE() AND status='COMPLETED' AND (@view_branch IS NULL OR branch_code = @view_branch)")) {
                summary.put("todayBillCount", rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO);
            }
            // yesterday, for the "vs yesterday" line on the KPI cards
            try (ResultSet rs = st.executeQuery(
                "SELECT COALESCE(SUM(total_amount),0), COUNT(*) FROM bills WHERE DATE(bill_date)=DATE_SUB(CURDATE(),INTERVAL 1 DAY) AND status='COMPLETED' AND (@view_branch IS NULL OR branch_code = @view_branch)")) {
                boolean r = rs.next();
                summary.put("yesterdaySales", r ? rs.getBigDecimal(1) : BigDecimal.ZERO);
                summary.put("yesterdayBillCount", r ? rs.getBigDecimal(2) : BigDecimal.ZERO);
            }
            // month to date vs the same days of last month
            try (ResultSet rs = st.executeQuery(
                "SELECT COALESCE(SUM(total_amount),0) FROM bills WHERE bill_date >= DATE_FORMAT(DATE_SUB(CURDATE(),INTERVAL 1 MONTH),'%Y-%m-01') " +
                "AND bill_date < DATE_ADD(DATE_SUB(CURDATE(),INTERVAL 1 MONTH), INTERVAL 1 DAY) AND status='COMPLETED' AND (@view_branch IS NULL OR branch_code = @view_branch)")) {
                summary.put("lastMonthToDate", rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO);
            }
            try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(*), COALESCE(SUM(current_balance),0) FROM customers WHERE is_active=TRUE AND current_balance>0 AND (@view_branch IS NULL OR branch_code = @view_branch)")) {
                boolean r = rs.next();
                summary.put("udharCustomers", r ? rs.getBigDecimal(1) : BigDecimal.ZERO);
                summary.put("udharDue", r ? rs.getBigDecimal(2) : BigDecimal.ZERO);
            }
            try (ResultSet rs = st.executeQuery(
                "SELECT COALESCE(SUM(cf.running_balance),0) FROM cash_flow cf JOIN (" +
                "  SELECT MAX(id) AS last_id FROM cash_flow WHERE (@view_branch IS NULL OR branch_code = @view_branch) GROUP BY branch_code" +
                ") t ON t.last_id = cf.id")) {
                summary.put("cashBalance", rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO);
            }
        }
        return summary;
    }

    // ── Profit / Loss ─────────────────────────────────────────────────────────

    public List<Map<String, Object>> getProfitLoss(LocalDateTime from, LocalDateTime to) throws SQLException {
        String sql =
            "SELECT DATE(b.bill_date) AS sale_date, " +
            "SUM(bi.line_total) AS total_revenue, " +
            "SUM(bi.quantity * COALESCE(m.purchase_price, 0)) AS total_cost, " +
            "SUM(bi.line_total) - SUM(bi.quantity * COALESCE(m.purchase_price, 0)) AS gross_profit " +
            "FROM bill_items bi " +
            "JOIN bills b ON b.id = bi.bill_id " +
            "LEFT JOIN medicines m ON m.id = bi.medicine_id " +
            "WHERE b.bill_date BETWEEN ? AND ? AND b.status='COMPLETED' AND (@view_branch IS NULL OR b.branch_code = @view_branch) " +
            "GROUP BY DATE(b.bill_date) ORDER BY sale_date";
        return queryToList(sql, from, to);
    }

    // ── Expiry Report ─────────────────────────────────────────────────────────

    /** Batches on the shelf that are expired or expire within {@code withinDays} days (batch by batch). */
    public List<Map<String, Object>> getExpiryReport(int withinDays) throws SQLException {
        String sql =
            "SELECT m.name, b.batch_number, b.quantity AS stock_quantity, b.expiry_date, " +
            "COALESCE(b.sale_price, m.sale_price) AS sale_price, c.name AS category, m.rack_location, " +
            "DATEDIFF(b.expiry_date, CURDATE()) AS days_left, " +
            "IF(b.expiry_date < CURDATE(), 'EXPIRED', 'NEAR EXPIRY') AS status, " +
            "COALESCE(sb.name, sm.name) AS distributor, " +
            "(b.quantity * COALESCE(b.purchase_price, m.purchase_price, 0)) AS cost_value " +
            "FROM medicine_batches b JOIN medicines m ON m.id = b.medicine_id " +
            "LEFT JOIN categories c ON c.id = m.category_id " +
            "LEFT JOIN suppliers sb ON sb.id = b.supplier_id LEFT JOIN suppliers sm ON sm.id = m.supplier_id " +
            "WHERE m.is_active = TRUE AND b.quantity > 0 AND b.expiry_date IS NOT NULL " +
            "AND b.expiry_date <= DATE_ADD(CURDATE(), INTERVAL ? DAY) " +
            "AND (@view_branch IS NULL OR b.branch_code = @view_branch) " +
            "ORDER BY b.expiry_date, m.name";
        return queryToList(sql, withinDays);
    }

    /**
     * "Return to distributor" list: batches that are expired or expire within {@code withinDays}
     * days, grouped by the distributor they were bought from (the batch's supplier, else the
     * medicine's usual supplier), so they can be sent back in time.
     */
    public List<Map<String, Object>> getReturnToDistributor(int withinDays) throws SQLException {
        String sql =
            "SELECT COALESCE(sb.name, sm.name, '(no distributor)') AS distributor, " +
            "COALESCE(b.supplier_id, m.supplier_id) AS supplier_id, b.id AS batch_id, m.id AS medicine_id, " +
            "m.name, b.batch_number, b.expiry_date, DATEDIFF(b.expiry_date, CURDATE()) AS days_left, " +
            "b.quantity, COALESCE(b.purchase_price, m.purchase_price) AS purchase_price, " +
            "(b.quantity * COALESCE(b.purchase_price, m.purchase_price, 0)) AS value, b.purchase_ref " +
            "FROM medicine_batches b JOIN medicines m ON m.id = b.medicine_id " +
            "LEFT JOIN suppliers sb ON sb.id = b.supplier_id LEFT JOIN suppliers sm ON sm.id = m.supplier_id " +
            "WHERE b.quantity > 0 AND b.expiry_date IS NOT NULL " +
            "AND b.expiry_date <= DATE_ADD(CURDATE(), INTERVAL ? DAY) " +
            "AND (@view_branch IS NULL OR b.branch_code = @view_branch) " +
            "ORDER BY distributor, b.expiry_date, m.name";
        return queryToList(sql, withinDays);
    }

    /**
     * Batch recall: every bill, hospital invoice and branch transfer that received this batch
     * number (all medicines, or one medicine when {@code medicineId} > 0), with the customer and
     * phone. Covers older bills too, through the batch text kept on their lines.
     */
    public List<Map<String, Object>> getBatchRecall(String batchNumber, long medicineId) throws SQLException {
        String bn = com.medstore.model.BatchRules.normaliseBatchNo(batchNumber);
        if (bn.isEmpty()) return new ArrayList<>();
        String sql =
            "SELECT * FROM (" +
            // tracked sales, hospital supplies and transfers (stock ledger)
            " SELECT CASE s.movement_type WHEN 'SALE' THEN 'POS bill' WHEN 'HOSPITAL_SUPPLY' THEN 'Hospital invoice' " +
            "        ELSE 'Branch transfer' END AS doc_type, s.created_at AS doc_date, s.ref_no AS doc_no, " +
            "   CASE s.movement_type WHEN 'SALE' THEN bl.customer_name WHEN 'HOSPITAL_SUPPLY' THEN hi.customer_name " +
            "        ELSE tr.to_branch END AS customer, " +
            "   CASE s.movement_type WHEN 'SALE' THEN cu.phone WHEN 'HOSPITAL_SUPPLY' THEN hc.phone ELSE NULL END AS phone, " +
            "   m.name AS medicine, mb.batch_number, mb.expiry_date, -s.qty_change AS quantity, " +
            "   COALESCE(bl.status, hi.status, tr.status) AS doc_status, s.branch_code " +
            " FROM stock_movements s JOIN medicine_batches mb ON mb.id = s.batch_id JOIN medicines m ON m.id = s.medicine_id " +
            " LEFT JOIN bills bl ON s.movement_type = 'SALE' AND bl.invoice_number = s.ref_no AND bl.branch_code = s.branch_code " +
            " LEFT JOIN customers cu ON cu.id = bl.customer_id " +
            " LEFT JOIN hospital_invoices hi ON s.movement_type = 'HOSPITAL_SUPPLY' AND hi.invoice_number = s.ref_no " +
            "        AND hi.branch_code = s.branch_code " +
            " LEFT JOIN hospital_customers hc ON hc.id = hi.customer_id " +
            " LEFT JOIN stock_transfers tr ON s.movement_type = 'TRANSFER_OUT' AND tr.transfer_no = s.ref_no " +
            " WHERE s.movement_type IN ('SALE','HOSPITAL_SUPPLY','TRANSFER_OUT') AND s.qty_change < 0 " +
            "   AND mb.batch_number = ? AND (? = 0 OR s.medicine_id = ?) " +
            "   AND (@view_branch IS NULL OR s.branch_code = @view_branch) " +
            " UNION ALL " +
            // older POS bills: batch kept only as text on the line ("B12" or "B12+B13")
            " SELECT 'POS bill (old)', bl.bill_date, bl.invoice_number, bl.customer_name, cu.phone, bi.medicine_name, " +
            "   bi.batch_number, NULL, bi.quantity, bl.status, bl.branch_code " +
            " FROM bill_items bi JOIN bills bl ON bl.id = bi.bill_id LEFT JOIN customers cu ON cu.id = bl.customer_id " +
            " WHERE FIND_IN_SET(?, REPLACE(REPLACE(UPPER(bi.batch_number), ' ', ''), '+', ',')) > 0 " +
            "   AND (? = 0 OR bi.medicine_id = ?) " +
            "   AND NOT EXISTS (SELECT 1 FROM bill_item_batches x WHERE x.bill_item_id = bi.id) " +
            "   AND NOT EXISTS (SELECT 1 FROM stock_movements s2 WHERE s2.movement_type = 'SALE' " +
            "                   AND s2.ref_no = bl.invoice_number AND s2.branch_code = bl.branch_code) " +
            "   AND (@view_branch IS NULL OR bl.branch_code = @view_branch) " +
            " UNION ALL " +
            // older hospital invoices: batch typed on the line, no stock taken
            " SELECT 'Hospital invoice (old)', hi.invoice_date, hi.invoice_number, hi.customer_name, hc.phone, " +
            "   it.description, it.batch_no, NULL, it.qty, hi.status, hi.branch_code " +
            " FROM hospital_invoice_items it JOIN hospital_invoices hi ON hi.id = it.invoice_id " +
            " LEFT JOIN hospital_customers hc ON hc.id = hi.customer_id " +
            " WHERE it.batch_id IS NULL AND UPPER(REPLACE(it.batch_no, ' ', '')) = ? " +
            "   AND (? = 0 OR it.medicine_id = ?) " +
            "   AND (@view_branch IS NULL OR hi.branch_code = @view_branch) " +
            ") r ORDER BY doc_date DESC";
        return queryToList(sql, bn, medicineId, medicineId, bn, medicineId, medicineId, bn, medicineId, medicineId);
    }

    // ── Low Stock Report ──────────────────────────────────────────────────────

    public List<Map<String, Object>> getLowStockReport() throws SQLException {
        String sql =
            "SELECT m.name, m.batch_number, m.stock_quantity, m.minimum_stock, " +
            "m.sale_price, c.name AS category, m.rack_location, " +
            "(m.minimum_stock - m.stock_quantity) AS reorder_qty " +
            "FROM medicines m LEFT JOIN categories c ON c.id = m.category_id " +
            "WHERE m.is_active = TRUE AND m.from_catalog = 0 AND m.stock_quantity <= m.minimum_stock AND (@view_branch IS NULL OR m.branch_code = @view_branch) " +
            "ORDER BY m.stock_quantity";
        return queryToList(sql);
    }

    // ── Customer Purchase Trends ──────────────────────────────────────────────

    public List<Map<String, Object>> getCustomerTrends(LocalDateTime from, LocalDateTime to) throws SQLException {
        String sql =
            "SELECT b.customer_name, COALESCE(b.customer_id, 0) AS customer_id, " +
            "COUNT(*) AS total_bills, SUM(b.total_amount) AS total_spent, " +
            "AVG(b.total_amount) AS avg_bill_value " +
            "FROM bills b " +
            "WHERE b.bill_date BETWEEN ? AND ? AND b.status='COMPLETED' AND (@view_branch IS NULL OR b.branch_code = @view_branch) " +
            "AND b.customer_name != 'Walk-in' " +
            "GROUP BY b.customer_name, b.customer_id " +
            "ORDER BY total_spent DESC LIMIT 50";
        return queryToList(sql, from, to);
    }

    // ── Dead Stock (not sold in last N days) ──────────────────────────────────

    public List<Map<String, Object>> getDeadStock(int notSoldInDays) throws SQLException {
        String sql =
            "SELECT m.name, m.batch_number, m.stock_quantity, " +
            "m.purchase_price, m.sale_price, c.name AS category, " +
            "(m.stock_quantity * m.purchase_price) AS stock_value, " +
            "MAX(b.bill_date) AS last_sale_date " +
            "FROM medicines m " +
            "LEFT JOIN categories c ON c.id = m.category_id " +
            "LEFT JOIN bill_items bi ON bi.medicine_id = m.id " +
            "LEFT JOIN bills b ON b.id = bi.bill_id AND b.status='COMPLETED' " +
            "WHERE m.is_active = TRUE AND m.stock_quantity > 0 AND (@view_branch IS NULL OR m.branch_code = @view_branch) " +
            "GROUP BY m.id, m.name, m.batch_number, m.stock_quantity, " +
            "         m.purchase_price, m.sale_price, c.name " +
            "HAVING last_sale_date IS NULL OR last_sale_date < DATE_SUB(CURDATE(), INTERVAL ? DAY) " +
            "ORDER BY stock_value DESC";
        List<Map<String, Object>> result = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, notSoldInDays);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData meta = rs.getMetaData();
                int cols = meta.getColumnCount();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= cols; i++) row.put(meta.getColumnLabel(i), rs.getObject(i));
                    result.add(row);
                }
            }
        }
        return result;
    }

    /**
     * Head-office view: one row per branch with sales, bills, purchases, returns and
     * current stock value for the period. Rows are limited to the request's branch view,
     * so a branch admin sees only their own row and the main-branch admin sees all.
     * Columns: branch_code, branch_name, is_main, bill_count, total_sales, total_discount,
     *          purchase_total, sale_return_total, stock_value, low_stock_count
     */
    public List<Map<String, Object>> getBranchComparison(LocalDateTime from, LocalDateTime to) throws SQLException {
        String sql =
            "SELECT br.code AS branch_code, br.name AS branch_name, br.is_main, " +
            "  COALESCE(s.bill_count, 0)        AS bill_count, " +
            "  COALESCE(s.total_sales, 0)       AS total_sales, " +
            "  COALESCE(s.total_discount, 0)    AS total_discount, " +
            "  COALESCE(p.purchase_total, 0)    AS purchase_total, " +
            "  COALESCE(r.return_total, 0)      AS sale_return_total, " +
            "  COALESCE(st.stock_value, 0)      AS stock_value, " +
            "  COALESCE(st.low_stock_count, 0)  AS low_stock_count " +
            "FROM branches br " +
            "LEFT JOIN (SELECT branch_code, COUNT(*) AS bill_count, SUM(total_amount) AS total_sales, " +
            "                  SUM(discount_amount) AS total_discount " +
            "           FROM bills WHERE bill_date BETWEEN ? AND ? AND status='COMPLETED' " +
            "           GROUP BY branch_code) s ON s.branch_code = br.code " +
            "LEFT JOIN (SELECT branch_code, SUM(total_amount) AS purchase_total " +
            "           FROM purchases WHERE purchase_date BETWEEN ? AND ? " +
            "           GROUP BY branch_code) p ON p.branch_code = br.code " +
            "LEFT JOIN (SELECT branch_code, SUM(total_amount) AS return_total " +
            "           FROM sale_returns WHERE return_date BETWEEN ? AND ? " +
            "           GROUP BY branch_code) r ON r.branch_code = br.code " +
            "LEFT JOIN (SELECT branch_code, SUM(stock_quantity * purchase_price) AS stock_value, " +
            "                  SUM(CASE WHEN from_catalog = 0 AND stock_quantity <= minimum_stock THEN 1 ELSE 0 END) AS low_stock_count " +
            "           FROM medicines WHERE is_active = TRUE " +
            "           GROUP BY branch_code) st ON st.branch_code = br.code " +
            "WHERE br.is_active = TRUE AND (@view_branch IS NULL OR br.code = @view_branch) " +
            "ORDER BY br.is_main DESC, br.code";
        return queryToList(sql, from, to, from, to, from, to);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private List<Map<String, Object>> queryToList(String sql, Object... params) throws SQLException {
        List<Map<String, Object>> result = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                if (params[i] instanceof LocalDateTime ldt) {
                    ps.setTimestamp(i + 1, Timestamp.valueOf(ldt));
                } else {
                    ps.setObject(i + 1, params[i]);
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData meta = rs.getMetaData();
                int cols = meta.getColumnCount();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= cols; i++) {
                        row.put(meta.getColumnLabel(i), rs.getObject(i));
                    }
                    result.add(row);
                }
            }
        }
        return result;
    }
}
