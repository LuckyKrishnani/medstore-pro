package com.medstore.scan;

import com.medstore.model.OcrPage;
import com.medstore.model.ScanUpload;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads a bill from the words the PC's own text reader found — free, offline, no key.
 * Less sure than an online reading service, so every line it is not sure of is marked for checking.
 */
public final class OcrBillReader implements BillReader {

    public static final String NAME = "offline";

    /** One OCR page and the bill page (1-based) it belongs to. */
    record Source(int billPage, OcrPage ocr) {}

    private final List<Source> sources;

    private OcrBillReader(List<Source> sources) { this.sources = sources; }

    /** The reader for these uploads, or null when the PC sent no OCR words (not Windows, or reading failed there). */
    public static OcrBillReader of(List<ScanUpload> files) {
        List<Source> out = new ArrayList<>();
        int billPage = 0;
        for (ScanUpload f : files) {
            if (f.ocr == null || f.ocr.isEmpty()) { billPage++; continue; }
            boolean pdf = f.ocr.size() > 1 || (f.fileName != null && f.fileName.toLowerCase().endsWith(".pdf"));
            if (pdf) {
                // a PDF is one stored page: all its OCR pages belong to page 1 of the bill
                billPage++;
                for (OcrPage p : f.ocr) if (p.words != null && !p.words.isEmpty()) out.add(new Source(billPage, p));
            } else {
                billPage++;
                OcrPage p = f.ocr.get(0);
                if (p.words != null && !p.words.isEmpty()) out.add(new Source(billPage, p));
            }
        }
        return out.isEmpty() ? null : new OcrBillReader(out);
    }

    @Override
    public Result read(List<Page> pages) throws BillReadException {
        List<BillReading.Line> lines = new ArrayList<>();
        List<BillReading.PageTurn> turns = new ArrayList<>();
        String invoiceNo = "", invoiceDate = "";
        double net = 0, extra = 0, previous = 0;
        int itemCount = 0;
        OcrBillParser.Result before = null;
        for (Source s : sources) {
            OcrBillParser.Result r = OcrBillParser.parse(s.ocr(), before);
            before = r;            // its columns and line amounts carry on to the next page
            Page stored = s.billPage() >= 1 && s.billPage() <= pages.size() ? pages.get(s.billPage() - 1) : null;
            boolean pdf = stored == null || stored.pdf();
            int turn = Math.floorMod(s.ocr().turn, 360);
            if (!pdf && turn != 0 && turns.stream().noneMatch(t -> t.page() == s.billPage())) {
                turns.add(new BillReading.PageTurn(s.billPage(), turn));
            }
            for (OcrBillParser.Item it : r.items) {
                int[] box = pdf ? new int[4] : box(it, r, turn, stored.width(), stored.height());
                lines.add(new BillReading.Line(it.name, "", it.pack, it.itemCode.length() >= 8 ? it.itemCode : "", it.batch, it.expiry,
                        nz(it.qty), nz(it.bonus), nz(it.rate), nz(it.mrp), nz(it.discPct), nz(it.taxPct), nz(it.gross),
                        nz(it.discAmount), nz(it.salesTax), nz(it.furtherTax), nz(it.advanceTax), nz(it.amount),
                        it.confidence, new ArrayList<>(it.unclear), s.billPage(), box[0], box[1], box[2], box[3]));
            }
            if (invoiceNo.isEmpty()) invoiceNo = r.invoiceNo;
            if (invoiceDate.isEmpty()) invoiceDate = r.invoiceDate;
            if (r.net > 0) net = r.net;
            if (r.extraCharges > 0) extra = r.extraCharges;
            if (r.previousBalance > 0) previous = r.previousBalance;
            if (r.itemCount > 0) itemCount = r.itemCount;
        }
        if (lines.isEmpty()) {
            throw new BillReadException("No bill lines could be found in the photo. Take the photo straight from above, in good "
                    + "light, with the whole bill in it — or enter the lines by hand.");
        }
        long unsure = lines.stream().filter(l -> !"high".equals(l.confidence())).count();
        String notes = "Read offline by this PC's own text reader (free). Check each line against the photo"
                + (unsure > 0 ? "; " + unsure + " of " + lines.size() + " lines could not be fully confirmed." : ".");
        BillReading reading = new BillReading(new BillReading.Distributor("", "", ""), invoiceNo, invoiceDate, lines,
                new BillReading.Totals(0, 0, 0, extra, 0, net, previous, itemCount), turns, notes);
        String raw;
        try { raw = BillJson.JSON.writeValueAsString(reading); } catch (Exception e) { raw = null; }
        return new Result(reading, raw, NAME);
    }

    private static double nz(Double v) { return v == null ? 0 : v; }

    /**
     * The line's box on the stored page as it was received (before it is turned upright), in that page's pixels:
     * {x_left, x_right, y_top, y_bottom}. The OCR positions are on the upright page.
     */
    static int[] box(OcrBillParser.Item it, OcrBillParser.Result r, int turn, int storedW, int storedH) {
        if (r.width <= 0 || r.height <= 0 || it.x2 <= it.x1) return new int[4];
        double[][] corners = {{it.x1 / r.width, it.y1 / r.height}, {it.x2 / r.width, it.y2 / r.height}};
        double minX = 1, minY = 1, maxX = 0, maxY = 0;
        for (double[] c : corners) {
            double[] o = unturn(c[0], c[1], turn);
            minX = Math.min(minX, o[0]); maxX = Math.max(maxX, o[0]);
            minY = Math.min(minY, o[1]); maxY = Math.max(maxY, o[1]);
        }
        return new int[]{(int) Math.round(minX * storedW), (int) Math.round(maxX * storedW),
                (int) Math.round(minY * storedH), (int) Math.round(maxY * storedH)};
    }

    /** A point on the upright page (0..1) → the same point on the page as received, turned {@code turn}° clockwise to read. */
    static double[] unturn(double x, double y, int turn) {
        return switch (turn) {
            case 90 -> new double[]{y, 1 - x};
            case 180 -> new double[]{1 - x, 1 - y};
            case 270 -> new double[]{1 - y, x};
            default -> new double[]{x, y};
        };
    }
}
