package com.medstore.controller;

import com.google.gson.Gson;
import com.medstore.dao.MedicineDAO;
import com.medstore.dao.SupplierDAO;
import com.medstore.model.BatchRules;
import com.medstore.model.BillChecks;
import com.medstore.model.BillChecks.Issue;
import com.medstore.model.BillChecks.Level;
import com.medstore.model.BillDraft;
import com.medstore.model.BillDraft.Choice;
import com.medstore.model.BillDraft.Field;
import com.medstore.model.BillDraft.Line;
import com.medstore.model.Medicine;
import com.medstore.model.Permission;
import com.medstore.model.ScanUpload;
import com.medstore.model.Supplier;
import com.medstore.rpc.Json;
import com.medstore.service.PurchaseScanService;
import com.medstore.util.AlertUtil;
import com.medstore.util.FxmlLoader;
import com.medstore.util.SessionManager;
import com.medstore.util.Styles;
import com.medstore.util.Toast;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.*;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import org.kordamp.ikonli.javafx.FontIcon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * Review screen for a scanned distributor bill ("automatic purchase entry from distributor bill photos").
 *
 * Left: the bill photo (zoom; the selected line is highlighted where it was read). Right: the draft lines,
 * coloured green / yellow / red by {@link BillChecks}. Save purchase stays disabled while a red problem
 * remains or the totals differ (a Branch Head may accept a known difference with a note and PIN).
 * Nothing reaches stock, prices or the supplier balance until Save.
 */
public class BillReviewController {

    private static final Logger log = LoggerFactory.getLogger(BillReviewController.class);
    private static final Gson GSON = Json.gson();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    @FXML private BorderPane root;
    @FXML private Label subtitleLabel;
    @FXML private ComboBox<Choice> supplierBox;
    @FXML private Button createSupplierBtn;
    @FXML private Label distributorOnBill;
    @FXML private TextField invoiceField;
    @FXML private DatePicker invoiceDatePicker;
    @FXML private TextField billNetField;
    @FXML private TextField extraChargesField;
    @FXML private Label totalsLabel;
    @FXML private VBox totalsNoteBox;
    @FXML private TextField totalsNoteField;
    @FXML private Label readerNotesLabel;
    @FXML private Label headerIssuesLabel;
    @FXML private SplitPane split;
    @FXML private Button prevPageBtn;
    @FXML private Button nextPageBtn;
    @FXML private Label pageLabel;
    @FXML private Slider zoomSlider;
    @FXML private ScrollPane photoScroll;
    @FXML private StackPane photoStack;
    @FXML private ImageView photoView;
    @FXML private Pane overlay;
    @FXML private Rectangle highlight;
    @FXML private VBox pdfBox;
    @FXML private Label linesLabel;
    @FXML private Button removeLineBtn;
    @FXML private TableView<Line> linesTable;
    @FXML private VBox detailBox;
    @FXML private Label detailTitle;
    @FXML private VBox issuesBox;
    @FXML private HBox pickBox;
    @FXML private ComboBox<Choice> candidateBox;
    @FXML private Button newMedicineBtn;
    @FXML private GridPane newMedicineForm;
    @FXML private TextField newNameField;
    @FXML private TextField newCompanyField;
    @FXML private TextField newPackField;
    @FXML private TextField newStripsField;
    @FXML private HBox batchBox;
    @FXML private TextField salePriceField;
    @FXML private Button looksRightBtn;
    @FXML private Label summaryLabel;
    @FXML private ComboBox<String> paymentBox;
    @FXML private TextField paidField;
    @FXML private Button saveBtn;

    private final PurchaseScanService service = new PurchaseScanService();
    private BillDraft draft;
    private List<Issue> issues = List.of();
    private final Map<Integer, Image> pages = new HashMap<>();
    /** Photos chosen on this PC, by page number (shown while the server reads). */
    private final Map<Integer, File> localFiles = new HashMap<>();
    private int currentPage = 1;
    private boolean loading;
    private int editVersion;
    private int savedVersion;
    private boolean refreshing;
    private final PauseTransition refreshTimer = new PauseTransition(Duration.millis(900));
    private Timeline poll;
    private StackPane readingOverlay;
    private Label readingLabel;
    private Label readingDetail;
    private Button retryBtn;
    private long readingStarted;
    private Runnable onSaved = () -> { };
    private List<Supplier> allSuppliers = List.of();
    private boolean saving;

    // ── opening ──────────────────────────────────────────────────────────────

    /** Choose photos / a PDF of a bill, send them for reading, and open the review screen. */
    public static void scanNew(Window owner, Runnable onSaved) {
        FileChooser fc = new FileChooser();
        fc.setTitle("Choose the bill's photos (one per page) or its PDF");
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Bill photos or PDF", "*.jpg", "*.jpeg", "*.png", "*.bmp", "*.tif", "*.tiff", "*.pdf"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        List<File> files = fc.showOpenMultipleDialog(owner);
        if (files == null || files.isEmpty()) return;
        if (files.size() > 10) { AlertUtil.warn("Too many pages", "At most 10 pages per bill."); return; }
        files = new ArrayList<>(files);
        files.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        long total = files.stream().mapToLong(File::length).sum();
        if (total > 20L * 1024 * 1024) { AlertUtil.warn("Pages too large", "The pages are larger than 20 MB together. Use smaller photos."); return; }

        List<File> chosen = files;
        Node anchor = owner.getScene() != null ? owner.getScene().getRoot() : null;
        if (anchor != null) Toast.info(anchor, "Sending " + chosen.size() + " page(s) to be read…");
        Thread t = new Thread(() -> {
            try {
                List<ScanUpload> up = new ArrayList<>();
                for (File f : chosen) up.add(new ScanUpload(f.getName(), Base64.getEncoder().encodeToString(Files.readAllBytes(f.toPath()))));
                BillDraft d = new PurchaseScanService().scan(up);
                Platform.runLater(() -> open(owner, d, chosen, onSaved));
            } catch (Exception e) {
                log.warn("Bill scan upload failed: {}", e.getMessage());
                Platform.runLater(() -> AlertUtil.error("Bill not sent", message(e)
                        + "\n\nYou can still enter this bill by hand on the Purchase screen."));
            }
        }, "bill-scan-upload");
        t.setDaemon(true);
        t.start();
    }

