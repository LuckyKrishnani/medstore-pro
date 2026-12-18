package com.medstore.service;

import com.medstore.dao.SettingsDAO;
import com.medstore.dao.CustomerDAO;
import com.medstore.model.Customer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Sends monthly WhatsApp payment-due reminders to Udhar customers.
 *
 * Logic:
 *  - "Start of month" = day 1..5 of any month
 *  - Tracks last-sent month in app_settings (key: udhar_reminder_last_month, value: YYYY-MM)
 *  - Opens wa.me URLs in the default browser — user just hits Send in WhatsApp Web/Desktop
 */
public class UdharReminderService {

    private static final Logger log = LoggerFactory.getLogger(UdharReminderService.class);
    private static final String SETTING_KEY = "udhar_reminder_last_month";
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("MMMM yyyy");

    private final CustomerDAO customerDAO = new CustomerDAO();

    // ── Public API ────────────────────────────────────────────────────────────

    /** Returns true if today is within the first 5 days of a month AND
     *  reminders have not yet been sent for this month. */
    public boolean shouldSendReminder() {
        LocalDate today = LocalDate.now();
        if (today.getDayOfMonth() > 5) return false;
        String lastSent = loadLastSentMonth();
        String thisMonth = today.getYear() + "-" + String.format("%02d", today.getMonthValue());
        return !thisMonth.equals(lastSent);
    }

    /** Returns all active customers with an outstanding balance > 0. */
    public List<Customer> getOutstandingCustomers() throws Exception {
        return customerDAO.findWithOutstanding();
    }

    /**
     * Opens WhatsApp Web/Desktop for the given customer.
     * Phone is normalised to international format (Pakistan: 03xx → 923xx).
     *
     * @return true if the URL was opened successfully
     */
    public boolean openWhatsApp(Customer customer, String storeName, String storePhone) {
        String phone = customer.getPhone();
        if (phone == null || phone.isBlank()) return false;

        phone = normalisePhone(phone);
        String message = buildMessage(customer, storeName, storePhone);

        try {
            String encoded = URLEncoder.encode(message, StandardCharsets.UTF_8);
            URI uri = new URI("https://wa.me/" + phone + "?text=" + encoded);
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(uri);
                log.info("Opened WhatsApp for {} ({})", customer.getName(), customer.getPhone());
                return true;
            }
        } catch (Exception e) {
            log.warn("Could not open WhatsApp for {}: {}", customer.getName(), e.getMessage());
        }
        return false;
    }

    /** Build the due-amount message text in both English and Sindhi. */
    public String buildMessage(Customer customer, String storeName, String storePhone) {
        String balance = customer.getCurrentBalance()
            .setScale(2, RoundingMode.HALF_UP).toPlainString();
        String month = LocalDate.now().format(MONTH_FMT);
        String contact = storePhone != null && !storePhone.isBlank() ? "\n" + storePhone : "";

        return
            // ── English ──────────────────────────────────
            "Dear " + customer.getName() + ",\n\n"
            + "This is a reminder from " + storeName + ".\n"
            + "Your outstanding balance for " + month + " is *Rs. " + balance + "*.\n"
            + "Please clear your dues at your earliest convenience.\n"
            + "Thank you!\n"
            + storeName + contact

            // ── Sindhi (RTL) ─────────────────────────────
            + "\n\n- - - - - - - - - - - - - - -\n\n"
            + "\u200F" + "محترم " + customer.getName() + "،\n\n"
            + "\u200F" + "هي " + storeName + " طرفان هڪ ياد ڏياريندڙ پيغام آهي۔\n"
            + "\u200F" + month + " لاءِ توهان جو بقايه رقم *" + balance + " روپيا* آهي۔\n"
            + "\u200F" + "مهرباني ڪري پنهنجي سهولت موجب جلد کان جلد ادائيگي مڪمل ڪريو۔\n\n"
            + "\u200F" + "مهرباني!\n\n"
            + storeName + contact;
    }

    /** Records (on the cloud server, per branch) that this month's reminders were sent. */
    public void markReminderSent() {
        try {
            new SettingsDAO().markReminderSent();
            log.info("Udhar reminder marked sent for this month");
        } catch (Exception e) {
            log.warn("Could not save reminder sent status: {}", e.getMessage());
        }
    }

    /** How many customers have a phone number (can receive WhatsApp). */
    public long countWithPhone(List<Customer> customers) {
        return customers.stream()
            .filter(c -> c.getPhone() != null && !c.getPhone().isBlank())
            .count();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String loadLastSentMonth() {
        try {
            return new SettingsDAO().getReminderLastSent();
        } catch (Exception e) {
            log.warn("Could not read last reminder month: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Normalise phone to international format without '+'.
     * Pakistani format: 03xx-xxxxxxx → 923xxxxxxxxx
     */
    private String normalisePhone(String phone) {
        phone = phone.replaceAll("[^0-9+]", "");
        if (phone.startsWith("+")) phone = phone.substring(1);
        if (phone.startsWith("0")) phone = "92" + phone.substring(1);
        return phone;
    }
}
