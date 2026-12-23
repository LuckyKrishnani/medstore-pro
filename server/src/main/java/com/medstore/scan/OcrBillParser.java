package com.medstore.scan;

import com.medstore.model.OcrPage;

import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the words a PC's own text reader found on a bill page into bill lines, without any
 * online service. Works for most layouts:
 * <ol>
 *   <li>words → rows (by height on the page);</li>
 *   <li>the header row (Qty, Rate, Batch, Exp, Amount …) gives the columns; without one, numbers are told
 *       apart by the arithmetic below;</li>
 *   <li>each item row's words go to the nearest column; an item printed on two rows (name, then the
 *       numbers — thermal receipts) is joined;</li>
 *   <li>Qty × Rate less Disc % must give the Amount: that picks the right reading of each number
 *       (a lost decimal point, 277774 → 2777.74), and works out a value that could not be read
 *       (Rate = Gross ÷ Qty).</li>
 * </ol>
 * Whatever does not add up is marked unclear, so the person checking the bill sees it.
 */
final class OcrBillParser {

    enum Col { SERIAL, NAME, PACK, BATCH, EXPIRY, BATCH_EXP, QTY, BONUS, TOTAL_QTY, RATE, MRP, DISC, DISC_PCT, TAX, FURTHER_TAX, ADVANCE_TAX, GROSS, AMOUNT, NET, IGNORE }

    /** One word, in pixels of the upright page. */
    record W(String text, double x, double y, double w, double h, int line) {
        double cx() { return x + w / 2; }
        double cy() { return y + h / 2; }
        double right() { return x + w; }
        double bottom() { return y + h; }
    }

    static final class Row {
        final List<W> words = new ArrayList<>();
        double cy, top = Double.MAX_VALUE, bottom;

        void add(W w) {
            words.add(w);
            cy = words.stream().mapToDouble(W::cy).average().orElse(w.cy());
            top = Math.min(top, w.y());
            bottom = Math.max(bottom, w.bottom());
        }

        String text() {
            StringBuilder sb = new StringBuilder();
            for (W w : words) sb.append(sb.length() > 0 ? " " : "").append(w.text());
            return sb.toString();
        }
    }

    record Cell(Col col, double left, double right) {
        double cx() { return (left + right) / 2; }
    }

    /** A bill line as read, with what could not be confirmed. */
    static final class Item {
        String name = "", batch = "", expiry = "", pack = "", itemCode = "";
        Double qty, bonus, totalQty, packs, rate, mrp, discPct, amount, gross, taxPct, discAmount, salesTax, furtherTax, advanceTax;
        final List<List<Double>> rates = new ArrayList<>(), discs = new ArrayList<>(), amounts = new ArrayList<>(),
                grosses = new ArrayList<>(), mrps = new ArrayList<>(), discAmounts = new ArrayList<>();
        final Set<String> unclear = new LinkedHashSet<>();
        String confidence = "low";
        double x1 = Double.MAX_VALUE, y1 = Double.MAX_VALUE, x2, y2;

        void cover(Row r) {
            for (W w : r.words) {
                x1 = Math.min(x1, w.x()); y1 = Math.min(y1, w.y());
                x2 = Math.max(x2, w.right()); y2 = Math.max(y2, w.bottom());
            }
        }

        boolean hasNumbers() { return !amounts.isEmpty() || !rates.isEmpty() || !grosses.isEmpty(); }
    }

    static final class Result {
        final List<Item> items = new ArrayList<>();
        String invoiceNo = "", invoiceDate = "";
        double net, extraCharges, previousBalance;
        int itemCount;
        double width, height;
        boolean headerFound, continued;
        List<Cell> cells = List.of();
        /** The columns proven by the numbers ({@link BillTable}), for the next page. */
        List<BillTable.Found> found = List.of();
        double left, right;
        /** The amounts of this page's lines and of the pages before it: what the bill total on the last page is compared with. */
        double linesSoFar;
    }

    private OcrBillParser() {}

    // ── entry ────────────────────────────────────────────────────────────────

    static Result parse(OcrPage page) { return parse(page, null); }

    /**
     * One page; {@code previous} is the page before of the same bill. The bill is read in two ways: by its column
     * names, and by the arithmetic of its numbers ({@link BillTable}); the reading that adds up better is kept.
     */
    static Result parse(OcrPage page, Result previous) {
        Result named = byHeadings(page, previous);
        Result proven = byNumbers(page, previous);
        return proven != null && worth(proven) >= worth(named) ? proven : named;
    }

    /** How much of a reading can be relied on: lines whose numbers agree, with a name, batch and expiry. */
    private static double worth(Result r) {
        double s = 0;
        boolean guessed = !r.headerFound && !r.continued && r.found.isEmpty();     // numbers told apart row by row
        for (Item it : r.items) {
            double v = switch (it.confidence) { case "high", "medium" -> it.unclear.contains("tradePrice") ? 0.6 : 1; default -> -0.3; };
            if (guessed && v > 0) v = 0.2;
            if (letters(it.name) >= 4) v += 0.2 + 0.03 * Math.min(4, it.name.split(" ").length);   // a name read whole
            if (!it.batch.isEmpty()) v += 0.1;
            if (!it.expiry.isEmpty()) v += 0.1;
            s += v;
        }
        return s;
    }

