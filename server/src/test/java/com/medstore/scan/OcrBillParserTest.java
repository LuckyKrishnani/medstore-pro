package com.medstore.scan;

import com.medstore.model.OcrPage;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The offline bill reader on what Windows OCR really read from two phone photos of distributor bills
 * (customer details blanked): a table bill photographed sideways, and a thermal receipt with pen marks.
 */
class OcrBillParserTest {

    static OcrPage load(String name) throws Exception {
        OcrPage p = new OcrPage();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                OcrBillParserTest.class.getResourceAsStream("/ocr/" + name), StandardCharsets.UTF_8))) {
            String s;
            while ((s = r.readLine()) != null) {
                String[] f = s.split("\t", -1);
                if (f[0].equals("P")) {
                    p.page = Integer.parseInt(f[1]); p.turn = Integer.parseInt(f[2]);
                    p.width = Double.parseDouble(f[3]); p.height = Double.parseDouble(f[4]);
                } else if (f[0].equals("W") && f.length >= 7) {
                    p.words.add(new OcrPage.Word(f[6], Double.parseDouble(f[2]), Double.parseDouble(f[3]),
                            Double.parseDouble(f[4]), Double.parseDouble(f[5]), Integer.parseInt(f[1])));
                }
            }
        }
        return p;
    }

    static void print(OcrBillParser.Result r) {
        System.out.println("header=" + r.headerFound + " inv=" + r.invoiceNo + " date=" + r.invoiceDate + " net=" + r.net
                + " extra=" + r.extraCharges + " items=" + r.itemCount);
        for (OcrBillParser.Item it : r.items) {
            System.out.printf("  %-32s b=%-10s e=%-8s q=%s bon=%s r=%s d=%s a=%s g=%s %s %s%n", it.name, it.batch, it.expiry,
                    it.qty, it.bonus, it.rate, it.discPct, it.amount, it.gross, it.confidence, it.unclear);
        }
    }

    private static OcrBillParser.Item find(List<OcrBillParser.Item> items, String start) {
        return items.stream().filter(i -> i.name.startsWith(start)).findFirst()
                .orElseThrow(() -> new AssertionError("no line " + start));
    }

    @Test void tableBillPhotographedSideways() throws Exception {
        OcrBillParser.Result r = OcrBillParser.parse(load("bill1.tsv"));
        print(r);
        assertTrue(r.headerFound);
        assertEquals("15902", r.invoiceNo);
        assertEquals("2026-03-19", r.invoiceDate);
        assertEquals(10, r.items.size());
        assertEquals(10, r.itemCount);
        OcrBillParser.Item bpan = find(r.items, "B-PAN PLUS");
        assertEquals("BPT0426", bpan.batch);
        assertEquals("12/2028", bpan.expiry);
        assertEquals(5.0, bpan.qty);
        assertEquals(235.0, bpan.rate, 0.001);          // pen mark over the rate: Gross 1175 ÷ Qty 5
        assertEquals(1175.0, bpan.amount, 0.001);
        OcrBillParser.Item rimel = find(r.items, "RIMEL");
        assertEquals(298.13, rimel.rate, 0.001);
        assertEquals("10/2027", rimel.expiry);
        assertEquals("10MG", find(r.items, "MONTICEL").name.split(" ")[1], "IOMG read as 10MG");
        assertEquals(50.38, r.extraCharges, 0.001);     // advance tax u/s 236H
        assertEquals(10126.0, r.net, 0.001);
        long sure = r.items.stream().filter(i -> !"low".equals(i.confidence)).count();
        assertTrue(sure >= 8, "most lines add up: " + sure);
    }

    @Test void thermalReceiptWithNumbersUnderTheName() throws Exception {
        OcrBillParser.Result r = OcrBillParser.parse(load("bill2.tsv"));
        print(r);
        assertTrue(r.headerFound);
        assertEquals("2026-03-19", r.invoiceDate);
        assertTrue(r.items.size() >= 9, "lines: " + r.items.size());
        OcrBillParser.Item sangobion = find(r.items, "SANGOBION");
        assertEquals(10.0, sangobion.qty);
        assertEquals(280.58, sangobion.rate, 0.001);     // read as 28058: decimal point restored
        assertEquals(1.0, sangobion.discPct, 0.001);
        assertEquals(2777.74, sangobion.amount, 0.001);
        assertEquals(java.util.Set.of("batch", "expiry"), sangobion.unclear);   // the receipt prints neither; the numbers add up
        assertEquals("medium", sangobion.confidence);
        OcrBillParser.Item sakoon = find(r.items, "SAKOON");
        assertEquals(538.86, sakoon.amount, 0.001);      // "538" "86"
        assertEquals(12.0, sakoon.discPct, 0.001);       // "1200"
        // the qty (2) was not read at all and the rate is smudged: left for the person checking, not guessed
        assertTrue(sakoon.unclear.contains("qty"));
        assertEquals("low", sakoon.confidence);
        assertTrue(r.items.stream().noneMatch(i -> i.name.contains("PKT")), "the neighbouring bill is left out");
        assertEquals(134804.0, r.net, 0.001);            // Bill Amount, not the gross with the old balance
    }


    @Test void nextPageWithoutColumnNamesUsesThePageBefore() throws Exception {
        OcrPage first = load("bill1.tsv");
        OcrBillParser.Result one = OcrBillParser.parse(first);
        // page 2 of the same bill: the item rows only (no shop details, no column names)
        OcrPage next = new OcrPage();
        next.width = first.width; next.height = first.height; next.turn = first.turn;
        double top = Double.MAX_VALUE;
        for (OcrPage.Word w : first.words) if (w.text.equals("B-PAN")) top = w.y - 5;
        for (OcrPage.Word w : first.words) if (w.y >= top) next.words.add(w);
        OcrBillParser.Result two = OcrBillParser.parse(next, one);
        assertFalse(two.headerFound);
        assertTrue(two.continued);
        assertEquals(10, two.items.size());
        assertEquals(1175.0, find(two.items, "B-PAN PLUS").amount, 0.001);
        assertTrue(OcrBillParser.parse(next).items.stream().filter(i -> !"low".equals(i.confidence)).count()
                <= two.items.stream().filter(i -> !"low".equals(i.confidence)).count());
    }
    @Test void aBillOfTwoPhotosIsReadAsOneBill() throws Exception {
        OcrPage first = load("bill1.tsv"), whole = load("bill1.tsv");
        // page 1: the head and the first five items; page 2: the other items and the totals, no column names
        double cut = whole.words.stream().filter(w -> w.text.startsWith("DECIDONE")).findFirst().orElseThrow().y - 5;
        OcrPage second = new OcrPage();
        second.width = whole.width; second.height = whole.height; second.turn = whole.turn;
        for (OcrPage.Word w : whole.words) if (w.y >= cut) second.words.add(w);
        first.words.removeIf(w -> w.y >= cut);
        com.medstore.model.ScanUpload one = new com.medstore.model.ScanUpload("1.jpg", ""), two = new com.medstore.model.ScanUpload("2.jpg", "");
        one.ocr = List.of(first);
        two.ocr = List.of(second);
        BillReading r = OcrBillReader.of(List.of(one, two)).read(List.of(
                new BillReader.Page(1, "image/jpeg", new byte[0], 1200, 1600),
                new BillReader.Page(2, "image/jpeg", new byte[0], 1200, 1600))).reading();
        assertEquals("15902", r.invoiceNo());                       // from page 1
        assertEquals(10126.0, r.totals().net(), 0.001);              // from the last page
        assertEquals(10, r.lines().size());
        assertEquals(5, r.lines().stream().filter(l -> l.page() == 1).count());
        assertEquals(5, r.lines().stream().filter(l -> l.page() == 2).count());
        assertEquals(10075.88, r.lines().stream().mapToDouble(BillReading.Line::netAmount).sum(), 0.05);
    }

    @Test void numbersAndExpiries() {
        assertEquals(List.of(235.0), OcrBillParser.moneyReadings("235:oo"));
        assertEquals(List.of(277774.0, 2777.74), OcrBillParser.moneyReadings("277774"));
        assertEquals(List.of(10126.0, 101.26), OcrBillParser.moneyReadings("10,126"));
        assertEquals(List.of(1175.0), OcrBillParser.moneyReadings("1175.00:"));
        assertEquals("12/2028", OcrBillParser.expiry("12/28"));
        assertEquals("09/2027", OcrBillParser.expiry("109/27"));
        assertNull(OcrBillParser.expiry("002/001/25"));
        assertNull(OcrBillParser.expiry("19/03/2026"));
        assertEquals(OcrBillParser.Col.RATE, OcrBillParser.headerType("PricelG8T"));
        assertEquals(OcrBillParser.Col.QTY, OcrBillParser.headerType("Qty"));
    }

    @Test void boxesGoBackToThePageAsReceived() {
        // turned 270° to read: the upright top-left corner is the received page's top-right
        assertArrayEquals(new double[]{1, 0}, OcrBillReader.unturn(0, 0, 270), 1e-9);
        assertArrayEquals(new double[]{0, 1}, OcrBillReader.unturn(0, 0, 90), 1e-9);
        assertArrayEquals(new double[]{0.25, 0.5}, OcrBillReader.unturn(0.25, 0.5, 0), 1e-9);
    }
    // ── the reader that comes with the app, on WhatsApp photos of real bills (shop and customer removed) ──

    private static void line(OcrBillParser.Result r, String name, double qty, double rate, double disc, double adv, double net) {
        OcrBillParser.Item it = find(r.items, name);
        assertEquals(qty, it.qty, name);
        assertEquals(rate, it.rate, 0.001, name);
        assertEquals(disc, it.discAmount == null ? 0 : it.discAmount, 0.001, name);
        assertEquals(adv, it.advanceTax == null ? 0 : it.advanceTax, 0.011, name);
        assertEquals(net, it.amount, 0.02, name);
    }

    /** Headings unreadable, discount and advance tax in rupees, cells run together, the paisas half lost. */
    @Test void mullerBillReadByItsNumbersAlone() throws Exception {
        OcrBillParser.Result r = OcrBillParser.parse(load("muller.tsv"));
        print(r);
        assertEquals(17, r.items.size());
        line(r, "CIPESTA", 3, 382.50, 0, 5.74, 1153.24);
        line(r, "AMCLAV", 6, 230.35, 0, 6.91, 1389.01);                   // rate read as "30.3", gross as "182.18"
        line(r, "CEFIGET 200", 3, 510, 0, 7.65, 1537.65);
        line(r, "EBAGET", 3, 280.50, 0, 4.21, 845.71);
        assertEquals("025T76", find(r.items, "EBAGET").batch);            // printed into the quantity: "3025T76_0C7-28"
        assertEquals("10/2028", find(r.items, "EBAGET").expiry);
        line(r, "CLARITEK", 3, 444.41, 0, 6.67, 1339.90);
        line(r, "RISEK INFUSION", 120, 495.55, 14866.50, 223.00, 44822.50);
        line(r, "FEXET", 3, 340, 51, 4.85, 973.85);
        assertTrue(find(r.items, "FEXET").unclear.isEmpty());
        // what the photo no longer shows is asked for, not made up
        assertTrue(find(r.items, "KETOROGET").unclear.containsAll(List.of("net", "expiry")));
        assertTrue(find(r.items, "NEXUM").unclear.contains("discountPct"));
        assertTrue(r.items.stream().noneMatch(i -> i.name.contains("TOTAL") || i.name.contains("PAGE")));
    }

    /** The values stand one column away from their headings; no expiry is printed. */
    @Test void premierBillWithShiftedColumns() throws Exception {
        OcrBillParser.Result r = OcrBillParser.parse(load("premier.tsv"));
        print(r);
        assertEquals("26725", r.invoiceNo);
        assertEquals(2, r.items.size());
        line(r, "ACTIM", 15, 162.21, 0, 0, 2433.15);
        line(r, "PLATRID", 10, 204, 0, 0, 2040);
        assertEquals("002P010", r.items.get(0).batch);
        assertTrue(r.items.get(0).unclear.contains("expiry"));
        assertEquals(20.13, r.extraCharges, 0.001);
        assertEquals(4493, r.net, 0.001);
    }

    @Test void theFirstTwoBillsFromTheirPhotos() throws Exception {
        OcrBillParser.Result one = OcrBillParser.parse(load("bill1-photo.tsv"));
        print(one);
        assertEquals(10, one.items.size());
        assertEquals(10075.88, one.items.stream().mapToDouble(i -> i.amount).sum(), 0.005);
        assertEquals(10126, one.net, 0.001);
        assertEquals(50.38, one.extraCharges, 0.001);
        assertTrue(one.items.stream().noneMatch(i -> i.batch.isEmpty() || i.expiry.isEmpty()));
        assertEquals("B-PAN PLUS TAB 10X10S", one.items.get(0).name);
        OcrBillParser.Result two = OcrBillParser.parse(load("bill2-photo.tsv"));
        print(two);
        assertEquals(10, two.items.size());
        for (OcrBillParser.Item i : two.items) {
            assertEquals(i.amount, i.qty * i.rate * (1 - i.discPct / 100), 0.02, i.name);
        }
        assertEquals(12, find(two.items, "SAKOON").discPct, 0.001);
        assertEquals(2, find(two.items, "SAKOON").qty, 0.001);
    }
}
