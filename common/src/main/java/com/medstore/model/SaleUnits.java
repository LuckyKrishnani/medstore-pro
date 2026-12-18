package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Strip / pack selling rules.
 *
 * A medicine is sold as a whole strip or a whole pack (box), never single tablets.
 * Stock is stored in packs; for a medicine sold by strip, a strip is 1 / stripsPerPack
 * of a pack and every batch is kept on that grid (a whole number of strips).
 * Pack price and MRP are per pack, as printed on the box.
 */
public final class SaleUnits {

    public static final String PACK  = "PACK";
    public static final String STRIP = "STRIP";

    /** How far (in strips) a stored quantity may be from a whole strip and still count as whole (rounding of 4 decimals). */
    private static final BigDecimal GRID_TOLERANCE = new BigDecimal("0.01");

    private SaleUnits() {}

    /** STRIP or PACK; anything else (including null) is PACK. */
    public static String unit(String s) {
        return STRIP.equalsIgnoreCase(s == null ? "" : s.trim()) ? STRIP : PACK;
    }

    /** Strips in one pack for stock purposes: stripsPerPack when sold by strip, else 1 (pack only). */
    public static int perPack(boolean sellByStrip, int stripsPerPack) {
        return sellByStrip && stripsPerPack > 1 ? stripsPerPack : 1;
    }

    /** Strips per sale unit: 1 for a strip, perPack for a pack. */
    public static int stripsPerUnit(String unit, int perPack) {
        return STRIP.equals(unit(unit)) ? 1 : Math.max(1, perPack);
    }

    /** True if q is a positive whole number. */
    public static boolean isWholePositive(BigDecimal q) {
        return q != null && q.signum() > 0 && q.stripTrailingZeros().scale() <= 0;
    }

    /** Stored packs as strips (may have a fraction). */
    public static BigDecimal exactStrips(BigDecimal packs, int perPack) {
        return (packs == null ? BigDecimal.ZERO : packs).multiply(BigDecimal.valueOf(Math.max(1, perPack)));
    }

    /** Whole strips in a stored quantity (a part strip left over from old loose sales is not counted). */
    public static long wholeStrips(BigDecimal packs, int perPack) {
        BigDecimal s = exactStrips(packs, perPack);
        if (s.signum() <= 0) return 0;
        return s.add(GRID_TOLERANCE).setScale(0, RoundingMode.FLOOR).longValueExact();
    }

    /** True if the stored quantity is a whole number of strips (within 4-decimal rounding). */
    public static boolean onGrid(BigDecimal packs, int perPack) {
        BigDecimal s = exactStrips(packs, perPack);
        BigDecimal r = s.setScale(0, RoundingMode.HALF_UP);
        return s.subtract(r).abs().compareTo(GRID_TOLERANCE) <= 0;
    }

    /** Strips as stored packs (4 decimals). */
    public static BigDecimal packs(long strips, int perPack) {
        return BigDecimal.valueOf(strips).divide(BigDecimal.valueOf(Math.max(1, perPack)), 4, RoundingMode.HALF_UP);
    }

    /**
     * Stock as people count it: "2 packs + 8 strips", "3 packs", "1 strip".
     * A quantity that is not whole strips (old loose sales) is shown with "(recount)".
     */
    public static String describe(BigDecimal packs, int perPack) {
        int f = Math.max(1, perPack);
        if (packs == null || packs.signum() == 0) return "0";
        if (!onGrid(packs, f)) {
            return packs.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + " packs (recount)";
        }
        long strips = exactStrips(packs, f).setScale(0, RoundingMode.HALF_UP).longValue();
        boolean negative = strips < 0;
        strips = Math.abs(strips);
        long whole = strips / f, rest = strips % f;
        StringBuilder sb = new StringBuilder(negative ? "-" : "");
        if (whole > 0 || rest == 0) sb.append(whole).append(whole == 1 ? " pack" : " packs");
        if (rest > 0) {
            if (whole > 0) sb.append(" + ");
            sb.append(rest).append(rest == 1 ? " strip" : " strips");
        }
        return sb.toString();
    }

    /** "3 strips" / "1 pack". */
    public static String quantityText(BigDecimal qty, String unit) {
        String n = qty == null ? "0" : qty.stripTrailingZeros().toPlainString();
        boolean one = qty != null && qty.compareTo(BigDecimal.ONE) == 0;
        return n + (STRIP.equals(unit(unit)) ? (one ? " strip" : " strips") : (one ? " pack" : " packs"));
    }

    /** MRP of one strip: pack MRP / strips per pack (null if no MRP). */
    public static BigDecimal stripMrp(BigDecimal packMrp, int perPack) {
        if (packMrp == null || packMrp.signum() <= 0) return null;
        return packMrp.divide(BigDecimal.valueOf(Math.max(1, perPack)), 2, RoundingMode.HALF_UP);
    }

    /**
     * Strip price: the batch's own strip price if set, else pack price / strips per pack rounded
     * to the rupee, but never above the strip MRP (then rounded down to the rupee).
     */
    public static BigDecimal stripPrice(BigDecimal packPrice, BigDecimal ownStripPrice, BigDecimal packMrp, int perPack) {
        if (ownStripPrice != null && ownStripPrice.signum() > 0) return ownStripPrice;
        if (packPrice == null || packPrice.signum() <= 0) return null;
        int f = Math.max(1, perPack);
        BigDecimal p = packPrice.divide(BigDecimal.valueOf(f), 0, RoundingMode.HALF_UP);
        BigDecimal limit = stripMrp(packMrp, f);
        if (limit != null && p.compareTo(limit) > 0) p = limit.setScale(0, RoundingMode.FLOOR);
        return p.setScale(2, RoundingMode.UNNECESSARY);
    }
}