    private static Result byNumbers(OcrPage page, Result previous) {
        List<W> words = words(page);
        if (words.isEmpty()) return null;
        double h = medianHeight(words);
        List<Row> rows = rows(words, h);
        BillTable t = BillTable.read(rows, h, page.width, previous == null ? null : previous.found);
        if (t == null) return null;
        Result res = new Result();
        if (previous != null) res.linesSoFar = previous.linesSoFar;
        res.width = page.width;
        res.height = page.height;
        res.found = t.found;
        res.headerFound = true;
        res.items.addAll(t.items);
        headerFields(res, rows, rows.size());
        totals(res, rows, t.after);
        return res;
    }

    private static List<W> words(OcrPage page) {
        List<W> words = new ArrayList<>();
        for (OcrPage.Word w : page.words) {
            if (w.text == null || w.text.isBlank() || w.h <= 0) continue;
            words.add(new W(w.text.trim(), w.x, w.y, w.w, w.h, w.line));
        }
        return words;
    }

    private static Result byHeadings(OcrPage page, Result previous) {
        Result res = new Result();
        if (previous != null) res.linesSoFar = previous.linesSoFar;
        res.width = page.width;
        res.height = page.height;
        List<W> words = words(page);
        if (words.isEmpty()) return res;
        double h = medianHeight(words);
        List<Row> rows = rows(words, h);

        // header: the row with the most column names
        int headerAt = -1, best = 0;
        for (int i = 0; i < rows.size(); i++) {
            Set<Col> kinds = new HashSet<>();
            if (rows.get(i).text().matches(".*\\d[.,:]\\d\\d.*")) continue;      // amounts: an item row, not the column names
            for (W w : rows.get(i).words) { Col c = headerType(w.text()); if (c != null && c != Col.IGNORE) kinds.add(c); }
            if (kinds.size() > best) { best = kinds.size(); headerAt = i; }
        }
        List<Cell> cells = List.of();
        int bodyFrom = 0;
        double left = 0, right = page.width;
        if (best >= 3) {
            res.headerFound = true;
            // the header row and the header rows right above and below it (stacked names: "TP / RATE")
            List<Row> head = new ArrayList<>();
            Row hr = rows.get(headerAt);
            head.add(hr);
            for (int i = headerAt - 1; i >= 0 && isHeaderRow(rows.get(i), hr, h); i--) head.add(0, rows.get(i));
            for (int i = headerAt + 1; i < rows.size() && isHeaderRow(rows.get(i), hr, h); i++) head.add(rows.get(i));
            cells = cells(head, h);
            int last = rows.indexOf(head.get(head.size() - 1));
            bodyFrom = last + 1;
            if (cells.size() >= 2) {
                List<Double> centres = cells.stream().map(Cell::cx).sorted().toList();
                List<Double> gaps = new ArrayList<>();
                for (int i = 1; i < centres.size(); i++) gaps.add(centres.get(i) - centres.get(i - 1));
                double spacing = median(gaps);
                Cell first = cells.get(0), end = cells.get(cells.size() - 1);
                left = first.col() == Col.NAME || first.col() == Col.SERIAL ? 0 : first.left() - 0.6 * spacing;
                right = end.col() == Col.NAME ? page.width : end.right() + 0.6 * spacing;
            }
        } else if (previous != null && !previous.cells.isEmpty() && previous.width > 0) {
            // a next page of the bill without the column names: the columns of the page before, scaled to this photo
            double k = page.width / previous.width;
            List<Cell> scaled = new ArrayList<>();
            for (Cell c : previous.cells) scaled.add(new Cell(c.col(), c.left() * k, c.right() * k));
            cells = scaled;
            left = previous.left * k;
            right = previous.right * k;
            res.continued = true;
        }
        res.cells = cells;
        res.left = left;
        res.right = right;

        // body: up to the totals
        int bodyTo = rows.size();
        for (int i = bodyFrom; i < rows.size(); i++) {
            if (isTotalsRow(rows.get(i).text())) { bodyTo = i; break; }
        }
        Item last = null;
        for (int i = bodyFrom; i < bodyTo; i++) {
            Row row = within(rows.get(i), left, right);
            if (row.words.isEmpty()) continue;
            Item part = cells.isEmpty() ? fromLooseRow(row) : fromRow(row, cells);
            boolean named = letters(part.name) >= 3;
            if (named) {
                part.cover(row);
                res.items.add(part);
                last = part;
            } else if (last != null && part.hasNumbers() && !last.hasNumbers()) {
                // numbers printed on the row under the name (thermal receipts)
                merge(last, part);
                last.cover(row);
            } else if (last != null && last.expiry.isEmpty() && !part.expiry.isEmpty() && !part.hasNumbers()) {
                last.expiry = part.expiry;                 // expiry wrapped onto the next row
                if (last.batch.isEmpty()) last.batch = part.batch;
                last.cover(row);
            }
        }
        res.items.removeIf(it -> !it.hasNumbers() && it.qty == null && it.batch.isEmpty() && it.expiry.isEmpty());
        for (Item it : res.items) solve(it);

        headerFields(res, rows, res.headerFound ? headerAt : rows.size());
        totals(res, rows, bodyTo);
        return res;
    }

    // ── rows and the header ──────────────────────────────────────────────────

    /** A row next to the header that is part of it: mostly column names, no amounts. */
    private static boolean isHeaderRow(Row r, Row hr, double h) {
        if (r.bottom < hr.top - 2.5 * h || r.top > hr.bottom + 2.5 * h) return false;
        int named = 0, numbers = 0;
        for (W w : r.words) {
            if (headerType(w.text()) != null || fuzzyHeaderType(w.text()) != null) named++;
            if (w.text().matches(".*\\d[.,:]\\d\\d.*")) return false;
            if (digits(w.text()) >= 1 && digits(w.text()) * 2 >= w.text().length()) numbers++;
        }
        return named > 0 && named * 2 >= r.words.size() && numbers < 2;
    }

