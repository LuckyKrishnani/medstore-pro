package com.medstore.service;

import com.google.gson.Gson;
import com.medstore.config.DatabaseConfig;
import com.medstore.dao.AuditDAO;
import com.medstore.dao.SettingsDAO;
import com.medstore.dao.BranchFilter;
import com.medstore.dao.PurchaseDAO;
import com.medstore.model.BatchRules;
import com.medstore.model.BillChecks;
import com.medstore.model.BillDraft;
import com.medstore.model.BillDraft.Field;
import com.medstore.model.BillDraft.Line;
import com.medstore.model.Permission;
import com.medstore.model.Purchase;
import com.medstore.model.PurchaseItem;
import com.medstore.model.ScanUpload;
import com.medstore.model.UserRole;
import com.medstore.rpc.Json;
import com.medstore.scan.BillMatcher;
import com.medstore.scan.BillReader;
import com.medstore.scan.FallbackReader;
import com.medstore.scan.OcrBillReader;
import com.medstore.scan.BillReading;
import com.medstore.scan.PageImages;
import com.medstore.util.Approvals;
import com.medstore.util.SessionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Purchase entry from distributor bill photos (design of 17-Dec-2026).
 *
 *   scan        stores the pages and starts reading them in the background; returns at once
 *   findDraft   the draft (status READING → DRAFT; WAITING while the reading service is unreachable)
 *   enterByHand stop waiting for the reader: the bill is typed in beside its photo, with the same checks
 *   retryNow    read a WAITING bill again now instead of at the next automatic try
 *
 * When the reading service cannot be used, bill entry keeps working:
 *   - no internet / service busy or down → WAITING: pages kept, retried automatically (1 min … 1 h apart,
 *     about 6 hours in all), then handed over for entry by hand;
 *   - no key, key refused, unreadable bill → a DRAFT to fill in by hand beside the photo at once.
 * Either way the totals, duplicate, expiry, MRP and price checks apply before anything is saved.
 *   refresh     re-runs matching facts after the person changes the distributor or a medicine; autosaves
 *   confirm     the normal purchase save, plus new medicines/distributor and learned names, in one transaction
 *   deleteDraft removes the draft and its pages: nothing else was ever changed
 *
 * Nothing touches stock, prices, supplier balances or medicines before confirm.
 */
public class PurchaseScanService {

    private static final Logger log = LoggerFactory.getLogger(PurchaseScanService.class);
    private static final Gson GSON = Json.gson();
    private static final Set<String> FIELDS = Set.of(Field.NAME, Field.BATCH, Field.EXPIRY, Field.QTY, Field.BONUS,
            Field.TRADE_PRICE, Field.MRP, Field.DISCOUNT, Field.TAX, Field.NET);

    static final String STATUS_READING = BillDraft.STATUS_READING;
    static final String STATUS_FAILED = BillDraft.STATUS_FAILED;

