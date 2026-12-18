package com.medstore.model;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Reads a GS1 barcode (the 2D DataMatrix printed on many medicine packs) that
 * carries the product code, batch number and expiry date.
 *
 * Accepted forms:
 *  - with brackets: (01)08901234567890(17)280630(10)C3
 *  - raw, as a scanner types it: 01089012345678901728063010C3, optionally with a
 *    ]d2 / ]C1 / ]Q3 prefix and the GS character (ASCII 29) after a batch or serial.
 *
 * Only these fields are used: 01 product code, 10 batch, 17 expiry, 11/15 (skipped),
 * 21 serial (skipped). Anything else ends the reading. A plain EAN-13 / GTIN-14
 * barcode is not a GS1 code here, so {@link #parse} returns empty for it.
 */
public final class Gs1Code {

    private static final char GS = '\u001d';

    private final String gtin;
    private final String batchNo;
    private final LocalDate expiry;

    private Gs1Code(String gtin, String batchNo, LocalDate expiry) {
        this.gtin = gtin;
        this.batchNo = batchNo;
        this.expiry = expiry;
    }

    /** 14-digit product code. */
    public String gtin() { return gtin; }
    /** Batch number, normalised like every other batch number (upper case, no spaces); may be null. */
    public String batchNo() { return batchNo; }
    /** Expiry date (month end when the day is 00); may be null. */
    public LocalDate expiry() { return expiry; }

    /**
     * The ways this product code may be stored as a medicine barcode: the 14 digits,
     * then without leading zeros down to EAN-13 and UPC-A (12).
     */
    public String[] barcodeCandidates() {
        if (gtin.startsWith("00")) return new String[]{gtin, gtin.substring(1), gtin.substring(2)};
        if (gtin.startsWith("0")) return new String[]{gtin, gtin.substring(1)};
        return new String[]{gtin};
    }

    public static Optional<Gs1Code> parse(String raw) {
        if (raw == null) return Optional.empty();
        String s = raw.trim();
        if (s.startsWith("]d2") || s.startsWith("]C1") || s.startsWith("]Q3")) s = s.substring(3);
        if (s.startsWith("(")) return parseBracketed(s);
        // A raw code must start with the product code and carry something after it
        if (s.length() < 18 || !s.startsWith("01") || !s.substring(2, 16).chars().allMatch(Character::isDigit)) {
            return Optional.empty();
        }
        return parseRaw(s);
    }

    private static Optional<Gs1Code> parseBracketed(String s) {
        String gtin = null, batch = null;
        LocalDate exp = null;
        int i = 0;
        while (i < s.length()) {
            if (s.charAt(i) != '(') return Optional.empty();
            int close = s.indexOf(')', i);
            if (close < 0) return Optional.empty();
            String ai = s.substring(i + 1, close);
            int next = s.indexOf('(', close);
            String value = (next < 0 ? s.substring(close + 1) : s.substring(close + 1, next)).trim();
            switch (ai) {
                case "01" -> { if (!isDigits(value, 14)) return Optional.empty(); gtin = value; }
                case "17" -> { exp = date(value); if (exp == null) return Optional.empty(); }
                case "10" -> batch = value;
                default -> { /* other fields are not needed */ }
            }
            if (next < 0) break;
            i = next;
        }
        return build(gtin, batch, exp);
    }

    private static Optional<Gs1Code> parseRaw(String s) {
        String gtin = null, batch = null;
        LocalDate exp = null;
        int i = 0;
        while (i + 2 <= s.length()) {
            if (s.charAt(i) == GS) { i++; continue; }
            String ai = s.substring(i, i + 2);
            i += 2;
            switch (ai) {
                case "01" -> {
                    if (i + 14 > s.length() || !isDigits(s.substring(i, i + 14), 14)) return Optional.empty();
                    gtin = s.substring(i, i + 14);
                    i += 14;
                }
                case "11", "15", "17" -> {
                    if (i + 6 > s.length()) return Optional.empty();
                    LocalDate d = date(s.substring(i, i + 6));
                    if (d == null) return Optional.empty();
                    if (ai.equals("17")) exp = d;
                    i += 6;
                }
                case "10", "21" -> {
                    int end = s.indexOf(GS, i);
                    if (end < 0) end = s.length();
                    if (ai.equals("10")) batch = s.substring(i, end);
                    i = end;
                }
                default -> i = s.length();   // a field we do not read: stop here
            }
        }
        return build(gtin, batch, exp);
    }

    private static Optional<Gs1Code> build(String gtin, String batch, LocalDate exp) {
        if (gtin == null) return Optional.empty();
        String b = BatchRules.normaliseBatchNo(batch);
        return Optional.of(new Gs1Code(gtin, b == null || b.isEmpty() ? null : b, exp));
    }

    /** YYMMDD; day 00 means the end of the month. Years are 2000-2099. */
    private static LocalDate date(String v) {
        if (!isDigits(v, 6)) return null;
        int y = 2000 + Integer.parseInt(v.substring(0, 2));
        int m = Integer.parseInt(v.substring(2, 4));
        int d = Integer.parseInt(v.substring(4, 6));
        if (m < 1 || m > 12) return null;
        LocalDate first = LocalDate.of(y, m, 1);
        if (d == 0) return first.withDayOfMonth(first.lengthOfMonth());
        if (d > first.lengthOfMonth()) return null;
        return first.withDayOfMonth(d);
    }

    private static boolean isDigits(String v, int len) {
        return v != null && v.length() == len && v.chars().allMatch(Character::isDigit);
    }
}
