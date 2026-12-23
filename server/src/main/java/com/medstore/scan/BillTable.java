package com.medstore.scan;

import com.medstore.scan.OcrBillParser.Col;
import com.medstore.scan.OcrBillParser.Item;
import com.medstore.scan.OcrBillParser.Row;
import com.medstore.scan.OcrBillParser.W;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds out what each column of a bill is from the numbers themselves, so it does not matter how a
 * distributor lays the bill out, what the columns are called, or whether the headings could be read:
 * <ol>
 *   <li>words standing above each other on the item rows make a column;</li>
 *   <li>Qty × Rate = Gross must hold on (nearly) every row: the three columns for which it does are those;</li>
 *   <li>Gross − Discount + taxes = Net gives the discount (Rs or %), the taxes and the net the same way;</li>
 *   <li>bonus, MRP, batch and expiry follow from what their values look like and where they stand.</li>
 * </ol>
 * Column names, and the columns of the page before, only decide between equally good answers. A number
 * that was misread is worked out from the others where they leave only one answer, and marked unclear.
 */
final class BillTable {

    /** A printed number: at least {@code v}, and less than {@code v + slack} when its last digits were not readable. */
    record Num(double v, double slack) {}

    /** A column found on one page: what it is and where (fraction of the page width), for the next page. */
    record Found(Col role, double at) {}

    private static final class Tok {
        final W w;
        final List<Num> nums;
        final String expiry;
        Track track;
        Tok(W w) { this.w = w; expiry = month(w.text()); nums = expiry == null ? reads(w.text()) : List.of(); }
        /** A number, a date or a code; not a word, nor a strength ("500MG"). */
        boolean inColumn() {
            if (!nums.isEmpty() || expiry != null) return true;
            return digits(w.text()) >= 1 && w.text().replaceAll("[^A-Za-z0-9]", "").length() >= 2 && !STRENGTH.matcher(w.text()).find();
        }
    }

    private static final class Line {
        final Row row;
        final List<Tok> toks = new ArrayList<>();
        boolean numeric;
        Line(Row r) { row = r; }
        Tok at(Track t) { if (t == null) return null; for (Tok k : toks) if (k.track == t) return k; return null; }
    }

    private static final class Track {
        final Map<Line, Tok> toks = new LinkedHashMap<>();
        double cx() { return OcrBillParser.median(toks.values().stream().map(t -> t.w.cx()).toList()); }
        double far(Tok t, Line l) {
            Tok near = null;
            double best = Double.MAX_VALUE;
            for (Map.Entry<Line, Tok> e : toks.entrySet()) {
                double d = Math.abs(e.getKey().row.cy - l.row.cy);
                if (d < best) { best = d; near = e.getValue(); }
            }
            if (near == null) return Double.MAX_VALUE;
            return Math.min(Math.abs(near.w.cx() - t.w.cx()), Math.min(Math.abs(near.w.x() - t.w.x()), Math.abs(near.w.right() - t.w.right())));
        }
        List<Num> nums(Line l) { Tok t = toks.get(l); return t == null ? List.of() : t.nums; }
    }

    private final List<Line> lines = new ArrayList<>();
    private final List<Line> numeric = new ArrayList<>();
    private final List<Track> tracks = new ArrayList<>();
    private final double h, width;
    private final List<W> headings = new ArrayList<>();
    private final List<Found> before;

    private Track qty, rate, gross, net, bonus, totalQty, mrp, batch, expiry;
    private final List<Track> discs = new ArrayList<>();       // one in rupees, or one or two in %
    private boolean discPct;
    private final Map<Track, Col> taxes = new LinkedHashMap<>();
    /** Tax ÷ value after discount, when it is the same on nearly every row. */
    private final Map<Track, Double> fixed = new HashMap<>();

    final List<Item> items = new ArrayList<>();
    final List<Found> found = new ArrayList<>();
    /** Index of the first row after the items. */
    int after;

    private BillTable(List<Row> rows, double h, double width, List<Found> before) {
        this.h = h;
        this.width = width;
        this.before = before == null ? List.of() : before;
        for (Row r : joined(rows, h)) {
            Line l = new Line(r);
            for (W w : r.words) for (W p : unglue(w)) l.toks.add(new Tok(p));
            lines.add(l);
            l.numeric = l.toks.stream().filter(t -> !t.nums.isEmpty()).count() >= 3;
            if (l.numeric) numeric.add(l);
            for (W w : r.words) if (heading(w.text()) != null) headings.add(w);
        }
    }