    /** Two bills read at a time per server; more wait their turn. */
    private static final ExecutorService READERS = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "bill-reader");
        t.setDaemon(true);
        return t;
    });

    private static volatile BillReader reader;
    private static volatile boolean readerLoaded;

    /** Minutes between automatic tries while the reading service is unreachable (about 6 hours in all). */
    static final int[] RETRY_MINUTES = {1, 2, 5, 10, 15, 30, 30, 60, 60, 60, 60, 60};

    private static final ScheduledExecutorService RETRIER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "bill-reader-retry");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean RETRIER_STARTED = new AtomicBoolean();
    /** Scans this server is reading or has queued for reading; any other READING row was interrupted. */
    private static final Set<Long> IN_FLIGHT = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void submitRead(BillReader r, BillDraft d, List<BillReader.Page> pages) {
        IN_FLIGHT.add(d.scanId);
        READERS.submit(() -> {
            try { readInBackground(r, d, pages); }
            finally { IN_FLIGHT.remove(d.scanId); }
        });
    }

    public PurchaseScanService() {
        if (RETRIER_STARTED.compareAndSet(false, true)) {
            RETRIER.scheduleWithFixedDelay(PurchaseScanService::retryDue, 20, 30, TimeUnit.SECONDS);
        }
    }

    private static BillReader reader() {
        if (!readerLoaded) {
            synchronized (PurchaseScanService.class) {
                if (!readerLoaded) { reader = BillReader.configured(); readerLoaded = true; }
            }
        }
        return reader;
    }

    /**
     * How bills are read, for Settings → Bill scan: source = "server" (key in the server's environment, set by
     * head office), "settings" (saved in Settings) or "off"; provider, model and baseUrl as saved. Never the key.
     */
    public Map<String, String> readerStatus() {
        Map<String, String> s = new LinkedHashMap<>();
        s.put("source", BillReader.keySource());
        s.put("provider", BillReader.provider());
        String model = SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_MODEL);
        String base = SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_BASE_URL);
        s.put("model", model == null ? "" : model);
        s.put("baseUrl", base == null ? "" : base);
        return s;
    }

    /**
     * Chooses the service that reads bills (Settings → Bill scan): claude, gemini or openai (any OpenAI-compatible
     * service at baseUrl). A blank key keeps the key saved before. The key stays on the server.
     */
    public Map<String, String> saveReader(String provider, String key, String model, String baseUrl) throws SQLException {
        String p = provider == null ? "" : provider.trim().toLowerCase(java.util.Locale.ROOT);
        if (!List.of(BillReader.CLAUDE, BillReader.GEMINI, BillReader.OPENAI).contains(p)) {
            throw new IllegalArgumentException("Choose Claude, Gemini or an OpenAI-compatible service.");
        }
        String k = key == null ? "" : key.trim();
        if (k.isEmpty()) k = SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_KEY);
        if (k == null || k.isEmpty()) throw new IllegalArgumentException("Paste the API key of the service.");
        checkKey(p, k);
        String m = model == null ? "" : model.trim();
        String b = baseUrl == null ? "" : baseUrl.trim();
        if (BillReader.OPENAI.equals(p)) {
            if (!b.isEmpty() && !b.matches("(?i)https?://\\S+")) throw new IllegalArgumentException("The service address must start with https://");
            if (m.isEmpty()) throw new IllegalArgumentException("Choose the model (press Fetch models).");
        } else b = "";
        Map<String, String> v = new LinkedHashMap<>();
        v.put(SettingsDAO.BILL_SCAN_PROVIDER, p);
        v.put(SettingsDAO.BILL_SCAN_KEY, k);
        v.put(SettingsDAO.BILL_SCAN_MODEL, m);
        v.put(SettingsDAO.BILL_SCAN_BASE_URL, b);
        SettingsDAO.storeBillScan(v);
        resetReader();
        AuditDAO.log("BILL_SCAN_KEY", "SETTINGS", "bill_scan", null, null,
                "Bill reading set to " + p + (m.isEmpty() ? "" : " / " + m) + " (key …" + k.substring(Math.max(0, k.length() - 4)) + ")");
        return readerStatus();
    }

    /** Switches automatic reading off: the saved service and key are removed. */
    public Map<String, String> switchReaderOff() throws SQLException {
        Map<String, String> v = new LinkedHashMap<>();
        for (String k : List.of(SettingsDAO.BILL_SCAN_PROVIDER, SettingsDAO.BILL_SCAN_KEY, SettingsDAO.BILL_SCAN_MODEL,
                SettingsDAO.BILL_SCAN_BASE_URL)) v.put(k, null);
        SettingsDAO.storeBillScan(v);
        resetReader();
        AuditDAO.log("BILL_SCAN_KEY", "SETTINGS", "bill_scan", null, null, "Online bill reading removed (offline reader in use)");
        return readerStatus();
    }

    /** The models the key can use with the service (a blank key: the one saved). Also checks that the key works. */
    public List<String> readerModels(String provider, String key, String baseUrl) {
        String k = key == null || key.isBlank() ? SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_KEY) : key.trim();
        if (k == null) throw new IllegalArgumentException("Paste the API key first.");
        try {
            return BillReader.models(provider == null ? BillReader.CLAUDE : provider, k, baseUrl);
        } catch (BillReader.BillReadException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
    }

    private static void checkKey(String provider, String k) {
        if (k.length() < 20 || k.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("That does not look like an API key (copy the whole key, without spaces).");
        }
        if (BillReader.CLAUDE.equals(provider) && !k.startsWith("sk-ant-")) {
            throw new IllegalArgumentException("A Claude API key starts with sk-ant-. For a Gemini key (AIza…) choose Gemini.");
        }
    }

    private static void resetReader() {
        synchronized (PurchaseScanService.class) { reader = null; readerLoaded = false; }
    }

    /** Where bill pages are kept (BILL_SCANS_DIR, default ./bill-scans). */
    static Path scansDir() {
        String d = System.getenv("BILL_SCANS_DIR");
        if (d == null || d.isBlank()) d = System.getProperty("bill.scans.dir", "bill-scans");
        return Path.of(d).toAbsolutePath().normalize();
    }

    // ── scan ─────────────────────────────────────────────────────────────────

    /** Stores the pages and starts reading. Poll {@link #findDraft} until the status is no longer READING. */
    public BillDraft scan(List<ScanUpload> files) throws SQLException {
        BillReader r = reader();
        if (files == null || files.isEmpty()) throw new IllegalArgumentException("Choose a photo or PDF of the bill.");
        if (files.size() > PageImages.MAX_PAGES) {
            throw new IllegalArgumentException("At most " + PageImages.MAX_PAGES + " pages per bill.");
        }
        List<byte[]> raw = new ArrayList<>();
        long total = 0;
        for (ScanUpload f : files) {
            byte[] b;
            try { b = Base64.getDecoder().decode(f.data == null ? "" : f.data); }
            catch (IllegalArgumentException e) { throw new IllegalArgumentException(name(f) + " could not be sent (damaged upload)."); }
            if (b.length == 0) throw new IllegalArgumentException(name(f) + " is empty.");
            total += b.length;
            raw.add(b);
        }
        if (total > PageImages.MAX_BYTES) throw new IllegalArgumentException("The pages are larger than 20 MB together. Use smaller photos.");

        List<BillReader.Page> pages = new ArrayList<>();
        List<String> originals = new ArrayList<>();
        boolean pdf = false;
        for (int i = 0; i < raw.size(); i++) {
            PageImages.Kind k = PageImages.kind(raw.get(i));
            if (k == PageImages.Kind.PDF) {
                if (raw.size() > 1) throw new IllegalArgumentException("Send a PDF bill on its own, not together with photos.");
                int n = PageImages.pdfPages(raw.get(i));
                if (n > PageImages.MAX_PAGES) throw new IllegalArgumentException("The PDF has " + n + " pages; at most " + PageImages.MAX_PAGES + ".");
                pages.add(new BillReader.Page(1, "application/pdf", raw.get(i), 0, 0));
                originals.add("pdf");
                pdf = true;
            } else if (k == PageImages.Kind.UNKNOWN) {
                throw new IllegalArgumentException(name(files.get(i)) + " is not a JPG, PNG or PDF. (iPhone HEIC photos: set the camera to "
                        + "\"Most Compatible\", or share the photo as JPG.)");
            } else {
                try {
                    PageImages.Prepared p = PageImages.prepare(raw.get(i));
                    pages.add(new BillReader.Page(i + 1, "image/jpeg", p.jpeg(), p.width(), p.height()));
                    originals.add(k.name().toLowerCase(Locale.ROOT).replace("jpeg", "jpg"));
                } catch (IOException e) {
                    throw new IllegalArgumentException(name(files.get(i)) + " could not be opened as a picture.");
                }
            }
        }

        String branch = BranchFilter.writeBranch();
        String user = SessionManager.getCurrentUser().getUserId();
        purgeFailed(branch);

        BillDraft d = new BillDraft();
        d.branchCode = branch;
        d.uploadedBy = user;
        d.uploadedAt = LocalDateTime.now();
        d.status = STATUS_READING;
        for (BillReader.Page p : pages) {
            BillDraft.Page info = new BillDraft.Page();
            info.number = p.number();
            info.mediaType = p.mediaType();
            info.width = p.width();
            info.height = p.height();
            info.fileName = p.pdf() ? "bill.pdf" : "page-" + p.number() + ".jpg";
            d.pages.add(info);
        }

        long id;
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO bill_scans (branch_code, uploaded_by, pages, status, draft) VALUES (?,?,?,?,?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, branch);
            ps.setString(2, user);
            ps.setInt(3, pdf ? PageImages.pdfPages(raw.get(0)) : pages.size());
            ps.setString(4, STATUS_READING);
            ps.setString(5, GSON.toJson(d));
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); id = gk.getLong(1); }
        }
        d.scanId = id;

        Path dir = scanDir(branch, id);
        try {
            Files.createDirectories(dir);
            for (int i = 0; i < raw.size(); i++) {
                Files.write(dir.resolve("original-" + (i + 1) + "." + originals.get(i)), raw.get(i));
                BillReader.Page p = pages.get(i);
                Files.write(dir.resolve(p.pdf() ? "bill.pdf" : "page-" + p.number() + ".jpg"), p.data());
            }
        } catch (IOException e) {
            log.error("Cannot store bill pages in {}: {}", dir, e.getMessage());
            removeScan(branch, id);
            throw new IllegalStateException("The server could not store the bill pages. Enter this bill by hand.");
        }
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE bill_scans SET image_path = ?, draft = ? WHERE id = ?")) {
            ps.setString(1, scansDir().relativize(dir).toString().replace('\\', '/'));
            ps.setString(2, GSON.toJson(d));
            ps.setLong(3, id);
            ps.executeUpdate();
        }

        // the words the PC's own text reader found (free, offline): used alone, or when the online reader fails
        BillReader use = FallbackReader.of(r, OcrBillReader.of(files));
        if (use == null) {
            // nothing can read it: the bill is still kept with its photo and typed in beside it
            manual(d, "This PC could not read the bill's text (Windows 10/11 with an English text-recognition language is "
                    + "needed) and no online reader is set in Settings → Bill scan. Enter the lines by hand from the photo.");
            return d;
        }
        submitRead(use, d, pages);
        return d;
    }

    private static void readInBackground(BillReader r, BillDraft d, List<BillReader.Page> pages) {
        long started = System.currentTimeMillis();
        try {
            BillReader.Result res = r.read(pages);
            BillDraft read = toDraft(res.reading(), d);
            turnPages(read, turns(res.reading(), read));
            try (Connection c = DatabaseConfig.getConnection()) {
                BillMatcher m = new BillMatcher(c, d.branchCode);
                m.matchDistributor(read);
                m.matchLines(read);
                m.facts(read);
            }
            read.status = BillDraft.STATUS_DRAFT;
            try (Connection c = DatabaseConfig.getConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE bill_scans SET status = ?, raw_result = ?, draft = ?, supplier_id = ?, invoice_ref = ?, reader = ? " +
                         "WHERE id = ? AND status = ?")) {
                ps.setString(1, BillDraft.STATUS_DRAFT);
                ps.setString(2, res.rawJson());
                ps.setString(3, GSON.toJson(read));
                if (read.supplierId > 0) ps.setLong(4, read.supplierId); else ps.setNull(4, Types.BIGINT);
                ps.setString(5, read.invoiceNo);
                ps.setString(6, res.readerName());
                ps.setLong(7, d.scanId);
                ps.setString(8, STATUS_READING);
                ps.executeUpdate();
            }
            log.info("Bill scan {} ({}): {} lines read in {} s", d.scanId, d.branchCode, read.lines.size(),
                    (System.currentTimeMillis() - started) / 1000);
        } catch (BillReader.BillReadException e) {
            if (e.temporary()) waiting(d, e.getMessage());
            else manual(d, e.getMessage());
        } catch (Exception e) {
            log.error("Bill scan {} failed", d.scanId, e);
            manual(d, "The bill could not be read automatically (" + e.getClass().getSimpleName()
                    + "). Enter the lines by hand from the photo.");
        }
    }

    /**
     * The reading service could not be reached: keep the pages and try again later. After the last
     * planned try the bill is handed over for entry by hand.
     */
    private static void waiting(BillDraft d, String message) {
        d.readTries++;
        if (d.readTries > RETRY_MINUTES.length) {
            manual(d, message + " The server tried " + RETRY_MINUTES.length + " times. Enter the lines by hand from the photo.");
            return;
        }
        d.status = BillDraft.STATUS_WAITING;
        d.nextTry = LocalDateTime.now().plusMinutes(RETRY_MINUTES[d.readTries - 1]);
        d.readerNotes = message;
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "UPDATE bill_scans SET status = ?, draft = ? WHERE id = ? AND status = ?")) {
            ps.setString(1, BillDraft.STATUS_WAITING);
            ps.setString(2, GSON.toJson(d));
            ps.setLong(3, d.scanId);
            ps.setString(4, STATUS_READING);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Could not record waiting scan {}: {}", d.scanId, e.getMessage());
        }
        log.warn("Bill scan {}: reader unavailable ({}); try {} of {} at {}", d.scanId, message, d.readTries + 1,
                RETRY_MINUTES.length + 1, d.nextTry.toLocalTime().withNano(0));
    }

    /**
     * The bill is entered by hand beside its photo: an empty draft with the pages kept. The person adds the
     * lines and the bill total; every check (totals, duplicate, expiry, MRP, prices) still applies.
     */
    private static void manual(BillDraft d, String why) {
        d.status = BillDraft.STATUS_DRAFT;
        d.manual = true;
        d.nextTry = null;
        d.readerNotes = why;
        if (d.lines == null) d.lines = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "UPDATE bill_scans SET status = 'DRAFT', draft = ?, reader = 'manual' " +
                     "WHERE id = ? AND status IN ('READING','WAITING')")) {
            ps.setString(1, GSON.toJson(d));
            ps.setLong(2, d.scanId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Could not hand scan {} over for entry by hand: {}", d.scanId, e.getMessage());
        }
        log.info("Bill scan {}: entry by hand ({})", d.scanId, why);
    }

    /**
     * Every 30 s: bills whose next try is due are read again. A READING bill this server is not working
     * on (the server was restarted mid-read) is picked up again.
     */
    static void retryDue() {
        try (Connection c = DatabaseConfig.getConnection()) {
            List<Long> orphaned = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM bill_scans WHERE status = 'READING' AND updated_at < NOW() - INTERVAL 1 MINUTE");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) if (!IN_FLIGHT.contains(rs.getLong(1))) orphaned.add(rs.getLong(1));
            }
            for (long id : orphaned) {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE bill_scans SET status = 'WAITING' WHERE id = ? AND status = 'READING'")) {
                    ps.setLong(1, id);
                    if (ps.executeUpdate() == 1) log.info("Bill scan {}: interrupted read will be tried again", id);
                }
            }
            List<BillDraft> due = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, branch_code, draft FROM bill_scans WHERE status = 'WAITING' ORDER BY id LIMIT 20");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BillDraft d = rs.getString(3) == null ? new BillDraft() : GSON.fromJson(rs.getString(3), BillDraft.class);
                    d.scanId = rs.getLong(1);
                    d.branchCode = rs.getString(2);
                    if (d.nextTry == null || !d.nextTry.isAfter(LocalDateTime.now())) due.add(d);
                }
            }
            for (BillDraft d : due) {
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE bill_scans SET status = 'READING' WHERE id = ? AND status = 'WAITING'")) {
                    ps.setLong(1, d.scanId);
                    if (ps.executeUpdate() != 1) continue;          // taken by "enter by hand" meanwhile
                }
                d.status = STATUS_READING;
                BillReader r = reader();
                if (r == null) {
                    manual(d, "Automatic reading is switched off (Settings → Bill scan). Enter the lines by hand from the photo.");
                    continue;
                }
                List<BillReader.Page> pages;
                try {
                    pages = storedPages(d);
                } catch (IOException e) {
                    manual(d, "The bill's pages could not be opened on the server. Enter the lines by hand.");
                    continue;
                }
                log.info("Bill scan {}: reading again (try {})", d.scanId, d.readTries + 1);
                submitRead(r, d, pages);
            }
        } catch (Exception e) {
            log.debug("Bill read retry skipped: {}", e.getMessage());
        }
    }

    private static List<BillReader.Page> storedPages(BillDraft d) throws IOException {
        Path dir = scanDir(d.branchCode, d.scanId);
        List<BillReader.Page> out = new ArrayList<>();
        for (BillDraft.Page p : d.pages) {
            out.add(new BillReader.Page(p.number, p.mediaType, Files.readAllBytes(dir.resolve(p.fileName)), p.width, p.height));
        }
        if (out.isEmpty()) throw new IOException("no pages");
        return out;
    }

    /** Stops waiting for the reader: the bill opens for entry by hand beside its photo. */
    public BillDraft enterByHand(long scanId) throws SQLException {
        BillDraft d = findDraft(scanId);
        if (STATUS_READING.equals(d.status) || BillDraft.STATUS_WAITING.equals(d.status)) {
            String why = BillDraft.STATUS_WAITING.equals(d.status) && d.readerNotes != null
                    ? d.readerNotes + " Entered by hand instead."
                    : "Entered by hand from the photo.";
            manual(d, why);
            AuditDAO.log("PURCHASE_SCAN_MANUAL", "BILL_SCAN", "SCAN-" + scanId, null, null,
                    "Scanned bill entered by hand (reader not used)");
        }
        return findDraft(scanId);
    }

    /** Reads a WAITING bill again now (for example when the internet is back). */
    public BillDraft retryNow(long scanId) throws SQLException {
        BillDraft d = findDraft(scanId);
        if (!BillDraft.STATUS_WAITING.equals(d.status)) return d;
        d.nextTry = null;
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE bill_scans SET draft = ? WHERE id = ? AND status = 'WAITING'")) {
            ps.setString(1, GSON.toJson(d));
            ps.setLong(2, scanId);
            ps.executeUpdate();
        }
        RETRIER.execute(PurchaseScanService::retryDue);
        return d;
    }

    /** The reader's answer as a draft, in bill order. Values not read stay empty and are marked unclear. */
    static BillDraft toDraft(BillReading r, BillDraft base) {
        BillDraft d = new BillDraft();
        d.scanId = base.scanId;
        d.branchCode = base.branchCode;
        d.uploadedBy = base.uploadedBy;
        d.uploadedAt = base.uploadedAt;
        d.pages = base.pages;
        if (r.distributor() != null) {
            d.distributorName = text(r.distributor().name());
            d.distributorNtn = text(r.distributor().ntn());
            d.distributorPhone = text(r.distributor().phone());
        }
        d.invoiceNo = text(r.invoiceNo());
        d.invoiceDate = date(r.invoiceDate());
        if (r.totals() != null) {
            d.billGross = money(r.totals().gross());
            d.billDiscount = money(r.totals().discount());
            d.billTax = money(r.totals().tax());
            d.billNet = money(r.totals().net());
            d.billExtraCharges = money(r.totals().extraCharges());
            d.billInvoiceDiscount = money(r.totals().invoiceDiscount());
            d.billItemCount = Math.max(0, r.totals().itemCount());
        }
        java.util.Map<Integer, Integer> turns = turns(r, d);
        d.readerNotes = text(r.notes());
        int no = 0;
        for (BillReading.Line x : r.lines()) {
            Line l = new Line();
            l.no = ++no;
            l.nameOnBill = text(x.nameOnBill());
            l.company = text(x.company());
            l.pack = text(x.pack());
            l.itemCode = text(x.itemCode());
            l.batch = text(x.batch());
            if (l.batch != null) l.batch = BatchRules.normaliseBatchNo(l.batch);
            String exp = text(x.expiry());
            l.expiry = exp == null ? null : BatchRules.parseMonthYear(exp);
            if (l.expiry != null) l.expiry = BatchRules.monthEnd(l.expiry);
            l.qty = number(x.qty());
            l.bonus = number(x.bonus());
            l.tradePrice = number(x.tradePrice());
            l.mrp = money(x.mrp());
            l.discountPct = number(x.discountPct());
            l.taxPct = number(x.taxPct());
            l.printedGross = money(x.grossAmount());
            l.discountAmt = money(x.discountAmount());
            l.salesTaxAmt = money(x.salesTax());
            l.furtherTaxAmt = money(x.furtherTax());
            l.advanceTaxAmt = money(x.advanceTax());
            l.printedNet = money(x.netAmount());
            l.confidence = x.confidence() == null ? "medium" : x.confidence().toLowerCase(Locale.ROOT);
            if (x.unclearFields() != null) {
                for (String f : x.unclearFields()) {
                    String k = field(f);
                    if (k != null && !l.unclear.contains(k)) l.unclear.add(k);
                }
            }
            if (exp != null && l.expiry == null && !l.unclear.contains(Field.EXPIRY)) l.unclear.add(Field.EXPIRY);
            if (x.page() >= 1 && x.page() <= d.pages.size()) {
                BillDraft.Page p = d.pages.get(x.page() - 1);
                l.page = x.page();
                int turn = turns.getOrDefault(x.page(), 0);
                // where the row sits once the page is turned upright (pages are turned after reading)
                int[] row = PageImages.rotatedRow(turn, p.width, p.height, x.xLeft(), x.xRight(), x.yTop(), x.yBottom());
                int uprightHeight = (turn / 90) % 2 == 1 ? p.width : p.height;
                if (uprightHeight > 0 && row[1] > row[0] && row[0] >= 0) {
                    l.yTop = Math.min(row[0], uprightHeight);
                    l.yBottom = Math.min(row[1], uprightHeight);
                }
            }
            if (l.mrp != null) l.salePrice = l.mrp;
            d.lines.add(l);
        }
        if (r.totals() != null && r.totals().previousBalance() > 0) {
            String prev = "Previous balance Rs " + BillChecks.money(BigDecimal.valueOf(r.totals().previousBalance()))
                    + " is printed on the bill; it is not part of this purchase.";
            d.readerNotes = d.readerNotes == null ? prev : d.readerNotes + " " + prev;
        }
        return d;
    }

    /** Sideways photo pages the reader asked to turn (photos only; 90, 180 or 270 degrees clockwise). */
    private static java.util.Map<Integer, Integer> turns(BillReading r, BillDraft d) {
        java.util.Map<Integer, Integer> out = new java.util.HashMap<>();
        if (r.pageTurns() == null) return out;
        for (BillReading.PageTurn t : r.pageTurns()) {
            if (t == null || t.page() < 1 || t.page() > d.pages.size()) continue;
            int deg = Math.floorMod(t.turnClockwise(), 360);
            if (deg != 90 && deg != 180 && deg != 270) continue;
            if ("application/pdf".equals(d.pages.get(t.page() - 1).mediaType)) continue;
            out.put(t.page(), deg);
        }
        return out;
    }

    /** Turns the stored page images upright, so the photo on screen reads normally. */
    private static void turnPages(BillDraft d, java.util.Map<Integer, Integer> turns) {
        for (var e : turns.entrySet()) {
            BillDraft.Page p = d.pages.get(e.getKey() - 1);
            try {
                turnStoredPage(d, p, e.getValue());
            } catch (IOException ex) {
                log.warn("Bill scan {}: could not turn page {}: {}", d.scanId, p.number, ex.getMessage());
            }
        }
    }

    private static void turnStoredPage(BillDraft d, BillDraft.Page p, int degrees) throws IOException {
        Path f = scanDir(d.branchCode, d.scanId).resolve(p.fileName);
        PageImages.Prepared turned = PageImages.rotate(Files.readAllBytes(f), degrees);
        Files.write(f, turned.jpeg());
        p.width = turned.width();
        p.height = turned.height();
    }

    /**
     * Turns a stored photo page 90° clockwise (a sideways photo entered by hand). Row highlights on that page
     * are cleared, as they no longer fit. Returns the page's new size.
     */
    public BillDraft.Page rotatePage(long scanId, int page) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            BillDraft d = load(c, scanId, false);
            if (!BillDraft.STATUS_DRAFT.equals(d.status)) throw new IllegalStateException("Only a bill under review can be turned.");
            if (page < 1 || page > d.pages.size()) throw new IllegalArgumentException("No page " + page);
            BillDraft.Page p = d.pages.get(page - 1);
            if ("application/pdf".equals(p.mediaType)) throw new IllegalArgumentException("A PDF page cannot be turned here.");
            try {
                turnStoredPage(d, p, 90);
            } catch (IOException e) {
                throw new IllegalStateException("The page could not be turned on the server.");
            }
            for (Line l : d.lines) if (l.page == page) { l.yTop = 0; l.yBottom = 0; }
            try (PreparedStatement ps = c.prepareStatement("UPDATE bill_scans SET draft = ? WHERE id = ? AND status = 'DRAFT'")) {
                ps.setString(1, GSON.toJson(d));
                ps.setLong(2, scanId);
                ps.executeUpdate();
            }
            return p;
        }
    }

    // ── drafts ───────────────────────────────────────────────────────────────

    public BillDraft findDraft(long scanId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            return load(c, scanId, false);
        }
    }

    /** Drafts of this branch still waiting for review (newest first). */
    public List<BillDraft> findOpenDrafts() throws SQLException {
        List<BillDraft> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, status, draft FROM bill_scans WHERE branch_code = ? AND status IN ('DRAFT','READING','WAITING') " +
                     "ORDER BY id DESC LIMIT 50")) {
            ps.setString(1, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    BillDraft d = GSON.fromJson(rs.getString(3), BillDraft.class);
                    d.scanId = rs.getLong(1);
                    d.status = rs.getString(2);
                    out.add(d);
                }
            }
        }
        return out;
    }

    /** A stored page: JPEG or PDF bytes, Base64. Page 1 of a PDF bill is the whole PDF. */
    public String pageImage(long scanId, int page) throws SQLException {
        BillDraft d = findDraftAnyStatus(scanId);
        if (page < 1 || page > d.pages.size()) throw new IllegalArgumentException("No page " + page);
        Path f = scanDir(d.branchCode, scanId).resolve(d.pages.get(page - 1).fileName);
        try {
            return Base64.getEncoder().encodeToString(Files.readAllBytes(f));
        } catch (IOException e) {
            throw new IllegalStateException("The page image is no longer on the server.");
        }
    }

    /**
     * Updates the facts after the person changed the distributor, invoice number or a medicine, and keeps
     * their corrections (the draft is saved as it is).
     */
    public BillDraft refresh(BillDraft d) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            BillDraft stored = load(c, d.scanId, true);
            keepServerFields(d, stored);
            BillMatcher m = new BillMatcher(c, stored.branchCode);
            if (d.supplierId > 0) {
                // a newly chosen distributor may know some of these names already
                for (Line l : d.lines) {
                    if (l.medicineId <= 0 && !l.isConfirmed(Field.NEW_MEDICINE)) l.match = null;
                }
                m.matchLines(d);
            }
            m.facts(d);
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE bill_scans SET draft = ?, supplier_id = ?, invoice_ref = ? WHERE id = ? AND status = 'DRAFT'")) {
                ps.setString(1, GSON.toJson(d));
                if (d.supplierId > 0) ps.setLong(2, d.supplierId); else ps.setNull(2, Types.BIGINT);
                ps.setString(3, d.invoiceNo);
                ps.setLong(4, d.scanId);
                ps.executeUpdate();
            }
        }
        return d;
    }

    /** Removes a draft (or a failed read) and its stored pages. Nothing else was changed by it. */
    public void deleteDraft(long scanId) throws SQLException {
        BillDraft d;
        try (Connection c = DatabaseConfig.getConnection()) {
            d = load(c, scanId, false);
        }
        if (BillDraft.STATUS_SAVED.equals(d.status)) {
            throw new IllegalStateException("This bill is already saved as purchase " + d.purchaseNumber + "; it cannot be deleted here.");
        }
        removeScan(d.branchCode, scanId);
        if (!STATUS_FAILED.equals(d.status)) {
            AuditDAO.log("PURCHASE_SCAN_DELETE", "BILL_SCAN", "SCAN-" + scanId,
                    d.invoiceNo, null, "Scanned bill draft deleted" + (d.distributorName != null ? " (" + d.distributorName + ")" : ""));
        }
    }

    // ── save ─────────────────────────────────────────────────────────────────

    /**
     * Saves the reviewed bill as a purchase: the normal purchase save with all its checks (expiry, MRP,
     * batch rules), plus a new distributor and new medicines the person filled in, in one transaction.
     * The names this distributor printed are remembered for the next bill.
     */
    public BillDraft confirm(BillDraft d) throws SQLException {
        String branch = BranchFilter.writeBranch();
        String user = SessionManager.getCurrentUser().getUserId();
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                BillDraft stored = load(c, d.scanId, true);
                keepServerFields(d, stored);
                lockDraft(c, d.scanId);

                BillMatcher m = new BillMatcher(c, branch);
                m.facts(d);
                List<BillChecks.Issue> issues = BillChecks.check(d, LocalDate.now());
                if (!BillChecks.canSave(d, issues)) {
                    StringBuilder sb = new StringBuilder("The bill cannot be saved yet:");
                    issues.stream().filter(i -> i.level == BillChecks.Level.RED).limit(5)
                          .forEach(i -> sb.append("\n• ").append(i));
                    throw new IllegalStateException(sb.toString());
                }
                String acceptedBy = null;
                BigDecimal diff = BillChecks.difference(d);
                if (!BillChecks.totalsMatch(d)) {
                    acceptedBy = SessionManager.role() == UserRole.BRANCH_HEAD ? user : SessionManager.approvedBy();
                    if (acceptedBy == null) {
                        throw new Approvals.ApprovalRequiredException("Accepting a difference of Rs " + BillChecks.money(diff.abs())
                                + " between the lines and the bill total");
                    }
                }

                if (d.supplierId <= 0) createDistributor(c, d);
                for (Line l : d.lines) if (l.medicineId <= 0) createMedicine(c, d, l, branch);

                Purchase p = purchase(d, diff, acceptedBy);
                long pid = new PurchaseDAO().saveIn(c, p);

                try (PreparedStatement ps = c.prepareStatement("UPDATE purchases SET scan_id = ? WHERE id = ?")) {
                    ps.setLong(1, d.scanId);
                    ps.setLong(2, pid);
                    ps.executeUpdate();
                }
                m.remember(d);

                d.status = BillDraft.STATUS_SAVED;
                d.purchaseId = pid;
                d.purchaseNumber = p.getPurchaseNumber();
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE bill_scans SET status = 'SAVED', purchase_id = ?, supplier_id = ?, invoice_ref = ?, draft = ? WHERE id = ?")) {
                    ps.setLong(1, pid);
                    ps.setLong(2, d.supplierId);
                    ps.setString(3, d.invoiceNo);
                    ps.setString(4, GSON.toJson(d));
                    ps.setLong(5, d.scanId);
                    ps.executeUpdate();
                }
                AuditDAO.log(c, "PURCHASE_SCAN_SAVE", "PURCHASE", p.getPurchaseNumber(), "SCAN-" + d.scanId,
                        d.lines.size() + " lines, Rs " + BillChecks.money(p.getTotalAmount()),
                        "Saved from scanned bill " + d.invoiceNo + " (" + d.supplierName + ")"
                                + (acceptedBy != null ? "; difference Rs " + BillChecks.money(diff.abs()) + " accepted by "
                                   + acceptedBy + ": " + d.totalsNote : ""));
                c.commit();
                log.info("Bill scan {} saved as {} by {}", d.scanId, p.getPurchaseNumber(), user);
                return d;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    private Purchase purchase(BillDraft d, BigDecimal diff, String acceptedBy) {
        BigDecimal gross = BigDecimal.ZERO, disc = BigDecimal.ZERO, net = BigDecimal.ZERO;
        List<PurchaseItem> items = new ArrayList<>();
        for (Line l : d.lines) {
            BigDecimal g = l.gross();
            BigDecimal dAmt = l.discount();
            gross = gross.add(g);
            disc = disc.add(dAmt);
            net = net.add(l.net());

            PurchaseItem it = new PurchaseItem();
            it.setMedicineId(l.medicineId);
            it.setMedicineName(l.medicineName != null ? l.medicineName : l.newName);
            it.setCompanyName(l.medicineCompany);
            it.setPackSize(l.packSize > 0 ? l.packSize : Math.max(1, l.newPackSize));
            it.setBatchNumber(BatchRules.normaliseBatchNo(l.batch));
            it.setExpiryDate(l.expiry);
            it.setMfgDate(l.mfgDate);
            it.setQuantity(z(l.qty));
            it.setBonusQuantity(z(l.bonus));
            it.setPurchasePrice(z(l.tradePrice));
            // each by the amount on the bill where it prints one (the % is worked out), else by the %
            BigDecimal value = g.subtract(dAmt), taxed = value.add(l.salesTax()).add(z(l.furtherTaxAmt));
            it.setDiscountAmount(l.discountAmt);
            it.setDiscountPercent(l.discountAmt != null ? percent(l.discountAmt, g) : z(l.discountPct));
            it.setSalesTaxAmount(l.salesTaxAmt);
            it.setTaxPercent(l.salesTaxAmt != null ? percent(l.salesTaxAmt, value) : z(l.taxPct));
            it.setFurtherTaxAmount(l.furtherTaxAmt);
            it.setFurtherTaxPercent(l.furtherTaxAmt != null ? percent(l.furtherTaxAmt, value) : null);
            it.setAdvanceTaxAmount(l.advanceTaxAmt);
            it.setAdvanceTaxPercent(l.advanceTaxAmt != null ? percent(l.advanceTaxAmt, taxed) : null);
            it.setSalePrice(l.salePrice != null && l.salePrice.signum() > 0 ? l.salePrice : l.mrp);
            it.setMrp(l.mrp);
            it.setCorrectExpiry(l.correctExpiry);
            it.setTotalAmount(l.net());
            items.add(it);
        }
        BigDecimal tax = net.subtract(gross.subtract(disc));
        // invoice-level advance / withholding tax and charges are owed too; an invoice discount is not
        tax = tax.add(z(d.billExtraCharges));
        disc = disc.add(z(d.billInvoiceDiscount));
        BigDecimal total = BillChecks.expectedTotal(d);
        if (acceptedBy != null && diff != null) {          // what we owe is what the bill says
            total = d.billNet;
            if (diff.signum() > 0) disc = disc.add(diff); else tax = tax.add(diff.negate());
        }
        BigDecimal paid = d.amountPaid != null && d.amountPaid.signum() > 0 ? d.amountPaid : BigDecimal.ZERO;
        if (paid.compareTo(total) > 0) throw new IllegalArgumentException("Amount paid is more than the bill total.");

        Purchase p = new Purchase();
        p.setPurchaseDate(d.purchaseDate != null ? d.purchaseDate.atTime(java.time.LocalTime.now()) : LocalDateTime.now());
        p.setSupplierId(d.supplierId);
        p.setSupplierName(d.supplierName);
        p.setInvoiceRef(d.invoiceNo.trim());
        p.setSubtotal(gross);
        p.setDiscountAmount(disc.max(BigDecimal.ZERO));
        p.setTaxAmount(tax.max(BigDecimal.ZERO));
        p.setTotalAmount(total);
        p.setAmountPaid(paid);
        p.setPaymentMethod(d.paymentMethod != null ? d.paymentMethod : "CREDIT");
        p.setStatus(paid.compareTo(total) >= 0 ? "RECEIVED" : "PARTIAL");
        StringBuilder notes = new StringBuilder("Scanned bill #" + d.scanId);
        if (d.invoiceDate != null) notes.append(", bill date ").append(d.invoiceDate.format(DateTimeFormatter.ofPattern("dd-MM-yyyy")));
        if (acceptedBy != null) {
            notes.append(". Difference Rs ").append(BillChecks.money(diff.abs())).append(" accepted by ").append(acceptedBy)
                 .append(": ").append(d.totalsNote.trim());
        }
        if (d.notes != null && !d.notes.isBlank()) notes.append(". ").append(d.notes.trim());
        p.setNotes(notes.toString());
        p.setItems(items);
        return p;
    }

    private static BigDecimal percent(BigDecimal amount, BigDecimal of) {
        return of.signum() <= 0 ? BigDecimal.ZERO : amount.multiply(BigDecimal.valueOf(100)).divide(of, 2, RoundingMode.HALF_UP);
    }

    /** A distributor the person chose to create (never created without that choice). */
    private void createDistributor(Connection c, BillDraft d) throws SQLException {
        if (!d.createDistributor || d.distributorName == null || d.distributorName.isBlank()) {
            throw new IllegalStateException("Pick the distributor, or choose to create it.");
        }
        if (SessionManager.access(Permission.MASTER_SUPPLIERS) != Permission.Access.FULL) {
            throw new SecurityException("Only the Branch Head can add a distributor. Ask them to add \""
                    + d.distributorName.trim() + "\" under Distributors, then pick it here.");
        }
        String code;
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(CAST(SUBSTRING(supplier_code,4) AS UNSIGNED)),0)+1 " +
                                            "FROM suppliers WHERE supplier_code LIKE 'SUP%'")) {
            rs.next();
            code = String.format("SUP%04d", rs.getInt(1));
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO suppliers (supplier_code, name, phone, ntn, credit_days, credit_limit, current_balance, notes) " +
                "VALUES (?, ?, ?, ?, 0, 0, 0, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, code);
            ps.setString(2, d.distributorName.trim());
            ps.setString(3, d.distributorPhone);
            ps.setString(4, d.distributorNtn);
            ps.setString(5, "Added from scanned bill #" + d.scanId);
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); d.supplierId = gk.getLong(1); }
        }
        d.supplierName = d.distributorName.trim();
        AuditDAO.log(c, "SUPPLIER_ADD", "SUPPLIER", code, null, d.supplierName, "Added from scanned bill #" + d.scanId);
    }

    /**
     * Adds a new medicine to the inventory straight from the review screen, before the purchase is saved
     * (no stock yet: that comes with the purchase). The name printed on the bill is remembered for it, so
     * the next bill with that name finds it by itself.
     */
    public Line addMedicine(long scanId, long supplierId, Line line) throws SQLException {
        if (line == null || line.newName == null || line.newName.isBlank()) throw new IllegalArgumentException("Enter the medicine's name.");
        String branch = BranchFilter.writeBranch();
        try (Connection c = DatabaseConfig.getConnection()) {
            c.setAutoCommit(false);
            try {
                load(c, scanId, true);          // a bill of this branch still waiting for review
                BillDraft d = new BillDraft();
                d.scanId = scanId;
                d.supplierId = Math.max(0, supplierId);
                line.medicineId = 0;
                createMedicine(c, d, line, branch);
                new BillMatcher(c, branch).rememberName(d.supplierId, line);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
        line.match = BillDraft.MATCHED;
        line.matchedBy = "MANUAL";
        line.confirm(Field.MEDICINE);
        line.confirmed.remove(Field.NEW_MEDICINE);
        return line;
    }

    /** A new medicine from the review screen's form: when the purchase is saved, or at once (addMedicine). */
    private void createMedicine(Connection c, BillDraft d, Line l, String branch) throws SQLException {
        if (!BillDraft.NEW.equals(l.match) || !l.isConfirmed(Field.NEW_MEDICINE)) {
            throw new IllegalStateException("Line " + l.no + ": pick the medicine.");
        }
        if (!SessionManager.can(Permission.INVENTORY_EDIT)) {
            throw new SecurityException("Line " + l.no + ": your role may not add medicines. Ask the Branch Head to add \""
                    + l.newName + "\" first.");
        }
        String name = l.newName.trim().toUpperCase(Locale.ROOT);
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id FROM medicines WHERE branch_code = ? AND UPPER(TRIM(name)) = ? LIMIT 1")) {
            ps.setString(1, branch);
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    throw new IllegalStateException("Line " + l.no + ": a medicine named \"" + name
                            + "\" already exists. Pick it instead of adding a new one.");
                }
            }
        }
        int strips = Math.max(1, l.newStripsPerPack);
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO medicines (name, manufacturer, purchase_price, sale_price, mrp, pack_size, strips_per_pack, " +
                "sell_by_strip, stock_quantity, minimum_stock, supplier_id, is_active, unit, branch_code) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 5, ?, TRUE, 'PCS', ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setString(2, l.newCompany != null ? l.newCompany.trim() : "");
            ps.setBigDecimal(3, z(l.tradePrice));
            ps.setBigDecimal(4, l.salePrice != null ? l.salePrice : z(l.mrp));
            ps.setBigDecimal(5, z(l.mrp));
            ps.setInt(6, Math.max(1, l.newPackSize));
            ps.setInt(7, strips);
            ps.setBoolean(8, strips > 1);
            if (d.supplierId > 0) ps.setLong(9, d.supplierId); else ps.setNull(9, Types.BIGINT);
            ps.setString(10, branch);
            ps.executeUpdate();
            try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); l.medicineId = gk.getLong(1); }
        }
        l.medicineName = name;
        l.medicineCompany = l.newCompany;
        l.packSize = Math.max(1, l.newPackSize);
        l.stripsPerPack = strips;
        AuditDAO.log(c, "MEDICINE_ADD", "MEDICINE", "MED-" + l.medicineId + " " + name, null, null,
                "Added from scanned bill #" + d.scanId);
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private BillDraft findDraftAnyStatus(long scanId) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            return load(c, scanId, false);
        }
    }

    /** The stored draft of this branch. {@code mustBeDraft}: refuse anything not waiting for review. */
    private static BillDraft load(Connection c, long scanId, boolean mustBeDraft) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT status, draft, purchase_id, branch_code FROM bill_scans WHERE id = ? AND branch_code = ?")) {
            ps.setLong(1, scanId);
            ps.setString(2, BranchFilter.writeBranch());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Scanned bill " + scanId + " was not found in your branch.");
                String status = rs.getString(1);
                BillDraft d = rs.getString(2) == null ? new BillDraft() : GSON.fromJson(rs.getString(2), BillDraft.class);
                d.scanId = scanId;
                d.status = status;
                d.branchCode = rs.getString(4);
                if (mustBeDraft && !BillDraft.STATUS_DRAFT.equals(status)) {
                    throw new IllegalStateException(switch (status) {
                        case "SAVED" -> "This bill is already saved as a purchase.";
                        case STATUS_READING -> "This bill is still being read.";
                        case BillDraft.STATUS_WAITING -> "This bill is waiting for the reading service; choose \"Enter by hand\" to type it in now.";
                        default -> "This bill could not be read; scan it again.";
                    });
                }
                return d;
            }
        }
    }

    private static void lockDraft(Connection c, long scanId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT status FROM bill_scans WHERE id = ? FOR UPDATE")) {
            ps.setLong(1, scanId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || !BillDraft.STATUS_DRAFT.equals(rs.getString(1))) {
                    throw new IllegalStateException("This bill is already saved as a purchase.");
                }
            }
        }
    }

    /** What the screen may not change: who, where, when and which pages. */
    private static void keepServerFields(BillDraft d, BillDraft stored) {
        d.branchCode = stored.branchCode;
        d.uploadedBy = stored.uploadedBy;
        d.uploadedAt = stored.uploadedAt;
        d.pages = stored.pages;
        d.status = stored.status;
        d.manual = stored.manual;
        d.readTries = stored.readTries;
        d.nextTry = null;
        d.purchaseId = 0;
        d.purchaseNumber = null;
        if (d.lines == null) d.lines = new ArrayList<>();
        int no = 0;
        for (Line l : d.lines) {
            l.no = ++no;
            if (l.unclear == null) l.unclear = new ArrayList<>();
            if (l.confirmed == null) l.confirmed = new ArrayList<>();
            if (l.candidates == null) l.candidates = new ArrayList<>();
        }
        if (d.supplierChoices == null) d.supplierChoices = new ArrayList<>();
    }

    private static void removeScan(String branch, long scanId) {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM bill_scans WHERE id = ? AND status <> 'SAVED'")) {
            ps.setLong(1, scanId);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Could not remove scan {}: {}", scanId, e.getMessage());
        }
        deleteDir(scanDir(branch, scanId));
    }

    /**
     * Old failed reads (from before entry by hand existed) are removed after a day. Bills waiting for the
     * reader are never removed here: they are retried, then handed over for entry by hand.
     */
    private static void purgeFailed(String branch) {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "DELETE FROM bill_scans WHERE branch_code = ? AND status = 'FAILED' AND uploaded_at < NOW() - INTERVAL 1 DAY")) {
            ps.setString(1, branch);
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("Could not purge old scans: {}", e.getMessage());
        }
    }

    static Path scanDir(String branch, long scanId) {
        String b = branch == null ? "_" : branch.replaceAll("[^A-Za-z0-9_-]", "_");
        return scansDir().resolve(b).resolve(String.valueOf(scanId));
    }

    private static void deleteDir(Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) { }
            });
        } catch (IOException e) {
            log.warn("Could not delete {}: {}", dir, e.getMessage());
        }
    }

    private static String name(ScanUpload f) {
        return f.fileName == null || f.fileName.isBlank() ? "A file" : "\"" + f.fileName + "\"";
    }

    private static String field(String f) {
        if (f == null) return null;
        String k = f.trim();
        for (String x : FIELDS) if (x.equalsIgnoreCase(k) || x.equalsIgnoreCase(k.replace("_", ""))) return x;
        return switch (k.toLowerCase(Locale.ROOT)) {
            case "name_on_bill", "medicine", "product" -> Field.NAME;
            case "trade_price", "rate", "price" -> Field.TRADE_PRICE;
            case "discount", "discount_pct" -> Field.DISCOUNT;
            case "tax", "tax_pct" -> Field.TAX;
            case "net_amount", "amount" -> Field.NET;
            case "quantity" -> Field.QTY;
            default -> null;
        };
    }

    private static String text(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static LocalDate date(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (Exception e) { return null; }
    }

    private static BigDecimal number(double v) {
        BigDecimal b = BigDecimal.valueOf(Math.max(0, v)).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
        return b.scale() < 0 ? b.setScale(0) : b;
    }

    private static BigDecimal money(double v) {
        return v > 0 ? BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP) : null;
    }

    private static BigDecimal z(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
}
