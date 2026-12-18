package com.medstore.service;

import net.sourceforge.tess4j.Tesseract;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.RescaleOp;
import java.io.File;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scans a distributor bill photo (Premier / Pakistani pharma format) via
 * Tesseract OCR and extracts all line items.
 *
 * Premier bill column order:
 *   S.No  ItemCode  [•]Name  M.R.P.  TP  Qty  Bon  Batch/Expiry  Amount …
 *
 * Parsing is done in two independent steps so that OCR noise in one column
 * does not block the entire line from being recognised:
 *   Step A — find lines that start with S.No + ItemCode (the reliable anchor)
 *   Step B — on each such line, extract Batch/Expiry, then Name, then numbers
 */
public class BillScanService {

    private static final Logger log = LoggerFactory.getLogger(BillScanService.class);

    // ── Tesseract install paths ───────────────────────────────────────────────
    private static final String[] TESS_PATHS = {
        "C:/Program Files/Tesseract-OCR",
        "C:/Program Files (x86)/Tesseract-OCR",
        System.getProperty("user.home") + "/AppData/Local/Programs/Tesseract-OCR",
        System.getProperty("user.home") + "/AppData/Local/Tesseract-OCR",
        "C:/Tesseract-OCR"
    };

    // ── Premier format: S.No (1-3d) + ItemCode (3-6d) ───────────────────────
    private static final Pattern LINE_ANCHOR = Pattern.compile(
        "^\\s*(\\d{1,3})\\s+(\\d{3,6})\\s+"
    );

    // ── Generic format: S# (1-2d) + Name directly (M5125 / 5624 style) ─────
    // e.g. "1 BECEFOL 25S 822617XV 02/27 331.50 15 1"
    private static final Pattern LINE_ANCHOR_NOCODE = Pattern.compile(
        "^\\s*(\\d{1,2})\\s+([A-Z][A-Z0-9 .:+\\-/%()*&']{2,60}?)\\s+([A-Z0-9]{3,10})\\s*/?\\s*(\\d{1,2}[-/]\\d{2,4})\\s+([\\d.,]+)\\s+(\\d+)"
    );

    // ── Batch + expiry ────────────────────────────────────────────────────────
    // Slash between batch and expiry is OPTIONAL — many bills just use a space.
    // Examples: "25999/11-28"  "25999 /11-28"  "002N011 9-27"  "822617XV 02/27"
    private static final Pattern BATCH_EXPIRY = Pattern.compile(
        "\\b([A-Z0-9]{2,10})\\s*[/\\\\]?\\s*(\\d{1,2}[-/]\\d{2,4})\\b"
    );

    // ── Company header: "10034  HIGHNOON LABORATORIES LTD" ───────────────────
    private static final Pattern COMPANY_LINE = Pattern.compile(
        "^\\s*\\d{4,6}\\s+([A-Z][A-Z0-9 &.()/\\-]{4,80})\\s*$",
        Pattern.CASE_INSENSITIVE
    );

    // ── Public result DTO ─────────────────────────────────────────────────────
    public static class ScannedItem {
        public String     itemCode      = "";
        public String     medicineName  = "";
        public BigDecimal purchasePrice = BigDecimal.ZERO;
        public BigDecimal qty           = BigDecimal.ONE;
        public BigDecimal bonusQty      = BigDecimal.ZERO;
        public String     batchNumber   = "";
        public LocalDate  expiryDate    = null;
        public String     companyName   = "";

        @Override public String toString() { return medicineName; }
    }