    /**
     * Receipts print an item on two rows — quantity and name, then the numbers under them: those two rows as
     * one, when most items of the page are printed so.
     */
    private static List<Row> joined(List<Row> rows, double h) {
        Map<Integer, Integer> pairs = new HashMap<>();
        int whole = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row a = rows.get(i);
            boolean words = letters(a.text()) >= 4;
            if (words && amounts(a) >= 2) whole++;
            if (i + 1 >= rows.size() || !words || amounts(a) > 0) continue;
            int next = i + 1;                              // a stray number between the two (the bill beside it)
            if (next + 1 < rows.size() && amounts(rows.get(next)) == 0 && letters(rows.get(next).text()) == 0) next++;
            Row b = rows.get(next);
            if ((amounts(b) >= 2 && letters(b.text()) < 4 || amounts(b) >= 3 && letters(b.text()) < 10) && b.cy - a.cy < 1.8 * h) pairs.put(i, next);
        }
        if (pairs.size() < 3 || pairs.size() <= whole) return rows;
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Row a = rows.get(i);
            if (!pairs.containsKey(i)) { out.add(a); continue; }
            Row both = new Row();
            for (W w : a.words) both.add(w);
            i = pairs.get(i);
            for (W w : rows.get(i).words) both.add(w);
            both.words.sort(Comparator.comparingDouble(W::x));
            out.add(both);
        }
        return out;
    }

    private static int amounts(Row r) {
        return (int) r.words.stream().filter(w -> w.text().matches("[^A-Za-z0-9]*[\\d,]+\\.\\d{1,2}%?")).count();
    }

    /** The bill lines of these rows, or null when no columns could be proven by the numbers. */
    static BillTable read(List<Row> rows, double h, double width, List<Found> before) {
        BillTable t = new BillTable(rows, h, width, before);
        if (t.numeric.isEmpty()) return null;
        t.findTracks();
        if (!t.findPrices()) return null;
        t.adopt();
        t.findNet();
        t.adopt();
        t.findFixedTaxes();
        t.findOthers();
        t.adopt();
        t.readItems();
        t.remember();
        return t.items.isEmpty() ? null : t;
    }

    // ── columns ──────────────────────────────────────────────────────────────

    private void findTracks() {
        Line seed = numeric.get(0);
        long best = -1;
        for (Line l : numeric) {
            long n = l.toks.stream().filter(t -> !t.nums.isEmpty() || t.expiry != null).count();
            if (n > best) { best = n; seed = l; }
        }
        List<Line> order = new ArrayList<>(numeric);
        final double at = seed.row.cy;
        order.sort(Comparator.comparingDouble(l -> Math.abs(l.row.cy - at)));
        for (Line l : order) {
            record Pair(Tok t, Track k, double d) {}
            List<Pair> pairs = new ArrayList<>();
            for (Tok t : l.toks) {
                if (!t.inColumn()) continue;
                for (Track k : tracks) { double d = k.far(t, l); if (d < 1.4 * h) pairs.add(new Pair(t, k, d)); }
            }
            pairs.sort(Comparator.comparingDouble((Pair p) -> p.d + (p.t.nums.isEmpty() && p.t.expiry == null ? 2 * h : 0)));
            for (Pair p : pairs) if (p.t.track == null && !p.k.toks.containsKey(l)) { p.t.track = p.k; p.k.toks.put(l, p.t); }
            for (Tok t : l.toks) {
                if (t.track != null || !t.inColumn()) continue;
                Track k = new Track();
                k.toks.put(l, t);
                t.track = k;
                tracks.add(k);
            }
        }
        // the same column found twice (a gap where the photo bends): one column
        for (int i = 0; i < tracks.size(); i++) for (int j = tracks.size() - 1; j > i; j--) {
            Track a = tracks.get(i), b = tracks.get(j);
            if (b.toks.keySet().stream().anyMatch(a.toks::containsKey)) continue;
            Map.Entry<Line, Tok> e = b.toks.entrySet().iterator().next();
            if (a.far(e.getValue(), e.getKey()) > 2 * h) continue;
            a.toks.putAll(b.toks);
            for (Tok t : b.toks.values()) t.track = a;
            tracks.remove(j);
        }
        tracks.sort(Comparator.comparingDouble(Track::cx));
    }

    private Set<Track> roles() {
        Set<Track> r = new LinkedHashSet<>(Arrays.asList(qty, rate, gross, net, bonus, totalQty, mrp, batch, expiry));
        r.addAll(discs);
        r.addAll(taxes.keySet());
        r.remove(null);
        return r;
    }

    /** Words of a known column that had been counted to a stray one (a word printed off its column). */
    private void adopt() {
        Set<Track> roles = roles();
        for (Track k : roles) for (Line l : numeric) {
            if (k.toks.containsKey(l)) continue;
            Tok best = null;
            double d = 1.5 * h;
            for (Tok t : l.toks) {
                if (!t.inColumn() || roles.contains(t.track) || k != batch && t.nums.isEmpty() && t.expiry == null) continue;
                double x = k.far(t, l);
                if (x < d) { d = x; best = t; }
            }
            if (best == null) continue;
            if (best.track != null) best.track.toks.remove(l);
            best.track = k;
            k.toks.put(l, best);
        }
        tracks.removeIf(t -> t.toks.isEmpty());
    }

    /** How well the headings (or the page before) agree that this column is that. */
    private double named(Track t, Col... roles) {
        double cx = t.cx(), score = 0;
        List<Col> want = List.of(roles);
        for (W w : headings) if (want.contains(heading(w.text())) && Math.abs(w.cx() - cx) < 2.2 * h) score = Math.max(score, 0.3);
        for (Found f : before) if (want.contains(f.role()) && Math.abs(f.at() * width - cx) < 2.5 * h) score = Math.max(score, 0.6);
        return score;
    }

    private boolean findPrices() {
        double best = 0;
        List<Track> able = tracks.stream().filter(t -> t.toks.values().stream().anyMatch(k -> !k.nums.isEmpty())).toList();
        for (Track q : able) {
            if (q.toks.values().stream().noneMatch(t -> count(t) != null && count(t) > 0)) continue;
            for (Track r : able) {
                if (r == q) continue;
                double prior = named(q, Col.QTY) + named(r, Col.RATE);
                for (Track g : able) {
                    if (g == q || g == r) continue;
                    double s = 0;
                    for (Line l : numeric) s += product(count(q.toks.get(l)), r.nums(l), g.nums(l), 0);
                    if (s < 0.9) continue;
                    s += prior + named(g, Col.GROSS, Col.AMOUNT) + (g.cx() > q.cx() && g.cx() > r.cx() ? 0.35 : 0);
                    if (s > best + 1e-9) { best = s; qty = q; rate = r; gross = g; discs.clear(); discPct = false; }
                }
            }
        }
        // no gross column: Qty × Rate less a discount % is the amount
        double plain = best;
        for (Track q : able) for (Track r : able) {
            if (r == q || q.toks.values().stream().noneMatch(t -> count(t) != null && count(t) > 0)) continue;
            for (Track p : able) {
                if (p == q || p == r || !percents(p)) continue;
                for (Track g : able) {
                    if (g == q || g == r || g == p) continue;
                    double s = 0, more = 0;
                    for (Line l : numeric) {
                        Integer n = count(q.toks.get(l));
                        double m = 0;
                        for (Num d : p.nums(l)) {
                            if (d.v <= 0 || d.v > 60) continue;
                            double k = product(n, r.nums(l), g.nums(l), d.v);
                            if (k > m) m = k;
                        }
                        double none = product(n, r.nums(l), g.nums(l), 0);
                        if (m > none) more += m;
                        s += Math.max(m, none);
                    }
                    if (more < 0.9) continue;
                    s += named(q, Col.QTY) + named(r, Col.RATE) + named(p, Col.DISC, Col.DISC_PCT) + named(g, Col.AMOUNT, Col.NET)
                            + (g.cx() > q.cx() && g.cx() > r.cx() ? 0.35 : 0);
                    if (s > best + 1e-9 && s >= plain + 1) {
                        best = s; qty = q; rate = r; gross = null; net = g; discs.clear(); discs.add(p); discPct = true;
                    }
                }
            }
        }
        // one row that happens to multiply out proves nothing without a heading beside it
        return best >= 1.25;
    }

    private static boolean percents(Track p) {
        return p.toks.values().stream().filter(t -> t.nums.stream().anyMatch(n -> n.v >= 0 && n.v <= 60)).count() * 10 >= p.toks.size() * 7L;
    }

    /** 1 when qty × one of the prices (less the discount) is one of the amounts; 0.4 for a qty of 1, where any two equal numbers fit. */
    private static double product(Integer q, List<Num> rates, List<Num> amounts, double discount) {
        if (q == null || q <= 0) return 0;
        double k = q * (1 - discount / 100);
        for (Num r : rates) for (Num a : amounts) {
            if (r.v < 1 || a.v < 1) continue;
            if (meets(k * r.v, k * (r.v + r.slack), a)) return q == 1 && discount == 0 ? 0.4 : 1;
        }
        return 0;
    }

    /** The second number is the first one with its leading digit(s) not read. */
    private static boolean endsAlike(double whole, double part) {
        String a = String.valueOf((long) whole), b = String.valueOf((long) part);
        return b.length() >= 2 && a.length() > b.length() && a.endsWith(b);
    }

    private static boolean meets(double lo, double hi, Num a) {
        double tol = Math.max(0.05, Math.min(1.0, 0.0012 * a.v));
        return lo - tol <= a.v + a.slack && hi + tol >= a.v;
    }

    /** Gross − Discount + taxes = Net: the columns right of the prices for which that holds on the most rows. */
    private void findNet() {
        if (net != null) return;
        List<Track> rest = new ArrayList<>();
        for (Track t : tracks) {
            if (t == qty || t == rate || t == gross || t.cx() < gross.cx() - h) continue;
            if (t.toks.values().stream().anyMatch(k -> k.nums.stream().anyMatch(n -> n.v > 0))) rest.add(t);
        }
        double best = 0;
        List<Track> bestDisc = List.of(), bestTax = List.of();
        for (Track n : rest) {
            List<Track> parts = rest.stream().filter(t -> t != n && t.cx() < n.cx() + h).limit(8).toList();
            List<List<Track>> discounts = new ArrayList<>();
            discounts.add(List.of());
            for (Track d : parts) discounts.add(List.of(d));
            for (Track a : parts) for (Track b : parts) if (a.cx() < b.cx() && percents(a) && percents(b)) discounts.add(List.of(a, b));
            for (List<Track> d : discounts) for (int pct = d.size() == 2 ? 1 : 0; pct < (d.isEmpty() ? 1 : 2); pct++) {
                if (pct == 1 && !percents(d.get(0))) continue;
                List<Track> can = parts.stream().filter(t -> !d.contains(t)).toList();
                for (int mask = 0; mask < 1 << can.size(); mask++) {
                    if (Integer.bitCount(mask) > 4) continue;
                    List<Track> tax = new ArrayList<>();
                    for (int i = 0; i < can.size(); i++) if ((mask >> i & 1) == 1) tax.add(can.get(i));
                    double s = named(n, Col.NET, Col.AMOUNT) - 0.3 * (tax.size() + d.size());
                    for (Track x : d) s += named(x, Col.DISC, Col.DISC_PCT);
                    for (Track x : tax) s += named(x, Col.TAX);
                    for (Line l : numeric) s += netAgrees(l, n, d, pct == 1, tax);
                    if (s > best + 1e-9) { best = s; net = n; bestDisc = d; bestTax = tax; discPct = pct == 1; }
                }
            }
        }
        if (net == null || best < 0.35 * numeric.size() && best < 1) { net = null; return; }
        discs.addAll(bestDisc);
        for (Track t : bestTax) taxes.put(t, Col.TAX);
    }

    private double netAgrees(Line l, Track n, List<Track> d, boolean pct, List<Track> tax) {
        List<Num> grossRead = gross(l);
        for (Num g : grossRead) {
            if (g.v < 1) continue;
            double lo = g.v, hi = g.v + g.slack;
            for (Track x : d) {
                Num v = value(x.nums(l), pct ? 60 : 0.9 * g.v);
                if (pct) { lo -= g.v * v.v / 100; hi -= g.v * v.v / 100; } else { lo -= v.v + v.slack; hi -= v.v; }
            }
            for (Track x : tax) { Num v = value(x.nums(l), 0.3 * g.v); lo += v.v; hi += v.v + v.slack; }
            for (Num a : n.nums(l)) {
                // the part taken off or added must show: with nothing of it on the row, agreeing says little about it
                if (a.v >= 1 && meets(lo, hi, a)) return 1;
            }
        }
        return 0;
    }

    /** The gross of a row: qty × rate where those agree with the printed one, else as printed. */
    private List<Num> gross(Line l) {
        Integer q = count(l.at(qty));
        if (q != null && q > 0) for (Num r : rate.nums(l)) for (Num g : gross == null ? List.<Num>of() : gross.nums(l)) {
            if (r.v >= 1 && meets(q * r.v, q * (r.v + r.slack), g)) return List.of(g.slack == 0 || r.slack > 0 ? g : new Num(q * r.v, 0));
        }
        return gross == null ? List.of() : gross.nums(l);
    }

    /** The most plausible value not above a limit: the plainest reading (0 when nothing is printed). */
    private static Num value(List<Num> read, double most) {
        for (Num n : read) if (n.v <= most) return n;
        return new Num(0, 0);
    }

    /**
     * A tax that is the same percent on nearly every row (advance tax 0.5 %): its lost paisas can be worked out.
     * Advance tax is charged on the value with the other taxes.
     */
    private void findFixedTaxes() {
        for (Track t : taxes.keySet()) {
            List<Double> pct = new ArrayList<>();
            for (Line l : numeric) {
                List<Num> g = gross(l);
                if (g.isEmpty() || t.nums(l).isEmpty() || !consistent(l)) continue;
                double base = g.get(0).v - discount(l, g.get(0).v).v;
                for (Track o : taxes.keySet()) if (o.cx() < t.cx()) base += value(o.nums(l), 0.3 * g.get(0).v).v;
                Num v = t.nums(l).get(0);
                if (base > 0 && v.v > 0) pct.add((v.v + v.slack / 2) / base * 100);
            }
            if (pct.isEmpty()) { taxes.put(t, taxKind(t, 0)); continue; }
            double mid = OcrBillParser.median(pct), round = Math.round(mid * 10) / 10.0;
            if (round > 0 && Math.abs(mid - round) < 0.12 * round && pct.size() >= 3
                    && pct.stream().filter(p -> Math.abs(p - round) < 0.15 * round + 0.02).count() * 10 >= pct.size() * 7L) fixed.put(t, round);
            taxes.put(t, taxKind(t, mid));
        }
    }

    private boolean consistent(Line l) { return product(count(l.at(qty)), rate.nums(l), gross == null ? List.of() : gross.nums(l), 0) > 0; }

    /** Which tax a column is: by its heading, else by its size (advance 0.1–1 or 2.5 %, further 3–4 %, else sales tax). */
    private Col taxKind(Track t, double pct) {
        if (pct > 0.4 && pct < 0.6) return Col.ADVANCE_TAX;            // nothing else is 0.5 %, whatever stands above it
        double cx = t.cx();
        for (W w : headings) {
            if (Math.abs(w.cx() - cx) > 2.2 * h) continue;
            String s = w.text().toLowerCase(Locale.ROOT);
            if (s.startsWith("furth") || s.startsWith("add") || s.startsWith("extra")) return Col.FURTHER_TAX;
            if ((s.startsWith("adv") || s.startsWith("wht") || s.startsWith("236") || s.startsWith("withh")) && pct < 3) return Col.ADVANCE_TAX;
            if (s.startsWith("sales") || s.startsWith("gst") || s.startsWith("s.tax")) return Col.TAX;
        }
        if (pct > 0 && pct <= 0.75 || Math.abs(pct - 2.5) < 0.15) return Col.ADVANCE_TAX;
        if (pct > 2.8 && pct < 4.2) return Col.FURTHER_TAX;
        return Col.TAX;
    }

    private void findOthers() {
        Set<Track> used = new HashSet<>(Arrays.asList(qty, rate, gross, net));
        used.addAll(discs);
        used.addAll(taxes.keySet());
        // expiry
        int most = 0;
        for (Track t : tracks) {
            int n = (int) t.toks.values().stream().filter(k -> k.expiry != null).count();
            if (n > most) { most = n; expiry = t; }
        }
        if (most * 4 < numeric.size()) expiry = null;
        if (expiry != null) used.add(expiry);
        // MRP: a price above the trade price on nearly every row (TP is about 85 % of it)
        for (Track t : tracks) {
            if (used.contains(t)) continue;
            int both = 0, fits = 0;
            for (Line l : numeric) {
                Num r = rate.nums(l).isEmpty() ? null : rate.nums(l).get(0), m = t.nums(l).isEmpty() ? null : t.nums(l).get(0);
                if (r == null || m == null || r.v < 1 || m.v < 1) continue;
                both++;
                double k = r.v / m.v;
                if (named(t, Col.MRP) > 0 ? k > 0.5 && k < 1 : k > 0.8 && k < 0.9) fits++;
            }
            if (both > 0 && fits * 10 >= both * 7 && (both >= 2 || named(t, Col.MRP) > 0)) { mrp = t; used.add(t); break; }
        }
        // bonus: small whole numbers in the column beside the quantity; a total beside it proves it
        int q = tracks.indexOf(qty);
        for (int i : new int[]{q + 1, q - 1}) {
            if (i < 0 || i >= tracks.size() || bonus != null) continue;
            Track t = tracks.get(i);
            if (used.contains(t) || !counts(t)) continue;
            Track sum = null;
            for (Track s : tracks) {
                if (s == t || used.contains(s) || !counts(s)) continue;
                int ok = 0, all = 0;
                for (Line l : numeric) {
                    Integer a = count(l.at(qty)), b = count(l.at(t)), c = count(l.at(s));
                    if (a == null || c == null) continue;
                    all++;
                    if (a + (b == null ? 0 : b) == c) ok++;
                }
                if (all >= 2 && ok * 10 >= all * 7) { sum = s; break; }
            }
            boolean allZero = t.toks.values().stream().allMatch(k -> count(k) != null && count(k) == 0);
            if (named(t, Col.BONUS) > 0 || sum != null || allZero || i == q + 1 && t.toks.size() * 2 >= numeric.size()) {
                bonus = t;
                used.add(t);
                if (sum != null) { totalQty = sum; used.add(sum); }
            }
        }
        // batch: codes, by their look, their heading, or standing right before the expiry
        double best = 0;
        for (Track t : tracks) {
            if (used.contains(t)) continue;
            int codes = 0, letters = 0;
            for (Tok k : t.toks.values()) {
                String s = k.w.text().replaceAll("[^A-Za-z0-9]", "");
                if (s.length() < 3 || digits(s) < 2 || STRENGTH.matcher(s).find()) continue;
                codes++;
                if (s.length() > digits(s)) letters++;
            }
            if (codes < Math.max(1, 0.4 * Math.min(t.toks.size(), numeric.size()))) continue;
            double s = (codes + letters) / (2.0 * numeric.size()) + 2 * named(t, Col.BATCH, Col.BATCH_EXP);
            int i = tracks.indexOf(t), e = expiry == null ? -9 : tracks.indexOf(expiry);
            boolean beside = expiry != null && (i == e - 1 || i == e + 1);
            if (beside) s += 0.8;
            else if (nameRightOf(t)) s -= 1.5;                             // the item code before the name
            if (s > best && s > 0.35) { best = s; batch = t; }
        }
    }

    private boolean counts(Track t) {
        return t.toks.values().stream().filter(k -> { Integer c = count(k); return c != null && c < 5000; }).count() * 10 >= t.toks.size() * 7L;
    }

    /** Most rows have their longest words right of this column: it is a code or serial before the name. */
    private boolean nameRightOf(Track t) {
        int right = 0, all = 0;
        for (Map.Entry<Line, Tok> e : t.toks.entrySet()) {
            int l = 0, r = 0;
            for (Tok k : e.getKey().toks) {
                int n = k.expiry != null ? 0 : letters(k.w.text());
                if (n < 3) continue;
                if (k.w.cx() > e.getValue().w.cx()) r += n; else l += n;
            }
            if (l + r == 0) continue;
            all++;
            if (r > l) right++;
        }
        return all > 0 && right * 2 > all;
    }

    // ── items ────────────────────────────────────────────────────────────────

    private static final Pattern COMPANY_ROW = Pattern.compile("(?i)\\b(pvt|ltd|limited|pharma\\w*|laborator\\w*|company|division|group|manufactur\\w*)\\b");

    private void readItems() {
        Set<Track> roles = roles();
        int code = codeLength();
        Item last = null;
        Line lastLine = null;
        List<W> waiting = List.of();
        Line waitingAt = null;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            String text = l.row.text();
            boolean totals = OcrBillParser.isTotalsRow(text);
            Item it = l.numeric ? item(l) : null;
            if (it != null && totals && !"high".equals(it.confidence)) it = null;
            List<W> name = name(l, roles, code, it);
            if (it != null) {
                if (letters(join(name)) < 3 && waitingAt != null && l.row.cy - waitingAt.row.cy < 3 * h) { it.cover(waitingAt.row); name = waiting; }
                if (letters(join(name)) < 3) continue;
                it.name = letterLike(OcrBillParser.cleanName(name));
                if (it.name.length() < 3) continue;
                finish(it);
                it.cover(l.row);
                items.add(it);
                last = it;
                lastLine = l;
                after = i + 1;
                waitingAt = null;
                continue;
            }
            if (totals) { if (last != null) lastLine = null; waitingAt = null; continue; }
            // expiry (or batch) printed on the row below its item
            if (last != null && lastLine != null && l.row.cy - lastLine.row.cy < 2 * h && l.toks.size() <= 2 && letters(text) < 3) {
                for (Tok t : l.toks) if (t.expiry != null && last.expiry.isEmpty()) {
                    last.expiry = t.expiry;
                    last.unclear.remove("expiry");
                    last.cover(l.row);
                    after = i + 1;
                }
                continue;
            }
            if (l.numeric || name.isEmpty()) continue;
            if (letters(join(name)) >= 3) { waiting = name; waitingAt = l; }
            // the rest of a long name
            if (last != null && lastLine != null && l.row.cy - lastLine.row.cy < 1.6 * h && l.toks.size() <= 3
                    && !COMPANY_ROW.matcher(text).find() && l.row.words.get(0).x() < last.x1 + 0.5 * (nameEnd(roles) - last.x1)
                    && l.row.words.get(l.row.words.size() - 1).right() < nameEnd(roles) + h) {
                last.name = (last.name + " " + letterLike(OcrBillParser.cleanName(name))).trim();
                last.cover(l.row);
                waitingAt = null;
                after = i + 1;
            }
        }
    }

    private double nameEnd(Set<Track> roles) {
        return roles.stream().filter(t -> !nameRightOf(t)).mapToDouble(t -> t.toks.values().stream().mapToDouble(k -> k.w.x()).min().orElse(width)).min().orElse(width);
    }

    /** The words of the row that are its name: the stretch between the known columns with the most letters. */
    private List<W> name(Line l, Set<Track> roles, int code, Item it) {
        List<W> best = List.of(), cur = new ArrayList<>();
        for (int i = 0; i <= l.toks.size(); i++) {
            Tok t = i < l.toks.size() ? l.toks.get(i) : null;
            boolean end = t == null || t.expiry != null || t.w.text().matches("[^A-Za-z0-9]*\\d+[.,]\\d\\d%?") || t.track != null && roles.contains(t.track) && !STRENGTH.matcher(t.w.text()).find();
            if (!end) { cur.add(t.w); continue; }
            if (letters(join(cur)) > letters(join(best))) best = cur;
            cur = new ArrayList<>();
        }
        List<W> out = new ArrayList<>(best);
        // the serial and the item code before the name
        for (int k = 0; k < 3 && out.size() > 1; k++) {
            String s = out.get(0).text().replaceAll("[^A-Za-z0-9]", "");
            boolean serial = s.length() <= 3 && !s.isEmpty() && digits(s) == s.length();
            boolean isCode = s.length() >= 4 && digits(s) >= 2 && !STRENGTH.matcher(s).find() && startsRows(out.get(0), l)
                    && (digits(s) * 2 > s.length() || s.length() <= 6) && letters(join(out.subList(1, out.size()))) >= 3;
            if (code > 0 && s.length() > code + 2 && letters(s.substring(code)) >= 3) isCode = false;
            if (!serial && !isCode) break;
            if (isCode && it != null) it.itemCode = s;
            out.remove(0);
        }
        while (out.size() > 1 && letters(out.get(0).text()) == 0 && !STRENGTH.matcher(out.get(0).text()).find()) out.remove(0);
        // the code printed right against the name: 148114FEXET
        if (code > 0 && !out.isEmpty()) {
            String s = out.get(0).text();
            if (s.length() > code + 2 && digits(s.substring(0, code)) >= code / 2.0 && letters(s.substring(code)) >= 3) {
                if (it != null) it.itemCode = s.substring(0, code);
                W w = out.get(0);
                double c = w.w() / s.length();
                out.set(0, new W(s.substring(code), w.x() + code * c, w.y(), w.w() - code * c, w.h(), w.line()));
            }
        }
        return out;
    }

    /** The word stands in a column that nearly every item row begins with. */
    private boolean startsRows(W w, Line l) {
        for (Tok t : l.toks) if (t.w == w) {
            if (t.track == null) return false;
            long codes = t.track.toks.values().stream().filter(k -> digits(k.w.text()) >= 2).count();
            return t.track.toks.size() >= 2 && codes * 2 >= t.track.toks.size() && t.track.toks.size() * 2 >= rows() && nameRightOf(t.track);
        }
        return false;
    }

    private int rows() { return (int) numeric.stream().filter(l -> l.at(qty) != null && l.at(rate) != null).count(); }

    /** Digits of the item code most rows begin with (6 for "147129 TREVIA"), 0 when they do not. */
    private int codeLength() {
        Map<Integer, Integer> n = new HashMap<>();
        int all = 0;
        Pattern p = Pattern.compile("^(\\d{4,8})(?=$|[A-Za-z]{3})");
        for (Line l : numeric) {
            if (l.toks.isEmpty() || l.at(qty) == null) continue;
            all++;
            Matcher m = p.matcher(l.toks.get(0).w.text());
            if (m.find()) n.merge(m.group(1).length(), 1, Integer::sum);
        }
        for (Map.Entry<Integer, Integer> e : n.entrySet()) if (e.getValue() >= 3 && e.getValue() * 2 >= all) return e.getKey();
        return 0;
    }

    private Num discount(Line l, double g) {
        double sum = 0, slack = 0;
        for (Track d : discs) {
            Num v = value(d.nums(l), discPct ? 60 : 0.9 * g);
            sum += discPct ? g * v.v / 100 : v.v;
            if (!discPct) slack += v.slack;
        }
        return new Num(sum, slack);
    }

    /** The discount in rupees, in the reading that leads to the printed net ("510": 510, 51.0 or 5.10). */
    private Num discount(Line l, double g, Fit f, List<Num> ns) {
        if (discPct || discs.size() != 1) return discount(l, g);
        for (Num d : discs.get(0).nums(l)) {
            if (d.v <= 0 || d.v > 0.9 * g) continue;
            f.tax.clear();
            taxes(f, l, g - d.v);
            double sum = g - d.v + f.tax.values().stream().mapToDouble(x -> x).sum();
            for (Num n : ns) if (meets(sum - d.slack, sum, n)) return d;
        }
        return discount(l, g);
    }

    /** The numbers of one row, checked against each other; null when the row is not an item. */
    private Item item(Line l) {
        Tok qt = l.at(qty), rt = l.at(rate), gt = l.at(gross), nt = l.at(net);
        int have = (qt != null && count(qt) != null ? 1 : 0) + (rt != null && !rt.nums.isEmpty() ? 1 : 0)
                + (gt != null && !gt.nums.isEmpty() ? 1 : 0) + (nt != null && !nt.nums.isEmpty() ? 1 : 0);
        if (have < 2 || qt == null && rt == null) return null;
        Item it = new Item();
        List<Integer> qs = new ArrayList<>();
        Integer read = count(qt);
        if (read != null && read > 0) qs.add(read);
        else if (qt != null) {                               // quantity and batch printed as one word: "3025T76"
            Matcher m = Pattern.compile("^\\D?(\\d{1,3})").matcher(qt.w.text());
            if (m.find()) for (int k = 1; k <= m.group(1).length(); k++) qs.add(Integer.parseInt(m.group(1).substring(0, k)));
            qs.removeIf(x -> x <= 0);
        }
        List<Num> rs = rate.nums(l).stream().filter(n -> n.v >= 1).toList();
        List<Num> gs = gross == null ? List.of() : gross.nums(l).stream().filter(n -> n.v >= 1).toList();
        List<Num> ns = net == null ? List.of() : net.nums(l).stream().filter(n -> n.v >= 1).toList();

        Fit best = null;
        for (int q : qs.isEmpty() ? List.of(0) : qs) {
            for (Num r : rs) for (Num g : gs) best = better(best, fit(l, q, r, g, ns));
            for (Num r : rs) if (q > 0) best = better(best, fit(l, q, r, null, ns));
            for (Num r : rs) for (Num g : gs) best = better(best, fit(l, 0, r, g, ns));
            if (gross == null) for (Num r : rs) for (Num n : ns) {        // the quantity misread or not read: from the net
                double k = 1;
                for (Track d : discs) k -= value(d.nums(l), 60).v / 100;
                double x = n.v / (r.v * k);
                if (r.slack > 0 || n.slack > 0 || x < 0.99 || x > 5000 || Math.abs(x - Math.round(x)) > 0.004) continue;
                Fit f = fit(l, (int) Math.round(x), r, null, ns);
                if (f != null && (int) Math.round(x) != q) { f.qtyWorkedOut = true; f.score -= 0.5; }
                best = better(best, f);
            }
            for (Num g : gs) best = better(best, fit(l, q, null, g, ns));
            if (q > 0) best = better(best, fit(l, q, null, null, ns));
        }
        if (best == null || best.q <= 0) return null;
        it.qty = (double) best.q;
        it.rate = r2(best.r);
        it.gross = r2(best.q * it.rate);
        it.confidence = best.proofs >= 2 || best.proofs == 1 && best.sure ? "high" : best.proofs == 1 ? "medium" : "low";
        if (!best.sure || best.rough) it.unclear.add("tradePrice");
        if (best.qtyWorkedOut) it.unclear.add("qty");
        if (discPct) {
            double p = 0;
            for (Track d : discs) p += value(d.nums(l), 60).v;
            it.discPct = best.discWorkedOut ? r2(best.disc / Math.max(1, it.gross) * 100) : p;
        } else {
            it.discPct = 0.0;
            if (best.disc > 0.004) it.discAmount = r2(best.disc);
        }
        if (best.discWorkedOut || best.discRough) it.unclear.add("discountPct");
        for (Map.Entry<Track, Double> e : best.tax.entrySet()) {
            if (e.getValue() <= 0.004) continue;
            double v = r2(e.getValue());
            switch (taxes.get(e.getKey())) {
                case FURTHER_TAX -> it.furtherTax = v + (it.furtherTax == null ? 0 : it.furtherTax);
                case ADVANCE_TAX -> it.advanceTax = v + (it.advanceTax == null ? 0 : it.advanceTax);
                default -> it.salesTax = v + (it.salesTax == null ? 0 : it.salesTax);
            }
        }
        double worked = it.gross - best.disc + best.tax.values().stream().mapToDouble(BillTable::r2).sum();
        if (ns.isEmpty() || best.netAgrees) it.amount = r2(worked);
        else { it.amount = ns.get(0).v; it.unclear.add("net"); }
        if (net != null && ns.isEmpty()) it.unclear.add("net");
        extras(it, l, best);
        return it;
    }

    /** One way to read a row, and how much of it the arithmetic confirms. */
    private static final class Fit {
        int q, proofs;
        double r, disc, score;
        boolean sure, rough, netAgrees, discWorkedOut, discRough, qtyWorkedOut;
        final Map<Track, Double> tax = new LinkedHashMap<>();
    }

    private static Fit better(Fit a, Fit b) { return b == null || a != null && a.score >= b.score ? a : b; }

    private Fit fit(Line l, int q, Num r, Num g, List<Num> ns) {
        Fit f = new Fit();
        f.q = q;
        double k = 1;
        if (net != null && gross == null) for (Track d : discs) k -= value(d.nums(l), 60).v / 100;
        double base;                                         // gross of the row
        double slack0 = 0;
        if (r != null && g != null && q > 0) {
            boolean ok = meets(q * r.v, q * (r.v + r.slack), g);
            if (ok) {
                f.proofs++;
                boolean exact = Math.abs(q * r.v - g.v) < 0.006;       // 3 × 510 = 1530: no paisas were lost
                if (exact) r = new Num(r.v, 0);
                f.sure = r.slack == 0;
                f.rough = r.slack > 0 || Math.abs(q * r.v - g.v) > 0.05 + 0.005 * q + (g.slack > 0 ? 0.6 : 0);
                f.r = r.slack > 0 || g.slack == 0 && Math.abs(g.v / q - r.v) < 0.006 ? g.v / q : r.v;
                if (r.slack > 0 && (f.r < r.v || f.r > r.v + r.slack)) f.r = r.v;
                else if (r.slack > 0 && g.slack == 0 && Math.abs(q * r2(f.r) - g.v) < 0.006) { f.sure = true; f.rough = false; }   // 1333.23 ÷ 3 = 444.41, read as 444.4
                base = r.slack > 0 ? g.v : q * r.v;
            } else if (r.v >= 1 && endsAlike(q * r.v, g.v)) {     // the first digit was lost: 503 × 3, "509"
                f.proofs++;
                f.rough = true;
                f.r = r.v;
                base = q * r.v;
                slack0 = q * r.slack;
            } else return null;
        } else if (r != null && g != null) {                 // the quantity was not read
            double n = g.v / r.v;
            if (n < 0.99 || n > 5000 || Math.abs(n - Math.round(n)) > 0.004 * Math.max(1, n / 10)) return null;
            f.q = (int) Math.round(n);
            f.qtyWorkedOut = true;
            f.proofs++;
            f.sure = r.slack == 0;
            f.r = r.v;
            base = f.q * r.v;
        } else if (r != null) {
            f.r = r.v;
            base = q * r.v;
            f.sure = r.slack == 0;
            f.rough = r.slack > 0;
        } else if (g != null && q > 0) {
            f.r = g.v / q;
            base = g.v;
            f.rough = true;
        } else if (q > 0 && !ns.isEmpty()) {
            // only the net is left: back through the fixed taxes
            double t = 0;
            for (Track x : taxes.keySet()) t += fixed.containsKey(x) ? ns.get(0).v * fixed.get(x) / 100 / (1 + fixed.get(x) / 100) : value(x.nums(l), 0.3 * ns.get(0).v).v;
            base = (ns.get(0).v - t) / k;
            if (gross != null) base += discount(l, base).v;
            final double value0 = base;
            f.r = base / q;
            f.rough = true;
            f.score = 0.1;
            f.disc = discount(l, base).v;
            taxes(f, l, base - f.disc);
            f.netAgrees = true;
            // the price or gross read without its first digit fits: 230.35 as "30.3", 1382.10 as "182.18"
            boolean fits = rate.nums(l).stream().anyMatch(x -> endsAlike(f.r, x.v)) || gross != null && gross.nums(l).stream().anyMatch(x -> endsAlike(value0, x.v));
            if (fits) { f.proofs = 1; f.score = 2.2; }
            return f.r < 1 ? null : f;
        } else return null;

        double slack = r != null && g == null ? q * r.slack : g != null && r == null ? g.slack : slack0;
        Num d = discount(l, base, f, ns);
        f.disc = d.v;
        taxes(f, l, base - f.disc);
        double sum = base - f.disc + f.tax.values().stream().mapToDouble(x -> x).sum();
        for (Num n : ns) {
            if (meets(sum - d.slack, sum + slack, n)) {
                f.netAgrees = true;
                f.proofs++;
                if (g == null && r != null && r.slack > 0) {   // the price's lost paisas from the net
                    double exact = (n.v - f.tax.values().stream().mapToDouble(x -> x).sum() + f.disc) / f.q;
                    if (gross != null && exact >= r.v && exact <= r.v + r.slack) f.r = exact;
                }
                break;
            }
        }
        if (!f.netAgrees && !ns.isEmpty() && f.proofs > 0 && !discs.isEmpty() && !discPct && d.v == 0) {
            // qty × price = gross, but the discount was not read (or misread): what is missing to the net
            Num n = ns.get(0);
            double pct = 1;
            boolean all = true;
            for (Track t : taxes.keySet()) { if (fixed.containsKey(t)) pct += fixed.get(t) / 100; else all = false; }
            double miss = base - (all ? n.v / pct : n.v - (sum - base + f.disc));
            if (miss > 0.01 * base && miss < 0.6 * base) {
                f.disc = miss;
                f.discWorkedOut = true;
                f.tax.clear();
                taxes(f, l, base - miss);
                f.netAgrees = true;
            }
        }
        // the printed net says something quite different: one of the numbers lost its scale or a digit
        double off = ns.stream().mapToDouble(n -> Math.abs(n.v - sum) / Math.max(1, n.v)).min().orElse(0);
        boolean wrong = !f.netAgrees && off > 0.2;
        if (d.slack >= 1 && !f.discWorkedOut) f.discRough = true;
        f.score = 2.0 * f.proofs + (f.netAgrees && !f.discWorkedOut ? 0.5 : 0) + (f.sure ? 0.4 : 0) - (f.rough ? 0.2 : 0)
                - (f.qtyWorkedOut ? 0.5 : 0) - (wrong ? 1.5 : 0) + (r != null && r.slack == 0 ? 0.1 : 0) + (r != null && r.v != Math.floor(r.v) ? 0.05 : 0);
        return f;
    }

    private void taxes(Fit f, Line l, double value) {
        double others = 0;
        for (Track t : taxes.keySet()) {
            Num n = value(t.nums(l), 0.3 * value);
            double v = n.v;
            Double pct = fixed.get(t);
            if (pct != null) {
                double exact = (value + (taxes.get(t) == Col.ADVANCE_TAX ? others : 0)) * pct / 100;
                if (t.nums(l).isEmpty() || v > 0 && Math.abs(exact - v) <= Math.max(1.1, n.slack + 0.02 * v) || v > 0 && n.slack > 0) v = exact;
            }
            f.tax.put(t, v);
            others += v;
        }
    }

    private void extras(Item it, Line l, Fit f) {
        Integer b = count(l.at(bonus)), t = count(l.at(totalQty));
        if (b != null) it.bonus = (double) b;
        if (b != null && b > 2 * f.q + 10) { it.bonus = 0.0; it.unclear.add("bonus"); }       // two numbers read as one
        else if (t != null && t >= f.q && (b == null || f.q + b != t)) {
            if (b == null && t <= 2 * f.q + 10) it.bonus = (double) (t - f.q);
            if (it.bonus != null && it.bonus > 0 || t > f.q) it.unclear.add("bonus");
        } else if (b != null && b > 0 && t == null && named(bonus, Col.BONUS) == 0) it.unclear.add("bonus");
        Tok m = l.at(mrp);
        if (m != null && !m.nums.isEmpty() && m.nums.get(0).v > 0) it.mrp = m.nums.get(0).v;
        // batch and expiry
        Tok e = l.at(expiry);
        if (e != null && e.expiry != null) it.expiry = e.expiry;
        else if (expiry != null) {
            List<Tok> any = l.toks.stream().filter(k -> k.expiry != null).toList();
            if (any.size() == 1) it.expiry = any.get(0).expiry;
        }
        Tok c = l.at(batch);
        String code = c == null || c.expiry != null ? "" : c.w.text();
        if (code.isEmpty() && l.at(qty) != null && count(l.at(qty)) == null) {
            String s = l.at(qty).w.text();                   // glued to the quantity
            String q = String.valueOf(f.q);
            int at = s.indexOf(q);
            if (at >= 0 && at <= 1 && s.length() - at - q.length() >= 3) code = s.substring(at + q.length());
        }
        code = code.toUpperCase(Locale.ROOT).replaceAll("^[^A-Z0-9]+|[^A-Z0-9]+$", "");
        if (code.length() >= 2 && digits(code) > 0) it.batch = code.length() > 20 ? code.substring(0, 20) : code;
    }

    private static void finish(Item it) {
        if (it.batch.isEmpty()) it.unclear.add("batch");
        if (it.expiry.isEmpty()) it.unclear.add("expiry");
        if (letters(it.name) < 4) it.unclear.add("name");
        if ("high".equals(it.confidence) && (it.batch.isEmpty() || it.expiry.isEmpty() || !it.unclear.isEmpty())) it.confidence = "medium";
    }

    private void remember() {
        put(Col.QTY, qty); put(Col.RATE, rate); put(Col.GROSS, gross); put(Col.NET, net); put(Col.BONUS, bonus);
        put(Col.MRP, mrp); put(Col.BATCH, batch); put(Col.EXPIRY, expiry);
        for (Track d : discs) put(Col.DISC, d);
        taxes.forEach((t, c) -> put(Col.TAX, t));
    }

    private void put(Col c, Track t) { if (t != null) found.add(new Found(c, t.cx() / width)); }

    // ── reading words ────────────────────────────────────────────────────────

    private static final Pattern STRENGTH = Pattern.compile("(?i)(\\d(mg|ml|mcg|gm|g|iu|%|'?s)\\b|\\dx\\d|^x\\d)");

    /** Column names, also as part of a longer or slightly misread word. */
    static Col heading(String raw) {
        Col c = OcrBillParser.headerType(raw);
        if (c != null) return c == Col.TAX || c != Col.IGNORE ? c : null;
        String t = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "").replace('1', 'i').replace('0', 'o');
        if (t.length() < 4) return null;
        for (Object[] k : NAMES) {
            String n = (String) k[0];
            if (Math.abs(n.length() - t.length()) <= 1 && edits(n, t) <= (n.length() >= 7 ? 2 : 1)) return (Col) k[1];
        }
        return null;
    }

    private static final Object[][] NAMES = {{"batch", Col.BATCH}, {"expiry", Col.EXPIRY}, {"quantity", Col.QTY}, {"gross", Col.GROSS},
            {"discount", Col.DISC}, {"tprate", Col.RATE}, {"price", Col.RATE}, {"bonus", Col.BONUS}, {"amount", Col.AMOUNT}, {"value", Col.NET},
            {"further", Col.TAX}, {"sales", Col.TAX}, {"advance", Col.TAX}, {"description", Col.NAME}, {"product", Col.NAME}};

    static int edits(String a, String b) {
        int[] d = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int prev = d[0];
            d[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int was = d[j];
                d[j] = Math.min(Math.min(d[j], d[j - 1]) + 1, prev + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                prev = was;
            }
        }
        return d[b.length()];
    }

    private static final Pattern TWO_AMOUNTS = Pattern.compile("^(\\d{1,3}(?:,\\d{3})+(?:\\.\\d\\d)?|\\d+\\.\\d\\d)(\\d{1,3}(?:,\\d{3})+(?:\\.\\w{0,2})?|\\d+\\.\\d\\d)$");
    private static final Pattern THEN_MONTH = Pattern.compile("^(.*?[A-Za-z0-9]{3,}?)[_\\-]?([A-Za-z0]{1}[A-Za-z0-9]{2}-\\d{2})$");

    /** Table cells the reader ran together ("59,46614,866.50", "025T76_OCT-28") as separate words again. */
    static List<W> unglue(W w) {
        String t = w.text();
        int cut = -1, skip = 0;
        Matcher m = TWO_AMOUNTS.matcher(t);
        if (m.matches()) cut = m.end(1);
        if (cut < 0) {
            m = THEN_MONTH.matcher(t);
            if (m.matches() && month(m.group(2)) != null) { cut = m.end(1); skip = m.start(2) - cut; }
        }
        if (cut < 0) {
            int u = t.indexOf('_');
            if (u >= 2 && t.length() - u > 2 && digits(t.substring(0, u)) >= 2 && digits(t.substring(u)) >= 2) { cut = u; skip = 1; }
        }
        if (cut <= 0 || cut + skip >= t.length()) return List.of(w);
        double c = w.w() / t.length();
        List<W> out = new ArrayList<>();
        out.add(new W(t.substring(0, cut), w.x(), w.y(), cut * c, w.h(), w.line()));
        out.addAll(unglue(new W(t.substring(cut + skip), w.x() + (cut + skip) * c, w.y(), w.w() - (cut + skip) * c, w.h(), w.line())));
        return out;
    }

    private static final Pattern NUMBER = Pattern.compile("^(\\d[\\d,]*)([.:;'][.]?([A-Za-z0-9]{0,3})|([A-Za-z]{1,2}))?[^A-Za-z0-9]*$");

    /** What a printed number can be, the likeliest first; empty when the word is not one. */
    static List<Num> reads(String raw) {
        String t = raw.trim().replaceAll("^[^A-Za-z0-9]+", "").replaceAll("[%\\s]", "");
        if (t.isEmpty() || digits(t) == 0 && !t.matches("[Oo]{1,2}")) return List.of();
        if (t.matches("[BOoSsIl\\d.,]+") && digits(t) >= 1 || t.matches("[Oo]+")) {
            // a whole number of look-alikes: B5O → 850
            if (t.matches("[BOoSsIl].*")) t = alike(t);
        }
        if (t.matches(".*\\d\\.\\d+\\.\\d.*")) return List.of();                              // 1.2.3
        Matcher m = NUMBER.matcher(t);
        if (!m.matches()) return List.of();
        String whole = m.group(1), rest = m.group(3), tail = m.group(4);
        if (tail != null && tail.matches("(?i)mg|ml|gm|g|s|x|st|nd|rd|th|pm|am")) return List.of();
        List<Num> out = new ArrayList<>();
        try {
            if (rest != null || t.matches(".*\\d[.:;][^A-Za-z0-9]*")) {
                // after the point: digits as far as they can be read
                String f = alike(rest == null ? "" : rest).replaceAll("\\D.*$", "");
                if (f.length() > 2) f = f.substring(0, 2);
                double v = Double.parseDouble(whole.replace(",", "") + "." + (f.isEmpty() ? "0" : f));
                out.add(new Num(v, f.length() >= 2 ? 0 : f.length() == 1 ? 0.1 : 1));
                return out;
            }
            Matcher lost = Pattern.compile("^(\\d{1,3}(?:,\\d{3})+)(\\d{1,2})$").matcher(whole);         // 1,1534 → 1,153.4
            if (lost.matches()) {
                double v = Double.parseDouble(lost.group(1).replace(",", "") + "." + lost.group(2));
                out.add(new Num(v, lost.group(2).length() == 2 ? 0 : 0.1));
                return out;
            }
            Matcher comma = Pattern.compile("^(\\d+),(\\d{2})$").matcher(whole);                          // 538,86
            if (comma.matches()) { out.add(new Num(Double.parseDouble(comma.group(1) + "." + comma.group(2)), 0)); return out; }
            String d = whole.replace(",", "");
            if (d.length() > 9) return out;
            double v = Double.parseDouble(d);
            out.add(new Num(v, tail != null || d.length() >= 3 ? 1 : 0));
            if (whole.indexOf(',') < 0 && tail == null) {
                if (d.length() >= 3) out.add(new Num(v / 100, 0));                                          // 38250 → 382.50
                if (d.length() >= 3) out.add(new Num(v / 10, 0.1));                                         // 4444 → 444.4
            }
        } catch (NumberFormatException e) { return List.of(); }
        return out;
    }

    private static final Pattern IN_WORD = Pattern.compile("(?<=[A-Z]{2})[01](?=[A-Z])");

    /** Digits read inside a word are letters ("CEFI0ET" → "CEFIOET"), and a strength ends in MG ("40MO"). */
    static String letterLike(String name) {
        StringBuilder sb = new StringBuilder();
        for (String t : name.split(" ")) {
            Matcher m = IN_WORD.matcher(t);
            if (m.find()) t = m.replaceAll(x -> x.group().equals("0") ? "O" : "I");
            t = t.replaceAll("^(\\d+)M[O0QC]$", "$1MG");
            sb.append(sb.length() > 0 ? " " : "").append(t);
        }
        return sb.toString();
    }

    private static String alike(String s) {
        return s.replaceAll("[OoDQ]", "0").replaceAll("[Il|]", "1").replaceAll("[Ss]", "5").replaceAll("B", "8").replaceAll("[Zz]", "2");
    }

    /** A whole number in a count column, null when the word is not one. */
    private static Integer count(Tok t) {
        if (t == null || t.expiry != null) return null;
        String s = t.w.text().replaceAll("^[^A-Za-z0-9]+|[^A-Za-z0-9]+$", "");
        if (s.matches("[OoIl\\d]{1,5}") && (digits(s) > 0 || s.length() <= 1)) s = alike(s);
        if (s.matches("\\d{1,5}\\.0{1,2}")) s = s.substring(0, s.indexOf('.'));
        return s.matches("\\d{1,5}") ? Integer.valueOf(s) : null;
    }

    private static final String[] MONTHS = {"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"};
    private static final Pattern MONTH = Pattern.compile("^([A-Z0-9]{3})[A-Z]{0,6}[-/ .']?(\\d{4}|\\d{2})[A-Z]?$");

    /** "12/28", "JUL-28", "N0V-28", "5EP-29" → MM/yyyy; null when the word is not an expiry. */
    static String month(String word) {
        // 12.35 is an amount far more often than December 2035
        String e = word.matches(".*\\d\\.\\d\\d\\D*") ? null : OcrBillParser.expiry(word);
        if (e != null) return e;
        String t = word.toUpperCase(Locale.ROOT).replaceAll("^[^A-Z0-9]+|[^A-Z0-9]+$", "");
        Matcher m = MONTH.matcher(t);
        if (!m.matches()) return null;
        String name = m.group(1).replace('0', 'O').replace('5', 'S').replace('1', 'I').replace('8', 'B').replace('6', 'G').replace('4', 'A');
        if (letters(m.group(1)) == 0) return null;
        int at = -1, close = 0;
        for (int i = 0; i < 12; i++) {
            if (MONTHS[i].equals(name)) { at = i; close = 1; break; }
            if (t.matches("^[A-Z0-9]{3}-\\d\\d[A-Z]?$") && edits(MONTHS[i], name) == 1) { at = i; close++; }
        }
        if (close != 1) return null;
        int year = Integer.parseInt(m.group(2));
        if (year < 100) year += 2000;
        return year < 2020 || year > 2045 ? null : String.format("%02d/%d", at + 1, year);
    }

    private static int digits(String s) { int n = 0; for (int i = 0; i < s.length(); i++) if (Character.isDigit(s.charAt(i))) n++; return n; }

    private static int letters(String s) { int n = 0; for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) n++; return n; }

    private static double r2(double v) { return Math.round(v * 100) / 100.0; }

    private static String join(List<W> ws) {
        StringBuilder sb = new StringBuilder();
        for (W w : ws) sb.append(sb.length() > 0 ? " " : "").append(w.text());
        return sb.toString();
    }
}
