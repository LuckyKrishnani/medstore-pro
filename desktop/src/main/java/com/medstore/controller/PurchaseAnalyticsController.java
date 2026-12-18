package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.dao.PurchaseDAO;
import com.medstore.dao.PurchaseDAO.*;
import com.medstore.model.Purchase;
import com.medstore.model.PurchaseItem;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.control.cell.PropertyValueFactory;
import javafx.scene.control.cell.TextFieldTableCell;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class PurchaseAnalyticsController {

    private static final Logger log = LoggerFactory.getLogger(PurchaseAnalyticsController.class);
    private static final DateTimeFormatter DATE_FMT  = DateTimeFormatter.ofPattern("dd/MM/yy");
    private static final DateTimeFormatter DATE_LONG = DateTimeFormatter.ofPattern("dd MMM yyyy");
    private static final NumberFormat      NF        = NumberFormat.getInstance();

    // ── FXML Bindings ─────────────────────────────────────────────────────────

    @FXML private Label    statusLabel;
    @FXML private TabPane  tabPane;

    // Summary cards
    @FXML private Label cardTotalInvoices, cardMonthCount, cardTotalAmount;
    @FXML private Label cardAvgInvoice, cardThisMonth, cardTopDistributor, cardExpiring;

    // Filter bar
    @FXML private TextField searchField;
    @FXML private DatePicker fromDate, toDate;

    // Tab 1 — All Purchases
    @FXML private TableView<Purchase> allTable;
    @FXML private TableColumn<Purchase,String> aColNum, aColDate, aColSupplier, aColRef,
                                               aColItems, aColSubtotal, aColDisc, aColTotal,
                                               aColPaid, aColBalance, aColStatus, aColPayment;
    @FXML private Label allCountLabel, allTotalLabel, allPaidLabel, allBalanceLabel;

    // Tab 2 — By Distributor
    @FXML private TableView<DistributorSummary> distTable;
    @FXML private TableColumn<DistributorSummary,String> dColName, dColInvoices, dColTotal,
                                                          dColPaid, dColBalance, dColLast, dColTop;
    @FXML private Label distCountLabel, distTotalLabel;

    // Tab 3 — By Medicine
    @FXML private TableView<MedicineSummary> medTable;
    @FXML private TableColumn<MedicineSummary,String> mColName, mColCompany, mColQty, mColBonus,
                                                       mColAmount, mColAvgPrice, mColCount,
                                                       mColBatch, mColExpiry;
    @FXML private Label medCountLabel, medTotalLabel;
    @FXML private TextField medSearchField;

    // Tab 4 — Expiry Alerts
    @FXML private TableView<ExpiryAlert> expiryTable;
    @FXML private TableColumn<ExpiryAlert,String> eColMed, eColBatch, eColExpiry, eColDays,
                                                   eColQty, eColSupplier, eColStatus;
    @FXML private Label expiryCountLabel, expiryCriticalLabel;

    // Tab 5 — Monthly Trends
    @FXML private TableView<MonthlyTotal> trendsTable;
    @FXML private TableColumn<MonthlyTotal,String> tColMonth, tColCount, tColAmount, tColBar;
    @FXML private ComboBox<Integer> yearCombo;

    // ── State ─────────────────────────────────────────────────────────────────
    private final PurchaseDAO dao = new PurchaseDAO();
    private final ObservableList<Purchase>          allData    = FXCollections.observableArrayList();
    private final ObservableList<DistributorSummary> distData  = FXCollections.observableArrayList();
    private final ObservableList<MedicineSummary>    medData   = FXCollections.observableArrayList();
    private final ObservableList<ExpiryAlert>        expData   = FXCollections.observableArrayList();
    private final ObservableList<MonthlyTotal>       trendData = FXCollections.observableArrayList();
    private FilteredList<MedicineSummary>            medFiltered;
    private int currentExpiryDays = 30;

    static { NF.setMaximumFractionDigits(2); NF.setMinimumFractionDigits(0); }

    // ── Initialize ────────────────────────────────────────────────────────────

    @FXML
    public void initialize() {
        setThisYear();                    // default date range = current year
        setupAllTable();
        setupDistTable();
        setupMedTable();
        setupExpiryTable();
        setupTrendsTab();
        setupSearch();
        loadAll();
    }

    // ── Date Quick Buttons ────────────────────────────────────────────────────

    @FXML public void setToday()     { fromDate.setValue(LocalDate.now()); toDate.setValue(LocalDate.now()); loadAll(); }
    @FXML public void setThisWeek()  { fromDate.setValue(LocalDate.now().minusDays(6)); toDate.setValue(LocalDate.now()); loadAll(); }
    @FXML public void setThisMonth() { fromDate.setValue(LocalDate.now().withDayOfMonth(1)); toDate.setValue(LocalDate.now()); loadAll(); }
    @FXML public void setThisYear()  { fromDate.setValue(LocalDate.now().withDayOfYear(1)); toDate.setValue(LocalDate.now()); }
    @FXML public void setAllTime()   { fromDate.setValue(LocalDate.of(2000,1,1)); toDate.setValue(LocalDate.now()); loadAll(); }

    @FXML public void expiry30()  { currentExpiryDays = 30;  loadExpiryData(); }
    @FXML public void expiry60()  { currentExpiryDays = 60;  loadExpiryData(); }
    @FXML public void expiry90()  { currentExpiryDays = 90;  loadExpiryData(); }
    @FXML public void expiry180() { currentExpiryDays = 180; loadExpiryData(); }
    @FXML public void expiry365() { currentExpiryDays = 365; loadExpiryData(); }

    // ── Load All Data ─────────────────────────────────────────────────────────

    @FXML
    public void loadAll() {
        LocalDate from = fromDate.getValue() != null ? fromDate.getValue() : LocalDate.of(2000,1,1);
        LocalDate to   = toDate.getValue()   != null ? toDate.getValue()   : LocalDate.now();
        setStatus("Loading…");
        Thread t = new Thread(() -> {
            try {
                String term = searchField.getText().trim();
                List<Purchase> purchases = term.isEmpty()
                        ? dao.findByDateRange(from, to)
                        : dao.searchAdvanced(term, from, to);

                List<DistributorSummary> dists = dao.getDistributorTotals(from, to);
                List<MedicineSummary>    meds  = dao.getMedicineTotals(from, to);
                List<ExpiryAlert>        exp   = dao.getExpiringItems(currentExpiryDays);
                PurchaseSummary          summ  = dao.getSummary(from, to);
                List<MonthlyTotal>       trends = dao.getMonthlyTrends(
                        yearCombo.getValue() != null ? yearCombo.getValue() : LocalDate.now().getYear());

                Platform.runLater(() -> {
                    allData.setAll(purchases);
                    distData.setAll(dists);
                    medData.setAll(meds);
                    expData.setAll(exp);
                    trendData.setAll(trends);
                    updateSummaryCards(summ);
                    updateAllFooter();
                    updateDistFooter();
                    updateMedFooter();
                    updateExpiryFooter();
                    setStatus(String.format("Loaded — %d invoices | %d distributors | %d medicines",
                            purchases.size(), dists.size(), meds.size()));
                });
            } catch (Exception e) {
                log.error("Analytics load failed", e);
                Platform.runLater(() -> setStatus("Error: " + e.getMessage()));
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private void loadExpiryData() {
        Thread t = new Thread(() -> {
            try {
                List<ExpiryAlert> exp = dao.getExpiringItems(currentExpiryDays);
                Platform.runLater(() -> { expData.setAll(exp); updateExpiryFooter(); });
            } catch (Exception e) { log.error("Expiry load", e); }
        });
        t.setDaemon(true);
        t.start();
    }

    // ── Summary Cards ─────────────────────────────────────────────────────────

    private void updateSummaryCards(PurchaseSummary s) {
        cardTotalInvoices.setText(String.valueOf(s.totalInvoices));
        cardMonthCount.setText("this month: " + s.thisMonthCount);
        cardTotalAmount.setText("₨ " + fmt(s.totalAmount));
        cardAvgInvoice.setText("avg: ₨ " + fmt(s.avgInvoice));
        cardThisMonth.setText("₨ " + fmt(s.thisMonthAmount));
        cardTopDistributor.setText(s.topDistributor);
        cardExpiring.setText(String.valueOf(s.expiringIn30Days));
        if (s.expiringIn30Days > 0) Styles.set(cardExpiring, "fs-28", "fw-bold", "fg-warning-hover");
    }

    // ── Table Setup: All Purchases ────────────────────────────────────────────

    private void setupAllTable() {
        aColNum.setCellValueFactory(r -> new SimpleStringProperty(r.getValue().getPurchaseNumber()));
        aColDate.setCellValueFactory(r -> new SimpleStringProperty(
                r.getValue().getPurchaseDate() != null ? r.getValue().getPurchaseDate().format(DATE_FMT) : ""));
        aColSupplier.setCellValueFactory(r -> new SimpleStringProperty(
                r.getValue().getSupplierName() != null ? r.getValue().getSupplierName() : "—"));
        aColRef.setCellValueFactory(r -> new SimpleStringProperty(
                r.getValue().getInvoiceRef() != null ? r.getValue().getInvoiceRef() : ""));
        aColItems.setCellValueFactory(r -> new SimpleStringProperty(
                String.valueOf(r.getValue().getItems().size())));
        aColSubtotal.setCellValueFactory(r -> new SimpleStringProperty("₨ " + fmt(r.getValue().getSubtotal())));
        aColDisc.setCellValueFactory(r -> new SimpleStringProperty("₨ " + fmt(r.getValue().getDiscountAmount())));
        aColTotal.setCellValueFactory(r -> new SimpleStringProperty("₨ " + fmt(r.getValue().getTotalAmount())));
        aColPaid.setCellValueFactory(r -> new SimpleStringProperty("₨ " + fmt(r.getValue().getAmountPaid())));
        aColBalance.setCellValueFactory(r -> {
            BigDecimal bal = orZero(r.getValue().getTotalAmount()).subtract(orZero(r.getValue().getAmountPaid()));
            return new SimpleStringProperty("₨ " + fmt(bal));
        });
        aColStatus.setCellValueFactory(r -> new SimpleStringProperty(
                r.getValue().getStatus() != null ? r.getValue().getStatus() : ""));
        aColPayment.setCellValueFactory(r -> new SimpleStringProperty(
                r.getValue().getPaymentMethod() != null ? r.getValue().getPaymentMethod() : ""));

        // Colour balance column red if positive
        aColBalance.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item);
                Styles.set(this, (!empty && item != null && !item.contains("₨ 0")) ? Styles.of("fg-danger", "fw-bold") : Styles.of());
            }
        });

        // Status colour
        aColStatus.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setText(null); Styles.set(this); return; }
                setText(item);
                Styles.set(this, "RECEIVED".equals(item) ? Styles.of("fg-success") : "PARTIAL".equals(item) ? Styles.of("fg-warning-hover") : "CANCELLED".equals(item) ? Styles.of("fg-danger") : Styles.of());
            }
        });

        allTable.setItems(allData);

        // Click row → show invoice detail dialog
        allTable.setRowFactory(tv -> {
            TableRow<Purchase> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty())
                    showInvoiceDetail(row.getItem());
            });
            return row;
        });

        // Row tooltip
        allTable.setTooltip(new Tooltip("Double-click a row to see full invoice details"));
    }

    // ── Table Setup: Distributor ──────────────────────────────────────────────

    private void setupDistTable() {
        dColName.setCellValueFactory(r     -> new SimpleStringProperty(r.getValue().supplierName));
        dColInvoices.setCellValueFactory(r -> new SimpleStringProperty(String.valueOf(r.getValue().invoiceCount)));
        dColTotal.setCellValueFactory(r    -> new SimpleStringProperty("₨ " + fmt(r.getValue().totalAmount)));
        dColPaid.setCellValueFactory(r     -> new SimpleStringProperty("₨ " + fmt(r.getValue().amountPaid)));
        dColBalance.setCellValueFactory(r  -> new SimpleStringProperty("₨ " + fmt(r.getValue().balance)));
        dColLast.setCellValueFactory(r     -> new SimpleStringProperty(r.getValue().lastInvoice));
        dColTop.setCellValueFactory(r      -> new SimpleStringProperty(r.getValue().topMedicine));

        dColBalance.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                Styles.set(this, (!empty && item != null && !item.equals("₨ 0")) ? Styles.of("fg-danger", "fw-bold") : Styles.of());
            }
        });

        distTable.setItems(distData);
        distTable.setRowFactory(tv -> {
            TableRow<DistributorSummary> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty())
                    showDistributorDetail(row.getItem());
            });
            return row;
        });
    }

    // ── Table Setup: Medicine ─────────────────────────────────────────────────

    private void setupMedTable() {
        mColName.setCellValueFactory(r     -> new SimpleStringProperty(r.getValue().medicineName));
        mColCompany.setCellValueFactory(r  -> new SimpleStringProperty(r.getValue().companyName));
        mColQty.setCellValueFactory(r      -> new SimpleStringProperty(fmt(r.getValue().totalQty)));
        mColBonus.setCellValueFactory(r    -> new SimpleStringProperty(fmt(r.getValue().bonusQty)));
        mColAmount.setCellValueFactory(r   -> new SimpleStringProperty("₨ " + fmt(r.getValue().totalAmount)));
        mColAvgPrice.setCellValueFactory(r -> new SimpleStringProperty("₨ " + fmt(r.getValue().avgPrice)));
        mColCount.setCellValueFactory(r    -> new SimpleStringProperty(String.valueOf(r.getValue().purchaseCount)));
        mColBatch.setCellValueFactory(r    -> new SimpleStringProperty(r.getValue().lastBatch));
        mColExpiry.setCellValueFactory(r   -> new SimpleStringProperty(
                r.getValue().lastExpiry != null ? r.getValue().lastExpiry.format(DATE_FMT) : ""));

        medFiltered = new FilteredList<>(medData, p -> true);
        medTable.setItems(medFiltered);

        medSearchField.textProperty().addListener((ob, ov, nv) -> {
            String term = nv == null ? "" : nv.toLowerCase();
            medFiltered.setPredicate(m ->
                    term.isEmpty() ||
                    m.medicineName.toLowerCase().contains(term) ||
                    m.companyName.toLowerCase().contains(term));
        });
    }

    // ── Table Setup: Expiry ───────────────────────────────────────────────────

    private void setupExpiryTable() {
        eColMed.setCellValueFactory(r      -> new SimpleStringProperty(r.getValue().medicineName));
        eColBatch.setCellValueFactory(r    -> new SimpleStringProperty(r.getValue().batchNumber));
        eColExpiry.setCellValueFactory(r   -> new SimpleStringProperty(
                r.getValue().expiryDate != null ? r.getValue().expiryDate.format(DATE_LONG) : ""));
        eColDays.setCellValueFactory(r     -> new SimpleStringProperty(r.getValue().daysRemaining + " days"));
        eColQty.setCellValueFactory(r      -> new SimpleStringProperty(fmt(r.getValue().quantity)));
        eColSupplier.setCellValueFactory(r -> new SimpleStringProperty(r.getValue().supplierName));
        eColStatus.setCellValueFactory(r   -> {
            int d = r.getValue().daysRemaining;
            return new SimpleStringProperty(d <= 0 ? "EXPIRED" : d <= 30 ? "CRITICAL" : d <= 90 ? "WARNING" : "WATCH");
        });

        // Colour-code by urgency
        eColDays.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || getTableRow() == null || getTableRow().getItem() == null) { setText(null); Styles.set(this); return; }
                setText(item);
                int d = ((ExpiryAlert) getTableRow().getItem()).daysRemaining;
                Styles.set(this, d <= 0 ? Styles.of("fg-danger", "fw-bold") : d <= 30 ? Styles.of("fg-warning-hover", "fw-bold") : d <= 90 ? Styles.of("fg-warning-hover") : Styles.of("fg-success"));
            }
        });
        eColStatus.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) { setText(null); Styles.set(this); return; }
                setText(item);
                Styles.set(this, "EXPIRED".equals(item) ? Styles.of("fg-danger", "fw-bold") : "CRITICAL".equals(item) ? Styles.of("fg-warning-hover", "fw-bold") : "WARNING".equals(item) ? Styles.of("fg-warning-hover") : Styles.of("fg-success"));
            }
        });

        expiryTable.setItems(expData);
    }

    // ── Table Setup: Monthly Trends ───────────────────────────────────────────

    private void setupTrendsTab() {
        int currentYear = LocalDate.now().getYear();
        List<Integer> years = new ArrayList<>();
        for (int y = currentYear; y >= currentYear - 5; y--) years.add(y);
        yearCombo.setItems(FXCollections.observableArrayList(years));
        yearCombo.setValue(currentYear);
        yearCombo.setOnAction(e -> loadTrendsData());

        tColMonth.setCellValueFactory(r  -> new SimpleStringProperty(r.getValue().label));
        tColCount.setCellValueFactory(r  -> new SimpleStringProperty(String.valueOf(r.getValue().count)));
        tColAmount.setCellValueFactory(r -> new SimpleStringProperty("₨ " + fmt(r.getValue().amount)));
        tColBar.setCellValueFactory(r    -> new SimpleStringProperty(""));

        // Bar chart cell
        tColBar.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || getTableRow() == null || getTableRow().getItem() == null) {
                    setGraphic(null); return;
                }
                MonthlyTotal mt = (MonthlyTotal) getTableRow().getItem();
                // Find max to scale bar
                double max = trendData.stream()
                        .mapToDouble(m -> m.amount.doubleValue()).max().orElse(1);
                double pct = max > 0 ? (mt.amount.doubleValue() / max) : 0;

                HBox bar = new HBox();
                Region fill = new Region();
                fill.setPrefWidth(pct * 280);
                fill.setPrefHeight(14);
                Styles.set(fill, "bg-primary", "bgr-3");
                bar.getChildren().add(fill);
                bar.setPadding(new Insets(4, 0, 4, 0));
                setGraphic(bar);
            }
        });

        trendsTable.setItems(trendData);
    }

    private void loadTrendsData() {
        int year = yearCombo.getValue() != null ? yearCombo.getValue() : LocalDate.now().getYear();
        Thread t = new Thread(() -> {
            try {
                List<MonthlyTotal> trends = dao.getMonthlyTrends(year);
                Platform.runLater(() -> trendData.setAll(trends));
            } catch (Exception e) { log.error("Trends", e); }
        });
        t.setDaemon(true); t.start();
    }

    // ── Footer Totals ─────────────────────────────────────────────────────────

    private void updateAllFooter() {
        BigDecimal tot = allData.stream().map(p -> orZero(p.getTotalAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal paid= allData.stream().map(p -> orZero(p.getAmountPaid())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal bal = tot.subtract(paid);
        allCountLabel.setText(allData.size() + " invoices");
        allTotalLabel.setText("₨ " + fmt(tot));
        allPaidLabel.setText("₨ " + fmt(paid));
        allBalanceLabel.setText("₨ " + fmt(bal));
    }

    private void updateDistFooter() {
        BigDecimal tot = distData.stream().map(d -> d.totalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        distCountLabel.setText(distData.size() + " distributors");
        distTotalLabel.setText("₨ " + fmt(tot));
    }

    private void updateMedFooter() {
        BigDecimal tot = medData.stream().map(m -> m.totalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        medCountLabel.setText(medData.size() + " medicines");
        medTotalLabel.setText("₨ " + fmt(tot));
    }

    private void updateExpiryFooter() {
        long critical = expData.stream().filter(e -> e.daysRemaining <= 30).count();
        expiryCountLabel.setText(expData.size() + " batches");
        com.medstore.util.Icons.warn(expiryCriticalLabel, critical > 0 ? "" + critical + " need immediate action!" : "");
    }

    // ── Search Setup ──────────────────────────────────────────────────────────

    private void setupSearch() {
        // Debounce search — fire after 400ms pause
        final long[] last = {0};
        searchField.textProperty().addListener((ob, ov, nv) -> {
            long now = System.currentTimeMillis();
            last[0] = now;
            Thread t = new Thread(() -> {
                try { Thread.sleep(400); } catch (Exception ignored) {}
                if (System.currentTimeMillis() - last[0] >= 390)
                    Platform.runLater(this::loadAll);
            });
            t.setDaemon(true); t.start();
        });

        fromDate.setOnAction(e -> loadAll());
        toDate.setOnAction(e -> loadAll());
    }

    // ── Invoice Detail Dialog ─────────────────────────────────────────────────

    private void showInvoiceDetail(Purchase p) {
        Thread t = new Thread(() -> {
            try {
                Purchase full = dao.findById(p.getId()).orElse(p);
                Platform.runLater(() -> openEditDialog(full));
            } catch (Exception e) {
                log.error("Detail load", e);
                Platform.runLater(() -> openEditDialog(p));
            }
        });
        t.setDaemon(true); t.start();
    }

    /** Fully editable invoice dialog — double-click any cell to edit. */
    private void openEditDialog(Purchase p) {
        ObservableList<PurchaseItem> items = FXCollections.observableArrayList(p.getItems());

        Dialog<ButtonType> dlg = new Dialog<>();
        dlg.setTitle("Edit Invoice: " + p.getPurchaseNumber());
        dlg.setHeaderText(null);
        dlg.getDialogPane().setMinWidth(1020);
        dlg.getDialogPane().setMinHeight(640);
        ButtonType saveBt = new ButtonType("Save Changes", ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(saveBt, ButtonType.CANCEL);

        VBox content = new VBox(10);
        content.setPadding(new Insets(14));

        // ── Editable header fields ────────────────────────────────────────────
        GridPane grid = new GridPane();
        grid.setHgap(12); grid.setVgap(8);
        Styles.set(grid, "pad-10-14-10-14", "bg-primary-soft", "bgr-6", "bd-border", "bdr-6");

        TextField fSupplier = editField(p.getSupplierName(), 220);
        TextField fRef      = editField(p.getInvoiceRef(), 140);
        TextField fPaid     = editField(fmt(p.getAmountPaid()), 120);
        TextField fNotes    = editField(p.getNotes(), 280);

        ComboBox<String> cbPayment = new ComboBox<>(
            FXCollections.observableArrayList("CASH","CREDIT","CARD","UPI","CHEQUE"));
        cbPayment.setValue(p.getPaymentMethod() != null ? p.getPaymentMethod() : "CREDIT");
        Styles.set(cbPayment, "fs-12");

        ComboBox<String> cbStatus = new ComboBox<>(
            FXCollections.observableArrayList("RECEIVED","PARTIAL","CANCELLED"));
        cbStatus.setValue(p.getStatus() != null ? p.getStatus() : "RECEIVED");
        Styles.set(cbStatus, "fs-12");

        addEditRow(grid, 0, "Invoice #:",
                   new Label(p.getPurchaseNumber()),
                   "Date:",
                   new Label(p.getPurchaseDate() != null ? p.getPurchaseDate().format(DATE_LONG) : ""));
        addEditRow(grid, 1, "Distributor:", fSupplier, "Invoice Ref:", fRef);
        addEditRow(grid, 2, "Payment:",     cbPayment,  "Status:",     cbStatus);
        addEditRow(grid, 3, "Amount Paid:", fPaid,      "Notes:",      fNotes);
        content.getChildren().add(grid);

        // ── Editable items table ───────────────────────────────────────────────
        Label hint = new Label("Items — double-click any cell to edit (TP = purchase rate, Sale = telling price):");
        Styles.set(hint, "fs-12", "fg-text-muted", "pad-6-0-2-0");
        content.getChildren().add(hint);

        TableView<PurchaseItem> tbl = new TableView<>(items);
        tbl.setEditable(true);
        tbl.setPrefHeight(330);

        // String columns
        tbl.getColumns().add(editStrCol("Medicine Name", 160,
            i -> i.getMedicineName() != null ? i.getMedicineName() : "",
            (i, v) -> i.setMedicineName(v)));
        tbl.getColumns().add(editStrCol("Batch", 90,
            i -> i.getBatchNumber() != null ? i.getBatchNumber() : "",
            (i, v) -> i.setBatchNumber(v)));
        tbl.getColumns().add(editStrCol("Expiry (MM/YY)", 105,
            i -> i.getExpiryDate() != null ? i.getExpiryDate().format(java.time.format.DateTimeFormatter.ofPattern("MM/yy")) : "",
            (i, v) -> i.setExpiryDate(parseExpiryStr(v))));

        // BigDecimal columns
        tbl.getColumns().add(editBdCol("Qty", 60,
            i -> fmt(i.getQuantity()), (i, v) -> i.setQuantity(parseBd(v))));
        tbl.getColumns().add(editBdCol("Bonus", 60,
            i -> fmt(i.getBonusQuantity()), (i, v) -> i.setBonusQuantity(parseBd(v))));
        tbl.getColumns().add(editBdCol("TP ₨ (Rate)", 90,
            i -> fmt(i.getPurchasePrice()), (i, v) -> i.setPurchasePrice(parseBd(v))));
        tbl.getColumns().add(editBdCol("Sale ₨ (Telling)", 105,
            i -> fmt(i.getSalePrice()), (i, v) -> i.setSalePrice(parseBd(v))));
        tbl.getColumns().add(editBdCol("MRP ₨", 80,
            i -> fmt(i.getMrp()), (i, v) -> i.setMrp(parseBd(v))));
        tbl.getColumns().add(editBdCol("Disc %", 65,
            i -> fmt(i.getDiscountPercent()), (i, v) -> i.setDiscountPercent(parseBd(v))));
        tbl.getColumns().add(editBdCol("Tax %", 60,
            i -> fmt(i.getTaxPercent()), (i, v) -> i.setTaxPercent(parseBd(v))));

        // Read-only total column
        TableColumn<PurchaseItem,String> totCol = new TableColumn<>("Net ₨");
        totCol.setPrefWidth(85);
        totCol.setEditable(false);
        totCol.setCellValueFactory(r -> new SimpleStringProperty(fmt(r.getValue().getTotalAmount())));
        totCol.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty || v == null ? null : v);
                Styles.set(this, "fw-bold", "fg-success");
            }
        });
        tbl.getColumns().add(totCol);

        tbl.setTooltip(new Tooltip("Double-click any cell to edit. Press Enter to confirm, Esc to cancel."));
        content.getChildren().add(tbl);

        // Totals row (read-only summary)
        HBox tots = new HBox(20);
        Styles.set(tots, "pad-8-14-8-14", "bg-primary-soft", "bgr-6");
        tots.getChildren().addAll(
            boldLabel("Subtotal: ₨ " + fmt(p.getSubtotal()), "-ms-text"),
            boldLabel("Discount: ₨ " + fmt(p.getDiscountAmount()), "-ms-warning-hover"),
            boldLabel("Tax: ₨ " + fmt(p.getTaxAmount()), "-ms-text-2"),
            boldLabel("NET PAYABLE: ₨ " + fmt(p.getTotalAmount()), "-ms-success"),
            boldLabel("PAID: ₨ " + fmt(p.getAmountPaid()), "-ms-primary"),
            boldLabel("BALANCE: ₨ " + fmt(orZero(p.getTotalAmount()).subtract(orZero(p.getAmountPaid()))), "-ms-danger")
        );
        content.getChildren().add(tots);

        dlg.getDialogPane().setContent(content);

        java.util.Optional<ButtonType> result = dlg.showAndWait();
        if (result.isPresent() && result.get() == saveBt) {
            // Commit any in-progress cell edit
            tbl.getSelectionModel().clearSelection();

            // Apply header changes to the model
            p.setSupplierName(fSupplier.getText().trim());
            p.setInvoiceRef(fRef.getText().trim());
            p.setPaymentMethod(cbPayment.getValue());
            p.setStatus(cbStatus.getValue());
            try { p.setAmountPaid(new BigDecimal(fPaid.getText().trim().replace(",", ""))); }
            catch (Exception ignored) {}
            p.setNotes(fNotes.getText().trim());

            // Persist in background
            Thread t = new Thread(() -> {
                try {
                    dao.updateHeader(p);
                    for (PurchaseItem item : items) dao.updateItem(item);
                    Platform.runLater(() -> {
                        loadAll();
                        setStatus("Invoice " + p.getPurchaseNumber() + " saved.");
                    });
                } catch (Exception e) {
                    log.error("Save invoice", e);
                    Platform.runLater(() -> setStatus("Save failed: " + e.getMessage()));
                }
            });
            t.setDaemon(true); t.start();
        }
    }

    private void showDistributorDetail(DistributorSummary d) {
        // Load and show all purchases for this distributor
        Thread t = new Thread(() -> {
            try {
                List<Purchase> list = dao.findBySupplierId(d.supplierId);
                Platform.runLater(() -> {
                    Dialog<Void> dlg = new Dialog<>();
                    dlg.setTitle("Distributor: " + d.supplierName);
                    dlg.setHeaderText(null);
                    dlg.getDialogPane().setMinWidth(760);
                    dlg.getDialogPane().setMinHeight(500);

                    VBox box = new VBox(10);
                    box.setPadding(new Insets(12));

                    // Summary
                    HBox summary = new HBox(24);
                    Styles.set(summary, "pad-10", "bg-primary-soft", "bgr-6");
                    summary.getChildren().addAll(
                        boldLabel("Total Invoices: " + d.invoiceCount, "-ms-primary"),
                        boldLabel("Total: ₨ " + fmt(d.totalAmount), "-ms-success"),
                        boldLabel("Paid: ₨ " + fmt(d.amountPaid), "-ms-primary"),
                        boldLabel("Balance: ₨ " + fmt(d.balance), "-ms-danger"),
                        boldLabel("Top Item: " + d.topMedicine, "-ms-primary-hover")
                    );
                    box.getChildren().add(summary);

                    TableView<Purchase> tbl = new TableView<>();
                    tbl.setItems(FXCollections.observableArrayList(list));
                    addColP(tbl, "Invoice #",    100, p -> p.getPurchaseNumber());
                    addColP(tbl, "Date",          90, p -> p.getPurchaseDate() != null ? p.getPurchaseDate().format(DATE_FMT) : "");
                    addColP(tbl, "Inv. Ref",     100, p -> p.getInvoiceRef() != null ? p.getInvoiceRef() : "");
                    addColP(tbl, "Total ₨",      110, p -> fmt(p.getTotalAmount()));
                    addColP(tbl, "Paid ₨",       110, p -> fmt(p.getAmountPaid()));
                    addColP(tbl, "Status",        90, p -> p.getStatus());
                    addColP(tbl, "Payment",       80, p -> p.getPaymentMethod());
                    tbl.setRowFactory(tv -> {
                        TableRow<Purchase> row = new TableRow<>();
                        row.setOnMouseClicked(e -> { if (e.getClickCount()==2 && !row.isEmpty()) { dlg.close(); showInvoiceDetail(row.getItem()); }});
                        return row;
                    });
                    box.getChildren().add(tbl);

                    dlg.getDialogPane().setContent(box);
                    dlg.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
                    dlg.showAndWait();
                });
            } catch (Exception ex) { log.error("Dist detail", ex); }
        });
        t.setDaemon(true); t.start();
    }

    // ── Export to Excel ───────────────────────────────────────────────────────

    @FXML
    public void exportExcel() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Save Excel Report");
        fc.setInitialFileName("Purchase_Analytics_" + LocalDate.now() + ".xlsx");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel", "*.xlsx"));
        File file = fc.showSaveDialog(null);
        if (file == null) return;

        Thread t = new Thread(() -> {
            try (XSSFWorkbook wb = new XSSFWorkbook()) {
                // Style helpers
                CellStyle headerStyle = wb.createCellStyle();
                headerStyle.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
                headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
                Font hf = wb.createFont(); hf.setColor(IndexedColors.WHITE.getIndex());
                hf.setBold(true); headerStyle.setFont(hf);

                // Sheet 1 — All Purchases
                Sheet s1 = wb.createSheet("All Purchases");
                String[] h1 = {"Invoice #","Date","Distributor","Invoice Ref","Total","Paid","Balance","Status"};
                writeHeader(s1, h1, headerStyle);
                int r1 = 1;
                for (Purchase p : allData) {
                    Row row = s1.createRow(r1++);
                    row.createCell(0).setCellValue(p.getPurchaseNumber());
                    row.createCell(1).setCellValue(p.getPurchaseDate() != null ? p.getPurchaseDate().format(DATE_FMT) : "");
                    row.createCell(2).setCellValue(p.getSupplierName() != null ? p.getSupplierName() : "");
                    row.createCell(3).setCellValue(p.getInvoiceRef() != null ? p.getInvoiceRef() : "");
                    row.createCell(4).setCellValue(orZero(p.getTotalAmount()).doubleValue());
                    row.createCell(5).setCellValue(orZero(p.getAmountPaid()).doubleValue());
                    row.createCell(6).setCellValue(orZero(p.getTotalAmount()).subtract(orZero(p.getAmountPaid())).doubleValue());
                    row.createCell(7).setCellValue(p.getStatus() != null ? p.getStatus() : "");
                }
                autoSize(s1, h1.length);

                // Sheet 2 — By Distributor
                Sheet s2 = wb.createSheet("By Distributor");
                String[] h2 = {"Distributor","Invoices","Total ₨","Paid ₨","Balance ₨","Last Invoice","Top Medicine"};
                writeHeader(s2, h2, headerStyle);
                int r2 = 1;
                for (DistributorSummary d : distData) {
                    Row row = s2.createRow(r2++);
                    row.createCell(0).setCellValue(d.supplierName);
                    row.createCell(1).setCellValue(d.invoiceCount);
                    row.createCell(2).setCellValue(d.totalAmount.doubleValue());
                    row.createCell(3).setCellValue(d.amountPaid.doubleValue());
                    row.createCell(4).setCellValue(d.balance.doubleValue());
                    row.createCell(5).setCellValue(d.lastInvoice);
                    row.createCell(6).setCellValue(d.topMedicine != null ? d.topMedicine : "");
                }
                autoSize(s2, h2.length);

                // Sheet 3 — By Medicine
                Sheet s3 = wb.createSheet("By Medicine");
                String[] h3 = {"Medicine","Company","Total Packs","Bonus Packs","Total ₨","Avg TP","Purchases","Last Batch","Last Expiry"};
                writeHeader(s3, h3, headerStyle);
                int r3 = 1;
                for (MedicineSummary m : medData) {
                    Row row = s3.createRow(r3++);
                    row.createCell(0).setCellValue(m.medicineName);
                    row.createCell(1).setCellValue(m.companyName);
                    row.createCell(2).setCellValue(m.totalQty.doubleValue());
                    row.createCell(3).setCellValue(m.bonusQty.doubleValue());
                    row.createCell(4).setCellValue(m.totalAmount.doubleValue());
                    row.createCell(5).setCellValue(m.avgPrice.doubleValue());
                    row.createCell(6).setCellValue(m.purchaseCount);
                    row.createCell(7).setCellValue(m.lastBatch != null ? m.lastBatch : "");
                    row.createCell(8).setCellValue(m.lastExpiry != null ? m.lastExpiry.format(DATE_FMT) : "");
                }
                autoSize(s3, h3.length);

                // Sheet 4 — Expiry Alerts
                Sheet s4 = wb.createSheet("Expiry Alerts");
                String[] h4 = {"Medicine","Batch","Expiry Date","Days Left","Quantity","Distributor","Status"};
                writeHeader(s4, h4, headerStyle);
                int r4 = 1;
                for (ExpiryAlert ea : expData) {
                    Row row = s4.createRow(r4++);
                    row.createCell(0).setCellValue(ea.medicineName);
                    row.createCell(1).setCellValue(ea.batchNumber);
                    row.createCell(2).setCellValue(ea.expiryDate != null ? ea.expiryDate.format(DATE_FMT) : "");
                    row.createCell(3).setCellValue(ea.daysRemaining);
                    row.createCell(4).setCellValue(ea.quantity.doubleValue());
                    row.createCell(5).setCellValue(ea.supplierName);
                    row.createCell(6).setCellValue(ea.daysRemaining <= 0 ? "EXPIRED" : ea.daysRemaining <= 30 ? "CRITICAL" : "WARNING");
                }
                autoSize(s4, h4.length);

                try (FileOutputStream fos = new FileOutputStream(file)) { wb.write(fos); }
                Platform.runLater(() -> {
                    Alert a = new Alert(Alert.AlertType.INFORMATION, "Exported to:\n" + file.getAbsolutePath(), ButtonType.OK);
                    a.setHeaderText("Excel Export Successful"); a.showAndWait();
                });
            } catch (Exception e) {
                log.error("Excel export", e);
                Platform.runLater(() -> new Alert(Alert.AlertType.ERROR, "Export failed: " + e.getMessage()).showAndWait());
            }
        });
        t.setDaemon(true); t.start();
    }

    @FXML
    public void exportPdf() {
        Alert info = new Alert(Alert.AlertType.INFORMATION,
            "Use the Excel export for detailed reports.\nPDF printing can be done via the browser's print function.",
            ButtonType.OK);
        info.setHeaderText("Print / PDF");
        info.showAndWait();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private void setStatus(String msg) { statusLabel.setText(msg); }

    private String fmt(BigDecimal v) {
        if (v == null) return "0";
        BigDecimal rounded = v.setScale(2, RoundingMode.HALF_UP);
        if (rounded.stripTrailingZeros().scale() <= 0) return NF.format(rounded.longValue());
        return NF.format(rounded);
    }

    private BigDecimal orZero(BigDecimal v) { return v != null ? v : BigDecimal.ZERO; }

    private void addGridRow(GridPane g, int row, String k1, String v1, String k2, String v2) {
        Label lk1 = new Label(k1); Styles.set(lk1, "fw-bold", "fs-12");
        Label lv1 = new Label(v1); Styles.set(lv1, "fs-12");
        Label lk2 = new Label(k2); Styles.set(lk2, "fw-bold", "fs-12");
        Label lv2 = new Label(v2); Styles.set(lv2, "fs-12");
        g.add(lk1, 0, row); g.add(lv1, 1, row);
        g.add(lk2, 2, row); g.add(lv2, 3, row);
    }

    private Label boldLabel(String text, String color) {
        Label l = new Label(text);
        Styles.set(l, "fw-bold", "fs-12", "fg-" + color.substring(4));
        return l;
    }

    private <T> void addCol(TableView<PurchaseItem> tbl, String title, double w,
                            java.util.function.Function<PurchaseItem,String> fn) {
        TableColumn<PurchaseItem,String> col = new TableColumn<>(title);
        col.setPrefWidth(w);
        col.setCellValueFactory(r -> new SimpleStringProperty(fn.apply(r.getValue())));
        tbl.getColumns().add(col);
    }

    private void addColP(TableView<Purchase> tbl, String title, double w,
                         java.util.function.Function<Purchase,String> fn) {
        TableColumn<Purchase,String> col = new TableColumn<>(title);
        col.setPrefWidth(w);
        col.setCellValueFactory(r -> new SimpleStringProperty(fn.apply(r.getValue())));
        tbl.getColumns().add(col);
    }

    // ── Edit-dialog helpers ───────────────────────────────────────────────────

    /** Styled TextField pre-filled with value. */
    private TextField editField(String val, double width) {
        TextField f = new TextField(val != null ? val : "");
        f.setPrefWidth(width);
        Styles.set(f, "fs-12");
        return f;
    }

    /** Add a two-column-pair row to an edit GridPane (accepts any Node). */
    private void addEditRow(GridPane g, int row,
                            String k1, javafx.scene.Node v1,
                            String k2, javafx.scene.Node v2) {
        Label lk1 = new Label(k1); Styles.set(lk1, "fw-bold", "fs-12");
        Label lk2 = new Label(k2); Styles.set(lk2, "fw-bold", "fs-12");
        g.add(lk1, 0, row); g.add(v1, 1, row);
        g.add(lk2, 2, row); g.add(v2, 3, row);
    }

    /** Editable String column with commit handler. */
    private TableColumn<PurchaseItem,String> editStrCol(
            String title, double width,
            java.util.function.Function<PurchaseItem,String> getter,
            java.util.function.BiConsumer<PurchaseItem,String> setter) {
        TableColumn<PurchaseItem,String> col = new TableColumn<>(title);
        col.setPrefWidth(width);
        col.setEditable(true);
        col.setCellValueFactory(r -> new SimpleStringProperty(getter.apply(r.getValue())));
        col.setCellFactory(TextFieldTableCell.forTableColumn());
        col.setOnEditCommit(e -> setter.accept(e.getRowValue(), e.getNewValue()));
        return col;
    }

    /** Editable BigDecimal column (stored as String, parsed on commit). */
    private TableColumn<PurchaseItem,String> editBdCol(
            String title, double width,
            java.util.function.Function<PurchaseItem,String> getter,
            java.util.function.BiConsumer<PurchaseItem,String> setter) {
        TableColumn<PurchaseItem,String> col = new TableColumn<>(title);
        col.setPrefWidth(width);
        col.setEditable(true);
        col.setCellValueFactory(r -> new SimpleStringProperty(getter.apply(r.getValue())));
        col.setCellFactory(TextFieldTableCell.forTableColumn());
        col.setOnEditCommit(e -> setter.accept(e.getRowValue(), e.getNewValue()));
        return col;
    }

    /** Parse a BigDecimal safely; returns null on bad input. */
    private BigDecimal parseBd(String v) {
        if (v == null || v.trim().isEmpty()) return BigDecimal.ZERO;
        try { return new BigDecimal(v.trim().replace(",", "")); }
        catch (Exception e) { return BigDecimal.ZERO; }
    }

    /** Parse expiry string "MM/YY" or "MM-YY" → last day of that month. */
    private java.time.LocalDate parseExpiryStr(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        try {
            String[] parts = v.trim().split("[/\\-]");
            if (parts.length < 2) return null;
            int month = Integer.parseInt(parts[0].trim());
            int year  = Integer.parseInt(parts[1].trim());
            if (year < 100) year += 2000;
            java.time.YearMonth ym = java.time.YearMonth.of(year, month);
            return ym.atEndOfMonth();
        } catch (Exception e) { return null; }
    }

    private void writeHeader(Sheet sheet, String[] headers, CellStyle style) {
        Row row = sheet.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            org.apache.poi.ss.usermodel.Cell cell = row.createCell(i);
            cell.setCellValue(headers[i]);
            cell.setCellStyle(style);
        }
    }

    private void autoSize(Sheet sheet, int cols) {
        for (int i = 0; i < cols; i++) { sheet.autoSizeColumn(i); }
    }
}
