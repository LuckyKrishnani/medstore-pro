package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.MedicineSupplier;

import java.math.BigDecimal;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class MedicineSupplierDAO {

    private static final String SQL_FIND_BY_MEDICINE =
        "SELECT ms.*, s.name AS supplier_name, s.phone AS supplier_phone " +
        "FROM medicine_suppliers ms " +
        "JOIN suppliers s ON s.id = ms.supplier_id " +
        "WHERE ms.medicine_id = ? ORDER BY ms.is_preferred DESC, ms.purchase_price ASC";

    private static final String SQL_FIND_BY_SUPPLIER =
        "SELECT ms.*, m.name AS medicine_name, s.name AS supplier_name, s.phone AS supplier_phone " +
        "FROM medicine_suppliers ms " +
        "JOIN medicines  m ON m.id = ms.medicine_id " +
        "JOIN suppliers  s ON s.id = ms.supplier_id " +
        "WHERE ms.supplier_id = ? ORDER BY m.name";

    private static final String SQL_FIND_ALL_WITH_NAMES =
        "SELECT ms.*, m.name AS medicine_name, s.name AS supplier_name, s.phone AS supplier_phone " +
        "FROM medicine_suppliers ms " +
        "JOIN medicines  m ON m.id = ms.medicine_id " +
        "JOIN suppliers  s ON s.id = ms.supplier_id " +
        "ORDER BY m.name, ms.is_preferred DESC";

    private static final String SQL_UPSERT =
        "INSERT INTO medicine_suppliers " +
        "(medicine_id, supplier_id, purchase_price, purchase_discount, is_preferred, notes) " +
        "VALUES (?,?,?,?,?,?) " +
        "ON DUPLICATE KEY UPDATE " +
        "purchase_price=VALUES(purchase_price), " +
        "purchase_discount=VALUES(purchase_discount), " +
        "is_preferred=VALUES(is_preferred), " +
        "notes=VALUES(notes)";

    private static final String SQL_DELETE = "DELETE FROM medicine_suppliers WHERE id = ?";

    private static final String SQL_DELETE_BY_MED_SUP =
        "DELETE FROM medicine_suppliers WHERE medicine_id=? AND supplier_id=?";

    private static final String SQL_CLEAR_PREFERRED =
        "UPDATE medicine_suppliers SET is_preferred=0 WHERE medicine_id=?";

    private static final String SQL_SET_PREFERRED =
        "UPDATE medicine_suppliers SET is_preferred=1 WHERE medicine_id=? AND supplier_id=?";

    // ── Public API ────────────────────────────────────────────────────────────

    public List<MedicineSupplier> findByMedicineId(long medicineId) throws SQLException {
        List<MedicineSupplier> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_MEDICINE)) {
            ps.setLong(1, medicineId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs, true, false));
            }
        }
        return list;
    }

    public List<MedicineSupplier> findBySupplierId(long supplierId) throws SQLException {
        List<MedicineSupplier> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_FIND_BY_SUPPLIER)) {
            ps.setLong(1, supplierId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs, true, true));
            }
        }
        return list;
    }

    public List<MedicineSupplier> findAll() throws SQLException {
        List<MedicineSupplier> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(SQL_FIND_ALL_WITH_NAMES)) {
            while (rs.next()) list.add(map(rs, true, true));
        }
        return list;
    }

    /** Links whose medicine or distributor name contains the text, by medicine name; at most {@code limit}. */
    public List<MedicineSupplier> search(String text, int limit) throws SQLException {
        String q = "%" + MedicineDAO.likeEscape(text == null ? "" : text.trim()) + "%";
        List<MedicineSupplier> list = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT ms.*, m.name AS medicine_name, s.name AS supplier_name, s.phone AS supplier_phone " +
                 "FROM medicine_suppliers ms JOIN medicines m ON m.id = ms.medicine_id " +
                 "JOIN suppliers s ON s.id = ms.supplier_id " +
                 "WHERE m.is_active = TRUE AND (m.name LIKE ? OR s.name LIKE ?)" + BranchFilter.and("m.branch_code") +
                 " ORDER BY m.name, ms.is_preferred DESC, ms.id LIMIT ?")) {
            ps.setString(1, q);
            ps.setString(2, q);
            int i = BranchFilter.bind(ps, 3);
            ps.setInt(i, Math.max(1, Math.min(limit, 1000)));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) list.add(map(rs, true, true));
            }
        }
        return list;
    }

    /** Returns the preferred supplier for a medicine, or the cheapest if none is marked preferred. */
    public Optional<MedicineSupplier> findPreferredForMedicine(long medicineId) throws SQLException {
        List<MedicineSupplier> list = findByMedicineId(medicineId);
        // Already sorted: preferred first, then by price ASC
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /** Returns the supplier with the lowest effective price for a medicine. */
    public Optional<MedicineSupplier> findCheapestForMedicine(long medicineId) throws SQLException {
        return findByMedicineId(medicineId).stream()
            .min((a, b) -> a.getEffectivePrice().compareTo(b.getEffectivePrice()));
    }

    /** Insert or update a medicine-supplier mapping. */
    public void save(MedicineSupplier ms) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_UPSERT)) {
            ps.setLong(1, ms.getMedicineId());
            ps.setLong(2, ms.getSupplierId());
            ps.setBigDecimal(3, ms.getPurchasePrice() != null ? ms.getPurchasePrice() : BigDecimal.ZERO);
            ps.setBigDecimal(4, ms.getPurchaseDiscount() != null ? ms.getPurchaseDiscount() : BigDecimal.ZERO);
            ps.setBoolean(5, ms.isPreferred());
            ps.setString(6, ms.getNotes());
            ps.executeUpdate();
        }
    }

    /** Mark one supplier as preferred for a medicine (clears all others first). */
    public void setPreferred(long medicineId, long supplierId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps1 = c.prepareStatement(SQL_CLEAR_PREFERRED);
                 PreparedStatement ps2 = c.prepareStatement(SQL_SET_PREFERRED)) {
                ps1.setLong(1, medicineId);
                ps1.executeUpdate();
                ps2.setLong(1, medicineId);
                ps2.setLong(2, supplierId);
                ps2.executeUpdate();
                c.commit();
            } catch (SQLException e) { c.rollback(); throw e; }
        }
    }

    public void delete(long id) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_DELETE)) {
            ps.setLong(1, id);
            ps.executeUpdate();
        }
    }

    public void deleteByMedicineAndSupplier(long medicineId, long supplierId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(SQL_DELETE_BY_MED_SUP)) {
            ps.setLong(1, medicineId);
            ps.setLong(2, supplierId);
            ps.executeUpdate();
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private MedicineSupplier map(ResultSet rs, boolean hasSupplierName, boolean hasMedicineName) throws SQLException {
        MedicineSupplier ms = new MedicineSupplier();
        ms.setId(rs.getLong("id"));
        ms.setMedicineId(rs.getLong("medicine_id"));
        ms.setSupplierId(rs.getLong("supplier_id"));
        ms.setPurchasePrice(rs.getBigDecimal("purchase_price"));
        ms.setPurchaseDiscount(rs.getBigDecimal("purchase_discount"));
        ms.setPreferred(rs.getBoolean("is_preferred"));
        ms.setNotes(rs.getString("notes"));
        if (hasSupplierName) ms.setSupplierName(rs.getString("supplier_name"));
        try { if (hasSupplierName) ms.setSupplierPhone(rs.getString("supplier_phone")); } catch (SQLException ignored) {}
        if (hasMedicineName) ms.setMedicineName(rs.getString("medicine_name"));
        return ms;
    }
}
