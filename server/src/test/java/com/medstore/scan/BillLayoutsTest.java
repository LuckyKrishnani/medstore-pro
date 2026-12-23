package com.medstore.scan;

import com.medstore.model.OcrPage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every distributor prints its bills differently. The same twelve items are laid out here in many ways —
 * columns in any order, discount in % or Rs, taxes per line, no headings, headings standing over the wrong
 * column, a photo that bends — and the reader must get every line's numbers right in all of them.
 */
class BillLayoutsTest {

    /** N name, S serial, C item code, P pack, B batch, E expiry, M MRP, R rate, Q qty, F bonus, G gross, D disc Rs,
     *  % disc %, T sales tax, U further tax, A advance tax, V net */
    private static final Map<Character, String> HEAD = Map.ofEntries(Map.entry('N', "Description"), Map.entry('S', "S#"),
            Map.entry('C', "Code"), Map.entry('P', "Pack"), Map.entry('B', "Batch"), Map.entry('E', "Expiry"), Map.entry('M', "MRP"),
            Map.entry('R', "T.P"), Map.entry('Q', "Qty"), Map.entry('F', "Bonus"), Map.entry('G', "Gross"), Map.entry('D', "Discount"),
            Map.entry('%', "Disc%"), Map.entry('T', "Sales"), Map.entry('U', "Further"), Map.entry('A', "Advance"), Map.entry('V', "Net"));

    private static final String[] NAMES = {"PANADOL TAB 500MG", "BRUFEN SYP 120ML", "AUGMENTIN 625MG TAB", "RISEK 20MG CAP", "FLAGYL 400MG",
            "CALPOL SUSP 60ML", "SURBEX Z", "NEUROBION INJ", "MOTILIUM 10MG TAB", "VENTOLIN INHALER", "ARINAC FORTE", "DISPRIN 300MG TAB"};

    private static final class Line { String name, batch, expiry; int qty, bonus; double rate, mrp, gross, discPct, disc, st, ft, at, net; }

    private static double r2(double v) { return Math.round(v * 100) / 100.0; }

