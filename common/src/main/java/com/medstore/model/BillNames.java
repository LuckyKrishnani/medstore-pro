package com.medstore.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares a medicine name printed on a distributor's bill with the medicines on record.
 *
 *  - "TAB", "TABS", "TABLET" are the same word; "500MG" and "500 MG" are the same strength.
 *  - Strength must agree: "PANADOL 500MG" never matches "PANADOL 650MG".
 *  - Form must agree: a capsule never matches a syrup (or a "120ml" name).
 *  - A different pack ("10'S" vs "20'S") lowers the score: a person picks, it is never automatic.
 *  - Catalogue remarks like "(1 box = 2 strips)(1 strip = 7 capsules)" give the pack (14), not strengths.
 *  - The rest of the name is compared by similarity (0 … 1).
 */
public final class BillNames {

    private BillNames() {}

    private static final Map<String, String> FORMS = Map.ofEntries(
        Map.entry("TAB", "TAB"), Map.entry("TABS", "TAB"), Map.entry("TABLET", "TAB"), Map.entry("TABLETS", "TAB"),
        Map.entry("TB", "TAB"), Map.entry("TBL", "TAB"),
        Map.entry("CAP", "CAP"), Map.entry("CAPS", "CAP"), Map.entry("CAPSULE", "CAP"), Map.entry("CAPSULES", "CAP"),
        Map.entry("SYP", "SYP"), Map.entry("SYR", "SYP"), Map.entry("SYRUP", "SYP"),
        Map.entry("SUSP", "SUSP"), Map.entry("SUSPENSION", "SUSP"), Map.entry("SUS", "SUSP"),
        Map.entry("INJ", "INJ"), Map.entry("INJECTION", "INJ"), Map.entry("INJS", "INJ"),
        Map.entry("DROP", "DROPS"), Map.entry("DROPS", "DROPS"), Map.entry("DRP", "DROPS"), Map.entry("DRPS", "DROPS"),
        Map.entry("CRM", "CREAM"), Map.entry("CREAM", "CREAM"),
        Map.entry("OINT", "OINT"), Map.entry("OINTMENT", "OINT"), Map.entry("ONT", "OINT"),
        Map.entry("SACHET", "SACHET"), Map.entry("SACHETS", "SACHET"), Map.entry("SACH", "SACHET"), Map.entry("SCH", "SACHET"),
        Map.entry("GEL", "GEL"), Map.entry("LOTION", "LOTION"), Map.entry("LOT", "LOTION"),
        Map.entry("INHALER", "INHALER"), Map.entry("INH", "INHALER"), Map.entry("SPRAY", "SPRAY"),
        Map.entry("SOLUTION", "SOL"), Map.entry("SOL", "SOL"), Map.entry("SOLN", "SOL"),
        Map.entry("ELIXIR", "ELIXIR"), Map.entry("VIAL", "INJ"), Map.entry("AMP", "INJ"), Map.entry("AMPOULE", "INJ"),
        Map.entry("SUPP", "SUPP"), Map.entry("SUPPOSITORY", "SUPP"), Map.entry("SUPPOSITORIES", "SUPP"));

    /** Words that say nothing about which medicine it is ("CUT" = loose strips on distributor bills). */
    private static final Set<String> NOISE = Set.of("THE", "NEW", "PLUS", "CUT", "BOX", "STRIP", "STRIPS", "PACK");

    private static final Set<String> SOLID = Set.of("TAB", "CAP", "SACHET", "SUPP");

    /** Pack descriptions in catalogue names: "(1 box = 2 strips)", "(1 strip = 7 capsules)". */
    private static final Pattern CONTAINS = Pattern.compile(
            "\\(\\s*1\\s*(BOX|STRIP|PACK|BOTTLE|TUBE|VIAL)\\s*=\\s*(\\d{1,4})\\s*([A-Z]+)\\s*\\)");

    private static final Pattern UNIT_GAP = Pattern.compile("(\\d)\\s+(MG|MCG|G|GM|ML|IU|%|KG)\\b");
    /** Pack counts: 10'S, 14S, 1X10, 2 X 10, 30 TAB(S) is not a pack. */
    private static final Pattern PACK_S = Pattern.compile("\\b(\\d{1,4})\\s*'?\\s*S\\b");
    /** 1X10, 2 X 10, 3x10's, 1X10S (the trailing 'S belongs to the pack). */
    private static final Pattern PACK_X = Pattern.compile("\\b(\\d{1,3})\\s*[X×*]\\s*(\\d{1,4})(?:\\s*'?\\s*S)?\\b");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");

