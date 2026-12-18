package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.Supplier;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class SupplierDAO {

    static {
        try (Connection c = com.medstore.config.DatabaseConfig.getConnection();
             Statement st = c.createStatement()) {
            st.executeUpdate("ALTER TABLE suppliers ADD COLUMN company_name VARCHAR(200) NULL");
        } catch (Exception ignored) {} // error 1060 = column already exists — safe to ignore
    }

    private static final String SQL_FIND_ALL =
        "SELECT * FROM suppliers WHERE is_active = TRUE ORDER BY name";

    private static final String SQL_FIND_BY_ID =
        "SELECT * FROM suppliers WHERE id = ?";

    private static final String SQL_SEARCH =
        "SELECT * FROM suppliers WHERE is_active = TRUE " +
        "AND (name LIKE ? OR supplier_code LIKE ? OR phone LIKE ?) ORDER BY name LIMIT 50";

    private static final String SQL_INSERT =
        "INSERT INTO suppliers (supplier_code,name,company_name,contact_person,phone,email,address,city," +
        "credit_days,credit_limit,current_balance,notes) " +
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String SQL_UPDATE =
        "UPDATE suppliers SET name=?,company_name=?,contact_person=?,phone=?,email=?,address=?,city=?," +
        "credit_days=?,credit_limit=?,notes=?,is_active=? WHERE id=?";

    private static final String SQL_NEXT_CODE =
        "SELECT COALESCE(MAX(CAST(SUBSTRING(supplier_code,4) AS UNSIGNED)),0)+1 " +
        "FROM suppliers WHERE supplier_code LIKE 'SUP%'";

    // ── Public API ────────────────────────────────────────────────────────────

    public List<Supplier> findAll() throws SQLException {
        List<Supplier> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_FIND_ALL)) {
            while (rs.next()) list.add(map(rs));
        }
        return list;
    }

    public Optional<Supplier> findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_ID)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    public List<Supplier> search(String term) throws SQLException {
        String q = "%" + term + "%";
        List<Supplier> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_SEARCH)) {
            ps.setString(1, q); ps.setString(2, q); ps.setString(3, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    public long insert(Supplier s) throws SQLException {
        String code = nextSupplierCode();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, code);
            ps.setString(2, s.getName());
            ps.setString(3, s.getCompanyName());
            ps.setString(4, s.getContactPerson());
            ps.setString(5, s.getPhone());
            ps.setString(6, s.getEmail());
            ps.setString(7, s.getAddress());
            ps.setString(8, s.getCity());
            ps.setInt(9, s.getCreditDays() > 0 ? s.getCreditDays() : 30);
            ps.setBigDecimal(10, s.getCreditLimit() != null ? s.getCreditLimit() : BigDecimal.ZERO);
            ps.setBigDecimal(11, BigDecimal.ZERO);
            ps.setString(12, s.getNotes());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) {
                    s.setId(gk.getLong(1));
                    s.setSupplierCode(code);
                    return s.getId();
                }
            }
        }
        return -1;
    }

    public void update(Supplier s) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_UPDATE)) {
            ps.setString(1,  s.getName());
            ps.setString(2,  s.getCompanyName());
            ps.setString(3,  s.getContactPerson());
            ps.setString(4,  s.getPhone());
            ps.setString(5,  s.getEmail());
            ps.setString(6,  s.getAddress());
            ps.setString(7,  s.getCity());
            ps.setInt(8,     s.getCreditDays() > 0 ? s.getCreditDays() : 30);
            ps.setBigDecimal(9, s.getCreditLimit() != null ? s.getCreditLimit() : BigDecimal.ZERO);
            ps.setString(10, s.getNotes());
            ps.setBoolean(11, s.isActive());
            ps.setLong(12,   s.getId());
            ps.executeUpdate();
        }
    }

    /** Adjusts supplier balance (positive = we owe more, negative = we paid) */
    public void adjustBalance(Connection conn, long supplierId, BigDecimal delta) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE suppliers SET current_balance = current_balance + ? WHERE id = ?")) {
            ps.setBigDecimal(1, delta);
            ps.setLong(2, supplierId);
            ps.executeUpdate();
        }
    }

    /** Searches also by company name */
    public List<Supplier> searchByCompany(String company) throws SQLException {
        String q = "%" + company + "%";
        List<Supplier> list = new ArrayList<>();
        String sql = "SELECT * FROM suppliers WHERE is_active = TRUE AND company_name LIKE ? ORDER BY name LIMIT 50";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, q);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    private String nextSupplierCode() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_NEXT_CODE)) {
            int next = rs.next() ? rs.getInt(1) : 1;
            return String.format("SUP%04d", next);
        }
    }

    private Supplier map(ResultSet rs) throws SQLException {
        Supplier s = new Supplier();
        s.setId(rs.getLong("id"));
        s.setSupplierCode(rs.getString("supplier_code"));
        s.setName(rs.getString("name"));
        s.setContactPerson(rs.getString("contact_person"));
        s.setPhone(rs.getString("phone"));
        s.setEmail(rs.getString("email"));
        s.setAddress(rs.getString("address"));
        s.setCity(rs.getString("city"));
        s.setCompanyName(rs.getString("company_name"));
        s.setCreditDays(rs.getInt("credit_days"));
        s.setCreditLimit(rs.getBigDecimal("credit_limit"));
        s.setCurrentBalance(rs.getBigDecimal("current_balance"));
        s.setActive(rs.getBoolean("is_active"));
        s.setNotes(rs.getString("notes"));
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) s.setCreatedAt(ca.toLocalDateTime());
        return s;
    }
}
