package com.medstore.dao;

import com.medstore.config.DatabaseConfig;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Shared store settings in app_settings (store name, GSTIN, receipt footer, …).
 * Replaces the raw SQL the desktop used to run against app_settings.
 */
public class SettingsDAO {

    /** Keys the desktop may write. Anything else is rejected. */
    private static final Set<String> WRITABLE = Set.of(
        "store_name", "store_address", "store_phone", "gstin", "currency_symbol", "receipt_footer",
        "near_expiry_days",            // POS warns before selling a batch this close to expiry
        "return.days",                 // returns accepted up to this many days after the bill date
        "hospital_wht_rate", "hospital_max_due_days",   // hospital receipts (Settings → Hospital)
        "quotation.valid_days", "quotation.terms", "quotation.signatory", "quotation.footer",
        "pos_default_discount",        // POS: discount % filled in on every new line (the cashier can change it)
        "purchase_default_advance_tax", // Purchase: Advance Tax % filled in on every new line
        SettingsDAO.MAX_DISCOUNT_KEY   // qualified: declared below
    );
    /** Highest line discount (%) a salesman may give without a manager PIN. */
    public static final String MAX_DISCOUNT_KEY = "max_discount_percent";
    public static final java.math.BigDecimal DEFAULT_MAX_DISCOUNT = new java.math.BigDecimal("10");
    /** Purchase → Scan bill reading service, set in Settings (when the server has no BILL_SCAN_API_KEY). Never sent to PCs. */
    public static final String BILL_SCAN_PREFIX = "bill_scan_";
    public static final String BILL_SCAN_KEY = "bill_scan_api_key", BILL_SCAN_PROVIDER = "bill_scan_provider",
            BILL_SCAN_MODEL = "bill_scan_model", BILL_SCAN_BASE_URL = "bill_scan_base_url";
    private static final String REMINDER_KEY = "udhar_reminder_last_sent";

    private static final String UPSERT =
        "INSERT INTO app_settings (setting_key, setting_value, description) VALUES (?,?,?) " +
        "ON DUPLICATE KEY UPDATE setting_value = VALUES(setting_value), updated_at = NOW()";