    // ── Public entry point ────────────────────────────────────────────────────
    public List<ScannedItem> scan(File imageFile) throws Exception {
        BufferedImage img = ImageIO.read(imageFile);
        if (img == null)
            throw new Exception("Cannot read image file: " + imageFile.getName());

        img = preprocess(img);

        String tessPath = findTesseractPath();
        if (tessPath == null)
            throw new Exception(
                "Tesseract OCR is not installed.\n\n" +
                "Download from:\nhttps://github.com/UB-Mannheim/tesseract/wiki\n\n" +
                "Install to: C:\\Program Files\\Tesseract-OCR\n" +
                "Then restart the application."
            );

        // Try multiple PSM modes; return whichever yields the most items
        String text3  = runOcr(img, tessPath, 3);   // auto-page seg
        String text6  = runOcr(img, tessPath, 6);   // uniform block
        String text4  = runOcr(img, tessPath, 4);   // single column
        String text11 = runOcr(img, tessPath, 11);  // sparse text

        List<ScannedItem> r3  = parseLines(text3);
        List<ScannedItem> r6  = parseLines(text6);
        List<ScannedItem> r4  = parseLines(text4);
        List<ScannedItem> r11 = parseLines(text11);

        log.info("PSM-3→{} | PSM-6→{} | PSM-4→{} | PSM-11→{}", r3.size(), r6.size(), r4.size(), r11.size());

        return java.util.stream.Stream.of(r3, r6, r4, r11)
            .max(java.util.Comparator.comparingInt(java.util.List::size))
            .orElse(new java.util.ArrayList<>());
    }

    // ── OCR runner ────────────────────────────────────────────────────────────
    private String runOcr(BufferedImage img, String tessPath, int psm) {
        try {
            Tesseract tess = new Tesseract();
            tess.setDatapath(tessPath + "/tessdata");
            tess.setLanguage("eng");
            tess.setPageSegMode(psm);
            tess.setOcrEngineMode(1); // LSTM neural net
            log.info("Running OCR (PSM {}) on preprocessed image …", psm);
            String text = tess.doOCR(img);
            log.info("PSM {} → {} chars", psm, text.length());
            log.debug("PSM {} raw OCR:\n{}", psm, text);
            return text;
        } catch (Exception e) {
            log.warn("OCR PSM {} failed: {}", psm, e.getMessage());
            return "";
        }
    }