    private static final Map<String, Col> KEYWORDS = new LinkedHashMap<>();
    static {
        KEYWORDS.put("bonus", Col.BONUS); KEYWORDS.put("total", Col.TOTAL_QTY); KEYWORDS.put("quantity", Col.QTY);
        KEYWORDS.put("batch", Col.BATCH); KEYWORDS.put("expiry", Col.EXPIRY); KEYWORDS.put("amount", Col.AMOUNT);
        KEYWORDS.put("gross", Col.GROSS); KEYWORDS.put("discount", Col.DISC); KEYWORDS.put("rate", Col.RATE);
    }

    /** A column name the reader cut short or half lost ("ON" for BON, "AL" for TOTAL); only used inside the header. */
    static Col fuzzyHeaderType(String raw) {
        String letters = raw.replaceAll("[^A-Za-z]", "");
        String t = letters.toLowerCase(Locale.ROOT);
        if (t.length() < 2 || t.length() > 6 || letters.length() < raw.trim().length() - 1) return null;
        if (t.equals("on")) return Col.BONUS;                     // "BON" with the B lost
        for (Map.Entry<String, Col> k : KEYWORDS.entrySet()) {
            String kw = k.getKey();
            if (t.length() >= Math.max(2, Math.ceil(0.4 * kw.length())) && t.length() < kw.length()
                    && (kw.endsWith(t) || kw.startsWith(t) && t.length() >= 3)) return k.getValue();
        }
        return null;
    }

    static double medianHeight(List<W> words) {
        List<Double> hs = new ArrayList<>();
        for (W w : words) if (w.text().length() >= 2) hs.add(w.h());
        if (hs.isEmpty()) for (W w : words) hs.add(w.h());
        return Math.max(4, median(hs));
    }

    static List<Row> rows(List<W> words, double h) {
        List<W> sorted = new ArrayList<>(words);
        sorted.sort(Comparator.comparingDouble(W::cy));
        List<Row> rows = new ArrayList<>();
        for (W w : sorted) {
            Row into = null;
            for (int i = rows.size() - 1; i >= Math.max(0, rows.size() - 3); i--) {
                if (Math.abs(rows.get(i).cy - w.cy()) <= 0.55 * h) { into = rows.get(i); break; }
            }
            if (into == null) { into = new Row(); rows.add(into); }
            into.add(w);
        }
        for (Row r : rows) r.words.sort(Comparator.comparingDouble(W::x));
        rows.sort(Comparator.comparingDouble(r -> r.cy));
        return rows;
    }

    private static final Set<String> SHORT_SERIAL = Set.of("s#", "#", "sno", "s.no", "sr", "sr#", "srno", "sr.no", "no", "s.#");

    /** What a header word names, or null when it is not a column name. */
    static Col headerType(String raw) {
        String t = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9#%&./]", "");
        String b = t.replaceAll("[^a-z#%&]", "");
        if (b.isEmpty() && !t.equals("%")) return null;
        if (t.equals("%")) return null;
        if (b.startsWith("batch") || b.equals("bno") || b.equals("b.no") || b.equals("lot")) return Col.BATCH;
        if (b.equals("exp") || b.startsWith("expiry") || b.equals("expdate")) return Col.EXPIRY;
        if (b.equals("qty") || b.startsWith("quantit") || b.equals("qnty") || b.equals("qtty")) return Col.QTY;
        if (b.equals("bon") || b.startsWith("bonus") || b.equals("free") || b.equals("sch") || b.startsWith("scheme") || b.equals("foc")) return Col.BONUS;
        if (b.equals("mrp") || b.equals("retail") || b.equals("rp")) return Col.MRP;
        if (b.equals("rate") || b.equals("tp") || b.startsWith("price") || b.equals("trade") || b.equals("tprate")) return Col.RATE;
        if (b.equals("dis") || b.equals("disc") || b.startsWith("discount") || b.equals("dis%") || b.equals("disc%")) {
            return t.contains("%") ? Col.DISC_PCT : Col.DISC;
        }
        if (b.equals("net") || b.equals("netamount") || b.equals("netamt")) return Col.NET;
        if (b.equals("gross")) return Col.GROSS;
        if (b.equals("amount") || b.equals("amt") || b.equals("value") || b.equals("amnt")) return Col.AMOUNT;
        if (b.equals("total")) return Col.TOTAL_QTY;
        if (b.equals("tax") || b.equals("gst") || b.equals("wht") || b.equals("stax") || b.equals("salestax")) return Col.TAX;
        if (b.equals("item") || b.equals("items") || b.startsWith("product") || b.startsWith("descripti") || b.startsWith("particular")
                || b.equals("name") || b.startsWith("medicine") || b.equals("itemname")) return Col.NAME;
        if (b.equals("pack") || b.startsWith("packing") || b.equals("pkg") || b.equals("packsize")) return Col.PACK;
        if (SHORT_SERIAL.contains(t) || SHORT_SERIAL.contains(b)) return Col.SERIAL;
        if (b.equals("ctn") || b.equals("pkt") || b.equals("cartons") || b.equals("carton")) return Col.IGNORE;
        return null;
    }

