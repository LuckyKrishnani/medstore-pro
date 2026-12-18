package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.HospitalCustomer;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Hospital / clinic accounts. Each belongs to one branch: reads follow the branch view, changes only in the own branch. */
public class HospitalCustomerDAO {

    private static final String SQL_ALL =
        "SELECT * FROM hospital_customers WHERE is_active=1" + BranchFilter.view("branch_code") + " ORDER BY name";
    private static final String SQL_BY_ID =
        "SELECT * FROM hospital_customers WHERE id=?" + BranchFilter.view("branch_code");
    private static final String SQL_SEARCH =
        "SELECT * FROM hospital_customers WHERE is_active=1 AND (name LIKE ? OR city LIKE ? OR phone LIKE ?)"
        + BranchFilter.view("branch_code") + " ORDER BY name";
    private static final String SQL_INSERT =
        "INSERT INTO hospital_customers (name,contact_person,address,city,phone,email,ntn,credit_days,credit_limit,notes,hospital_type,wht_rate,sales_wht_rate,branch_code,min_expiry_days) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
    private static final String SQL_UPDATE =
        "UPDATE hospital_customers SET name=?,contact_person=?,address=?,city=?,phone=?,email=?,ntn=?,credit_days=?,credit_limit=?,notes=?,hospital_type=?,wht_rate=?,sales_wht_rate=?,min_expiry_days=?,updated_at=NOW() WHERE id=? AND branch_code=?";
    private static final String SQL_DEACTIVATE =
        "UPDATE hospital_customers SET is_active=0 WHERE id=? AND branch_code=?";

    public List<HospitalCustomer> findAll() throws SQLException {
        List<HospitalCustomer> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_ALL)) {
            while (rs.next()) list.add(map(rs));
        }
        return list;
    }

    public Optional<HospitalCustomer> findById(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_BY_ID)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    public List<HospitalCustomer> search(String q) throws SQLException {
        List<HospitalCustomer> list = new ArrayList<>();
        String like = "%" + q + "%";
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_SEARCH)) {
            ps.setString(1, like); ps.setString(2, like); ps.setString(3, like);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs));
            }
        }
        return list;
    }

    public long save(HospitalCustomer hc) throws SQLException {
        if (hc.getId() > 0) {
            try (Connection c = DatabaseConfig.getConnection();
                 PreparedStatement ps = c.prepareStatement(SQL_UPDATE)) {
                ps.setString(1,     hc.getName());
                ps.setString(2,     hc.getContactPerson());
                ps.setString(3,     hc.getAddress());
                ps.setString(4,     hc.getCity());
                ps.setString(5,     hc.getPhone());
                ps.setString(6,     hc.getEmail());
                ps.setString(7,     hc.getNtn());
                ps.setInt(8,        hc.getCreditDays());
                ps.setBigDecimal(9, hc.getCreditLimit());
                ps.setString(10,    hc.getNotes());
                setPayTerms(ps, 11, hc);
                ps.setInt(14,       hc.getMinExpiryDays());
                ps.setLong(15,      hc.getId());
                ps.setString(16,    BranchFilter.writeBranch());
                if (ps.executeUpdate() == 0) throw new IllegalArgumentException("That hospital customer belongs to another branch");
            }
            return hc.getId();
        } else {
            try (Connection c = DatabaseConfig.getConnection();
                 PreparedStatement ps = c.prepareStatement(SQL_INSERT, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1,     hc.getName());
                ps.setString(2,     hc.getContactPerson());
                ps.setString(3,     hc.getAddress());
                ps.setString(4,     hc.getCity());
                ps.setString(5,     hc.getPhone());
                ps.setString(6,     hc.getEmail());
                ps.setString(7,     hc.getNtn());
                ps.setInt(8,        hc.getCreditDays());
                ps.setBigDecimal(9, hc.getCreditLimit());
                ps.setString(10,    hc.getNotes());
                setPayTerms(ps, 11, hc);
                ps.setString(14,    BranchFilter.writeBranch());
                ps.setInt(15,       hc.getMinExpiryDays());
                ps.executeUpdate();
                try (ResultSet gk = ps.getGeneratedKeys()) {
                    if (gk.next()) return gk.getLong(1);
                }
            }
            return -1;
        }
    }

    public void delete(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_DEACTIVATE)) {
            ps.setLong(1, id);
            ps.setString(2, BranchFilter.writeBranch());
            if (ps.executeUpdate() == 0) throw new IllegalArgumentException("That hospital customer belongs to another branch");
        }
    }

    /** Hospital type, income-tax and sales-tax withholding rates (parameters i, i+1, i+2). */
    private static void setPayTerms(PreparedStatement ps, int i, HospitalCustomer hc) throws SQLException {
        String type = hc.getHospitalType() == null ? "PRIVATE" : hc.getHospitalType().trim().toUpperCase();
        if (!type.equals("GOVERNMENT") && !type.equals("PRIVATE")) type = "PRIVATE";
        ps.setString(i, type);
        java.math.BigDecimal w = hc.getWhtRate();
        if (w != null && (w.signum() < 0 || w.compareTo(java.math.BigDecimal.valueOf(50)) > 0))
            throw new IllegalArgumentException("Income tax rate must be between 0 and 50 %.");
        ps.setBigDecimal(i + 1, w);
        java.math.BigDecimal s = hc.getSalesWhtRate();
        if (s.signum() < 0 || s.compareTo(java.math.BigDecimal.valueOf(50)) > 0)
            throw new IllegalArgumentException("Sales tax rate must be between 0 and 50 %.");
        ps.setBigDecimal(i + 2, s);
    }

    private HospitalCustomer map(ResultSet rs) throws SQLException {
        HospitalCustomer hc = new HospitalCustomer();
        hc.setId(rs.getLong("id"));
        hc.setName(rs.getString("name"));
        hc.setContactPerson(rs.getString("contact_person"));
        hc.setAddress(rs.getString("address"));
        hc.setCity(rs.getString("city"));
        hc.setPhone(rs.getString("phone"));
        hc.setEmail(rs.getString("email"));
        try { hc.setBranchCode(rs.getString("branch_code")); } catch (SQLException ignored) {}
        hc.setNtn(rs.getString("ntn"));
        hc.setCreditDays(rs.getInt("credit_days"));
        hc.setMinExpiryDays(rs.getInt("min_expiry_days"));
        hc.setCreditLimit(rs.getBigDecimal("credit_limit"));
        hc.setCurrentBalance(rs.getBigDecimal("current_balance"));
        hc.setActive(rs.getBoolean("is_active"));
        hc.setNotes(rs.getString("notes"));
        hc.setHospitalType(rs.getString("hospital_type"));
        hc.setWhtRate(rs.getBigDecimal("wht_rate"));
        hc.setSalesWhtRate(rs.getBigDecimal("sales_wht_rate"));
        hc.setOnAccount(rs.getBigDecimal("on_account"));
        Date lb = rs.getDate("last_bounce_date");
        if (lb != null) hc.setLastBounceDate(lb.toLocalDate());
        Timestamp ca = rs.getTimestamp("created_at");
        if (ca != null) hc.setCreatedAt(ca.toLocalDateTime());
        return hc;
    }
}