    /** Lists this branch's unfinished scanned bills and opens the chosen one. */
    public static void chooseDraft(Window owner, Runnable onSaved) {
        Thread t = new Thread(() -> {
            try {
                List<BillDraft> list = new PurchaseScanService().findOpenDrafts();
                Platform.runLater(() -> {
                    if (list.isEmpty()) { AlertUtil.info("Scanned bills", "There are no unfinished scanned bills."); return; }
                    Map<String, BillDraft> byLabel = new LinkedHashMap<>();
                    for (BillDraft d : list) {
                        String who = d.supplierName != null ? d.supplierName : (d.distributorName != null ? d.distributorName : "Distributor ?");
                        String label = "#" + d.scanId + "  " + who
                                + (d.invoiceNo != null ? "  ·  invoice " + d.invoiceNo : "")
                                + (d.uploadedAt != null ? "  ·  " + d.uploadedAt.format(TIME) : "")
                                + (BillDraft.STATUS_READING.equals(d.status) ? "  (still reading)"
                                   : BillDraft.STATUS_WAITING.equals(d.status) ? "  (waiting for the reading service)"
                                   : "  ·  " + d.lines.size() + " lines" + (d.manual ? " (by hand)" : ""));
                        byLabel.put(label, d);
                    }
                    ChoiceDialog<String> dlg = new ChoiceDialog<>(byLabel.keySet().iterator().next(), byLabel.keySet());
                    dlg.setTitle("Unfinished scanned bills");
                    dlg.setHeaderText("Pick a scanned bill to check and save");
                    dlg.initOwner(owner);
                    dlg.showAndWait().ifPresent(k -> open(owner, byLabel.get(k), List.of(), onSaved));
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Scanned bills", message(e)));
            }
        }, "bill-scan-drafts");
        t.setDaemon(true);
        t.start();
    }

    static void open(Window owner, BillDraft d, List<File> local, Runnable onSaved) {
        try {
            FXMLLoader loader = FxmlLoader.load("/fxml/bill_review.fxml");
            Parent rootNode = loader.load();
            BillReviewController c = loader.getController();
            c.onSaved = onSaved != null ? onSaved : () -> { };
            for (int i = 0; i < local.size(); i++) c.localFiles.put(i + 1, local.get(i));
            Stage stage = new Stage();
            stage.setTitle("Scanned bill #" + d.scanId);
            stage.initOwner(owner);
            Scene scene = FxmlLoader.themed(rootNode);
            stage.setScene(scene);
            scene.getAccelerators().put(new KeyCodeCombination(KeyCode.S, KeyCombination.SHORTCUT_DOWN), c::handleSave);
            stage.setOnCloseRequest(e -> c.beforeClose());
            stage.setMaximized(true);
            stage.show();
            c.start(d);
        } catch (Exception e) {
            log.error("Cannot open bill review", e);
            AlertUtil.error("Cannot open the scanned bill", e.getMessage());
        }
    }

    // ── setup ────────────────────────────────────────────────────────────────

    @FXML
    public void initialize() {
        paymentBox.setItems(FXCollections.observableArrayList("CREDIT", "CASH", "CHEQUE", "BANK"));
        refreshTimer.setOnFinished(e -> doRefresh());
        buildTable();

        supplierBox.setOnAction(e -> {
            if (loading || supplierBox.getValue() == null) return;
            Choice c = supplierBox.getValue();
            draft.supplierId = c.id;
            draft.supplierName = c.name;
            draft.createDistributor = false;
            draft.distributorMatch = BillDraft.MATCHED;
            draft.distributorMatchedBy = "MANUAL";
            changed();
        });
        invoiceField.textProperty().addListener((o, a, b) -> { if (!loading) { draft.invoiceNo = b.trim(); changed(); } });
        invoiceDatePicker.valueProperty().addListener((o, a, b) -> { if (!loading) { draft.invoiceDate = b; changed(); } });
        billNetField.textProperty().addListener((o, a, b) -> { if (!loading) { draft.billNet = parse(b); changed(); } });
        extraChargesField.textProperty().addListener((o, a, b) -> { if (!loading) { draft.billExtraCharges = parse(b); changed(); } });
        totalsNoteField.textProperty().addListener((o, a, b) -> { if (!loading) { draft.totalsNote = b; changed(); } });
        paymentBox.valueProperty().addListener((o, a, b) -> { if (!loading && b != null) { draft.paymentMethod = b; changed(); } });
        paidField.textProperty().addListener((o, a, b) -> { if (!loading) { draft.amountPaid = parse(b); changed(); } });
        salePriceField.setOnAction(e -> commitSalePrice());
        salePriceField.focusedProperty().addListener((o, a, f) -> { if (!f) commitSalePrice(); });
        candidateBox.setOnAction(e -> {
            Line l = selected();
            Choice c = candidateBox.getValue();
            if (loading || l == null || c == null || c.id == l.medicineId) return;
            pickMedicine(l, c.id, c.name, c.detail);
        });

        zoomSlider.valueProperty().addListener((o, a, b) -> layoutPhoto());
        photoScroll.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, e -> {
            if (!e.isControlDown()) return;
            zoomSlider.setValue(zoomSlider.getValue() * (e.getDeltaY() > 0 ? 1.1 : 0.9));
            e.consume();
        });
        createSupplierBtn.setDisable(SessionManager.access(Permission.MASTER_SUPPLIERS) != Permission.Access.FULL);
        if (createSupplierBtn.isDisabled()) {
            createSupplierBtn.setTooltip(new Tooltip("Only the Branch Head can add a distributor"));
        }
        newMedicineBtn.setDisable(!SessionManager.can(Permission.INVENTORY_EDIT));

        // the reading overlay sits over the centre
        Node center = root.getCenter();
        StackPane stack = new StackPane(center);
        root.setCenter(stack);
        readingLabel = new Label("Reading the bill…");
        readingLabel.getStyleClass().add("text-lg");
        readingDetail = new Label("This takes about a minute. You can close this window: the bill waits under\n"
                + "Purchase → Scan bill → Unfinished scanned bills.");
        readingDetail.setWrapText(true);
        readingDetail.setMaxWidth(520);
        Button byHand = new Button("Enter by hand now");
        byHand.setTooltip(new Tooltip("Type the lines in yourself beside the photo. All the same checks apply."));
        byHand.setOnAction(e -> handleEnterByHand());
        retryBtn = new Button("Try again now");
        retryBtn.setOnAction(e -> handleRetryNow());
        retryBtn.setVisible(false);
        retryBtn.setManaged(false);
        HBox actions = new HBox(8, byHand, retryBtn);
        actions.setAlignment(Pos.CENTER);
        VBox card = new VBox(12, new ProgressIndicator(), readingLabel, readingDetail, actions);
        card.setAlignment(Pos.CENTER);
        card.getStyleClass().add("scan-reading-card");
        card.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        readingOverlay = new StackPane(card);
        readingOverlay.getStyleClass().add("scan-reading");
        readingOverlay.setVisible(false);
        stack.getChildren().add(readingOverlay);

        Thread t = new Thread(() -> {
            try {
                List<Supplier> s = new SupplierDAO().findAll();
                Platform.runLater(() -> { allSuppliers = s; fillSuppliers(); });
            } catch (Exception e) {
                log.warn("Cannot load distributors: {}", e.getMessage());
            }
        }, "bill-review-suppliers");
        t.setDaemon(true);
        t.start();
    }

    private void start(BillDraft d) {
        draft = d;
        if (stillReading(d)) {
            readingStarted = System.currentTimeMillis();
            readingOverlay.setVisible(true);
            root.getTop().setDisable(true);
            root.getBottom().setDisable(true);
            showPage(1);
            showReadingState(d);
            poll = new Timeline(new KeyFrame(Duration.seconds(2), e -> pollOnce()));
            poll.setCycleCount(Timeline.INDEFINITE);
            poll.play();
        } else {
            setDraft(d);
        }
    }

    private static boolean stillReading(BillDraft d) {
        return BillDraft.STATUS_READING.equals(d.status) || BillDraft.STATUS_WAITING.equals(d.status);
    }

    /** Reading, or waiting because the reading service cannot be reached (the server keeps trying). */
    private void showReadingState(BillDraft d) {
        boolean waiting = BillDraft.STATUS_WAITING.equals(d.status);
        retryBtn.setVisible(waiting);
        retryBtn.setManaged(waiting);
        if (waiting) {
            readingLabel.setText("The bill reading service can't be reached right now");
            readingDetail.setText(nz(d.readerNotes, "")
                    + (d.nextTry != null ? "\nThe server tries again by itself at " + d.nextTry.format(DateTimeFormatter.ofPattern("HH:mm"))
                        + " and keeps trying for a few hours; the photo is kept." : "\nTrying again…")
                    + "\n\nYou don't have to wait: choose \"Enter by hand now\" and type the lines in beside the photo."
                    + " The totals, duplicate, expiry, MRP and price checks still apply.");
        } else {
            long secs = (System.currentTimeMillis() - readingStarted) / 1000;
            readingLabel.setText(String.format("Reading the bill… %d:%02d", secs / 60, secs % 60));
            readingDetail.setText("This takes about a minute. You can close this window: the bill waits under\n"
                    + "Purchase → Scan bill → Unfinished scanned bills.");
        }
    }

    private void handleEnterByHand() {
        long id = draft.scanId;
        if (poll != null) poll.stop();
        background(() -> {
            try {
                BillDraft d = service.enterByHand(id);
                Platform.runLater(() -> {
                    if (stillReading(d)) { poll.play(); return; }
                    readingOverlay.setVisible(false);
                    root.getTop().setDisable(false);
                    root.getBottom().setDisable(false);
                    setDraft(d);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    AlertUtil.error("Enter by hand", message(e));
                    if (poll != null) poll.play();
                });
            }
        });
    }

    private void handleRetryNow() {
        long id = draft.scanId;
        readingStarted = System.currentTimeMillis();
        background(() -> service.retryNow(id));
    }

    private void pollOnce() {
        if (BillDraft.STATUS_READING.equals(draft.status)) showReadingState(draft);
        long id = draft.scanId;
        Thread t = new Thread(() -> {
            try {
                BillDraft d = service.findDraft(id);
                Platform.runLater(() -> {
                    if (stillReading(d)) {
                        if (!d.status.equals(draft.status)) readingStarted = System.currentTimeMillis();
                        draft = d;
                        showReadingState(d);
                        return;
                    }
                    poll.stop();
                    // the server may have turned sideways pages upright: show its copy, not the local file
                    localFiles.clear();
                    pages.clear();
                    photoView.setImage(null);
                    readingOverlay.setVisible(false);
                    root.getTop().setDisable(false);
                    root.getBottom().setDisable(false);
                    if (BillDraft.STATUS_FAILED.equals(d.status)) {
                        AlertUtil.error("The bill could not be read", (d.readerNotes != null ? d.readerNotes : "Reading failed.")
                                + "\n\nEnter this bill by hand on the Purchase screen.");
                        background(() -> service.deleteDraft(id));
                        stage().close();
                        return;
                    }
                    setDraft(d);
                });
            } catch (Exception e) {
                log.debug("Poll failed: {}", e.getMessage());
            }
        }, "bill-review-poll");
        t.setDaemon(true);
        t.start();
    }

    private void setDraft(BillDraft d) {
        int sel = linesTable.getSelectionModel().getSelectedIndex();
        loading = true;
        try {
            draft = d;
            subtitleLabel.setText("#" + d.scanId + " · " + d.pages.size() + " page" + (d.pages.size() == 1 ? "" : "s")
                    + (d.uploadedAt != null ? " · scanned " + d.uploadedAt.format(TIME) : "")
                    + (d.uploadedBy != null ? " by " + d.uploadedBy : ""));
            fillSuppliers();
            String onBill = "On the bill: " + nz(d.distributorName, "name not read")
                    + (d.distributorNtn != null ? " · NTN " + d.distributorNtn : "")
                    + (d.distributorPhone != null ? " · " + d.distributorPhone : "")
                    + (d.createDistributor ? "   → will be added as a new distributor" : "");
            distributorOnBill.setText(onBill);
            invoiceField.setText(nz(d.invoiceNo, ""));
            invoiceDatePicker.setValue(d.invoiceDate);
            billNetField.setText(plain(d.billNet));
            extraChargesField.setText(plain(d.billExtraCharges));
            totalsNoteField.setText(nz(d.totalsNote, ""));
            paymentBox.setValue(nz(d.paymentMethod, "CREDIT"));
            paidField.setText(plain(d.amountPaid));
            boolean notes = d.readerNotes != null && !d.readerNotes.isBlank();
            readerNotesLabel.setText(notes ? (d.manual ? "Enter by hand: " : "Reader's note: ") + d.readerNotes
                    + (d.manual && d.lines.isEmpty() ? "  Start with the distributor, invoice no. and the bill's net total, then \"Add line\" for each item." : "") : "");
            readerNotesLabel.setVisible(notes);
            readerNotesLabel.setManaged(notes);
            linesTable.setItems(FXCollections.observableArrayList(d.lines));
        } finally {
            loading = false;
        }
        recheck();
        if (currentPage > d.pages.size()) currentPage = 1;
        if (pages.isEmpty() || photoView.getImage() == null) showPage(currentPage);
        if (!d.lines.isEmpty()) {
            linesTable.getSelectionModel().select(sel >= 0 && sel < d.lines.size() ? sel : 0);
        }
        Platform.runLater(this::handleFit);
    }

    private void fillSuppliers() {
        if (draft == null) return;
        boolean was = loading;
        loading = true;
        try {
            List<Choice> items = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            for (Choice c : draft.supplierChoices) if (seen.add(c.id)) items.add(new Choice(c.id, c.name, "suggested", c.score));
            for (Supplier s : allSuppliers) if (seen.add(s.getId())) items.add(new Choice(s.getId(), s.getName(), s.getPhone(), 0));
            if (draft.supplierId > 0 && seen.add(draft.supplierId)) items.add(0, new Choice(draft.supplierId, draft.supplierName, "", 1));
            supplierBox.setItems(FXCollections.observableArrayList(items));
            supplierBox.setValue(items.stream().filter(c -> c.id == draft.supplierId && draft.supplierId > 0).findFirst().orElse(null));
            supplierBox.setPromptText(draft.createDistributor ? "New: " + draft.distributorName : "Pick the distributor");
        } finally {
            loading = was;
        }
    }

    // ── the table ────────────────────────────────────────────────────────────

    private void buildTable() {
        linesTable.getColumns().add(column("#", 40, l -> String.valueOf(l.no), null, null));
        TableColumn<Line, String> med = column("Medicine", 230, this::medicineText, Field.MEDICINE, null);
        linesTable.getColumns().add(med);
        TableColumn<Line, String> bill = column("On bill", 200,
                l -> nz(l.nameOnBill, "") + (l.pack != null ? "  [" + l.pack + "]" : ""), Field.NAME, null);
        linesTable.getColumns().add(bill);
        linesTable.getColumns().add(column("Batch", 90, l -> nz(l.batch, ""), Field.BATCH, (l, v) -> {
            l.batch = BatchRules.normaliseBatchNo(v);
            l.correctExpiry = false;
            return true;
        }));
        linesTable.getColumns().add(column("Expiry", 80, l -> l.expiry == null ? "" : BatchRules.formatMonthYear(l.expiry), Field.EXPIRY, (l, v) -> {
            if (v.isBlank()) { l.expiry = null; return true; }
            LocalDate d = BatchRules.parseMonthYear(v);
            if (d == null) { Toast.error(linesTable, "Write the expiry as MM/YYYY, e.g. 05/2027"); return false; }
            l.expiry = BatchRules.monthEnd(d);
            l.correctExpiry = false;
            return true;
        }));
        linesTable.getColumns().add(number("Qty", 60, l -> l.qty, Field.QTY, (l, v) -> l.qty = v));
        linesTable.getColumns().add(number("Bonus", 60, l -> l.bonus, Field.BONUS, (l, v) -> l.bonus = v));
        linesTable.getColumns().add(number("Rate", 80, l -> l.tradePrice, Field.TRADE_PRICE, (l, v) -> l.tradePrice = v));
        linesTable.getColumns().add(number("Disc %", 60, l -> l.discountPct, Field.DISCOUNT, (l, v) -> l.discountPct = v));
        linesTable.getColumns().add(number("Tax %", 60, l -> l.taxPct, Field.TAX, (l, v) -> l.taxPct = v));
        linesTable.getColumns().add(number("MRP", 80, l -> l.mrp, Field.MRP, (l, v) -> {
            boolean sameAsSale = l.salePrice == null || l.mrp == null || l.salePrice.compareTo(l.mrp) == 0;
            l.mrp = v;
            if (sameAsSale) l.salePrice = v;
        }));
        linesTable.getColumns().add(column("Net", 90, l -> BillChecks.money(l.net()), Field.NET, null));

        linesTable.setRowFactory(tv -> new TableRow<>() {
            @Override protected void updateItem(Line l, boolean empty) {
                super.updateItem(l, empty);
                Level w = empty || l == null ? null : BillChecks.worst(issues, l.no);
                Styles.set(this, when(w == Level.RED ? "scan-row-red" : w == Level.YELLOW ? "scan-row-yellow" : null));
            }
        });
        linesTable.getSelectionModel().setCellSelectionEnabled(false);
        linesTable.getSelectionModel().selectedItemProperty().addListener((o, a, l) -> { showDetail(l); highlightLine(l); });
        linesTable.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER && linesTable.getEditingCell() == null) { nextFlagged(); e.consume(); }
        });
        linesTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }

    private interface NumberSetter { void set(Line l, BigDecimal v); }

    private TableColumn<Line, String> number(String title, double w, Function<Line, BigDecimal> get, String field, NumberSetter set) {
        TableColumn<Line, String> c = column(title, w, l -> plain(get.apply(l)), field, (l, v) -> {
            BigDecimal n = parse(v);
            if (!v.isBlank() && n == null) { Toast.error(linesTable, title + ": enter a number"); return false; }
            if (n != null && n.signum() < 0) { Toast.error(linesTable, title + " cannot be negative"); return false; }
            set.set(l, n);
            return true;
        });
        c.getStyleClass().add("col-amount");
        return c;
    }

    private TableColumn<Line, String> column(String title, double w, Function<Line, String> get, String field,
                                            BiPredicate<Line, String> set) {
        TableColumn<Line, String> c = new TableColumn<>(title);
        c.setPrefWidth(w);
        c.setSortable(false);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(get.apply(cd.getValue())));
        c.setCellFactory(col -> new CheckCell(field, set));
        c.setEditable(set != null);
        return c;
    }

    /** A cell coloured by its own check result, edited with a text field; an edit counts as "a person looked". */
    private final class CheckCell extends TableCell<Line, String> {
        private final String field;
        private final BiPredicate<Line, String> setter;
        private TextField tf;
        private boolean committing;

        CheckCell(String field, BiPredicate<Line, String> setter) {
            this.field = field;
            this.setter = setter;
        }

        @Override public void startEdit() {
            if (setter == null || isEmpty()) return;
            super.startEdit();
            tf = new TextField(getItem());
            tf.setOnAction(e -> commit(true));
            tf.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.ESCAPE) cancelEdit(); });
            tf.focusedProperty().addListener((o, a, f) -> { if (!f && isEditing()) commit(false); });
            setText(null);
            setGraphic(tf);
            tf.requestFocus();
            tf.selectAll();
        }

        private void commit(boolean viaEnter) {
            if (committing || tf == null) return;
            committing = true;
            try {
                Line l = getTableRow() == null ? null : getTableRow().getItem();
                String v = tf.getText() == null ? "" : tf.getText().trim();
                cancelEdit();
                if (l == null) return;
                if (setter.test(l, v)) {
                    l.confirm(field);
                    changed();
                    if (viaEnter) Platform.runLater(BillReviewController.this::nextFlagged);
                }
            } finally {
                committing = false;
            }
        }

        @Override public void cancelEdit() {
            super.cancelEdit();
            setGraphic(null);
            setText(getItem());
        }

        @Override protected void updateItem(String item, boolean empty) {
            super.updateItem(item, empty);
            if (empty) { setText(null); setGraphic(null); Styles.set(this); setTooltip(null); return; }
            if (!isEditing()) { setText(item); setGraphic(null); }
            Line l = getTableRow() == null ? null : getTableRow().getItem();
            Level w = l == null || field == null ? null : BillChecks.worst(issues, l.no, field);
            boolean ok = l != null && Field.MEDICINE.equals(field) && l.medicineId > 0 && w == null;
            Styles.set(this, when(w == Level.RED ? "scan-cell-red" : w == Level.YELLOW ? "scan-cell-yellow" : ok ? "scan-cell-ok" : null));
            String tip = l == null || field == null ? null : issues.stream()
                    .filter(i -> i.line == l.no && field.equals(i.field)).map(i -> i.text).reduce((a, b) -> a + "\n" + b).orElse(null);
            setTooltip(tip == null ? null : new Tooltip(tip));
        }
    }

    private String medicineText(Line l) {
        if (l.medicineId > 0) return nz(l.medicineName, "?");
        if (BillDraft.NEW.equals(l.match)) {
            return l.isConfirmed(Field.NEW_MEDICINE) ? "New: " + nz(l.newName, "") : "Not found: add as new or search";
        }
        if (BillDraft.CHECK.equals(l.match)) return "Pick: " + l.candidates.size() + " close matches";
        return "Pick the medicine";
    }

    // ── checking ─────────────────────────────────────────────────────────────

    private void changed() {
        if (loading || draft == null) return;
        editVersion++;
        recheck();
        refreshTimer.playFromStart();
    }

    private void recheck() {
        if (draft == null) return;
        issues = BillChecks.check(draft, LocalDate.now());
        linesTable.refresh();

        BigDecimal adj = BillChecks.adjustment(draft);
        String lines = "Lines Rs " + BillChecks.money(BillChecks.linesTotal(draft))
                + (adj.signum() != 0 ? (adj.signum() > 0 ? " + invoice tax/charges Rs " : " − invoice discount Rs ") + BillChecks.money(adj.abs()) : "");
        boolean match = BillChecks.totalsMatch(draft);
        if (draft.billNet == null) {
            totalsLabel.setText(lines + " · bill total not entered");
        } else {
            totalsLabel.setText(lines + " · Bill Rs " + BillChecks.money(draft.billNet) + " · "
                    + (match ? "matches" : "difference Rs " + BillChecks.money(BillChecks.difference(draft).abs())));
        }
        Styles.set(totalsLabel, match ? "scan-totals-ok" : "scan-totals-bad");
        boolean needNote = draft.billNet != null && !match;
        totalsNoteBox.setVisible(needNote);
        totalsNoteBox.setManaged(needNote);

        StringBuilder head = new StringBuilder();
        for (Issue i : issues) {
            if (i.line == 0 && i.level == Level.RED && !(Field.TOTALS.equals(i.field))) {
                head.append(head.length() > 0 ? "\n" : "").append("• ").append(i.text);
            }
        }
        headerIssuesLabel.setText(head.toString());
        headerIssuesLabel.setVisible(head.length() > 0);
        headerIssuesLabel.setManaged(head.length() > 0);
        Styles.set(invoiceField, when(BillChecks.worst(issues, 0, Field.INVOICE_NO) == Level.RED ? "bd-danger" : null));

        long red = issues.stream().filter(i -> i.level == Level.RED).count();
        long yellow = issues.stream().filter(i -> i.level == Level.YELLOW).count();
        long okLines = draft.lines.stream().filter(l -> BillChecks.worst(issues, l.no) == null).count();
        linesLabel.setText(draft.lines.size() + " lines · " + okLines + " sure");
        boolean canSave = BillChecks.canSave(draft, issues) && !saving;
        summaryLabel.setText(red == 0 && yellow == 0 ? "All checks passed"
                : red + " to fix · " + yellow + " to look at" + (canSave ? " (can be saved)" : ""));
        Styles.set(summaryLabel, red > 0 && !canSave ? "fg-danger" : "fg-success");
        saveBtn.setDisable(!canSave);
        showDetail(selected());
    }

    private void nextFlagged() {
        if (draft == null || draft.lines.isEmpty()) return;
        int start = Math.max(0, linesTable.getSelectionModel().getSelectedIndex());
        int n = draft.lines.size();
        for (int k = 1; k <= n; k++) {
            int idx = (start + k) % n;
            Line l = draft.lines.get(idx);
            Optional<Issue> first = issues.stream().filter(i -> i.line == l.no)
                    .sorted(Comparator.comparing((Issue i) -> i.level)).findFirst();
            if (first.isEmpty()) continue;
            linesTable.getSelectionModel().select(idx);
            linesTable.scrollTo(Math.max(0, idx - 3));
            TableColumn<Line, ?> col = columnFor(first.get().field);
            if (col != null && col.isEditable()) {
                Platform.runLater(() -> linesTable.edit(idx, (TableColumn<Line, String>) col));
            }
            return;
        }
        Toast.success(linesTable, "No more lines to check");
    }

    private TableColumn<Line, ?> columnFor(String field) {
        String title = switch (field) {
            case Field.BATCH -> "Batch";
            case Field.EXPIRY -> "Expiry";
            case Field.QTY -> "Qty";
            case Field.BONUS -> "Bonus";
            case Field.TRADE_PRICE -> "Rate";
            case Field.DISCOUNT -> "Disc %";
            case Field.TAX -> "Tax %";
            case Field.MRP -> "MRP";
            default -> null;
        };
        if (title == null) return null;
        for (TableColumn<Line, ?> c : linesTable.getColumns()) if (title.equals(c.getText())) return c;
        return null;
    }

    // ── the selected line ────────────────────────────────────────────────────

    private Line selected() { return linesTable.getSelectionModel().getSelectedItem(); }

    private void showDetail(Line l) {
        boolean has = l != null;
        detailBox.setDisable(!has);
        removeLineBtn.setDisable(!has);
        if (!has) { detailTitle.setText("Select a line"); issuesBox.getChildren().clear(); return; }
        boolean was = loading;
        loading = true;
        try {
            detailTitle.setText("Line " + l.no + " · " + nz(l.nameOnBill, "(no name read)")
                    + (l.company != null ? " · " + l.company : "") + (l.pack != null ? " · pack " + l.pack : "")
                    + (l.lastPrice != null ? "   (last bought at Rs " + BillChecks.money(l.lastPrice)
                       + (l.lastPurchaseNo != null ? ", " + l.lastPurchaseNo : "") + ")" : ""));
            issuesBox.getChildren().clear();
            for (Issue i : issues) {
                if (i.line != l.no) continue;
                Label lab = new Label(i.text, new FontIcon(i.level == Level.RED ? "mdi2c-close-circle-outline" : "mdi2a-alert-outline"));
                lab.setWrapText(true);
                lab.getStyleClass().add(i.level == Level.RED ? "scan-issue-red" : "scan-issue-yellow");
                issuesBox.getChildren().add(lab);
            }
            if (issuesBox.getChildren().isEmpty()) {
                Label ok = new Label("Everything on this line checks out.", new FontIcon("mdi2c-check-circle-outline"));
                ok.getStyleClass().add("fg-success");
                issuesBox.getChildren().add(ok);
            }
            List<Choice> cands = new ArrayList<>(l.candidates);
            if (l.medicineId > 0 && cands.stream().noneMatch(c -> c.id == l.medicineId)) {
                cands.add(0, new Choice(l.medicineId, l.medicineName, l.medicineCompany, 1));
            }
            candidateBox.setItems(FXCollections.observableArrayList(cands));
            candidateBox.setValue(cands.stream().filter(c -> c.id == l.medicineId && l.medicineId > 0).findFirst().orElse(null));
            candidateBox.setPromptText(cands.isEmpty() ? "No close matches" : cands.size() + " close matches");

            boolean form = l.medicineId <= 0 && BillDraft.NEW.equals(l.match);
            newMedicineForm.setVisible(form);
            newMedicineForm.setManaged(form);
            if (form) {
                newNameField.setText(nz(l.newName, nz(l.nameOnBill, "")));
                newCompanyField.setText(nz(l.newCompany, nz(l.company, "")));
                newPackField.setText(l.newPackSize > 0 ? String.valueOf(l.newPackSize) : "1");
                newStripsField.setText(l.newStripsPerPack > 0 ? String.valueOf(l.newStripsPerPack) : "1");
            }
            boolean batch = l.stockBatchExpiry != null && l.expiry != null && !l.correctExpiry && !l.isConfirmed(Field.EXPIRY);
            batchBox.setVisible(batch);
            batchBox.setManaged(batch);
            salePriceField.setText(plain(l.salePrice));
            looksRightBtn.setDisable(issues.stream().noneMatch(i -> i.line == l.no && i.level == Level.YELLOW));
        } finally {
            loading = was;
        }
    }

    private void pickMedicine(Line l, long id, String name, String detail) {
        l.medicineId = id;
        l.medicineName = name;
        l.medicineCompany = detail;
        l.match = BillDraft.MATCHED;
        l.matchedBy = "MANUAL";
        l.correctExpiry = false;
        l.confirm(Field.MEDICINE);
        l.confirmed.remove(Field.NEW_MEDICINE);
        changed();
    }

    @FXML private void handleSearchMedicine() {
        Line l = selected();
        if (l == null) return;
        MedicinePicker.pick(stage(), nz(l.nameOnBill, "").split("\\s+")[0]).ifPresent(m ->
                pickMedicine(l, m.getId(), m.getName(), nz(m.getManufacturer(), "")));
    }

    @FXML private void handleNewMedicine() {
        Line l = selected();
        if (l == null) return;
        l.medicineId = 0;
        l.medicineName = null;
        l.match = BillDraft.NEW;
        if (l.newName == null) l.newName = l.nameOnBill == null ? "" : l.nameOnBill.toUpperCase();
        if (l.newCompany == null) l.newCompany = l.company;
        l.confirmed.remove(Field.NEW_MEDICINE);
        changed();
        newNameField.requestFocus();
    }

    @FXML private void handleConfirmNewMedicine() {
        Line l = selected();
        if (l == null) return;
        int pack, strips;
        try {
            pack = Integer.parseInt(newPackField.getText().trim());
            strips = Integer.parseInt(newStripsField.getText().trim());
        } catch (NumberFormatException e) {
            Toast.error(newPackField, "Units per pack and strips per pack must be whole numbers");
            return;
        }
        if (newNameField.getText().isBlank() || pack <= 0 || strips <= 0) {
            Toast.error(newNameField, "Fill the name, units per pack and strips per pack");
            return;
        }
        l.newName = newNameField.getText().trim().toUpperCase();
        l.newCompany = newCompanyField.getText().trim();
        l.newPackSize = pack;
        l.newStripsPerPack = strips;
        l.medicineId = 0;
        l.match = BillDraft.NEW;
        l.confirm(Field.NEW_MEDICINE);
        changed();
    }

    @FXML private void handleCorrectExpiry() {
        Line l = selected();
        if (l == null) return;
        l.correctExpiry = true;
        changed();
    }

    @FXML private void handleSeparateBatch() {
        Line l = selected();
        if (l == null) return;
        l.correctExpiry = false;
        l.confirm(Field.EXPIRY);
        changed();
    }

    /** The person compared the line with the photo: every yellow point of it is confirmed. */
    @FXML private void handleLooksRight() {
        Line l = selected();
        if (l == null) return;
        for (Issue i : issues) {
            if (i.line != l.no || i.level != Level.YELLOW) continue;
            if (Field.EXPIRY.equals(i.field) && l.stockBatchExpiry != null && !l.unclear.contains(Field.EXPIRY)) continue;
            l.confirm(i.field);
        }
        l.confirm(Field.LINE);
        changed();
        nextFlagged();
    }

    private void commitSalePrice() {
        Line l = selected();
        if (loading || l == null) return;
        BigDecimal v = parse(salePriceField.getText());
        if (Objects.equals(v, l.salePrice)) return;
        l.salePrice = v;
        changed();
    }

    @FXML private void handleAddLine() {
        if (draft == null) return;
        Line l = new Line();
        l.no = draft.lines.size() + 1;
        l.nameOnBill = "";
        l.confidence = "high";
        l.match = BillDraft.CHECK;
        draft.lines.add(l);
        linesTable.getItems().add(l);
        linesTable.getSelectionModel().select(l);
        changed();
        handleSearchMedicine();
    }

    @FXML private void handleRemoveLine() {
        Line l = selected();
        if (l == null) return;
        if (!AlertUtil.confirm("Remove line", "Remove line " + l.no + " (" + nz(l.nameOnBill, "") + ") from this purchase?")) return;
        draft.lines.remove(l);
        int no = 0;
        for (Line x : draft.lines) x.no = ++no;
        linesTable.getItems().setAll(draft.lines);
        changed();
    }

    @FXML private void handleCreateSupplier() {
        TextInputDialog dlg = new TextInputDialog(nz(draft.distributorName, ""));
        dlg.setTitle("New distributor");
        dlg.setHeaderText("Add this distributor when the purchase is saved?\n"
                + (draft.distributorNtn != null ? "NTN " + draft.distributorNtn + "  " : "")
                + (draft.distributorPhone != null ? "Phone " + draft.distributorPhone : ""));
        dlg.setContentText("Name:");
        dlg.initOwner(stage());
        dlg.showAndWait().map(String::trim).filter(s -> !s.isEmpty()).ifPresent(name -> {
            draft.distributorName = name;
            draft.createDistributor = true;
            draft.supplierId = 0;
            draft.supplierName = null;
            fillSuppliers();
            setDraftHeaderText();
            changed();
        });
    }

    private void setDraftHeaderText() {
        distributorOnBill.setText("On the bill: " + nz(draft.distributorName, "name not read")
                + (draft.createDistributor ? "   → will be added as a new distributor" : ""));
    }

    // ── photo ────────────────────────────────────────────────────────────────

    private void showPage(int n) {
        if (draft == null || draft.pages.isEmpty()) return;
        currentPage = Math.max(1, Math.min(n, draft.pages.size()));
        BillDraft.Page p = draft.pages.get(currentPage - 1);
        pageLabel.setText("Page " + currentPage + " of " + draft.pages.size());
        prevPageBtn.setDisable(currentPage <= 1);
        nextPageBtn.setDisable(currentPage >= draft.pages.size());
        boolean pdf = "application/pdf".equals(p.mediaType);
        pdfBox.setVisible(pdf);
        pdfBox.setManaged(pdf);
        photoScroll.setVisible(!pdf);
        photoScroll.setManaged(!pdf);
        if (pdf) return;
        Image img = pages.get(currentPage);
        if (img == null && localFiles.containsKey(currentPage)) {
            img = new Image(localFiles.get(currentPage).toURI().toString(), true);
            pages.put(currentPage, img);
        }
        if (img != null) { photoView.setImage(img); layoutPhoto(); return; }
        int page = currentPage;
        long id = draft.scanId;
        Thread t = new Thread(() -> {
            try {
                byte[] b = Base64.getDecoder().decode(service.pageImage(id, page));
                Image loaded = new Image(new ByteArrayInputStream(b));
                Platform.runLater(() -> {
                    pages.put(page, loaded);
                    if (currentPage == page) { photoView.setImage(loaded); layoutPhoto(); highlightLine(selected()); }
                });
            } catch (Exception e) {
                log.warn("Cannot load page {}: {}", page, e.getMessage());
            }
        }, "bill-review-page");
        t.setDaemon(true);
        t.start();
    }

    /** The stored page size is the reader's coordinate space; the photo is drawn at that size × zoom. */
    private void layoutPhoto() {
        if (draft == null || draft.pages.isEmpty()) return;
        BillDraft.Page p = draft.pages.get(currentPage - 1);
        double baseW = p.width > 0 ? p.width : (photoView.getImage() != null ? photoView.getImage().getWidth() : 1000);
        double baseH = p.height > 0 ? p.height : (photoView.getImage() != null ? photoView.getImage().getHeight() : 1400);
        double z = zoomSlider.getValue();
        photoView.setFitWidth(baseW * z);
        overlay.setPrefSize(baseW * z, baseH * z);
        overlay.setMinSize(baseW * z, baseH * z);
        highlightLine(selected());
    }

    private void highlightLine(Line l) {
        if (l == null || l.page <= 0 || l.yBottom <= l.yTop || draft == null) { highlight.setVisible(false); return; }
        if (l.page != currentPage) { showPage(l.page); return; }
        BillDraft.Page p = draft.pages.get(currentPage - 1);
        if ("application/pdf".equals(p.mediaType) || p.width <= 0) { highlight.setVisible(false); return; }
        double z = zoomSlider.getValue();
        double y = Math.max(0, l.yTop - 4) * z;
        double h = (l.yBottom - l.yTop + 8) * z;
        highlight.setX(0);
        highlight.setY(y);
        highlight.setWidth(p.width * z);
        highlight.setHeight(h);
        highlight.setVisible(true);
        double contentH = p.height * z;
        double viewH = photoScroll.getViewportBounds().getHeight();
        if (contentH > viewH) photoScroll.setVvalue(Math.max(0, Math.min(1, (y - viewH / 3) / (contentH - viewH))));
    }

    @FXML private void handlePrevPage() { showPage(currentPage - 1); }
    @FXML private void handleNextPage() { showPage(currentPage + 1); }

    @FXML private void handleFit() {
        if (draft == null || draft.pages.isEmpty()) return;
        BillDraft.Page p = draft.pages.get(currentPage - 1);
        double w = photoScroll.getViewportBounds().getWidth();
        if (p.width > 0 && w > 50) zoomSlider.setValue(Math.max(zoomSlider.getMin(), (w - 8) / p.width));
    }

    /** Turns a sideways photo page 90° clockwise (stored that way on the server). */
    @FXML private void handleRotate() {
        if (draft == null || draft.pages.isEmpty() || !BillDraft.STATUS_DRAFT.equals(draft.status)) return;
        int page = currentPage;
        long id = draft.scanId;
        background(() -> {
            try {
                BillDraft.Page turned = service.rotatePage(id, page);
                Platform.runLater(() -> {
                    BillDraft.Page p = draft.pages.get(page - 1);
                    p.width = turned.width;
                    p.height = turned.height;
                    for (Line l : draft.lines) if (l.page == page) { l.yTop = 0; l.yBottom = 0; }
                    pages.remove(page);
                    localFiles.remove(page);
                    photoView.setImage(null);
                    showPage(page);
                    Platform.runLater(this::handleFit);
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Rotate page", message(e)));
            }
        });
    }

    @FXML private void handleOpenPdf() {
        long id = draft.scanId;
        background(() -> {
            byte[] b = Base64.getDecoder().decode(service.pageImage(id, 1));
            File f = File.createTempFile("bill-" + id + "-", ".pdf");
            f.deleteOnExit();
            Files.write(f.toPath(), b);
            java.awt.Desktop.getDesktop().open(f);
        });
    }

    // ── refresh / save / delete ──────────────────────────────────────────────

    /** Sends the draft to the server: facts are updated (last price, batch on shelf, duplicate bill) and corrections kept. */
    private void doRefresh() {
        if (draft == null || saving || !BillDraft.STATUS_DRAFT.equals(draft.status)) return;
        if (refreshing) { refreshTimer.playFromStart(); return; }
        refreshing = true;
        int version = editVersion;
        BillDraft copy = GSON.fromJson(GSON.toJson(draft), BillDraft.class);
        Thread t = new Thread(() -> {
            try {
                BillDraft fresh = service.refresh(copy);
                Platform.runLater(() -> {
                    refreshing = false;
                    savedVersion = Math.max(savedVersion, version);
                    if (version == editVersion) setDraft(fresh); else refreshTimer.playFromStart();
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    refreshing = false;
                    log.warn("Refresh failed: {}", e.getMessage());
                    Toast.error(linesTable, "Not synced with the server: " + message(e));
                });
            }
        }, "bill-review-refresh");
        t.setDaemon(true);
        t.start();
    }

    @FXML private void handleSave() {
        if (draft == null || saving || saveBtn.isDisabled()) return;
        if (linesTable.getEditingCell() != null) linesTable.edit(-1, null);
        commitSalePrice();
        issues = BillChecks.check(draft, LocalDate.now());
        if (!BillChecks.canSave(draft, issues)) { recheck(); return; }
        if (!AlertUtil.confirm("Save purchase", "Save " + draft.lines.size() + " lines from "
                + nz(draft.supplierName, nz(draft.distributorName, "the distributor")) + ", invoice " + draft.invoiceNo
                + ", as a purchase?\n\nStock, prices and the distributor's balance will be updated.")) return;
        saving = true;
        refreshTimer.stop();
        saveBtn.setDisable(true);
        BillDraft copy = GSON.fromJson(GSON.toJson(draft), BillDraft.class);
        Thread t = new Thread(() -> {
            try {
                BillDraft done = service.confirm(copy);
                Platform.runLater(() -> {
                    saving = false;
                    draft.status = BillDraft.STATUS_SAVED;
                    AlertUtil.info("Purchase saved", "Saved as purchase " + done.purchaseNumber
                            + ". Stock, batches, prices and the distributor's balance are updated.");
                    onSaved.run();
                    stage().close();
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    saving = false;
                    AlertUtil.error("Purchase not saved", message(e));
                    recheck();
                    refreshTimer.playFromStart();
                });
            }
        }, "bill-review-save");
        t.setDaemon(true);
        t.start();
    }

    @FXML private void handleDelete() {
        if (draft == null) return;
        if (!AlertUtil.confirm("Delete scanned bill", "Delete this scanned bill? Nothing was saved from it, "
                + "so stock, prices and balances stay as they are.")) return;
        if (poll != null) poll.stop();
        refreshTimer.stop();
        long id = draft.scanId;
        Thread t = new Thread(() -> {
            try {
                service.deleteDraft(id);
                Platform.runLater(() -> { draft.status = "DELETED"; stage().close(); });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Not deleted", message(e)));
            }
        }, "bill-review-delete");
        t.setDaemon(true);
        t.start();
    }

    @FXML private void handleClose() {
        beforeClose();
        stage().close();
    }

    /** Keeps the person's corrections: the draft waits under "Unfinished scanned bills". */
    private void beforeClose() {
        if (poll != null) poll.stop();
        refreshTimer.stop();
        if (draft != null && BillDraft.STATUS_DRAFT.equals(draft.status) && editVersion > savedVersion && !saving) {
            BillDraft copy = GSON.fromJson(GSON.toJson(draft), BillDraft.class);
            background(() -> service.refresh(copy));
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private Stage stage() { return (Stage) root.getScene().getWindow(); }

    private interface Job { void run() throws Exception; }

    private static void background(Job job) {
        Thread t = new Thread(() -> {
            try { job.run(); } catch (Exception e) { log.warn("Background job failed: {}", e.getMessage()); }
        }, "bill-review-bg");
        t.setDaemon(true);
        t.start();
    }

    static String message(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    private static String[] when(String c) { return c == null ? new String[0] : new String[]{c}; }

    private static String nz(String s, String dflt) { return s == null || s.isBlank() ? dflt : s; }

    private static String plain(BigDecimal v) {
        if (v == null) return "";
        BigDecimal s = v.stripTrailingZeros();
        return (s.scale() < 0 ? s.setScale(0) : s).toPlainString();
    }

    private static BigDecimal parse(String s) {
        if (s == null || s.isBlank()) return null;
        try { return new BigDecimal(s.trim().replace(",", "")); } catch (NumberFormatException e) { return null; }
    }

    // ── medicine search dialog ───────────────────────────────────────────────

    /** Search this branch's medicines by name, company or barcode. */
    static final class MedicinePicker {
        static Optional<Medicine> pick(Window owner, String initial) {
            Dialog<Medicine> dlg = new Dialog<>();
            dlg.setTitle("Pick the medicine");
            dlg.initOwner(owner);
            TextField search = new TextField(initial);
            search.setPromptText("Name, company or barcode");
            ListView<Medicine> list = new ListView<>();
            list.setPrefSize(560, 360);
            list.setCellFactory(lv -> new ListCell<>() {
                @Override protected void updateItem(Medicine m, boolean empty) {
                    super.updateItem(m, empty);
                    setText(empty || m == null ? null : m.getName()
                            + (m.getManufacturer() != null && !m.getManufacturer().isBlank() ? "  ·  " + m.getManufacturer() : "")
                            + (m.getPackSize() > 1 ? "  ·  pack " + m.getPackSize() : "")
                            + "  ·  stock " + m.stockText());
                }
            });
            PauseTransition wait = new PauseTransition(Duration.millis(300));
            wait.setOnFinished(e -> {
                String term = search.getText().trim();
                if (term.length() < 2) return;
                Thread t = new Thread(() -> {
                    try {
                        List<Medicine> found = new MedicineDAO().search(term);
                        Platform.runLater(() -> { list.getItems().setAll(found); if (!found.isEmpty()) list.getSelectionModel().select(0); });
                    } catch (Exception ex) {
                        log.warn("Medicine search failed: {}", ex.getMessage());
                    }
                }, "bill-review-search");
                t.setDaemon(true);
                t.start();
            });
            search.textProperty().addListener((o, a, b) -> wait.playFromStart());
            search.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.DOWN) { list.requestFocus(); e.consume(); } });
            list.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && list.getSelectionModel().getSelectedItem() != null) {
                    dlg.setResult(list.getSelectionModel().getSelectedItem());
                    dlg.close();
                }
            });
            VBox box = new VBox(8, search, list);
            dlg.getDialogPane().setContent(box);
            dlg.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
            dlg.setResultConverter(bt -> bt == ButtonType.OK ? list.getSelectionModel().getSelectedItem() : null);
            Platform.runLater(search::requestFocus);
            wait.playFromStart();
            return dlg.showAndWait();
        }
    }
}
