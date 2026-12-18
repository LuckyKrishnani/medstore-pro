package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.Company;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class CompanyDAO {

    static {
        // Auto-create table if missing
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement()) {
            st.execute(
                "CREATE TABLE IF NOT EXISTS companies (" +
                "  id          BIGINT AUTO_INCREMENT PRIMARY KEY," +
                "  name        VARCHAR(200) NOT NULL UNIQUE," +
                "  description VARCHAR(500)," +
                "  created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP" +
                ")"
            );
        } catch (Exception ignored) {}
    }

    public List<Company> findAll() throws SQLException {
        List<Company> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                 "SELECT * FROM companies ORDER BY name")) {
            while (rs.next()) list.add(map(rs));
        }
        return list;
    }

    public List<String> findAllNames() throws SQLException {
        List<String> names = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                 "SELECT name FROM companies ORDER BY name")) {
            while (rs.next()) names.add(rs.getString("name"));
        }
        return names;
    }

    public long insert(Company co) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO companies (name, description) VALUES (?, ?)",
                 Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, co.getName());
            ps.setString(2, co.getDescription());
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) {
                if (gk.next()) return gk.getLong(1);
            }
        }
        return -1;
    }

    public void update(Company co) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE companies SET name=?, description=? WHERE id=?")) {
            ps.setString(1, co.getName());
            ps.setString(2, co.getDescription());
            ps.setLong(3, co.getId());
            ps.executeUpdate();
        }
    }

    public void delete(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "DELETE FROM companies WHERE id=?")) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    /** How many medicines belong to this company */
    public int countMedicines(String companyName) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT COUNT(*) FROM medicines WHERE manufacturer = ?")) {
            ps.setString(1, companyName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private Company map(ResultSet rs) throws SQLException {
        Company co = new Company();
        co.setId(rs.getLong("id"));
        co.setName(rs.getString("name"));
        co.setDescription(rs.getString("description"));
        return co;
    }
}
