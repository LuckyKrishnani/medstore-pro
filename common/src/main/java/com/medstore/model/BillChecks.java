package com.medstore.model;

import com.medstore.model.BillDraft.Field;
import com.medstore.model.BillDraft.Line;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The safety checks of a scanned bill, run on the review screen after every change and again on the
 * server before the purchase is saved (the server never trusts the screen).
 *
 *   RED    blocks Save: no medicine, expired, MRP missing, same bill twice, totals differ …
 *   YELLOW needs a look but does not block: low confidence, price jump, short expiry, line maths …
 *
 * A totals difference is the one RED that a Branch Head may accept, with a note.
 */
public final class BillChecks {

    public enum Level { RED, YELLOW }

    /** One problem. {@code line} is the line's number, 0 for the bill header. */
    public static final class Issue {
        public int line;
        public String field;
        public Level level;
        public String text;

        public Issue() {}
        public Issue(int line, String field, Level level, String text) {
            this.line = line; this.field = field; this.level = level; this.text = text;
        }
        @Override public String toString() { return (line > 0 ? "Line " + line + ": " : "") + text; }
    }

    /** Lines and bill total may differ by this much (rounding). */
    public static final BigDecimal TOLERANCE = BigDecimal.ONE;
    /** Trade price more than this far above or below the last purchase is flagged. */
    public static final BigDecimal PRICE_JUMP = new BigDecimal("0.15");

    private BillChecks() {}

    public static List<Issue> check(BillDraft d, LocalDate today) {
        List<Issue> out = new ArrayList<>();
        header(d, out);
        for (Line l : d.lines) line(l, today, out);
        return out;
    }

    // ── bill header ───────────────────────────────────────────────────────────

    private static void header(BillDraft d, List<Issue> out) {
        if (d.supplierId <= 0) {
            if (d.createDistributor) {
                if (blank(d.distributorName)) red(out, 0, Field.DISTRIBUTOR, "Enter the new distributor's name.");
            } else if (BillDraft.CHECK.equals(d.distributorMatch)) {
                red(out, 0, Field.DISTRIBUTOR, "Several distributors look alike: pick the right one.");
            } else {
                red(out, 0, Field.DISTRIBUTOR, "Distributor not found: pick an existing one or create it.");
            }
        }
        if (blank(d.invoiceNo)) red(out, 0, Field.INVOICE_NO, "Enter the invoice number printed on the bill.");
        if (d.invoiceDate == null) yellow(out, 0, Field.INVOICE_DATE, "Invoice date not read: check it.");
        if (d.duplicateOf != null) {
            red(out, 0, Field.INVOICE_NO, "This bill is already entered as purchase " + d.duplicateOf + ".");
        }
        if (d.lines.isEmpty()) red(out, 0, Field.LINE, "No lines on the bill.");
        if (d.billNet == null || d.billNet.signum() <= 0) {
            red(out, 0, Field.BILL_NET, "Enter the bill's net total so the lines can be checked against it.");
        } else if (!totalsMatch(d)) {
            red(out, 0, Field.TOTALS, (missingLines(d)
                    ? "The bill says " + d.billItemCount + " items but " + d.lines.size() + " lines are here: part of the bill "
                      + "(another page or the rest of a long receipt) may be missing. "
                    : "")
                    + "Lines Rs " + money(linesTotal(d))
                    + (adjustment(d).signum() != 0 ? " " + (adjustment(d).signum() > 0 ? "+ " : "− ") + "invoice charges Rs " + money(adjustment(d).abs()) : "")
                    + " · Bill Rs " + money(d.billNet) + " · difference Rs " + money(difference(d).abs()));
        } else if (d.billItemCount > 0 && d.billItemCount != d.lines.size()) {
            yellow(out, 0, Field.LINE, "The bill says " + d.billItemCount + " items; " + d.lines.size()
                    + " lines are here. The totals match, so check whether a line was split or joined.");
        }
    }

    private static boolean missingLines(BillDraft d) {
        return d.billItemCount > d.lines.size();
    }

    // ── one line ──────────────────────────────────────────────────────────────

