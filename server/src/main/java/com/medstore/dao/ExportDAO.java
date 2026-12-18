package com.medstore.dao;

import com.medstore.config.DatabaseConfig;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Rows for the desktop's Excel exports. The desktop builds the spreadsheet locally;
 * the rows come from here so they respect the caller's branch.
 */
public class ExportDAO {

    public List<Map<String, Object>> getInventoryRows() throws SQLException {
        String sql =
            "SELECT m.branch_code, m.barcode, m.name, m.generic_name, m.manufacturer, c.name AS category, " +
            "m.unit, m.stock_quantity, m.minimum_stock, m.purchase_price, m.sale_price, " +
            "m.expiry_date, m.batch_number, m.rack_location " +
            "FROM medicines m LEFT JOIN categories c ON c.id=m.category_id " +
            "WHERE m.is_active=TRUE" + BranchFilter.and("m.branch_code") +
            " ORDER BY m.name, m.branch_code";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            BranchFilter.bind(ps, 1);
            return rows(ps);
        }
    }

    public List<Map<String, Object>> getSalesRows(LocalDateTime from, LocalDateTime to) throws SQLException {
        String sql =
            "SELECT branch_code, invoice_number, bill_date, customer_name, salesman_user_id, " +
            "subtotal, discount_amount, tax_amount, total_amount, payment_method, status " +
            "FROM bills WHERE bill_date BETWEEN ? AND ?" + BranchFilter.and("branch_code") +
            " ORDER BY bill_date DESC";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            BranchFilter.bind(ps, 3);
            return rows(ps);
        }
    }

    private static List<Map<String, Object>> rows(PreparedStatement ps) throws SQLException {
        List<Map<String, Object>> out = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            ResultSetMetaData meta = rs.getMetaData();
            int cols = meta.getColumnCount();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= cols; i++) row.put(meta.getColumnLabel(i), rs.getObject(i));
                out.add(row);
            }
        }
        return out;
    }
}
