package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Batch and expiry rules shared by the server and the desktop app (pure logic, no database).
 */
public final class BatchRules {

    /** Purchases expiring sooner than this many months get a warning. */
    public static final int SHORT_EXPIRY_MONTHS = 6;
    /** Default "near expiry" warning at the POS, in days. */
    public static final int DEFAULT_NEAR_EXPIRY_DAYS = 30;

    /** How close a batch is to its expiry (colours in the POS batch list). */
    public enum Level { EXPIRED, RED, ORANGE, OK, NONE }

    /** Result of checking a purchase line's expiry. */
    public enum PurchaseCheck { OK, MISSING, PAST, SHORT }

    private BatchRules() {}

    /** "  b12 " and "B12" are the same batch: trimmed, inner spaces removed, upper-case. */
    public static String normaliseBatchNo(String s) {
        if (s == null) return "";
        return s.trim().replaceAll("\\s+", "").toUpperCase();
    }

    /** Expiry is printed as month/year; it is kept as the last day of that month. */
    public static LocalDate monthEnd(LocalDate d) {
        return d == null ? null : YearMonth.from(d).atEndOfMonth();
    }

    private static final Pattern MONTH_YEAR = Pattern.compile("^\\s*(\\d{1,2})\\s*[/\\-.]\\s*(\\d{2}|\\d{4})\\s*$");

    /** Reads "MM/YY", "MM/YYYY", "MM-YY" … as the last day of that month; null if not a month/year. */
    public static LocalDate parseMonthYear(String s) {
        if (s == null) return null;
        Matcher m = MONTH_YEAR.matcher(s);
        if (!m.matches()) return null;
        int month = Integer.parseInt(m.group(1));
        int year = Integer.parseInt(m.group(2));
        if (month < 1 || month > 12) return null;
        if (year < 100) year += 2000;
        return YearMonth.of(year, month).atEndOfMonth();
    }

    /** "MM/YYYY" for display. */
    public static String formatMonthYear(LocalDate d) {
        return d == null ? "" : String.format("%02d/%d", d.getMonthValue(), d.getYear());
    }

    /** Purchase entry: expiry required, not in the past, warn under six months. */
    public static PurchaseCheck checkPurchaseExpiry(LocalDate expiry, LocalDate today) {
        if (expiry == null) return PurchaseCheck.MISSING;
        if (expiry.isBefore(today)) return PurchaseCheck.PAST;
        if (expiry.isBefore(today.plusMonths(SHORT_EXPIRY_MONTHS))) return PurchaseCheck.SHORT;
        return PurchaseCheck.OK;
    }

    /** Expired before today; RED within 30 days; ORANGE within 90 days. */
    public static Level level(LocalDate expiry, LocalDate today) {
        if (expiry == null) return Level.NONE;
        if (expiry.isBefore(today)) return Level.EXPIRED;
        long days = ChronoUnit.DAYS.between(today, expiry);
        if (days <= 30) return Level.RED;
        if (days <= 90) return Level.ORANGE;
        return Level.OK;
    }

    /** Days left until expiry (negative once expired); Long.MAX_VALUE without an expiry. */
    public static long daysLeft(LocalDate expiry, LocalDate today) {
        return expiry == null ? Long.MAX_VALUE : ChronoUnit.DAYS.between(today, expiry);
    }

    /** True if this batch expires within {@code days} (and is not yet expired). */
    public static boolean nearExpiry(LocalDate expiry, LocalDate today, int days) {
        if (expiry == null || days <= 0) return false;
        long left = daysLeft(expiry, today);
        return left >= 0 && left <= days;
    }

    /** A hospital demanding {@code minDays} of shelf life may not receive this batch. */
    public static boolean shortForHospital(LocalDate expiry, LocalDate today, int minDays) {
        return minDays > 0 && expiry != null && daysLeft(expiry, today) < minDays;
    }

    /** Selling above the printed MRP is not allowed (only checked when an MRP is recorded). */
    public static boolean aboveMrp(BigDecimal price, BigDecimal mrp) {
        return price != null && mrp != null && mrp.signum() > 0 && price.compareTo(mrp) > 0;
    }
}