    /** Header words → columns: stacked words ("TP / RATE") and neighbours ("BATCH & EXP") make one column. */
    static List<Cell> cells(List<Row> head, double h) {
        List<W> ws = new ArrayList<>();
        for (Row r : head) for (W w : r.words) {
            String t = w.text().replaceAll("[^A-Za-z0-9#%&]", "");
            if (headerType(w.text()) != null || fuzzyHeaderType(w.text()) != null || t.equals("&")|| t.equals("%") || w.text().trim().equals("/")) ws.add(w);
        }
        // a title over several columns ("QUANTITY" over Qty / Bonus / Total) is not a column itself
        List<W> titles = new ArrayList<>();
        for (W t : ws) {
            int under = 0;
            for (W o : ws) {
                if (o != t && o.y() >= t.bottom() - 0.2 * h && o.cx() >= t.x() - h && o.cx() <= t.right() + h
                        && (headerType(o.text()) != null || fuzzyHeaderType(o.text()) != null)) under++;
            }
            if (under >= 2) titles.add(t);
        }
        ws.removeAll(titles);
        ws.sort(Comparator.comparingDouble(W::x));
        List<List<W>> groups = new ArrayList<>();
        for (W w : ws) {
            List<W> into = null;
            for (List<W> g : groups) {
                for (W o : g) {
                    boolean stacked = Math.min(o.right(), w.right()) - Math.max(o.x(), w.x()) > -0.3 * h;
                    boolean beside = Math.abs(o.cy() - w.cy()) < 0.6 * h && (w.x() - o.right()) < 0.8 * h && (w.x() - o.right()) > -h;
                    if ((stacked && Math.abs(o.cy() - w.cy()) < 2.5 * h) || beside) { into = g; break; }
                }
                if (into != null) break;
            }
            if (into == null) { into = new ArrayList<>(); groups.add(into); }
            into.add(w);
        }
        List<Cell> out = new ArrayList<>();
        for (List<W> g : groups) {
            g.sort(Comparator.comparingDouble(W::y).thenComparingDouble(W::x));
            StringBuilder sb = new StringBuilder();
            for (W w : g) sb.append(w.text()).append(' ');
            Col col = groupType(sb.toString());
            if (col == null) continue;
            double l = g.stream().mapToDouble(W::x).min().orElse(0), r = g.stream().mapToDouble(W::right).max().orElse(0);
            out.add(new Cell(col, l, r));
        }
        // the same column named twice (a neighbouring bill in the photo): keep the one nearest the others
        if (!out.isEmpty()) {
            double mid = median(out.stream().map(Cell::cx).toList());
            Map<Col, Cell> keep = new LinkedHashMap<>();
            List<Cell> others = new ArrayList<>();
            for (Cell c : out) {
                if (c.col() == Col.IGNORE) { others.add(c); continue; }     // CTN and PKT are both kept
                Cell k = keep.get(c.col());
                if (k == null || Math.abs(c.cx() - mid) < Math.abs(k.cx() - mid)) keep.put(c.col(), c);
            }
            out = new ArrayList<>(keep.values());
            out.addAll(others);
        }
        out.sort(Comparator.comparingDouble(Cell::cx));
        return out;
    }

    private static Col groupType(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        boolean batch = t.contains("batch"), exp = t.matches("(?s).*\\bexp.*");
        if (batch && exp) return Col.BATCH_EXP;
        if (t.contains("gross")) return Col.GROSS;
        Col first = null;
        for (String p : text.split("\\s+")) {
            Col c = headerType(p);
            if (c == null) c = fuzzyHeaderType(p);
            if (c == null) continue;
            if (c == Col.DISC && t.contains("%")) c = Col.DISC_PCT;
            if (first == null || first == Col.TOTAL_QTY) first = c;
        }
        return first;
    }

    private static final Pattern TOTALS = Pattern.compile(
            "(?i)(\\bitems?\\s*[:;]|\\btotal\\b|bill\\s*amount|grand|payable|sub\\s*-?total|gross\\s*amount|balance|in\\s*words|<<)");

    static boolean isTotalsRow(String text) { return TOTALS.matcher(text).find(); }

    private static Row within(Row r, double left, double right) {
        Row out = new Row();
        for (W w : r.words) if (w.cx() >= left && w.cx() <= right) out.add(w);
        return out;
    }

    // ── one row ──────────────────────────────────────────────────────────────

    private static Col columnOf(W w, List<Cell> cells) {
        Cell best = null;
        double d = Double.MAX_VALUE;
        for (int i = 0; i < cells.size(); i++) {
            Cell c = cells.get(i);
            double lo = i == 0 ? Double.NEGATIVE_INFINITY : (cells.get(i - 1).cx() + c.cx()) / 2;
            double hi = i == cells.size() - 1 ? Double.POSITIVE_INFINITY : (c.cx() + cells.get(i + 1).cx()) / 2;
            if (w.cx() >= lo && w.cx() < hi) return c.col();
            double dist = Math.abs(w.cx() - c.cx());
            if (dist < d) { d = dist; best = c; }
        }
        return best == null ? null : best.col();
    }