    private static List<Line> items(String layout, Random rnd) {
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Line l = new Line();
            l.name = NAMES[i];
            l.batch = "" + (char) ('A' + rnd.nextInt(26)) + (char) ('A' + rnd.nextInt(26)) + (1000 + rnd.nextInt(9000));
            l.expiry = String.format("%02d/%d", 1 + rnd.nextInt(12), 2027 + rnd.nextInt(3));
            l.qty = new int[]{1, 2, 3, 5, 6, 10, 12, 20, 24, 30, 50, 100}[rnd.nextInt(12)];
            l.bonus = rnd.nextInt(4) == 0 ? 1 + rnd.nextInt(5) : 0;
            l.rate = r2(40 + rnd.nextInt(90000) / 100.0);
            l.mrp = r2(l.rate / 0.85);
            l.gross = r2(l.qty * l.rate);
            boolean disc = layout.indexOf('D') >= 0 || layout.indexOf('%') >= 0;
            l.discPct = disc ? new double[]{0, 2, 5, 7.5, 10, 12}[rnd.nextInt(6)] : 0;
            l.disc = r2(l.gross * l.discPct / 100);
            double value = l.gross - l.disc;
            if (layout.indexOf('T') >= 0) l.st = r2(value * (rnd.nextInt(3) == 0 ? 0.18 : 0.01));
            if (layout.indexOf('U') >= 0) l.ft = r2(value * (rnd.nextBoolean() ? 0.04 : 0));
            if (layout.indexOf('A') >= 0) l.at = r2((value + l.st + l.ft) * 0.005);
            l.net = r2(value + l.st + l.ft + l.at);
            out.add(l);
        }
        return out;
    }

    private static String cell(char c, Line l, int i) {
        return switch (c) {
            case 'N' -> l.name; case 'S' -> String.valueOf(i + 1); case 'C' -> String.valueOf(140000 + 37 * i); case 'P' -> "1x10";
            case 'B' -> l.batch; case 'E' -> l.expiry.substring(0, 3) + l.expiry.substring(5);
            case 'M' -> m(l.mrp); case 'R' -> m(l.rate); case 'Q' -> String.valueOf(l.qty); case 'F' -> String.valueOf(l.bonus);
            case 'G' -> m(l.gross); case 'D' -> m(l.disc); case '%' -> m(l.discPct); case 'T' -> m(l.st); case 'U' -> m(l.ft);
            case 'A' -> m(l.at); default -> m(l.net);
        };
    }

    private static String m(double v) { return String.format(Locale.ROOT, "%,.2f", v); }

    /** The page as a text reader would give it. {@code headings}: 0 none, 1 above their columns, 2 one column off. */
    private static OcrPage page(String layout, List<Line> items, int headings, double bend, Random rnd) {
        OcrPage p = new OcrPage();
        p.width = 1400;
        p.height = 1000;
        double[] x = new double[layout.length() + 1];
        x[0] = 30;
        for (int c = 0; c < layout.length(); c++) x[c + 1] = x[c] + (layout.charAt(c) == 'N' ? 260 : 86);
        if (headings > 0) for (int c = 0; c < layout.length(); c++) {
            int at = headings == 2 && c > 0 ? c - 1 : c;
            put(p, HEAD.get(layout.charAt(c)), x[at] + 10, 200);
        }
        for (int i = 0; i < items.size(); i++) {
            double y = 240 + 26 * i;
            for (int c = 0; c < layout.length(); c++) {
                char k = layout.charAt(c);
                String t = cell(k, items.get(i), i);
                boolean left = "NBCPS".indexOf(k) >= 0;
                double cx = left ? x[c] : x[c + 1] - 16 - 9 * t.length();       // text to the left, numbers to the right
                put(p, t, cx + bend * i + rnd.nextInt(5) - 2, y + rnd.nextInt(3) - 1);
            }
        }
        put(p, "Total", 700, 240 + 26 * 12 + 14);
        put(p, m(items.stream().mapToDouble(l -> l.net).sum()), 1100, 240 + 26 * 12 + 14);
        return p;
    }

    private static void put(OcrPage p, String text, double x, double y) {
        for (String w : text.split(" ")) {
            p.words.add(new OcrPage.Word(w, x, y, 9 * w.length(), 16, (int) y));
            x += 9 * w.length() + 8;
        }
    }

    private static int right(String layout, int headings, double bend, boolean print) {
        Random rnd = new Random(layout.hashCode() * 31L + headings);
        List<Line> items = items(layout, rnd);
        OcrBillParser.Result r = OcrBillParser.parse(page(layout, items, headings, bend, rnd));
        int ok = 0;
        for (Line l : items) {
            OcrBillParser.Item it = r.items.stream().filter(i -> i.batch.equals(l.batch) && layout.indexOf('B') >= 0
                    || layout.indexOf('B') < 0 && i.name.startsWith(l.name.split(" ")[0])).findFirst().orElse(null);
            boolean good = it != null && it.qty != null && it.qty == l.qty && it.rate != null && Math.abs(it.rate - l.rate) < 0.011
                    && it.name.startsWith(l.name.split(" ")[0]) && it.expiry.equals(layout.indexOf('E') >= 0 ? l.expiry : "");
            if (good && layout.indexOf('F') >= 0) good = it.bonus != null && it.bonus == l.bonus;
            if (good) {
                double disc = it.discAmount != null ? it.discAmount : r2(l.gross * (it.discPct == null ? 0 : it.discPct) / 100);
                double tax = n(it.salesTax) + n(it.furtherTax) + n(it.advanceTax);
                good = Math.abs(disc - l.disc) < 0.02 && Math.abs(tax - l.st - l.ft - l.at) < 0.03 && Math.abs(n(it.amount) - l.net) < 0.05;
            }
            if (good) ok++;
            else if (print) System.out.println(layout + "/" + headings + " " + l.name + " q=" + l.qty + "+" + l.bonus + " r=" + l.rate + " d=" + l.disc
                    + " t=" + l.st + "," + l.ft + "," + l.at + " n=" + l.net + " → " + (it == null ? "not found" : it.name + " " + it.batch + " " + it.expiry
                    + " q=" + it.qty + "+" + it.bonus + " r=" + it.rate + " d=" + it.discAmount + "/" + it.discPct + " t=" + it.salesTax + "," + it.furtherTax + "," + it.advanceTax + " n=" + it.amount));
        }
        assertEquals(12, r.items.size(), layout + ": number of lines");
        return ok;
    }

    private static double n(Double v) { return v == null ? 0 : v; }

    @ParameterizedTest
    @ValueSource(strings = {
            "SNBEQRV", "SNPBEQFRGDV", "CNQBERGDTUAV", "QNBERG", "NBEMRQF%V", "SNPQFRG%V", "CNBEQFMRGDTV", "NQRGDV",
            "SNBEQRGTUAV", "QFNPBEMRG%AV", "NBERQGV", "SCNPBEMRQFG%TV", "BENQRGAV", "NRQG", "NEBQRG%TUAV", "NPQFR%V"})
    void anyLayout(String layout) {
        for (int headings = 0; headings <= 2; headings++) for (double bend : new double[]{0, 1.5, -1.5}) {
            assertEquals(12, right(layout, headings, bend, true), layout + ", headings " + headings + ", bend " + bend);
        }
    }

    @Test void columnNamesAreKnownEvenWhenMisspelt() {
        assertEquals(OcrBillParser.Col.EXPIRY, BillTable.heading("Exp1ry"));
        assertEquals(OcrBillParser.Col.TAX, BillTable.heading("Further"));
        assertNull(BillTable.heading("PANADOL"));
    }

    @Test void smudgedNumbersMonthsAndJoinedCells() {
        assertEquals(new BillTable.Num(1153.4, 0.1), BillTable.reads("1,1534").get(0));      // the point was lost
        assertEquals(new BillTable.Num(495.55, 0), BillTable.reads("495.5s").get(0));
        assertEquals(new BillTable.Num(731, 1), BillTable.reads("731as").get(0));            // only the rupees could be read
        assertTrue(BillTable.reads("500MG").isEmpty());
        assertEquals("07/2028", BillTable.month("JuL-28"));
        assertEquals("11/2028", BillTable.month("N0V-28"));
        assertEquals("09/2029", BillTable.month("5EP-29"));
        assertNull(BillTable.month("147129"));
        assertEquals(List.of("59,466", "14,866.50"), BillTable.unglue(new OcrBillParser.W("59,46614,866.50", 0, 0, 150, 16, 1))
                .stream().map(OcrBillParser.W::text).toList());
        assertEquals(List.of("025T76", "OCT-28"), BillTable.unglue(new OcrBillParser.W("025T76_OCT-28", 0, 0, 130, 16, 1))
                .stream().map(OcrBillParser.W::text).toList());
    }
}
