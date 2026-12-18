package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.model.ControlledDrugEntry;
import com.medstore.model.ControlledSaleInfo;
import com.medstore.util.SessionManager;

import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.util.*;

/**
 * Controlled-drug register: one line per controlled medicine sold, with patient and
 * prescriber. Lines are written inside the bill's transaction and never deleted;
 * a cancelled or edited bill marks its lines CANCELLED / EDITED.
 */
public class ControlledDrugDAO {

    /** Ids (of the given ones) whose medicine is flagged controlled, in the caller's branch. */
    public static Set<Long> controlledIds(Connection c, Collection<Long> medicineIds) throws SQLException {
        Set<Long> out = new HashSet<>();
        if (medicineIds.isEmpty()) return out;
        String marks = String.join(",", Collections.nCopies(medicineIds.size(), "?"));
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM medicines WHERE is_controlled = 1 AND branch_code = ? AND id IN (" + marks + ")")) {
            int i = 1;
            ps.setString(i++, BranchFilter.writeBranch());
            for (Long id : medicineIds) ps.setLong(i++, id);
            try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(rs.getLong(1)); }
        }
        return out;
    }

    /** Sent to the client as error type "PrescriptionRequired": the till then asks for patient/doctor. */
    public static final class PrescriptionRequired extends IllegalArgumentException {
        public PrescriptionRequired(String msg) { super(msg); }
    }

    /** Rejects missing patient / prescriber details. */
    public static void validate(ControlledSaleInfo info, String medicineName) {
        if (info == null || blank(info.getPatientName()) || blank(info.getPrescriberName())) {
            throw new PrescriptionRequired("\"" + medicineName + "\" is a controlled medicine: "
                    + "enter the patient name and the prescribing doctor.");
        }
    }

    public static void insert(Connection c, String invoiceNumber, long medicineId, String medicineName,
                              String batchNumber, BigDecimal quantity, ControlledSaleInfo info) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO controlled_drug_register (branch_code, invoice_number, medicine_id, medicine_name, " +
                "batch_number, quantity, patient_name, patient_phone, patient_cnic, patient_address, " +
                "prescriber_name, prescription_ref, user_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, BranchFilter.writeBranch());
            ps.setString(2, invoiceNumber);
            ps.setLong(3, medicineId);
            ps.setString(4, medicineName);
            ps.setString(5, batchNumber);
            ps.setBigDecimal(6, quantity);
            ps.setString(7, info.getPatientName().trim());
            ps.setString(8, trim(info.getPatientPhone()));
            ps.setString(9, trim(info.getPatientCnic()));
            ps.setString(10, trim(info.getPatientAddress()));
            ps.setString(11, info.getPrescriberName().trim());
            ps.setString(12, trim(info.getPrescriptionRef()));
            ps.setString(13, SessionManager.getCurrentUser() != null ? SessionManager.getCurrentUser().getUserId() : null);
            ps.executeUpdate();
        }
    }

    /** Marks the register lines of a bill (CANCELLED when voided, EDITED when replaced). */
    public static void markInvoice(Connection c, String invoiceNumber, String status) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE controlled_drug_register SET status = ? WHERE invoice_number = ? AND branch_code = ?")) {
            ps.setString(1, status);
            ps.setString(2, invoiceNumber);
            ps.setString(3, BranchFilter.writeBranch());
            ps.executeUpdate();
        }
    }

    /** Register lines for a date range, oldest first (for printing). Follows the branch view. */
    public List<ControlledDrugEntry> findByDateRange(LocalDate from, LocalDate to) throws SQLException {
        List<ControlledDrugEntry> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT * FROM controlled_drug_register WHERE entry_date >= ? AND entry_date < ?" +
                 BranchFilter.view("branch_code") + " ORDER BY entry_date, id")) {
            ps.setTimestamp(1, Timestamp.valueOf(from.atStartOfDay()));
            ps.setTimestamp(2, Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ControlledDrugEntry e = new ControlledDrugEntry();
                    e.setId(rs.getLong("id"));
                    e.setBranchCode(rs.getString("branch_code"));
                    Timestamp t = rs.getTimestamp("entry_date");
                    if (t != null) e.setEntryDate(t.toLocalDateTime());
                    e.setInvoiceNumber(rs.getString("invoice_number"));
                    e.setMedicineId(rs.getLong("medicine_id"));
                    e.setMedicineName(rs.getString("medicine_name"));
                    e.setBatchNumber(rs.getString("batch_number"));
                    e.setQuantity(rs.getBigDecimal("quantity"));
                    e.setPatientName(rs.getString("patient_name"));
                    e.setPatientPhone(rs.getString("patient_phone"));
                    e.setPatientCnic(rs.getString("patient_cnic"));
                    e.setPatientAddress(rs.getString("patient_address"));
                    e.setPrescriberName(rs.getString("prescriber_name"));
                    e.setPrescriptionRef(rs.getString("prescription_ref"));
                    e.setUserId(rs.getString("user_id"));
                    e.setStatus(rs.getString("status"));
                    out.add(e);
                }
            }
        }
        return out;
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static String trim(String s) { return s == null ? null : s.trim(); }
}
