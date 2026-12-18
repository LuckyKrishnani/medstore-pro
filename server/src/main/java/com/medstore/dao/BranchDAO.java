package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.Branch;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Branch registry. Writes are limited to the main-branch admin by AccessPolicy. */
public class BranchDAO {

    public List<Branch> findAll() throws SQLException {
        List<Branch> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT * FROM branches ORDER BY is_main DESC, code");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) list.add(map(rs));
        }
        return list;
    }

    public void insert(Branch b) throws SQLException {
        validate(b);
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "INSERT INTO branches (code, name, address, phone, gstin, is_main, is_active) VALUES (?,?,?,?,?,0,?)")) {
            ps.setString(1, b.getCode().trim().toUpperCase());
            ps.setString(2, b.getName().trim());
            ps.setString(3, b.getAddress());
            ps.setString(4, b.getPhone());
            ps.setString(5, b.getGstin());
            ps.setBoolean(6, b.isActive());
            ps.executeUpdate();
        }
        if (b.isActive()) com.medstore.server.CatalogSeeder.seedBranchAsync(b.getCode().trim().toUpperCase());
    }

    /** Updates details; the main-branch flag can't be moved from here. */
    public void update(Branch b) throws SQLException {
        validate(b);
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "UPDATE branches SET name=?, address=?, phone=?, gstin=?, is_active=(is_main OR ?) WHERE code=?")) {
            ps.setString(1, b.getName().trim());
            ps.setString(2, b.getAddress());
            ps.setString(3, b.getPhone());
            ps.setString(4, b.getGstin());
            ps.setBoolean(5, b.isActive());
            ps.setString(6, b.getCode().trim().toUpperCase());
            ps.executeUpdate();
        }
    }

    private static void validate(Branch b) {
        if (b == null || b.getCode() == null || !b.getCode().trim().toUpperCase().matches("[A-Z0-9]{2,10}")) {
            throw new IllegalArgumentException("Branch code must be 2–10 letters/digits, e.g. BR002");
        }
        if (b.getName() == null || b.getName().isBlank()) throw new IllegalArgumentException("Branch name is required");
    }

    private static Branch map(ResultSet rs) throws SQLException {
        Branch b = new Branch();
        b.setCode(rs.getString("code"));
        b.setName(rs.getString("name"));
        b.setAddress(rs.getString("address"));
        b.setPhone(rs.getString("phone"));
        b.setGstin(rs.getString("gstin"));
        b.setMain(rs.getBoolean("is_main"));
        b.setActive(rs.getBoolean("is_active"));
        return b;
    }
}