    // ── Image pre-processing ──────────────────────────────────────────────────
    private BufferedImage preprocess(BufferedImage src) {
        // 1. Scale up to at least 3000 px wide
        int targetW = Math.max(src.getWidth(), 3000);
        double scale = (double) targetW / src.getWidth();
        int w = (int)(src.getWidth()  * scale);
        int h = (int)(src.getHeight() * scale);

        BufferedImage scaled = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = scaled.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                           RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING,
                           RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();

        // 2. Grayscale
        BufferedImage gray = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g2 = gray.createGraphics();
        g2.drawImage(scaled, 0, 0, null);
        g2.dispose();

        // 3. Contrast boost — helps overcome watermark and uneven lighting
        RescaleOp contrast = new RescaleOp(1.6f, -40f, null);
        gray = contrast.filter(gray, null);

        // 4. Binarize — pure B&W removes watermark bleed-through
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int p = gray.getRaster().getSample(x, y, 0);
                gray.getRaster().setSample(x, y, 0, p < 150 ? 0 : 255);
            }
        }

        return gray;
    }

    // ── Bill text parser ──────────────────────────────────────────────────────
    private List<ScannedItem> parseLines(String rawText) {
        List<ScannedItem> items = new ArrayList<>();
        String currentCompany = "";

        // Merge continuation lines: OCR often splits one table row across
        // multiple physical lines. We rejoin any line that does NOT start
        // with a 1-3 digit S.No back onto the previous line.
        String text = normalizeOcr(rawText);
        text = mergeItemLines(text);
        log.debug("Merged OCR text:\n{}", text);

        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;

            // ── Detect company header ────────────────────────────────────────
            Matcher cm = COMPANY_LINE.matcher(line);
            if (cm.matches()) {
                currentCompany = cm.group(1).trim();
                log.debug("Company → {}", currentCompany);
                continue;
            }

            // ── Step A: detect line format ────────────────────────────────────
            Matcher anchor       = LINE_ANCHOR.matcher(line);
            Matcher anchorNoCode = LINE_ANCHOR_NOCODE.matcher(line);

            ScannedItem item = null;

            if (anchor.find()) {
                // ── PREMIER format: S.No + ItemCode ──────────────────────────
                String itemCode = anchor.group(2);
                String rest     = line.substring(anchor.end());

                Matcher be = BATCH_EXPIRY.matcher(rest);
                if (!be.find()) { log.debug("No batch/expiry (Premier): {}", line); continue; }

                String    batch        = be.group(1).trim();
                LocalDate exp          = parseExpiry(be.group(2));
                String    beforeBatch  = rest.substring(0, be.start()).trim();
                String    medicineName = extractName(beforeBatch);
                if (medicineName.isEmpty()) continue;

                // Numbers between name and batch: MRP, TP, Qty, Bonus
                String numsOnly = beforeBatch.replaceFirst(Pattern.quote(medicineName), "").trim();
                List<BigDecimal> nums = extractNumbers(numsOnly);

                BigDecimal tp = BigDecimal.ZERO, qty = BigDecimal.ONE, bonus = BigDecimal.ZERO;
                for (BigDecimal n : nums) { if (n.compareTo(BigDecimal.ZERO) > 0) { tp = n; break; } }
                if (nums.size() >= 2) { qty = nums.get(nums.size() - 2); bonus = nums.get(nums.size() - 1); }
                else if (nums.size() == 1) qty = nums.get(0);
                if (qty.compareTo(BigDecimal.ZERO) <= 0) qty = BigDecimal.ONE;
                if (tp.compareTo(BigDecimal.ZERO) <= 0) { log.debug("tp=0 (Premier): {}", line); continue; }

                item = new ScannedItem();
                item.itemCode = itemCode; item.medicineName = medicineName;
                item.purchasePrice = tp; item.qty = qty; item.bonusQty = bonus;
                item.batchNumber = batch; item.expiryDate = exp;

            } else if (anchorNoCode.find()) {
                // ── GENERIC format (M5125/5624): S# + Name + Batch Expiry + TP ─
                // Groups: 1=S#, 2=Name, 3=Batch, 4=Expiry, 5=TP, 6=Qty
                String medicineName = anchorNoCode.group(2).trim();
                String batch        = anchorNoCode.group(3).trim();
                LocalDate exp       = parseExpiry(anchorNoCode.group(4));
                BigDecimal tp       = parseDec(anchorNoCode.group(5));
                BigDecimal qty      = parseDec(anchorNoCode.group(6));

                // Bonus: next integer after qty in the remaining text
                String afterQty = line.substring(anchorNoCode.end()).trim();
                BigDecimal bonus = BigDecimal.ZERO;
                Matcher bm = Pattern.compile("^\\s*(\\d+)").matcher(afterQty);
                if (bm.find()) bonus = parseDec(bm.group(1));

                if (tp.compareTo(BigDecimal.ZERO) <= 0) { log.debug("tp=0 (Generic): {}", line); continue; }
                if (qty.compareTo(BigDecimal.ZERO) <= 0) qty = BigDecimal.ONE;

                item = new ScannedItem();
                item.itemCode = ""; item.medicineName = medicineName;
                item.purchasePrice = tp; item.qty = qty; item.bonusQty = bonus;
                item.batchNumber = batch; item.expiryDate = exp;
            }

            if (item == null) continue;
            item.companyName = currentCompany;
            items.add(item);
            log.debug("OK [{}] {} | tp={} qty={} bon={} batch={} exp={}",
                item.itemCode, item.medicineName, item.purchasePrice,
                item.qty, item.bonusQty, item.batchNumber, item.expiryDate);
        }

        log.info("Parsed {} items total", items.size());
        return items;
    }

    // ── Extract ALL-CAPS medicine name from the beginning of a token string ───
    // Stops at the first standalone number (price / qty / MRP column)
    private String extractName(String text) {
        // Strip any leading non-alpha bullet (•, +, «, -, *, etc.)
        text = text.replaceFirst("^[^A-Z0-9]+", "").trim();

        // Collect consecutive ALL-CAPS tokens until we hit a lone number
        StringBuilder name = new StringBuilder();
        String[] tokens = text.split("\\s+");
        for (String tok : tokens) {
            // A standalone number token (not part of a name like "500MG" or "14S")
            if (tok.matches("\\d+[.,]\\d+") || tok.matches("0\\.00")) break;
            // If token is all digits and more than 4 digits, it's likely Amount column
            if (tok.matches("\\d{5,}")) break;
            // Accept tokens that are ALL CAPS / mixed alphanum (e.g. "500MG", "14S", "XR")
            if (tok.matches("[A-Z0-9][A-Z0-9./()+%\\-]*")) {
                if (name.length() > 0) name.append(" ");
                name.append(tok);
            } else {
                // Non-caps token signals end of name
                break;
            }
        }
        return name.toString().trim();
    }

    // ── Extract all numeric values from a string in order ────────────────────
    private List<BigDecimal> extractNumbers(String text) {
        List<BigDecimal> result = new ArrayList<>();
        // Match numbers like 323.00, 323,00, 10, 0.00 — but NOT parts of batch codes
        Matcher m = Pattern.compile("(?<![A-Z/\\-])(\\d+(?:[.,]\\d{1,2})?)(?![A-Z/\\-\\d])")
                           .matcher(text);
        while (m.find()) {
            try {
                result.add(new BigDecimal(m.group(1).replace(",", ".")));
            } catch (Exception ignored) {}
        }
        return result;
    }

    // ── Merge OCR continuation lines into single item rows ────────────────────
    // OCR often splits one table row across multiple lines.
    // Strategy: any line that does NOT start with a 1-3 digit number (S.No)
    // is appended to the previous line with a space.
    // Company header lines (5-digit code + caps name) and blank lines are kept.
    private String mergeItemLines(String text) {
        String[] raw = text.split("\n");
        List<String> merged = new ArrayList<>();

        for (String raw_line : raw) {
            String line = raw_line.trim();
            if (line.isEmpty()) {
                merged.add("");
                continue;
            }
            // Company header: starts with 4-6 digit code
            if (line.matches("^\\d{4,6}\\s+[A-Z].*")) {
                merged.add(line);
                continue;
            }
            // New item row — Premier format: 1-3 digit S.No then 3-6 digit ItemCode
            if (line.matches("^\\d{1,3}\\s+\\d{3,6}\\s+.*")) {
                merged.add(line);
                continue;
            }
            // New item row — Generic format (M5125/5624): 1-2 digit S# then letter
            if (line.matches("^\\d{1,2}\\s+[A-Z].*")) {
                merged.add(line);
                continue;
            }
            // Continuation line — append to previous
            if (!merged.isEmpty()) {
                String prev = merged.remove(merged.size() - 1);
                merged.add(prev.isEmpty() ? line : prev + " " + line);
            } else {
                merged.add(line);
            }
        }
        return String.join("\n", merged);
    }

    // ── OCR text normalisation ────────────────────────────────────────────────
    private String normalizeOcr(String text) {
        return text
            // "323,00" → "323.00"
            .replaceAll("(\\d),(\\d{2})\\b", "$1.$2")
            // Strip % signs after numbers so "0.00%" doesn't confuse number extraction
            .replaceAll("(\\d)\\s*%", "$1")
            // Isolated backslash/pipe between spaces (table border artefact)
            .replaceAll("(?<=\\s)[\\\\|](?=\\s)", " ")
            // Collapse multiple spaces/tabs to single space
            .replaceAll("[ \\t]{2,}", " ");
    }

    // ── Helpers ───────────────────────────────────────────────────────────────
    private String findTesseractPath() {
        for (String path : TESS_PATHS) {
            if (new File(path + "/tessdata").exists()) {
                log.info("Tesseract found at: {}", path);
                return path;
            }
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(java.io.File.pathSeparator)) {
                File exe = new File(dir, "tesseract.exe");
                if (exe.exists() && new File(exe.getParent(), "tessdata").exists()) {
                    log.info("Tesseract found in PATH: {}", exe.getParent());
                    return exe.getParent();
                }
            }
        }
        return null;
    }

    private BigDecimal parseDec(String s) {
        try { return new BigDecimal(s.trim().replace(",", ".")); }
        catch (Exception e) { return BigDecimal.ZERO; }
    }

    private LocalDate parseExpiry(String s) {
        try {
            s = s.trim().replace("/", "-");
            String[] parts = s.split("-");
            int month = Integer.parseInt(parts[0].trim());
            int year  = Integer.parseInt(parts[1].trim());
            if (year < 100) year += 2000;
            month = Math.max(1, Math.min(12, month));
            LocalDate d = LocalDate.of(year, month, 1);
            return d.withDayOfMonth(d.lengthOfMonth());
        } catch (Exception e) {
            return null;
        }
    }
}