    private static void line(Line l, LocalDate today, List<Issue> out) {
        int n = l.no;

        if (l.medicineId <= 0) {
            if (BillDraft.NEW.equals(l.match)) {
                if (blank(l.newName) || l.newPackSize <= 0 || l.newStripsPerPack <= 0) {
                    red(out, n, Field.MEDICINE, "New medicine: fill name, pack size and strips per pack.");
                } else if (!l.isConfirmed(Field.NEW_MEDICINE)) {
                    red(out, n, Field.MEDICINE, "Not in your medicines: check the new medicine's details, or pick an existing one.");
                }
            } else if (BillDraft.CHECK.equals(l.match)) {
                red(out, n, Field.MEDICINE, "Several medicines look alike: pick the right one.");
            } else {
                red(out, n, Field.MEDICINE, "Pick the medicine.");
            }
        } else if (BillDraft.MATCHED.equals(l.match) && "NAME".equals(l.matchedBy) && !l.isConfirmed(Field.MEDICINE)) {
            yellow(out, n, Field.MEDICINE, "Matched by name: check it is the right medicine.");
        }

        BigDecimal qty = BillDraft.z(l.qty), bonus = BillDraft.z(l.bonus);
        if (qty.signum() < 0 || bonus.signum() < 0) red(out, n, Field.QTY, "Quantity cannot be negative.");
        else if (qty.add(bonus).signum() <= 0) red(out, n, Field.QTY, "Enter the quantity.");
        if (qty.signum() > 0 && BillDraft.z(l.tradePrice).signum() <= 0) {
            red(out, n, Field.TRADE_PRICE, "Enter the trade price.");
        }

        if (l.expiry == null) {
            red(out, n, Field.EXPIRY, "Expiry missing: enter the month/year printed on the bill or pack.");
        } else {
            switch (BatchRules.checkPurchaseExpiry(BatchRules.monthEnd(l.expiry), today)) {
                case PAST -> red(out, n, Field.EXPIRY, "Expired (" + BatchRules.formatMonthYear(l.expiry)
                        + "). Expired stock cannot be purchased.");
                case SHORT -> yellow(out, n, Field.EXPIRY, "Short expiry: " + BatchRules.formatMonthYear(l.expiry)
                        + " is less than " + BatchRules.SHORT_EXPIRY_MONTHS + " months away.");
                default -> { }
            }
        }

        if (l.mrp == null || l.mrp.signum() <= 0) {
            red(out, n, Field.MRP, "MRP missing: enter the retail price printed on the pack.");
        } else if (BatchRules.aboveMrp(l.salePrice, l.mrp)) {
            red(out, n, Field.SALE_PRICE, "Selling price " + money(l.salePrice) + " is above the MRP " + money(l.mrp) + ".");
        } else if (l.mrpFromRecord && l.tradePrice != null && l.tradePrice.compareTo(l.mrp) > 0 && !l.isConfirmed(Field.MRP)) {
            yellow(out, n, Field.MRP, "Trade price " + money(l.tradePrice) + " is above the MRP on record " + money(l.mrp)
                    + ": the MRP may have gone up (or the pack differs). Enter the MRP printed on the pack.");
        }

        if (blank(l.batch) && !l.isConfirmed(Field.BATCH)) {
            yellow(out, n, Field.BATCH, "Batch not read: enter it from the bill or pack.");
        }
        if (l.stockBatchExpiry != null && l.expiry != null && !l.correctExpiry && !l.isConfirmed(Field.EXPIRY)
                && !sameMonth(l.stockBatchExpiry, l.expiry)) {
            yellow(out, n, Field.EXPIRY, "Batch " + l.batch + " is in stock with expiry "
                    + BatchRules.formatMonthYear(l.stockBatchExpiry) + ": correct the expiry?");
        }

        if (l.printedGross != null && l.printedGross.signum() > 0
                && l.gross().subtract(l.printedGross).abs().compareTo(TOLERANCE) > 0 && !l.isConfirmed(Field.QTY) && !l.isConfirmed(Field.TRADE_PRICE)) {
            yellow(out, n, Field.GROSS, "Qty × price = Rs " + money(l.gross()) + ", the bill says gross Rs " + money(l.printedGross) + ".");
        }
        if (l.printedNet != null && l.printedNet.signum() > 0
                && l.net().subtract(l.printedNet).abs().compareTo(TOLERANCE) > 0 && !l.isConfirmed(Field.NET)) {
            yellow(out, n, Field.NET, "Qty × price − discount + tax = Rs " + money(l.net())
                    + ", the bill says Rs " + money(l.printedNet) + ".");
        }

        if (l.lastPrice != null && l.lastPrice.signum() > 0 && l.tradePrice != null && l.tradePrice.signum() > 0
                && !l.isConfirmed(Field.TRADE_PRICE)) {
            BigDecimal change = l.tradePrice.subtract(l.lastPrice).divide(l.lastPrice, 4, RoundingMode.HALF_UP);
            if (change.abs().compareTo(PRICE_JUMP) > 0) {
                yellow(out, n, Field.TRADE_PRICE, "Trade price " + money(l.tradePrice) + " is "
                        + change.movePointRight(2).setScale(0, RoundingMode.HALF_UP).abs() + "% "
                        + (change.signum() > 0 ? "above" : "below") + " the last purchase (" + money(l.lastPrice)
                        + (l.lastPurchaseNo != null ? ", " + l.lastPurchaseNo : "") + ").");
            }
        }

        for (String f : l.unclear) {
            if (!l.isConfirmed(f) && !hasIssue(out, n, f)) {
                yellow(out, n, f, "Unclear on the bill: check " + label(f) + ".");
            }
        }
        if ("low".equalsIgnoreCase(l.confidence) && !l.isConfirmed(Field.LINE)) {
            yellow(out, n, Field.LINE, "The reader was not sure about this line: check it against the photo.");
        }
    }

