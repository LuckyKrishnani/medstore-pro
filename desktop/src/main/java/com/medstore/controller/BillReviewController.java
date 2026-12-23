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
import com.medstore.model.OcrPage;
import com.medstore.model.ScanUpload;
import com.medstore.model.Supplier;
import com.medstore.rpc.Json;
import com.medstore.service.PurchaseScanService;
import com.medstore.util.AlertUtil;
import com.medstore.util.FxmlLoader;
import com.medstore.util.SessionManager;
import com.medstore.util.Styles;
import com.medstore.util.Toast;
import com.medstore.util.BillText;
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
import java.math.RoundingMode;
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
    @FXML private HBox pageTabs;
    @FXML private Label photoTitle;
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
    @FXML private TextField medicineSearchField;
    @FXML private Button addToInventoryBtn;
    private com.medstore.util.MedicineSearchBox medicineSearch;
    /** A medicine is being added to the inventory: the draft is not sent or saved meanwhile. */
    private boolean adding;
    @FXML private TextField newNameField;
    @FXML private TextField newCompanyField;
    @FXML private TextField newPackField;
    @FXML private TextField newStripsField;
    @FXML private HBox batchBox;
    @FXML private TextField salePriceField;
    @FXML private Button looksRightBtn;
    @FXML private Label summaryLabel;
    @FXML private Label sumsLabel;
    @FXML private Label redPill;
    @FXML private Label yellowPill;
    @FXML private Label okPill;
    @FXML private Label zoomLabel;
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
    private TableColumn<Line, String> discountCol, salesTaxCol, furtherTaxCol, advanceTaxCol;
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

    /** At most this many pages in one bill, and this many bills sent in one go. */
    static final int MAX_PAGES = 10, MAX_BILLS = 100;

    /**
     * Choose bill photos / PDFs, send them for reading and open the first on the review screen.
     * One file is one bill. Several files: each PDF is its own bill; photos are asked about — the pages
     * of one bill, or one bill each (a day's bills sent together, then checked one after another).
     */
    public static void scanNew(Window owner, Runnable onSaved) {
        FileChooser fc = new FileChooser();
        fc.setTitle("Choose bill photos or PDFs (one bill, or many bills at once)");
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Bill photos or PDF", "*.jpg", "*.jpeg", "*.png", "*.bmp", "*.tif", "*.tiff", "*.pdf"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        List<File> files = fc.showOpenMultipleDialog(owner);
        if (files == null || files.isEmpty()) return;
        files = new ArrayList<>(files);
        files.sort(Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));

        List<List<File>> bills = groupIntoBills(files, owner);
        if (bills == null) return;
        if (bills.size() > MAX_BILLS) { AlertUtil.warn("Too many bills", "Send at most " + MAX_BILLS + " bills at a time."); return; }
        for (List<File> bill : bills) {
            if (bill.size() > MAX_PAGES) { AlertUtil.warn("Too many pages", "At most " + MAX_PAGES + " pages per bill."); return; }
            if (bill.stream().mapToLong(File::length).sum() > 20L * 1024 * 1024) {
                AlertUtil.warn("Pages too large", bill.get(0).getName() + ": a bill's pages are larger than 20 MB together. Use smaller photos.");
                return;
            }
        }
        send(owner, bills, onSaved);
    }

    /** Files → bills. Null when the person cancels the question. */
    private static List<List<File>> groupIntoBills(List<File> files, Window owner) {
        List<List<File>> bills = new ArrayList<>();
        if (files.size() == 1) { bills.add(files); return bills; }
        List<File> photos = new ArrayList<>();
        for (File f : files) {
            if (f.getName().toLowerCase(Locale.ROOT).endsWith(".pdf")) bills.add(List.of(f));
            else photos.add(f);
        }
        if (photos.isEmpty()) return bills;
        if (photos.size() == 1) { bills.add(photos); return bills; }
        List<List<File>> arranged = arrangePhotos(photos, owner);
        if (arranged == null) return null;
        bills.addAll(arranged);
        return bills;
    }


    /**
     * Several photos: the person sees each one small and marks where a bill starts, so 1-page and
     * 2–4-page bills can be sent together. The order can be fixed with the arrows. Null when cancelled.
     */
    private static List<List<File>> arrangePhotos(List<File> photos, Window owner) {
        List<File> order = new ArrayList<>(photos);
        Map<File, Boolean> starts = new HashMap<>();
        for (File p : order) starts.put(p, true);

        Dialog<ButtonType> dlg = new Dialog<>();
        dlg.initOwner(owner);
        dlg.setTitle("Arrange the bills");
        dlg.getDialogPane().getStylesheets().add(BillReviewController.class.getResource("/css/styles.css").toExternalForm());
        dlg.getDialogPane().getStyleClass().add("scan-arrange");
        dlg.setHeaderText("A bill of 2, 3 or more pages: untick \"New bill\" on its 2nd, 3rd … photo.\n"
                + "Point at a photo to see it large.");
        ButtonType send = new ButtonType("Send", ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(send, ButtonType.CANCEL);

        VBox list = new VBox(4);
        Label count = new Label();
        count.getStyleClass().add("scan-summary");
        Map<File, Image> thumbs = new HashMap<>();
        Runnable[] redraw = new Runnable[1];
        redraw[0] = () -> {
            list.getChildren().clear();
            int bill = 0, page = 0;
            for (int i = 0; i < order.size(); i++) {
                File f = order.get(i);
                boolean first = i == 0 || starts.get(f);
                if (first) { bill++; page = 1; } else page++;
                int idx = i;
                ImageView iv = new ImageView(thumbs.computeIfAbsent(f, x -> new Image(x.toURI().toString(), 72, 72, true, true, true)));
                iv.setFitWidth(72);
                iv.setFitHeight(72);
                iv.setPreserveRatio(true);
                StackPane thumb = new StackPane(iv);
                thumb.setMinSize(76, 76);
                thumb.getStyleClass().add("scan-thumb");
                Tooltip large = new Tooltip();
                large.setShowDelay(javafx.util.Duration.millis(250));
                large.setShowDuration(javafx.util.Duration.seconds(30));
                large.setOnShowing(e -> {
                    if (large.getGraphic() == null) large.setGraphic(new ImageView(new Image(f.toURI().toString(), 520, 520, true, true, true)));
                });
                Tooltip.install(thumb, large);

                Label where = new Label("Bill " + bill + " · page " + page);
                where.getStyleClass().add(first ? "scan-arrange-first" : "scan-arrange-next");
                Label name = new Label(f.getName());
                name.getStyleClass().add("scan-subtitle");
                VBox text = new VBox(2, where, name);
                HBox.setHgrow(text, Priority.ALWAYS);

                CheckBox nb = new CheckBox("New bill");
                nb.setSelected(first);
                nb.setDisable(i == 0);
                nb.setOnAction(e -> { starts.put(f, nb.isSelected()); redraw[0].run(); });

                Button up = new Button("↑");
                up.setDisable(i == 0);
                up.setOnAction(e -> { swapPhotos(order, starts, idx, idx - 1); redraw[0].run(); });
                Button down = new Button("↓");
                down.setDisable(i == order.size() - 1);
                down.setOnAction(e -> { swapPhotos(order, starts, idx, idx + 1); redraw[0].run(); });
                up.getStyleClass().addAll("btn-secondary", "scan-icon-btn");
                down.getStyleClass().addAll("btn-secondary", "scan-icon-btn");
                up.setTooltip(new Tooltip("Move up"));
                down.setTooltip(new Tooltip("Move down"));

                HBox row = new HBox(10, thumb, text, nb, up, down);
                row.setAlignment(Pos.CENTER_LEFT);
                row.getStyleClass().add(first ? "scan-arrange-row-first" : "scan-arrange-row");
                list.getChildren().add(row);
            }
            count.setText("= " + bill + (bill == 1 ? " bill" : " bills") + " from " + order.size() + " photos");
            Button ok = (Button) dlg.getDialogPane().lookupButton(send);
            if (ok != null) ok.setText(bill == 1 ? "Send 1 bill" : "Send " + bill + " bills");
        };

        Button allSeparate = new Button("Each photo is a separate bill");
        allSeparate.setOnAction(e -> { for (File p : order) starts.put(p, true); redraw[0].run(); });
        Button allOne = new Button("All photos are one bill");
        allOne.setOnAction(e -> { for (File p : order) starts.put(p, false); redraw[0].run(); });
        allSeparate.getStyleClass().add("btn-secondary");
        allOne.getStyleClass().add("btn-secondary");
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox quick = new HBox(8, allSeparate, allOne, gap, count);
        quick.setAlignment(Pos.CENTER_LEFT);

        ScrollPane sp = new ScrollPane(list);
        sp.setFitToWidth(true);
        sp.setPrefSize(640, 400);
        VBox content = new VBox(10, quick, sp);
        dlg.getDialogPane().setContent(content);
        redraw[0].run();
        dlg.getDialogPane().lookupButton(send).getStyleClass().add("btn-primary");
        dlg.getDialogPane().lookupButton(ButtonType.CANCEL).getStyleClass().add("btn-secondary");

        Optional<ButtonType> r = dlg.showAndWait();
        if (r.isEmpty() || r.get() != send) return null;
        return splitBills(order, starts);
    }

    /** Two photos change places; where a bill starts stays where it was in the list. */
    static void swapPhotos(List<File> order, Map<File, Boolean> starts, int i, int j) {
        File a = order.get(i), b = order.get(j);
        boolean startsA = starts.get(a), startsB = starts.get(b);
        Collections.swap(order, i, j);
        starts.put(b, startsA);
        starts.put(a, startsB);
    }

    /** Photos in order → bills: a photo marked as a start (and always the first) opens a new bill. */
    static List<List<File>> splitBills(List<File> order, Map<File, Boolean> starts) {
        List<List<File>> bills = new ArrayList<>();
        for (File f : order) {
            if (bills.isEmpty() || starts.get(f)) bills.add(new ArrayList<>());
            bills.get(bills.size() - 1).add(f);
        }
        return bills;
    }
    /** Uploads the bills one after another; the first opens as soon as it is in, the rest wait in the list. */
    private static void send(Window owner, List<List<File>> bills, Runnable onSaved) {
        Node anchor = owner.getScene() != null ? owner.getScene().getRoot() : null;
        if (anchor != null) Toast.info(anchor, bills.size() == 1 ? "Sending the bill to be read…"
                : "Sending " + bills.size() + " bills to be read…");
        Thread t = new Thread(() -> {
            int sent = 0;
            List<String> failed = new ArrayList<>();
            for (List<File> bill : bills) {
                try {
                    List<ScanUpload> up = new ArrayList<>();
                    for (File f : bill) {
                        ScanUpload u = new ScanUpload(f.getName(), Base64.getEncoder().encodeToString(Files.readAllBytes(f.toPath())));
                        // read on this PC (free, offline); the server builds the lines from it
                        List<OcrPage> words = BillText.read(f);
                        if (!words.isEmpty()) u.ocr = words;
                        up.add(u);
                    }
                    BillDraft d = new PurchaseScanService().scan(up);
                    sent++;
                    if (sent == 1) Platform.runLater(() -> open(owner, d, bill, onSaved));
                    else if (anchor != null) {
                        int n = sent;
                        Platform.runLater(() -> Toast.info(anchor, "Sent " + n + " of " + bills.size() + " bills"));
                    }
                } catch (Exception e) {
                    log.warn("Bill scan upload failed ({}): {}", bill.get(0).getName(), e.getMessage());
                    failed.add(bill.get(0).getName() + " — " + message(e));
                }
            }
            int ok = sent;
            Platform.runLater(() -> {
                if (!failed.isEmpty()) {
                    AlertUtil.error(ok == 0 ? "Bill not sent" : failed.size() + " bill(s) not sent",
                            String.join("\n", failed.subList(0, Math.min(10, failed.size())))
                            + "\n\nSend them again, or enter them by hand on the Purchase screen.");
                } else if (ok > 1 && anchor != null) {
                    Toast.success(anchor, "All " + ok + " bills sent. Each one opens after you save the one before "
                            + "(also under Scan bill → Unfinished scanned bills).");
                }
            });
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

    /** A bill waiting for the review screen being opened in the main window to pick it up. */
    private record Pending(BillDraft draft, List<File> local, Runnable onSaved) {}
    private static Pending pending;

    /**
     * Opens a scanned bill. Once it is read its lines go straight onto the Purchase screen, where they are
     * checked, changed and saved like any purchase; while it is being read, or to type it in beside the
     * photo, the bill's own screen opens.
     */
    static void open(Window owner, BillDraft d, List<File> local, Runnable onSaved) {
        if (readyForPurchase(d) && owner != null && owner.getScene() != null
                && PurchaseController.startScan(com.medstore.util.Shell.of(owner.getScene().getRoot()), d)) return;
        openReview(owner, d, local, onSaved);
    }

    private static boolean readyForPurchase(BillDraft d) {
        return BillDraft.STATUS_DRAFT.equals(d.status) && !d.lines.isEmpty();
    }

    /** Opens the bill beside its photo: in the main window (as every screen), or a window of its own when there is none. */
    static void openReview(Window owner, BillDraft d, List<File> local, Runnable onSaved) {
        com.medstore.util.Shell shell = owner != null && owner.getScene() != null
                ? com.medstore.util.Shell.of(owner.getScene().getRoot()) : null;
        if (shell != null) {
            pending = new Pending(d, local, onSaved);
            if (shell.openFresh("bill_review.fxml", "Scanned bill #" + d.scanId) == null) pending = null;
            return;
        }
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
        setupMedicineSearch();
        addingDone();
        candidateBox.setOnAction(e -> {
            Line l = selected();
            Choice c = candidateBox.getValue();
            if (loading || l == null || c == null || c.id == l.medicineId) return;
            pickMedicine(l, c.id, c.name, c.detail);
        });

        zoomSlider.valueProperty().addListener((o, a, b) -> {
            zoomLabel.setText(Math.round(b.doubleValue() * 100) + "%");
            layoutPhoto();
        });
        zoomLabel.setText(Math.round(zoomSlider.getValue() * 100) + "%");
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
        readingDetail = new Label("This takes about a minute. You can go to another screen: the bill waits under\n"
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

        // Opened in the main window: pick up the bill, Ctrl+S saves, and leaving the screen keeps the corrections
        Pending p = pending;
        pending = null;
        if (p != null) {
            onSaved = p.onSaved() != null ? p.onSaved() : () -> { };
            for (int i = 0; i < p.local().size(); i++) localFiles.put(i + 1, p.local().get(i));
            com.medstore.util.Shell.onKeys(root, false, e -> {
                if (e.isShortcutDown() && e.getCode() == KeyCode.S) { handleSave(); e.consume(); }
            });
            root.sceneProperty().addListener((o, was, now) -> { if (was != null && now == null) beforeClose(); });
            Platform.runLater(() -> start(p.draft()));
        }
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
            readingDetail.setText("This takes about a minute. You can go to another screen: the bill waits under\n"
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
                        leave();
                        return;
                    }
                    draft = d;
                    if (readyForPurchase(d) && toPurchase()) return;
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
            Tooltip whole = new Tooltip(readerNotesLabel.getText());
            whole.setWrapText(true);
            whole.setMaxWidth(420);
            readerNotesLabel.setTooltip(notes ? whole : null);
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
        linesTable.getColumns().add(column("#", 30, l -> String.valueOf(l.no), null, null));
        TableColumn<Line, String> med = column("Medicine", 190, this::medicineText, Field.MEDICINE, null);
        linesTable.getColumns().add(med);
        TableColumn<Line, String> bill = column("On bill", 150,
                l -> nz(l.nameOnBill, "") + (l.pack != null ? "  [" + l.pack + "]" : ""), Field.NAME, null);
        linesTable.getColumns().add(bill);
        linesTable.getColumns().add(column("Batch", 72, l -> nz(l.batch, ""), Field.BATCH, (l, v) -> {
            l.batch = BatchRules.normaliseBatchNo(v);
            l.correctExpiry = false;
            return true;
        }));
        linesTable.getColumns().add(column("Expiry", 72, l -> l.expiry == null ? "" : BatchRules.formatMonthYear(l.expiry), Field.EXPIRY, (l, v) -> {
            if (v.isBlank()) { l.expiry = null; return true; }
            LocalDate d = BatchRules.parseMonthYear(v);
            if (d == null) { Toast.error(linesTable, "Write the expiry as MM/YYYY, e.g. 05/2027"); return false; }
            l.expiry = BatchRules.monthEnd(d);
            l.correctExpiry = false;
            return true;
        }));
        linesTable.getColumns().add(number("Qty", 48, l -> l.qty, Field.QTY, (l, v) -> l.qty = v));
        linesTable.getColumns().add(number("Bonus", 50, l -> l.bonus, Field.BONUS, (l, v) -> l.bonus = v));
        linesTable.getColumns().add(number("Rate", 66, l -> l.tradePrice, Field.TRADE_PRICE, (l, v) -> l.tradePrice = v));
        // Gross − Discount + taxes = Net, worked out again on every change: compare with the printed bill
        TableColumn<Line, String> gross = column("Gross", 76, l -> BillChecks.money(l.gross()), Field.GROSS, null);
        gross.getStyleClass().add("col-amount");
        linesTable.getColumns().add(gross);
        discountCol = amount("Disc", 72, Field.DISCOUNT, Line::discount, l -> l.discountPct, l -> l.discountAmt,
                (l, v) -> l.discountPct = v, (l, v) -> l.discountAmt = v, Line::gross);
        salesTaxCol = amount("S.Tax", 54, Field.TAX, Line::salesTax, l -> l.taxPct, l -> l.salesTaxAmt,
                (l, v) -> l.taxPct = v, (l, v) -> l.salesTaxAmt = v, BillReviewController::afterDiscount);
        furtherTaxCol = amount("F.Tax", 52, null, l -> l.furtherTaxAmt, l -> null, l -> l.furtherTaxAmt,
                null, (l, v) -> l.furtherTaxAmt = v, BillReviewController::afterDiscount);
        advanceTaxCol = amount("Adv.Tax", 54, null, l -> l.advanceTaxAmt, l -> null, l -> l.advanceTaxAmt,
                null, (l, v) -> l.advanceTaxAmt = v, l -> afterDiscount(l).add(l.salesTax()).add(nz(l.furtherTaxAmt)));
        linesTable.getColumns().addAll(List.of(discountCol, salesTaxCol, furtherTaxCol, advanceTaxCol));
        linesTable.getColumns().add(number("MRP", 58, l -> l.mrp, Field.MRP, (l, v) -> {
            boolean sameAsSale = l.salePrice == null || l.mrp == null || l.salePrice.compareTo(l.mrp) == 0;
            l.mrp = v;
            if (sameAsSale) l.salePrice = v;
        }));
        TableColumn<Line, String> net = column("Net", 80, l -> BillChecks.money(l.net()), Field.NET, null);
        net.getStyleClass().add("col-amount");
        linesTable.getColumns().add(net);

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
        linesTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
    }

    private static BigDecimal afterDiscount(Line l) { return l.gross().subtract(l.discount()); }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    /**
     * A discount or tax. Shown in rupees when this bill prints rupees, else in %; typed the same way, or with
     * a "%" or "Rs" to say which. {@code setPct} null: kept in rupees only.
     */
    private TableColumn<Line, String> amount(String title, double w, String field, Function<Line, BigDecimal> rupees,
                                            Function<Line, BigDecimal> pct, Function<Line, BigDecimal> amt,
                                            NumberSetter setPct, NumberSetter setAmt, Function<Line, BigDecimal> of) {
        Function<Line, Boolean> asRupees = l -> setPct == null || amt.apply(l) != null
                || draft != null && draft.lines.stream().anyMatch(x -> amt.apply(x) != null);
        TableColumn<Line, String> c = column(title, w, l -> plain(asRupees.apply(l) ? rupees.apply(l) : pct.apply(l)), field, (l, v) -> {
            String t = v.replaceAll("(?i)rs\\.?|%|\\s", "");
            boolean percent = v.contains("%") || !v.toLowerCase(Locale.ROOT).contains("rs") && !asRupees.apply(l);
            BigDecimal n = parse(t);
            if (!t.isBlank() && n == null) { Toast.error(linesTable, title + ": enter an amount, or a percent like 5%"); return false; }
            if (n != null && (n.signum() < 0 || percent && n.compareTo(BigDecimal.valueOf(100)) > 0)) {
                Toast.error(linesTable, title + ": 0 to 100 %"); return false;
            }
            if (percent && setPct != null) { setPct.set(l, n); setAmt.set(l, null); }
            else if (percent) setAmt.set(l, n == null ? null : of.apply(l).multiply(n).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP));
            else { setAmt.set(l, n); if (setPct != null) setPct.set(l, null); }
            return true;
        });
        c.getStyleClass().add("col-amount");
        return c;
    }

    /** Headings say Rs or %, and a tax no line of the bill has takes no room. */
    private void refreshTaxColumns() {
        boolean disc = draft.lines.stream().anyMatch(l -> l.discountAmt != null), tax = draft.lines.stream().anyMatch(l -> l.salesTaxAmt != null);
        discountCol.setText(disc ? "Disc Rs" : "Disc %");
        salesTaxCol.setText(tax ? "S.Tax Rs" : "S.Tax %");
        boolean others = draft.lines.stream().anyMatch(l -> nz(l.furtherTaxAmt).add(nz(l.advanceTaxAmt)).signum() != 0);
        salesTaxCol.setVisible(!others || draft.lines.stream().anyMatch(l -> l.salesTax().signum() != 0));
        furtherTaxCol.setVisible(draft.lines.stream().anyMatch(l -> nz(l.furtherTaxAmt).signum() != 0));
        advanceTaxCol.setVisible(draft.lines.stream().anyMatch(l -> nz(l.advanceTaxAmt).signum() != 0));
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
        c.setMinWidth(w > 100 ? 90 : Math.round(w * 0.92));   // fits a laptop screen: the names give way most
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
            // a name can be longer than its column: the whole of it on hover
            if (tip == null && (Field.MEDICINE.equals(field) || Field.NAME.equals(field)) && item != null && !item.isBlank()) tip = item;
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
        refreshTaxColumns();
        linesTable.refresh();

        BigDecimal adj = BillChecks.adjustment(draft);
        String lines = "Lines Rs " + BillChecks.money(BillChecks.linesTotal(draft))
                + (adj.signum() != 0 ? (adj.signum() > 0 ? " + invoice tax/charges Rs " : " − invoice discount Rs ") + BillChecks.money(adj.abs()) : "");
        boolean match = BillChecks.totalsMatch(draft);
        if (draft.billNet == null) {
            totalsLabel.setText("Lines Rs " + BillChecks.money(BillChecks.linesTotal(draft).add(adj)) + " · enter the bill net");
            totalsLabel.setTooltip(new Tooltip(lines + " · bill total not entered"));
        } else {
            String diff = BillChecks.money(BillChecks.difference(draft).abs());
            totalsLabel.setText(match ? "✔ Lines match the bill" : "✖ Rs " + diff + " difference");
            totalsLabel.setTooltip(new Tooltip(lines + " · Bill Rs " + BillChecks.money(draft.billNet) + " · "
                    + (match ? "matches" : "difference Rs " + diff)));
        }
        Styles.set(totalsLabel, match ? "scan-totals-ok" : "scan-totals-bad");
        boolean needNote = draft.billNet != null && !match;
        totalsNoteBox.setVisible(needNote);
        totalsNoteBox.setManaged(needNote);

        StringBuilder head = new StringBuilder();
        for (Issue i : issues) {
            if (i.line == 0 && i.level == Level.RED && !(Field.TOTALS.equals(i.field))) {
                head.append(head.length() > 0 ? "  ·  " : "").append(i.text);
            }
        }
        headerIssuesLabel.setText(head.toString());
        headerIssuesLabel.setTooltip(head.length() == 0 ? null : new Tooltip(head.toString().replace("  ·  ", "\n")));
        headerIssuesLabel.setVisible(head.length() > 0);
        headerIssuesLabel.setManaged(head.length() > 0);
        Styles.set(invoiceField, when(BillChecks.worst(issues, 0, Field.INVOICE_NO) == Level.RED ? "bd-danger" : null));

        long red = issues.stream().filter(i -> i.level == Level.RED).count();
        long yellow = issues.stream().filter(i -> i.level == Level.YELLOW).count();
        long okLines = draft.lines.stream().filter(l -> BillChecks.worst(issues, l.no) == null).count();
        linesLabel.setText(draft.lines.size() + (draft.lines.size() == 1 ? " line" : " lines"));
        pill(redPill, red, " to fix");
        pill(yellowPill, yellow, " to look at");
        pill(okPill, okLines, " sure");
        boolean canSave = BillChecks.canSave(draft, issues) && !saving;
        String total = "Rs " + BillChecks.money(BillChecks.linesTotal(draft).add(BillChecks.adjustment(draft)));
        summaryLabel.setText(canSave
                ? (red == 0 && yellow == 0 ? "✔ All checks passed" : "✔ Ready to save") + "  ·  " + draft.lines.size() + " lines  ·  " + total
                : "✖ Fix the red items to save  ·  " + red + " left");
        BigDecimal gross = BigDecimal.ZERO, disc = BigDecimal.ZERO, tax = BigDecimal.ZERO;
        for (Line l : draft.lines) { gross = gross.add(l.gross()); disc = disc.add(l.discount()); tax = tax.add(l.taxes()); }
        sumsLabel.setText("Gross " + BillChecks.money(gross) + "  −  Disc " + BillChecks.money(disc) + "  +  Tax "
                + BillChecks.money(tax.add(BillChecks.adjustment(draft))) + "  =  " + total);
        Styles.set(summaryLabel, red > 0 && !canSave ? "fg-danger" : "fg-success");
        saveBtn.setDisable(!canSave);
        refreshPageTabs();
        showDetail(selected());
    }

    /** A count in the title row; faded when there is nothing of that kind. */
    private static void pill(Label p, long n, String what) {
        p.setText(n + what);
        if (n == 0) { if (!p.getStyleClass().contains("pill-zero")) p.getStyleClass().add("pill-zero"); }
        else p.getStyleClass().remove("pill-zero");
    }

    @FXML private void handleNextToCheck() { linesTable.requestFocus(); nextFlagged(); }

    @FXML private void handleZoomIn()  { zoomSlider.setValue(Math.min(zoomSlider.getMax(), zoomSlider.getValue() * 1.2)); }

    @FXML private void handleZoomOut() { zoomSlider.setValue(Math.max(zoomSlider.getMin(), zoomSlider.getValue() / 1.2)); }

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
        if (Field.DISCOUNT.equals(field)) return discountCol;
        if (Field.TAX.equals(field)) return salesTaxCol;
        String title = switch (field) {
            case Field.BATCH -> "Batch";
            case Field.EXPIRY -> "Expiry";
            case Field.QTY -> "Qty";
            case Field.BONUS -> "Bonus";
            case Field.TRADE_PRICE -> "Rate";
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

    /** Type-to-find over every medicine of the branch, right on the line: for names the scan misread. */
    private void setupMedicineSearch() {
        medicineSearch = com.medstore.util.MedicineSearchBox.attach(medicineSearchField, q -> {
            try { return new MedicineDAO().search(q); } catch (Exception e) { throw new RuntimeException(e); }
        }, m -> {
            Line l = selected();
            medicineSearch.clear();
            if (l == null) return;
            pickMedicine(l, m.getId(), m.getName(), nz(m.getManufacturer(), ""));
            Toast.info(linesTable, "Line " + l.no + ": " + m.getName());
        }).text(m -> com.medstore.util.MedicineSearchBox.defaultText(m)
                + (m.getPackSize() > 1 ? "   ·   pack " + m.getPackSize() : ""))
          .onResults(n -> {
            if (n == 0) Toast.info(medicineSearchField, "No medicine found: try fewer letters, or press New to add it");
        });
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

    /** Added only when the bill is saved. */
    @FXML private void handleConfirmNewMedicine() {
        Line l = selected();
        if (l != null && readNewMedicine(l)) changed();
    }

    /** Puts the medicine in the inventory now, and on every line of this bill that prints the same name. */
    @FXML private void handleAddToInventory() {
        Line l = selected();
        if (l == null || adding || draft == null || !readNewMedicine(l)) return;
        changed();                       // an answer already on its way must not replace the draft
        adding = true;
        addToInventoryBtn.setDisable(true);
        BillDraft of = draft;
        Line copy = GSON.fromJson(GSON.toJson(l), Line.class);
        Thread t = new Thread(() -> {
            try {
                Line added = service.addMedicine(of.scanId, of.supplierId, copy);
                Platform.runLater(() -> {
                    addingDone();
                    if (draft != of) return;
                    int others = 0;
                    for (Line x : draft.lines) {
                        if (x != l && !(x.medicineId <= 0 && l.nameOnBill != null && l.nameOnBill.equalsIgnoreCase(x.nameOnBill))) continue;
                        x.packSize = added.packSize;
                        x.stripsPerPack = added.stripsPerPack;
                        pickMedicine(x, added.medicineId, added.medicineName, added.medicineCompany);
                        if (x != l) others++;
                    }
                    Toast.success(linesTable, added.medicineName + " added to the inventory"
                            + (others > 0 ? " (also set on " + others + " more line" + (others > 1 ? "s)" : ")") : ""));
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    addingDone();
                    if (draft != of) return;
                    l.confirmed.remove(Field.NEW_MEDICINE);
                    changed();
                    AlertUtil.error("Not added to the inventory", message(e));
                });
            }
        }, "bill-review-add-medicine");
        t.setDaemon(true);
        t.start();
    }

    private void addingDone() {
        adding = false;
        addToInventoryBtn.setDisable(!SessionManager.can(Permission.INVENTORY_EDIT));
    }

    /** The new-medicine form onto the line; false (with a message) when something is missing. */
    private boolean readNewMedicine(Line l) {
        int pack, strips;
        try {
            pack = Integer.parseInt(newPackField.getText().trim());
            strips = Integer.parseInt(newStripsField.getText().trim());
        } catch (NumberFormatException e) {
            Toast.error(newPackField, "Units per pack and strips per pack must be whole numbers");
            return false;
        }
        if (newNameField.getText().isBlank() || pack <= 0 || strips <= 0) {
            Toast.error(newNameField, "Fill the name, units per pack and strips per pack");
            return false;
        }
        l.newName = newNameField.getText().trim().toUpperCase();
        l.newCompany = newCompanyField.getText().trim();
        l.newPackSize = pack;
        l.newStripsPerPack = strips;
        l.medicineId = 0;
        l.match = BillDraft.NEW;
        l.confirm(Field.NEW_MEDICINE);
        return true;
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
        medicineSearchField.requestFocus();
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
        refreshPageTabs();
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


    /** Pages that fit in the photo bar as numbered buttons; a longer bill uses the ‹ › arrows. */
    private static final int PAGE_TABS = 5;

    /** A bill of several pages: one numbered button per page, with a red or yellow edge when something on it needs a look. */
    private void refreshPageTabs() {
        if (draft == null) return;
        int n = draft.pages.size();
        boolean tabs = n > 1 && n <= PAGE_TABS;
        for (Node x : List.of(prevPageBtn, nextPageBtn, pageLabel)) { x.setVisible(n > PAGE_TABS); x.setManaged(n > PAGE_TABS); }
        pageTabs.setVisible(tabs);
        pageTabs.setManaged(tabs);
        photoTitle.setText(tabs ? "Page" : "Photo");
        if (!tabs) return;
        if (pageTabs.getChildren().size() != n) {
            pageTabs.getChildren().clear();
            for (int i = 1; i <= n; i++) {
                int page = i;
                ToggleButton b = new ToggleButton(String.valueOf(page));
                b.getStyleClass().add("scan-page-tab");
                b.setFocusTraversable(false);
                b.setOnAction(e -> { showPage(page); b.setSelected(true); });
                pageTabs.getChildren().add(b);
            }
        }
        for (int i = 1; i <= n; i++) {
            int page = i;
            ToggleButton b = (ToggleButton) pageTabs.getChildren().get(i - 1);
            List<Line> on = draft.lines.stream().filter(l -> l.page == page).toList();
            boolean red = on.stream().anyMatch(l -> BillChecks.worst(issues, l.no) == Level.RED);
            boolean yellow = !red && on.stream().anyMatch(l -> BillChecks.worst(issues, l.no) == Level.YELLOW);
            b.setSelected(page == currentPage);
            b.getStyleClass().removeAll("scan-page-tab-red", "scan-page-tab-warn");
            if (red) b.getStyleClass().add("scan-page-tab-red");
            else if (yellow) b.getStyleClass().add("scan-page-tab-warn");
            b.setTooltip(new Tooltip("Page " + page + " of " + n + " · " + (on.isEmpty() ? "no lines read from it" : on.size() + " lines")
                    + (red ? " · something to fix" : yellow ? " · something to look at" : "")));
        }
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
        if (refreshing || adding) { refreshTimer.playFromStart(); return; }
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
        if (draft == null || saving || adding || saveBtn.isDisabled()) return;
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
                    onSaved.run();
                    afterSave(done);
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
                Platform.runLater(() -> { draft.status = "DELETED"; leave(); });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Not deleted", message(e)));
            }
        }, "bill-review-delete");
        t.setDaemon(true);
        t.start();
    }

    /** The bill's lines on the Purchase screen (changes made here go with it). */
    @FXML private void handleEditOnPurchase() {
        if (draft == null || saving || adding) return;
        if (linesTable.getEditingCell() != null) linesTable.edit(-1, null);
        commitSalePrice();
        toPurchase();
    }

    private boolean toPurchase() {
        com.medstore.util.Shell shell = com.medstore.util.Shell.of(root);
        if (shell == null) return false;
        beforeClose();
        if (PurchaseController.startScan(shell, draft)) return true;
        closed = false;
        return false;
    }

    @FXML private void handleClose() {
        beforeClose();
        leave();
    }

    /** Keeps the person's corrections: the draft waits under "Unfinished scanned bills". */
    private void beforeClose() {
        if (closed) return;
        closed = true;
        if (poll != null) poll.stop();
        refreshTimer.stop();
        if (draft != null && BillDraft.STATUS_DRAFT.equals(draft.status) && editVersion > savedVersion && !saving) {
            BillDraft copy = GSON.fromJson(GSON.toJson(draft), BillDraft.class);
            background(() -> service.refresh(copy));
        }
        if (draft != null) PurchaseController.scanLeft(draft);   // the same bill open on the Purchase screen follows
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private boolean closed;

    /**
     * After a bill is saved the next unfinished one opens straight away (read bills first, then those still
     * being read), so a day's bills are checked one after another. With none left, back to Purchase.
     */
    private void afterSave(BillDraft done) {
        Node anchor = root.getScene() != null ? root.getScene().getRoot() : root;
        Window window = root.getScene() != null ? root.getScene().getWindow() : null;
        String saved = "Saved as purchase " + done.purchaseNumber + " — stock, prices and the distributor's balance are updated.";
        long current = draft.scanId;
        boolean inShell = com.medstore.util.Shell.of(root) != null;
        Thread t = new Thread(() -> {
            BillDraft next = null;
            int left = 0;
            if (inShell) {
                try {
                    List<BillDraft> open = new ArrayList<>(service.findOpenDrafts());
                    open.removeIf(x -> x.scanId == current);
                    left = open.size();
                    next = open.stream().filter(x -> BillDraft.STATUS_DRAFT.equals(x.status)).findFirst()
                            .orElse(open.isEmpty() ? null : open.get(0));
                } catch (Exception e) {
                    log.debug("Next scanned bill not found: {}", e.getMessage());
                }
            }
            BillDraft n = next;
            int remaining = left;
            Platform.runLater(() -> {
                if (n != null && window != null) {
                    Toast.success(anchor, saved + "  Next bill (" + remaining + " left).");
                    open(window, n, List.of(), onSaved);
                } else {
                    Toast.success(anchor, saved);
                    leave();
                }
            });
        }, "bill-review-next");
        t.setDaemon(true);
        t.start();
    }

    /** Off this screen: back to where it was opened from (or its window closes when it has one of its own). */
    private void leave() {
        beforeClose();
        com.medstore.util.Shell.goBack(root);
    }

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
}