    static Item fromRow(Row row, List<Cell> cells) {
        Map<Col, List<W>> by = new EnumMap<>(Col.class);
        boolean numberSeen = false;
        for (W w : row.words) {
            Col c = columnOf(w, cells);
            if (c == null) continue;
            if (NUMERIC.contains(c)) {
                // a word of the name running on under the number columns (before any number on the row)
                if (!numberSeen && digits(w.text()) == 0 && w.text().replaceAll("[^A-Za-z]", "").replaceAll("[OoIlSsZB]", "").length() >= 2) c = Col.NAME;
                else if (digits(w.text()) > 0) numberSeen = true;
            }
            by.computeIfAbsent(c, k -> new ArrayList<>()).add(w);
        }
        Map<Col, Double> centre = new EnumMap<>(Col.class);
        for (Cell c : cells) centre.put(c.col(), c.cx());
        Item it = new Item();
        // name: its column; a number at its start is the serial (or, with no Qty column, the qty)
        List<W> name = new ArrayList<>(by.getOrDefault(Col.NAME, List.of()));
        if (!name.isEmpty() && name.get(0).text().replaceAll("[^0-9IlO]", "").length() == name.get(0).text().length()
                && name.get(0).text().length() <= 3 && name.size() > 1) name.remove(0);
        it.name = cleanName(name);
        it.pack = join(by.get(Col.PACK));
        batchAndExpiry(it, by.get(Col.BATCH), by.get(Col.EXPIRY), by.get(Col.BATCH_EXP));
        it.qty = count(nearest(by.get(Col.QTY), centre.get(Col.QTY)));
        it.bonus = count(nearest(by.get(Col.BONUS), centre.get(Col.BONUS)));
        it.totalQty = count(nearest(by.get(Col.TOTAL_QTY), centre.get(Col.TOTAL_QTY)));
        for (W w : by.getOrDefault(Col.IGNORE, List.of())) {       // pieces in a CTN / PKT column
            Double n = count(List.of(w));
            if (n != null && n == Math.floor(n) && (it.packs == null || n > it.packs)) it.packs = n;
        }
        addMoney(it.rates, by.get(Col.RATE));
        addMoney(it.mrps, by.get(Col.MRP));
        addMoney(it.discs, by.get(Col.DISC_PCT));
        addMoney(it.discs, by.get(Col.DISC));
        addMoney(it.discAmounts, by.get(Col.DISC));
        addMoney(it.grosses, by.get(Col.GROSS));
        boolean hasNet = cells.stream().anyMatch(c -> c.col() == Col.NET);
        addMoney(it.amounts, by.get(hasNet ? Col.NET : Col.AMOUNT));
        if (hasNet && it.grosses.isEmpty()) addMoney(it.grosses, by.get(Col.AMOUNT));
        return it;
    }

    private static final Set<Col> NUMERIC = EnumSet.of(Col.QTY, Col.BONUS, Col.TOTAL_QTY, Col.RATE, Col.MRP, Col.DISC,
            Col.DISC_PCT, Col.TAX, Col.GROSS, Col.AMOUNT, Col.NET);

    /** In a count column, the one word nearest the column's middle (a neighbour's "0" is not glued on). */
    private static List<W> nearest(List<W> ws, Double cx) {
        if (ws == null || ws.size() <= 1 || cx == null) return ws;
        W best = null;
        for (W w : ws) {
            if (count(List.of(w)) == null) continue;
            if (best == null || Math.abs(w.cx() - cx) < Math.abs(best.cx() - cx)) best = w;
        }
        return best == null ? ws : List.of(best);
    }

    /** No header: name from the text words, every number a candidate for each role. */
    static Item fromLooseRow(Row row) {
        Item it = new Item();
        List<W> text = new ArrayList<>(), nums = new ArrayList<>();
        for (W w : row.words) {
            if (expiry(w.text()) != null) { it.expiry = expiry(w.text()); continue; }
            if (digits(w.text()) * 2 >= w.text().length() && digits(w.text()) > 0) nums.add(w); else text.add(w);
        }
        if (!text.isEmpty() && !nums.isEmpty() && nums.get(0).x() < text.get(0).x()) {
            Double q = count(List.of(nums.get(0)));
            if (q != null && q > 0 && q < 10000) { it.qty = q; nums.remove(0); }
        }
        it.name = cleanName(text);
        for (List<Double> c : money(nums)) { it.rates.add(c); it.amounts.add(c); }
        return it;
    }

    private static void merge(Item into, Item from) {
        if (into.qty == null) into.qty = from.qty;
        if (into.bonus == null) into.bonus = from.bonus;
        into.rates.addAll(from.rates);
        into.mrps.addAll(from.mrps);
        into.discs.addAll(from.discs);
        into.discAmounts.addAll(from.discAmounts);
        into.amounts.addAll(from.amounts);
        into.grosses.addAll(from.grosses);
        if (into.expiry.isEmpty()) into.expiry = from.expiry;
        if (into.batch.isEmpty()) into.batch = from.batch;
    }

    private static void batchAndExpiry(Item it, List<W> batch, List<W> exp, List<W> both) {
        List<W> all = new ArrayList<>();
        if (batch != null) all.addAll(batch);
        if (both != null) all.addAll(both);
        if (exp != null) all.addAll(exp);
        StringBuilder b = new StringBuilder();
        for (W w : all) {
            String e = expiry(w.text());
            if (e != null && (exp == null || exp.contains(w) || both != null && both.contains(w))) {
                if (it.expiry.isEmpty()) it.expiry = e;
                continue;
            }
            if (exp != null && exp.contains(w)) continue;
            String t = w.text().replaceAll("^[^A-Za-z0-9]+|[^A-Za-z0-9]+$", "");
            if (t.length() >= 2) b.append(t);
        }
        it.batch = b.toString().toUpperCase(Locale.ROOT);
        if (it.batch.length() > 20) it.batch = it.batch.substring(0, 20);
    }

    // ── reading numbers ──────────────────────────────────────────────────────

    private static int digits(String s) { int n = 0; for (char c : s.toCharArray()) if (Character.isDigit(c)) n++; return n; }

    private static int letters(String s) { int n = 0; for (char c : s.toCharArray()) if (Character.isLetter(c)) n++; return n; }

