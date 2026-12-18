package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A quick price quotation for a hospital or clinic ("MedStore Pro — quotation and tender module",
 * 18-Dec-2026, section "Quotation format"): medicine names with a price each, nothing else.
 *
 * Numbers are QT-&lt;branch&gt;-&lt;year&gt;-NNNN, counted per branch per year (restarting each January);
 * a deleted number is never given out again.
 */
public class Quotation {

    public static final int[] VALIDITY_CHOICES = {7, 15, 30};
    public static final int DEFAULT_VALID_DAYS = 15;

    public long id;
    /** Empty until the first save. */
    public String quotationNo;
    public String branchCode;
    public LocalDate quotationDate;
    public int validDays = DEFAULT_VALID_DAYS;
    /** Hospital or person the quotation is for (optional). */
    public String customerName;
    /** Their letter or enquiry number (optional). */
    public String reference;
    public String createdBy;
    /** Full name of the person who made it, for "Prepared by". */
    public String createdByName;
    public LocalDateTime createdAt;
    public List<Item> items = new ArrayList<>();
    /** Number of lines, filled in lists where the lines themselves are not loaded. */
    public int itemCount;

    public static class Item {
        public int lineNo;
        public String medicineName;
        /** Pak size as printed, e.g. 1x10, 90ml, 1 vial (optional). */
        public String pakSize;
        public BigDecimal price;

        public Item() {}
        public Item(String medicineName, BigDecimal price) {
            this.medicineName = medicineName;
            this.price = price;
        }
        public Item(String medicineName, String pakSize, BigDecimal price) {
            this(medicineName, price);
            this.pakSize = pakSize;
        }
    }

    /**
     * One letter capital at the start of each word, the rest small: "PANADOL extra 500MG tab" →
     * "Panadol Extra 500mg Tab". A letter after a digit stays small (500mg, 1x10's); words after
     * "(", "-", "/" start with a capital too.
     */
    public static String titleCase(String s) {
        if (s == null) return null;
        String t = s.trim().replaceAll("\\s+", " ");
        StringBuilder sb = new StringBuilder(t.length());
        char prev = ' ';
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            boolean start = prev == ' ' || prev == '(' || prev == '-' || prev == '/' || prev == '[' || prev == '+';
            sb.append(Character.isLetter(c) ? (start ? Character.toUpperCase(c) : Character.toLowerCase(c)) : c);
            prev = c;
        }
        return sb.toString();
    }

    private static final java.util.regex.Pattern TRAILING_PACK =
        java.util.regex.Pattern.compile("^(.*?)\\s*\\(([^()]*\\d[^()]*)\\)\\s*$");

    /**
     * Splits a catalogue name such as "Augmentin (90ml)" or "Coxyzin (1x10's)" into the name and the
     * pak size in the last brackets. {@code [name, pak]}; pak is null when the name has none.
     */
    public static String[] splitPack(String catalogueName) {
        if (catalogueName == null) return new String[]{null, null};
        java.util.regex.Matcher m = TRAILING_PACK.matcher(catalogueName.trim());
        if (m.matches() && !m.group(1).isBlank()) return new String[]{m.group(1).trim(), m.group(2).trim()};
        return new String[]{catalogueName.trim(), null};
    }

    /** Key for matching a quoted line to a catalogue medicine: name without the pak size, small letters, single spaces. */
    public static String matchKey(String name) {
        String n = splitPack(name)[0];
        return n == null ? "" : n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]+", " ").trim();
    }

    // ── rules shared by the screen, the print and the server ─────────────────

    public LocalDate validTill() {
        return quotationDate == null ? null : quotationDate.plusDays(validDays);
    }

    /** QT-BR001-2026-0007 */
    public static String number(String branch, int year, long seq) {
        return String.format("QT-%s-%d-%04d", branch, year, seq);
    }

    /** Numbers the lines 1, 2, 3 … in table order (after a delete or reorder). */
    public void renumber() {
        for (int i = 0; i < items.size(); i++) items.get(i).lineNo = i + 1;
    }

    /** Line number (1-based) of a line with the same medicine name, ignoring case and spaces; 0 if none. */
    public int lineWithName(String name) { return lineWith(name, null); }

    /** Line number (1-based) of a line with the same name and pak size (case and spaces ignored); 0 if none. */
    public int lineWith(String name, String pakSize) {
        String key = key(name);
        if (key.isEmpty()) return 0;
        for (int i = 0; i < items.size(); i++)
            if (key(items.get(i).medicineName).equals(key) && key(items.get(i).pakSize).equals(key(pakSize))) return i + 1;
        return 0;
    }

    private static String key(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    /**
     * Price typed in the box: digits, at most one decimal point, thousands separators allowed.
     * Returns null for empty, zero, negative or anything else.
     */
    public static BigDecimal parsePrice(String text) {
        if (text == null) return null;
        String t = text.replace(",", "").trim();
        if (!t.matches("\\d{1,9}(\\.\\d{0,2})?|\\.\\d{1,2}")) return null;
        BigDecimal v = new BigDecimal(t.startsWith(".") ? "0" + t : t).setScale(2, RoundingMode.HALF_UP);
        return v.signum() > 0 ? v : null;
    }

    /** Whether the box may hold this text while typing (digits, separators, one point, two decimals). */
    public static boolean acceptsPriceTyping(String text) {
        return text != null && text.matches("[\\d,]{0,13}(\\.\\d{0,2})?");
    }

    /** 1,250.00 */
    public static String formatPrice(BigDecimal v) {
        if (v == null) return "";
        DecimalFormat f = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return f.format(v);
    }

    /** Price as it appears while typing: thousands separators, the decimals the person typed kept as typed. */
    public static String groupTyping(String text) {
        if (text == null) return "";
        String t = text.replace(",", "");
        int dot = t.indexOf('.');
        String whole = dot < 0 ? t : t.substring(0, dot);
        String rest = dot < 0 ? "" : t.substring(dot);
        if (whole.isEmpty()) return rest;
        whole = whole.replaceFirst("^0+(?=\\d)", "");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < whole.length(); i++) {
            if (i > 0 && (whole.length() - i) % 3 == 0) sb.append(',');
            sb.append(whole.charAt(i));
        }
        return sb + rest;
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);

    public static String date(LocalDate d) { return d == null ? "" : d.format(DATE); }

    /** Plain text for pasting into WhatsApp. */
    public String whatsAppText(String storeName) {
        StringBuilder sb = new StringBuilder();
        sb.append("*").append(storeName == null || storeName.isBlank() ? "Quotation" : storeName.trim()).append("*\n");
        sb.append("QUOTATION ").append(quotationNo == null || quotationNo.isBlank() ? "(not saved)" : quotationNo).append('\n');
        sb.append("Date: ").append(date(quotationDate)).append("   Valid till: ").append(date(validTill())).append('\n');
        if (customerName != null && !customerName.isBlank()) sb.append("To: ").append(customerName.trim()).append('\n');
        if (reference != null && !reference.isBlank()) sb.append("Ref: ").append(reference.trim()).append('\n');
        sb.append('\n');
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            sb.append(i + 1).append(". ").append(titleCase(it.medicineName))
              .append(it.pakSize == null || it.pakSize.isBlank() ? "" : " (" + it.pakSize.trim() + ")").append(" — Rs ").append(formatPrice(it.price)).append('\n');
        }
        sb.append('\n').append("Total items quoted: ").append(items.size()).append('\n');
        sb.append("Prices in PKR per pack. Valid for ").append(validDays).append(" days.");
        return sb.toString();
    }
}