    public Map<String, String> getAll() throws SQLException {
        Map<String, String> map = new LinkedHashMap<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT setting_key, setting_value FROM app_settings");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) map.put(rs.getString(1), rs.getString(2));
        }
        map.keySet().removeIf(k -> k.startsWith(BILL_SCAN_PREFIX));   // the reading service key never leaves the server
        return map;
    }

    /** Saves the given store settings (admin only, via AccessPolicy). */
    public void putAll(Map<String, String> values) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(UPSERT)) {
            for (Map.Entry<String, String> e : values.entrySet()) {
                if (!WRITABLE.contains(e.getKey())) throw new IllegalArgumentException("Setting not editable: " + e.getKey());
                if (MAX_DISCOUNT_KEY.equals(e.getKey()) || "pos_default_discount".equals(e.getKey())
                        || "purchase_default_advance_tax".equals(e.getKey())) validatePercent(e.getValue());
                if ("return.days".equals(e.getKey())) validateDays(e.getValue());
                validateOther(e.getKey(), e.getValue());
                ps.setString(1, e.getKey());
                ps.setString(2, e.getValue() == null ? "" : e.getValue());
                ps.setString(3, null);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** Days after the bill date that a return is accepted (setting return.days, default 7). */
    public static int returnDays(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT setting_value FROM app_settings WHERE setting_key = 'return.days'")) {
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null) {
                    try { int d = Integer.parseInt(rs.getString(1).trim()); if (d >= 0 && d <= 365) return d; }
                    catch (NumberFormatException ignored) { }
                }
            }
        }
        return 7;
    }

    /** Checks for the hospital and quotation settings. */
    static void validateOther(String key, String v) {
        String s = v == null ? "" : v.trim();
        switch (key) {
            case "hospital_wht_rate" -> {
                java.math.BigDecimal r;
                try { r = new java.math.BigDecimal(s); }
                catch (NumberFormatException e) { throw new IllegalArgumentException("The tax rate must be a number."); }
                if (r.signum() < 0 || r.compareTo(java.math.BigDecimal.valueOf(50)) > 0) throw new IllegalArgumentException("The tax rate must be between 0 and 50 %.");
            }
            case "hospital_max_due_days" -> wholeNumber(s, 1, 3650, "Due days");
            case "quotation.valid_days" -> wholeNumber(s, 1, 365, "Quotation validity");
            case "quotation.terms" -> { if (s.length() > 2000) throw new IllegalArgumentException("Quotation terms can be at most 2000 letters."); }
            case "quotation.signatory" -> { if (s.length() > 80) throw new IllegalArgumentException("The signatory name can be at most 80 letters."); }
            case "quotation.footer" -> { if (s.length() > 150) throw new IllegalArgumentException("The quotation footer can be at most 150 letters."); }
            default -> { }
        }
    }

    private static void wholeNumber(String s, int min, int max, String what) {
        int d;
        try { d = Integer.parseInt(s); }
        catch (NumberFormatException e) { throw new IllegalArgumentException(what + " must be a whole number."); }
        if (d < min || d > max) throw new IllegalArgumentException(what + " must be between " + min + " and " + max + ".");
    }

    private static void validateDays(String v) {
        int d;
        try { d = Integer.parseInt(v == null ? "" : v.trim()); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Return days must be a whole number."); }
        if (d < 0 || d > 365) throw new IllegalArgumentException("Return days must be between 0 and 365.");
    }

    /** Discount limit for salesmen; falls back to {@link #DEFAULT_MAX_DISCOUNT}. */
    public static java.math.BigDecimal maxDiscountPercent(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT setting_value FROM app_settings WHERE setting_key = ?")) {
            ps.setString(1, MAX_DISCOUNT_KEY);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null && !rs.getString(1).isBlank()) {
                    return new java.math.BigDecimal(rs.getString(1).trim());
                }
            }
        } catch (NumberFormatException e) { /* bad value: use default */ }
        return DEFAULT_MAX_DISCOUNT;
    }

    private static void validatePercent(String v) {
        try {
            java.math.BigDecimal p = new java.math.BigDecimal(v == null ? "" : v.trim());
            if (p.signum() < 0 || p.compareTo(java.math.BigDecimal.valueOf(100)) > 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Discount limit must be a number from 0 to 100.");
        }
    }

    /** A bill-reading setting (provider, key, model, base URL) saved in Settings, or null. Server side only. */
    public static String storedBillScan(String key) {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT setting_value FROM app_settings WHERE setting_key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null && !rs.getString(1).isBlank()) return rs.getString(1).trim();
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Saves bill-reading settings; a null or blank value removes that setting. Server side only. */
    public static void storeBillScan(Map<String, String> values) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement del = c.prepareStatement("DELETE FROM app_settings WHERE setting_key = ?");
             PreparedStatement put = c.prepareStatement(UPSERT)) {
            for (Map.Entry<String, String> e : values.entrySet()) {
                if (!e.getKey().startsWith(BILL_SCAN_PREFIX)) throw new IllegalArgumentException("Not a bill scan setting: " + e.getKey());
                if (e.getValue() == null || e.getValue().isBlank()) {
                    del.setString(1, e.getKey());
                    del.executeUpdate();
                } else {
                    put.setString(1, e.getKey());
                    put.setString(2, e.getValue().trim());
                    put.setString(3, "Purchase → Scan bill reading service");
                    put.executeUpdate();
                }
            }
        }
    }

    /** "YYYY-MM" when Udhar WhatsApp reminders were last sent for the caller's branch. */
    public String getReminderLastSent() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT setting_value FROM app_settings WHERE setting_key = ?")) {
            ps.setString(1, REMINDER_KEY + ":" + BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getString(1) : null; }
        }
    }

    public void markReminderSent() throws SQLException {
        LocalDate today = LocalDate.now();
        String value = today.getYear() + "-" + String.format("%02d", today.getMonthValue());
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(UPSERT)) {
            ps.setString(1, REMINDER_KEY + ":" + BranchFilter.writeBranch());
            ps.setString(2, value);
            ps.setString(3, "Month when Udhar WhatsApp reminders were last sent");
            ps.executeUpdate();
        }
    }
}