    /** A whole number in a count column; letters the reader mistakes for digits are mapped back. */
    static Double count(List<W> ws) {
        if (ws == null || ws.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (W w : ws) sb.append(w.text());
        String t = sb.toString().replaceAll("[Oo]", "0").replaceAll("[IlL|!\\]\\[]", "1").replaceAll("[Ss$]", "5")
                .replaceAll("[Zz]", "2").replaceAll("[B]", "8").replaceAll("[^0-9.]", "");
        if (t.isEmpty()) return null;
        try {
            double v = Double.parseDouble(t.endsWith(".") ? t.substring(0, t.length() - 1) : t);
            return v >= 0 && v < 100000 ? v : null;
        } catch (NumberFormatException e) { return null; }
    }

    private static void addMoney(List<List<Double>> into, List<W> ws) {
        if (ws == null || ws.isEmpty()) return;
        into.addAll(money(ws));
    }

    /** Amounts in a cell: pieces close together are one number ("538" "86" → 538.86). Each with its possible readings. */
    static List<List<Double>> money(List<W> ws) {
        List<List<Double>> out = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        W prev = null;
        for (W w : ws) {
            String t = w.text();
            if (digits(t) == 0 && !t.matches("[OoIl]{2,}")) { prev = null; continue; }
            if (prev != null && w.x() - prev.right() < 1.0 * Math.max(w.h(), prev.h()) && !parts.isEmpty()) {
                String last = parts.remove(parts.size() - 1);
                String d = t.replaceAll("[^0-9Oo]", "");
                parts.add(d.length() == 2 && !last.matches(".*[.,:]\\d*$") ? last + "." + d : last + t);
            } else parts.add(t);
            prev = w;
        }
        for (String p : parts) {
            List<Double> c = moneyReadings(p);
            if (!c.isEmpty()) out.add(c);
        }
        return out;
    }

    /** The values a printed amount can be: "235:oo" → 235.00; "277774" → 277774 or 2777.74; "10,126" → 10126. */
    static List<Double> moneyReadings(String raw) {
        String t = raw.trim().replaceAll("^[^0-9OoIl]+|[^0-9Oo]+$", "");
        t = t.replaceAll("(?<=\\d)[Oo]|[Oo](?=\\d)|^[Oo]+$", "0");
        t = t.replaceAll("(?<=\\d)[Oo]", "0").replaceAll("[Oo]", "0");
        t = t.replaceAll("(?<=\\d)[Il|](?=\\d)", "1");
        t = t.replaceAll(",(?=\\d{3}(\\D|$))", "");          // thousands
        t = t.replaceAll("[,:;'](?=\\d{1,2}$)", ".");       // 235:00, 538,86
        t = t.replaceAll("[^0-9.]", "");
        int dot = t.lastIndexOf('.');
        if (dot >= 0) t = t.substring(0, dot).replace(".", "") + t.substring(dot);
        List<Double> out = new ArrayList<>();
        if (t.isEmpty() || t.equals(".")) return out;
        try {
            double v = Double.parseDouble(t);
            out.add(v);
            if (dot < 0 && t.length() >= 3) out.add(v / 100);   // the decimal point was not read
        } catch (NumberFormatException ignored) { }
        return out;
    }

    private static final Pattern EXPIRY = Pattern.compile("^[^0-9]{0,2}(\\d{1,2})[/\\-.](\\d{2}|\\d{4})[^0-9]{0,2}$");

    /** "12/28", "09-2027", "1/27" → "12/2028"; null when the word is not an expiry. */
    static String expiry(String word) {
        String t = word.trim().replaceAll("[Oo]", "0");
        Matcher m = EXPIRY.matcher(t);
        if (!m.matches()) {
            // a pen mark read as an extra first digit: "109/27"
            Matcher m2 = Pattern.compile("^\\d(\\d{2})[/\\-](\\d{2}|\\d{4})$").matcher(t);
            if (!m2.matches()) return null;
            m = EXPIRY.matcher(m2.group(1) + "/" + m2.group(2));
            if (!m.matches()) return null;
        }
        int month = Integer.parseInt(m.group(1));
        int year = Integer.parseInt(m.group(2));
        if (year < 100) year += 2000;
        if (month < 1 || month > 12 || year < 2020 || year > 2045) return null;
        return String.format("%02d/%d", month, year);
    }

    private static final Pattern STRENGTH = Pattern.compile("(?i)^([0-9IlOo]+)(MG|ML|MCG|GM|G|S|'S|X[0-9IlOo]+S?)$");

    /** The name as printed, with the reader's usual slips in strengths fixed ("IOMG" → "10MG"). */
    static String cleanName(List<W> ws) {
        StringBuilder sb = new StringBuilder();
        List<String> parts = new ArrayList<>();
        for (W w : ws) {
            String t = w.text().replaceAll("^[^A-Za-z0-9(]+", "").replaceAll("[^A-Za-z0-9).%+'/-]+$", "");
            if (!t.isEmpty()) parts.add(t);
        }
        // a stray mark before the name ("g PEROXA": the serial 9 half read)
        if (parts.size() > 1 && parts.get(0).length() == 1 && letters(parts.get(1)) >= 3) parts.remove(0);
        for (String t : parts) {
            int dash = t.lastIndexOf('-');
            String head = dash > 0 ? t.substring(0, dash + 1) : "", tail = dash > 0 ? t.substring(dash + 1) : t;
            Matcher m = STRENGTH.matcher(tail);
            if (m.matches() && m.group(1).matches(".*[IlOo].*") && m.group(1).matches(".*[0-9IlOo]{2,}.*|[IlOo]")) {
                t = head + m.group(1).replaceAll("[Il]", "1").replaceAll("[Oo]", "0") + m.group(2);
            }
            sb.append(sb.length() > 0 ? " " : "").append(t);
        }
        return sb.toString().toUpperCase(Locale.ROOT).trim();
    }

    private static String join(List<W> ws) {
        if (ws == null) return "";
        StringBuilder sb = new StringBuilder();
        for (W w : ws) sb.append(sb.length() > 0 ? " " : "").append(w.text());
        return sb.toString();
    }

    // ── making the numbers agree ─────────────────────────────────────────────

    private static boolean near(double a, double b) {
        return Math.abs(a - b) <= Math.max(1.0, 0.006 * Math.abs(b));
    }

    private static List<Double> flat(List<List<Double>> cands) {
        List<Double> out = new ArrayList<>();
        for (List<Double> c : cands) out.addAll(c);
        return out;
    }

    private static double r2(double v) { return Math.round(v * 100) / 100.0; }

    /** Picks the readings that agree (Qty × Rate less Disc % = Amount) and works out what is missing. */
    static void solve(Item it) {
        if (it.qty == null && it.totalQty != null) it.qty = it.totalQty - (it.bonus == null ? 0 : it.bonus);
        List<Double> rateRead = flat(it.rates);
        if (it.qty == null && it.packs != null && it.packs > 0 && rateRead.isEmpty()) { it.qty = it.packs; it.unclear.add("qty"); }
        List<Double> rates = flat(it.rates), amounts = flat(it.amounts), grosses = flat(it.grosses);
        List<Double> discs = new ArrayList<>(flat(it.discs));
        discs.removeIf(d -> d < 0 || d > 100);
        List<Double> discTry = new ArrayList<>(discs);
        if (!discTry.contains(0.0)) discTry.add(0.0);
        Double q = it.qty;
        boolean done = false;
        String how = null;

        // 1. all three read and they agree
        // (a lost decimal point fits at both scales, 10 × 28058 = 277774: the smaller reading is the printed one)
        if (q != null && q > 0) {
            for (double r : rates) for (double d : discTry) {
                double expect = q * r * (1 - d / 100);
                for (double a : amounts) if (near(expect, a) && (it.amount == null || a < it.amount)) {
                    it.rate = r; it.discPct = d; it.amount = a; done = true; how = "high";
                }
                if (amounts.isEmpty() && d == 0) for (double g : grosses) if (near(q * r, g) && (it.gross == null || g < it.gross)) {
                    it.rate = r; it.discPct = 0.0; it.gross = g; done = true; how = "high";
                }
            }
        }
        // 2. Rate from Gross ÷ Qty (the rate could not be read)
        if (!done && q != null && q > 0 && !grosses.isEmpty()) {
            for (double g : grosses) {
                double r = r2(g / q);
                for (double d : discTry) {
                    boolean amountAgrees = amounts.isEmpty();
                    Double a = null;
                    for (double x : amounts) if (near(g * (1 - d / 100), x) || near(g, x) && d == 0) { amountAgrees = true; a = x; break; }
                    if (amountAgrees) {
                        it.rate = a != null && d == 0 ? r2(a / q) : r; it.gross = g; it.discPct = d; it.amount = a != null ? a : r2(g * (1 - d / 100));
                        done = true;
                        how = rates.stream().anyMatch(x -> near(x, r)) ? "high" : "medium";
                        if (!"high".equals(how)) it.unclear.add("tradePrice");
                        break;
                    }
                }
                if (done) break;
            }
        }
        // 3. one of Rate / Disc % / Qty worked out from the amount
        if (!done && !amounts.isEmpty()) {
            double a = amounts.get(0);
            if (q != null && q > 0 && !discs.isEmpty()) {
                for (double ax : amounts) for (double d : discs) {
                    double r = r2(ax / (q * (1 - d / 100)));
                    if (r > 0 && d < 100) { it.rate = r; it.discPct = d; it.amount = ax; done = true; how = "medium"; it.unclear.add("tradePrice"); break; }
                }
            }
            if (!done && q != null && q > 0 && !rates.isEmpty()) {
                for (double r : rates) for (double ax : amounts) {
                    double d = r2((1 - ax / (q * r)) * 100);
                    if (d >= 0 && d < 60) { it.rate = r; it.discPct = d; it.amount = ax; done = true; how = "medium"; it.unclear.add("discountPct"); break; }
                }
            }
            if (!done && (q == null || q <= 0) && !rates.isEmpty()) {
                for (double r : rates) for (double d : discTry) for (double ax : amounts) {
                    double qq = ax / (r * (1 - d / 100));
                    if (qq >= 1 && qq < 100000 && Math.abs(qq - Math.round(qq)) < 0.02) {
                        it.qty = (double) Math.round(qq); it.rate = r; it.discPct = d; it.amount = ax; done = true; how = "medium";
                        it.unclear.add("qty"); break;
                    }
                }
            }
            if (!done) {
                it.amount = pick(amounts);
                it.unclear.add("net");
            }
        }
        if (!done) {
            if (it.rate == null) it.rate = pick(rates);
            if (it.discPct == null && !discs.isEmpty()) it.discPct = discs.get(0);
            if (it.rate == null) it.unclear.add("tradePrice");
            it.unclear.add("discountPct");
            how = "low";
        }
        if (it.qty == null || it.qty <= 0) { it.unclear.add("qty"); how = "low"; }
        if (it.mrp == null && !it.mrps.isEmpty()) it.mrp = pick(flat(it.mrps));
        if (it.batch.isEmpty()) it.unclear.add("batch");
        if (it.expiry.isEmpty()) it.unclear.add("expiry");
        if (letters(it.name) < 4) it.unclear.add("name");
        it.confidence = how == null ? "low" : how;
        if ("high".equals(it.confidence) && (it.batch.isEmpty() || it.expiry.isEmpty())) it.confidence = "medium";
    }

    /** Without anything to check against: the reading with a decimal point, else the plain number. */
    private static Double pick(List<Double> c) {
        if (c.isEmpty()) return null;
        for (double v : c) if (Math.abs(v * 100 - Math.round(v * 100)) < 1e-6 && v != Math.floor(v)) return v;
        return c.get(0);
    }

    // ── invoice number, date and totals ──────────────────────────────────────

    private static final Pattern INVOICE = Pattern.compile(
            "(?i)\\b(?:invoice|inv|bill)\\.?\\s*(?:no\\.?|number|num|#)?\\s*[^A-Za-z0-9\\s]{0,2}\\s*\\(?\\s*([A-Z]{0,4}[-/]?\\d[A-Z0-9\\-/]{1,18})");
    private static final Pattern INVOICE_GLUED = Pattern.compile("(?i)\\bIN[VW]\\W?\\S?(\\d{3,})");
    private static final Pattern DATE = Pattern.compile("\\b(\\d{1,2})[/\\-.](\\d{1,2})[/\\-.](\\d{4}|\\d{2})\\b");

    /** "23-Dec-2026" → "23-12-2026". */
    private static String monthNames(String t) {
        Matcher m = Pattern.compile("(?i)\\b(\\d{1,2})[-/. ](jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[-/. ](\\d{4}|\\d{2})\\b").matcher(t);
        return m.replaceAll(x -> x.group(1) + "-" + ("janfebmaraprmayjunjulaugsepoctnovdec".indexOf(x.group(2).toLowerCase(Locale.ROOT)) / 3 + 1) + "-" + x.group(3));
    }

    static void headerFields(Result res, List<Row> rows, int headerAt) {
        int upTo = Math.min(rows.size(), Math.max(headerAt, 0));
        if (upTo == 0) upTo = Math.min(rows.size(), 8);
        for (int i = 0; i < upTo && res.invoiceNo.isEmpty(); i++) {
            String t = rows.get(i).text();
            Matcher m = INVOICE.matcher(t);
            if (m.find()) res.invoiceNo = m.group(1).replaceAll("[)\\]]+$", "");
            else {
                Matcher g = INVOICE_GLUED.matcher(t);
                if (g.find()) res.invoiceNo = g.group(1);
            }
        }
        for (int i = 0; i < upTo && res.invoiceDate.isEmpty(); i++) {
            Matcher m = DATE.matcher(monthNames(rows.get(i).text()).replaceAll("[Oo](?=\\d)|(?<=\\d)[Oo]", "0"));
            while (m.find()) {
                try {
                    int d = Integer.parseInt(m.group(1)), mo = Integer.parseInt(m.group(2)), y = Integer.parseInt(m.group(3));
                    if (y < 100) y += 2000;
                    LocalDate date = LocalDate.of(y, mo, d);
                    if (date.getYear() >= 2020 && !date.isAfter(LocalDate.now().plusDays(2))) { res.invoiceDate = date.toString(); break; }
                } catch (Exception ignored) { }
            }
        }
    }

    private static final Pattern EXTRA = Pattern.compile("(?i)(advance|withholding|w\\.?h\\.?t\\b|236\\s*[gh]|freight|cartage)");
    private static final Pattern NET = Pattern.compile("(?i)(inv(oice)?\\.?\\s*total|net\\s*payable|bill\\s*amount|grand\\s*total|total\\s*payable|net\\s*amount|amount\\s*payable|net\\s*total|invoice\\s*amount)");
    private static final Pattern PREVIOUS = Pattern.compile("(?i)(pr[eo]?v(ious)?\\.?|old|last)\\s*bal");
    private static final Pattern ITEMS = Pattern.compile("(?i)\\b(?:items?(?:\\s*purchased?)?|total\\s*products?)\\s*[:;]?\\s*(\\d{1,3})\\b");

    static void totals(Result res, List<Row> rows, int from) {
        double lines = res.linesSoFar;
        for (Item it : res.items) if (it.amount != null) lines += it.amount;
        res.linesSoFar = lines;
        for (int i = Math.max(0, from); i < rows.size(); i++) {
            Row r = rows.get(i);
            String t = r.text();
            List<W> nums = new ArrayList<>();
            for (W w : r.words) if (digits(w.text()) >= 2) nums.add(w);
            Matcher items = ITEMS.matcher(t);
            if (res.itemCount == 0 && items.find()) res.itemCount = Integer.parseInt(items.group(1));
            if (nums.isEmpty()) continue;
            List<Double> lastCands = moneyReadings(nums.get(nums.size() - 1).text());
            if (lastCands.isEmpty()) continue;
            if (EXTRA.matcher(t).find()) {
                if (res.extraCharges == 0) res.extraCharges = pick(lastCands);
            } else if (PREVIOUS.matcher(t).find()) {
                if (res.previousBalance == 0) res.previousBalance = pick(lastCands);
            } else if (NET.matcher(t).find() && res.net == 0) {
                double expect = lines + res.extraCharges;
                double best = lastCands.get(0);
                for (double c : lastCands) if (Math.abs(c - expect) < Math.abs(best - expect)) best = c;
                res.net = best;
            }
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    static double median(List<Double> v) {
        if (v.isEmpty()) return 0;
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        return s.get(s.size() / 2);
    }
}