    // ── totals ────────────────────────────────────────────────────────────────

    public static BigDecimal linesTotal(BillDraft d) {
        BigDecimal t = BigDecimal.ZERO;
        for (Line l : d.lines) t = t.add(l.net());
        return t;
    }

    /**
     * What the whole invoice adds after the lines: advance / withholding tax and other charges, less an
     * invoice discount. E.g. lines 10,075.88 + advance tax 0.5% 50.38 = bill 10,126.
     */
    public static BigDecimal adjustment(BillDraft d) {
        return BillDraft.z(d.billExtraCharges).subtract(BillDraft.z(d.billInvoiceDiscount));
    }

    /** What the bill should total: the lines plus the invoice-level charges. */
    public static BigDecimal expectedTotal(BillDraft d) {
        return linesTotal(d).add(adjustment(d));
    }

    /** Lines (with invoice charges) minus bill total (null when there is no bill total). */
    public static BigDecimal difference(BillDraft d) {
        return d.billNet == null ? null : expectedTotal(d).subtract(d.billNet);
    }

    public static boolean totalsMatch(BillDraft d) {
        BigDecimal diff = difference(d);
        return diff != null && diff.abs().compareTo(TOLERANCE) <= 0;
    }

    /** True if Save may be pressed: no RED left, except a totals difference that has a note. */
    public static boolean canSave(BillDraft d, List<Issue> issues) {
        for (Issue i : issues) {
            if (i.level != Level.RED) continue;
            if (Field.TOTALS.equals(i.field) && !blank(d.totalsNote)) continue;
            return false;
        }
        return true;
    }

    /** The worst level for a line (null = fine). */
    public static Level worst(List<Issue> issues, int line) {
        Level w = null;
        for (Issue i : issues) {
            if (i.line != line) continue;
            if (i.level == Level.RED) return Level.RED;
            w = Level.YELLOW;
        }
        return w;
    }

    /** The worst level for one cell (null = fine). */
    public static Level worst(List<Issue> issues, int line, String field) {
        Level w = null;
        for (Issue i : issues) {
            if (i.line != line || !field.equals(i.field)) continue;
            if (i.level == Level.RED) return Level.RED;
            w = Level.YELLOW;
        }
        return w;
    }

    public static String label(String field) {
        return switch (field) {
            case Field.NAME -> "the medicine name";
            case Field.BATCH -> "the batch";
            case Field.EXPIRY -> "the expiry";
            case Field.QTY -> "the quantity";
            case Field.BONUS -> "the bonus";
            case Field.TRADE_PRICE -> "the trade price";
            case Field.MRP -> "the MRP";
            case Field.DISCOUNT -> "the discount";
            case Field.TAX -> "the tax";
            case Field.NET -> "the line amount";
            default -> field;
        };
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static boolean hasIssue(List<Issue> out, int line, String field) {
        for (Issue i : out) if (i.line == line && field.equals(i.field)) return true;
        return false;
    }

    private static boolean sameMonth(LocalDate a, LocalDate b) {
        return a.getYear() == b.getYear() && a.getMonth() == b.getMonth();
    }

    private static void red(List<Issue> out, int line, String f, String text)    { out.add(new Issue(line, f, Level.RED, text)); }
    private static void yellow(List<Issue> out, int line, String f, String text) { out.add(new Issue(line, f, Level.YELLOW, text)); }

    static boolean blank(String s) { return s == null || s.isBlank(); }

    public static String money(BigDecimal v) {
        if (v == null) return "—";
        return String.format("%,.2f", v.setScale(2, RoundingMode.HALF_UP)).replace(".00", "");
    }
}