    /** A name split into the parts the matcher compares. */
    public static final class Parsed {
        /** Words of the name (forms normalised, numbers and units removed). */
        public final List<String> words;
        /** The dosage form (TAB, CAP, SYP …) or null. */
        public final String form;
        /** Strength numbers, e.g. {"500"} or {"300", "12.5"}. */
        public final Set<String> strengths;
        /** Units per pack from the name ("14S" → 14, "2X10" → 20), 0 when not shown. */
        public final int pack;
        /** The normalised name as one string. */
        public final String key;
        /** Shows a volume in ml (a syrup, drops …) even when no form word is printed. */
        public final boolean liquid;

        Parsed(List<String> words, String form, Set<String> strengths, int pack, boolean liquid) {
            this.words = words; this.form = form; this.strengths = strengths; this.pack = pack; this.liquid = liquid;
            this.key = String.join(" ", words);
        }
    }

    /**
     * Takes "(1 box = 2 strips)(1 strip = 7 capsules)" out of a name and returns the units per pack it
     * describes (14 here), 0 when there is none. The name without them is left in {@code rest[0]}.
     */
    static int containedUnits(String upper, String[] rest) {
        Matcher m = CONTAINS.matcher(upper);
        int perBox = 0, perStrip = 0, other = 0;
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            out.append(upper, last, m.start()).append(' ');
            last = m.end();
            int n = Integer.parseInt(m.group(2));
            String outer = m.group(1), inner = m.group(3);
            if (outer.equals("BOX") && inner.startsWith("STRIP")) perBox = n;
            else if (outer.equals("STRIP")) perStrip = n;
            else other = n;
        }
        out.append(upper.substring(last));
        rest[0] = out.toString();
        if (perStrip > 0) return (perBox > 0 ? perBox : 1) * perStrip;
        return other > 0 ? other : perBox;
    }

    /** Upper-case, punctuation removed, forms and units written one way. */
    public static String normalise(String s) {
        if (s == null) return "";
        String t = s.toUpperCase(Locale.ROOT).replace('’', '\'');
        t = t.replaceAll("[^A-Z0-9.%'/×* ]", " ");
        t = UNIT_GAP.matcher(t).replaceAll("$1$2");
        t = t.replaceAll("(\\d)GM\\b", "$1G");
        StringBuilder sb = new StringBuilder();
        for (String w : t.trim().split("\\s+")) {
            if (w.isEmpty()) continue;
            String f = FORMS.get(w.replace(".", ""));
            if (sb.length() > 0) sb.append(' ');
            sb.append(f != null ? f : w);
        }
        return sb.toString();
    }

    public static Parsed parse(String name) {
        String[] rest = {""};
        int contained = containedUnits(name == null ? "" : name.toUpperCase(Locale.ROOT), rest);
        String n = unglue(normalise(rest[0]));
        int pack = contained;
        boolean liquid = Pattern.compile("\\d(ML|L)\\b").matcher(n).find();
        Matcher mx = PACK_X.matcher(n);
        if (mx.find()) {
            if (pack == 0) pack = Integer.parseInt(mx.group(1)) * Integer.parseInt(mx.group(2));
            n = n.substring(0, mx.start()) + " " + n.substring(mx.end());
        }
        Matcher ms = PACK_S.matcher(n);
        if (ms.find()) {
            if (pack == 0) pack = Integer.parseInt(ms.group(1));
            n = n.substring(0, ms.start()) + " " + n.substring(ms.end());
        }
        // "(1 Vial)", "(20gm)" style remarks in brackets: the numbers inside are not strengths unless a unit follows
        n = n.replaceAll("\\b1\\s+(INJ|BOTTLE|TUBE)\\b", "$1");
        Set<String> strengths = new LinkedHashSet<>();
        List<String> words = new ArrayList<>();
        String form = null;
        for (String w : n.split("[\\s/]+")) {
            if (w.isEmpty() || w.equals("'")) continue;
            if (Character.isDigit(w.charAt(0))) {
                Matcher num = NUMBER.matcher(w);
                if (num.find()) strengths.add(stripZeros(num.group()));
                continue;
            }
            if (FORMS.containsValue(w)) { if (form == null) form = w; continue; }
            if (NOISE.contains(w)) continue;
            if (w.matches("(MG|MCG|G|ML|IU|%|KG|NR\\d*|NO\\d*)")) continue;
            words.add(w.replace(".", "").replace("'", ""));
        }
        words.removeIf(String::isEmpty);
        return new Parsed(words, form, strengths, pack, liquid);
    }

    /** Units per pack written in a pack column: "10's", "1x10", "20 TAB", "100ML" (= 1). 0 = unknown. */
    public static int packUnits(String pack) {
        if (pack == null || pack.isBlank()) return 0;
        String n = normalise(pack);
        Matcher mx = PACK_X.matcher(n);
        if (mx.find()) return Integer.parseInt(mx.group(1)) * Integer.parseInt(mx.group(2));
        Matcher ms = PACK_S.matcher(n);
        if (ms.find()) return Integer.parseInt(ms.group(1));
        Matcher bare = Pattern.compile("^(\\d{1,4})(?:\\s*(TAB|CAP|SACHET|SUPP))?$").matcher(n.trim());
        if (bare.find()) return Integer.parseInt(bare.group(1));
        return 0;
    }

    /**
     * How alike a bill name is to a medicine on record, 0 … 1. Returns 0 when strength or pack
     * clearly disagree.
     *
     * @param billPack    units per pack from the bill's pack column (0 = not printed)
     * @param recordPack  the medicine's pack size on record (0 or 1 = not known)
     */
    public static double score(Parsed bill, int billPack, Parsed record, int recordPack) {
        if (!bill.strengths.isEmpty() && !record.strengths.isEmpty() && !bill.strengths.equals(record.strengths)) {
            return 0;
        }
        int bp = billPack > 0 ? billPack : bill.pack;
        int rp = record.pack > 0 ? record.pack : (recordPack > 1 ? recordPack : 0);
        if (bill.form != null && record.form != null && !bill.form.equals(record.form)) return 0;
        // a capsule is never a 120 ml syrup, even when the syrup's name has no form word
        if (solid(bill) && record.liquid && record.form == null) return 0;
        if (solid(record) && bill.liquid && bill.form == null) return 0;
        if (bill.words.isEmpty() || record.words.isEmpty()) return 0;

        boolean[] guessed = {false};
        double s = 0.55 * alike(bill.key, record.key) + 0.45 * wordOverlap(bill.words, record.words, guessed);
        // a different pack (a box of 10 strips vs one strip) is often the same medicine sold another way:
        // keep it as a candidate for a person to pick, never an automatic match
        if (bp > 0 && rp > 0 && bp != rp) s *= 0.7;
        // the first word is usually the brand: it must be close
        if (alike(bill.words.get(0), record.words.get(0)) < 0.5) s *= 0.6;
        // one side shows a strength the other does not: likely but not sure
        if (bill.strengths.isEmpty() != record.strengths.isEmpty()) s *= 0.9;
        // a letter had to be guessed (PANADQL, PANADOL): offered to a person, never an automatic match
        return Math.min(guessed[0] ? 0.85 : 1.0, s);
    }

    /** "NEXUM40MG" is NEXUM 40MG and "5OOMG" is 500MG: spaces lost and noughts read as the letter O. */
    static String unglue(String n) {
        Matcher m = NOUGHTS.matcher(n);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, m.group(1).replace('O', '0') + m.group(2));
        m.appendTail(sb);
        return GLUED.matcher(sb).replaceAll("$1 $2");
    }

    private static final Pattern NOUGHTS = Pattern.compile("\\b(\\d[\\dO]*O[\\dO]*)(MG|MCG|ML|G|IU)\\b");
    private static final Pattern GLUED = Pattern.compile("\\b([A-Z]{3,})(\\d+(?:\\.\\d+)?(?:MG|MCG|ML|G|IU|%))(?![A-Z0-9])");

    /** Letters and digits a camera confuses, written one way: CIPE5TA and CIPESTA, C1PRO and CIPRO. */
    private static String shape(String s) {
        return s.replace('0', 'O').replace('5', 'S').replace('8', 'B').replace('1', 'I').replace('L', 'I');
    }

    /** Letter pairs in common, or the share of letters that are right when only a few were misread. */
    private static double alike(String a, String b) {
        double d = dice(a, b);
        if (d == 1) return 1;
        String x = shape(a.replace(" ", "")), y = shape(b.replace(" ", ""));
        int longer = Math.max(x.length(), y.length());
        if (longer < 5 || Math.abs(x.length() - y.length()) > 2) return d;
        if (x.equals(y)) return Math.max(d, 0.97);
        return Math.max(d, 0.92 * (1 - (double) letterChanges(x, y) / longer));
    }

    /** Letters to change, add or drop to make one word the other. */
    static int letterChanges(String a, String b) {
        int[] prev = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1, prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            prev = cur;
        }
        return prev[b.length()];
    }

    private static boolean solid(Parsed p) {
        return p.form != null && SOLID.contains(p.form);
    }

    /**
     * Whether the company printed on the bill can be the medicine's company. Unknown on either side
     * counts as agreeing; clear disagreement lowers the match (see {@link #companyFactor}).
     */
    public static boolean companyAgrees(String billCompany, String recordCompany) {
        String a = company(billCompany), b = company(recordCompany);
        if (a.isEmpty() || b.isEmpty()) return true;
        if (a.equals(b) || a.startsWith(b) || b.startsWith(a)) return true;
        if (initials(recordCompany).equals(a) || initials(billCompany).equals(b)) return true;
        return dice(a, b) >= 0.6;
    }

    /** 1 when the companies agree (or one is unknown), 0.5 when they clearly differ. */
    public static double companyFactor(String billCompany, String recordCompany) {
        return companyAgrees(billCompany, recordCompany) ? 1.0 : 0.5;
    }

    private static final Set<String> COMPANY_NOISE = Set.of("PHARMA", "PHARMACEUTICAL", "PHARMACEUTICALS", "PHARMACEUTICS",
            "LTD", "LIMITED", "PVT", "PRIVATE", "LABORATORIES", "LABORATORY", "LABS", "LAB", "INTERNATIONAL", "INTL",
            "PAKISTAN", "PAK", "CO", "COMPANY", "CORPORATION", "CORP", "INC", "AND", "HEALTHCARE", "HEALTH", "CARE",
            "INDUSTRIES", "IND", "MEDICAL", "SCIENCES", "THE");

    static String company(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String w : s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").trim().split("\\s+")) {
            if (w.isEmpty() || COMPANY_NOISE.contains(w)) continue;
            sb.append(w);
        }
        return sb.toString();
    }

    private static String initials(String s) {
        if (s == null) return "";
        // "GlaxoSmithKline" counts as three words (G S K)
        String split = s.replaceAll("([a-z])([A-Z])", "$1 $2");
        StringBuilder sb = new StringBuilder();
        for (String w : split.toUpperCase(Locale.ROOT).replaceAll("[^A-Z ]", " ").trim().split("\\s+")) {
            if (!w.isEmpty() && !COMPANY_NOISE.contains(w)) sb.append(w.charAt(0));
        }
        return sb.toString();
    }

    /** Sørensen–Dice similarity of letter pairs. */
    public static double dice(String a, String b) {
        a = a.replace(" ", ""); b = b.replace(" ", "");
        if (a.isEmpty() || b.isEmpty()) return 0;
        if (a.equals(b)) return 1;
        if (a.length() < 2 || b.length() < 2) return 0;
        List<String> pa = pairs(a), pb = pairs(b);
        int hits = 0;
        List<String> rest = new ArrayList<>(pb);
        for (String p : pa) if (rest.remove(p)) hits++;
        return 2.0 * hits / (pa.size() + pb.size());
    }

    private static List<String> pairs(String s) {
        List<String> out = new ArrayList<>(s.length());
        for (int i = 0; i < s.length() - 1; i++) out.add(s.substring(i, i + 2));
        return out;
    }

    private static double wordOverlap(List<String> a, List<String> b, boolean[] guessed) {
        Set<String> sa = new HashSet<>(a), sb = new HashSet<>(b);
        double same = 0;
        for (String w : sa) {
            if (sb.contains(w)) { same++; continue; }
            double best = 0;
            for (String v : sb) {
                if (w.length() < 4 || v.length() < 4) continue;
                if (dice(w, v) >= 0.8) { best = 1; break; }
                String x = shape(w), y = shape(v);
                if (x.equals(y)) best = Math.max(best, 0.95);
                else if (Math.min(x.length(), y.length()) >= 5 && letterChanges(x, y) <= (Math.min(x.length(), y.length()) >= 8 ? 2 : 1)) {
                    best = Math.max(best, 0.8);
                }
            }
            if (best == 0.8) guessed[0] = true;
            same += best;
        }
        return same / Math.max(sa.size(), sb.size());
    }

    private static String stripZeros(String n) {
        if (!n.contains(".")) return n.replaceFirst("^0+(?=\\d)", "");
        n = n.replaceAll("0+$", "");
        return n.endsWith(".") ? n.substring(0, n.length() - 1) : n;
    }
}
