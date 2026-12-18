package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.dao.CounterClosingDAO;
import com.medstore.dao.CounterClosingDAO.CounterStatus;
import com.medstore.dao.CustomerDAO;
import com.medstore.dao.UdharPaymentDAO;
import com.medstore.model.CounterClosing;
import com.medstore.model.UdharPayment;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

public class CounterClosingController {

    private static final Logger log = LoggerFactory.getLogger(CounterClosingController.class);
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy");
    private static final DateTimeFormatter DT_FMT   = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm");

    // ── Header ────────────────────────────────────────────────────────────────
    @FXML private Label         subHeadLabel;
    @FXML private Label         dateLabel;
    @FXML private Label         counterStatusBadge;

    // ── Counter selector ──────────────────────────────────────────────────────
    @FXML private ComboBox<Integer> counterSelectCombo;

    // ── Shift toggles (header) ────────────────────────────────────────────────
    @FXML private ToggleButton  morningToggle;
    @FXML private ToggleButton  nightToggle;

    // ── Open Counter panel ────────────────────────────────────────────────────
    @FXML private VBox          openCounterPanel;
    @FXML private Label         openCounterInfoLabel;
    @FXML private ToggleButton  openMorningToggle;
    @FXML private ToggleButton  openNightToggle;
    @FXML private Button        openCounterBtn;

    // ── Closing form panel ────────────────────────────────────────────────────
    @FXML private VBox          closingFormPanel;

    // ── Sales Summary labels ──────────────────────────────────────────────────
    @FXML private Label totalBillsLbl;
    @FXML private Label totalSalesLbl;
    @FXML private Label totalDiscLbl;
    @FXML private Label cashSalesLbl;
    @FXML private Label cardSalesLbl;
    @FXML private Label upiSalesLbl;
    @FXML private Label creditSalesLbl;

    // ── Cash count ────────────────────────────────────────────────────────────
    @FXML private TextField openingField;
    @FXML private Label     cashSalesCalcLbl;
    @FXML private Label     expectedCashLbl;
    @FXML private TextField actualCashField;
    @FXML private Label     differenceLbl;

    // ── Notes / status ────────────────────────────────────────────────────────
    @FXML private TextArea notesArea;
    @FXML private Label    statusLabel;

    // ── Already-closed banner ─────────────────────────────────────────────────
    @FXML private HBox  alreadyClosedBanner;
    @FXML private Label alreadyClosedLabel;

    // ── Action buttons ────────────────────────────────────────────────────────
    @FXML private Button recalcBtn;
    @FXML private Button savePrintBtn;
    @FXML private Button saveBtn;

    // ── Udhar summary labels ──────────────────────────────────────────────────
    @FXML private Label udharNewCreditLbl;
    @FXML private Label udharNewCreditCountLbl;
    @FXML private Label udharPaidTodayLbl;
    @FXML private Label udharPaidCountLbl;
    @FXML private Label udharNetChangeLbl;
    @FXML private Label udharTotalOutstandingLbl;
    @FXML private Label udharOutstandingCustomersLbl;

    // ── Udhar payments table ──────────────────────────────────────────────────
    @FXML private TableView<UdharPayment>             udharPaymentsTable;
    @FXML private TableColumn<UdharPayment, String>   upColTime;
    @FXML private TableColumn<UdharPayment, String>   upColCustomer;
    @FXML private TableColumn<UdharPayment, String>   upColAmount;
    @FXML private TableColumn<UdharPayment, String>   upColMode;
    @FXML private TableColumn<UdharPayment, String>   upColBy;
    @FXML private TableColumn<UdharPayment, String>   upColNotes;

    // ── History table ─────────────────────────────────────────────────────────
    @FXML private TableView<CounterClosing>            historyTable;
    @FXML private TableColumn<CounterClosing, String>  hColDate;
    @FXML private TableColumn<CounterClosing, String>  hColShift;
    @FXML private TableColumn<CounterClosing, String>  hColCounter;
    @FXML private TableColumn<CounterClosing, String>  hColUser;
    @FXML private TableColumn<CounterClosing, String>  hColBills;
    @FXML private TableColumn<CounterClosing, String>  hColSales;
    @FXML private TableColumn<CounterClosing, String>  hColCash;
    @FXML private TableColumn<CounterClosing, String>  hColDiff;
    @FXML private TableColumn<CounterClosing, String>  hColTime;

    private final CounterClosingDAO dao         = new CounterClosingDAO();
    private final UdharPaymentDAO   udharPayDAO = new UdharPaymentDAO();
    private final CustomerDAO       customerDAO = new CustomerDAO();
    private CounterClosing currentClosing;
    private boolean        alreadyClosed = false;
    private final String   cur = AppConfig.get("currency_symbol", "Rs.");

    // Shift toggle groups
    private ToggleGroup shiftGroup;
    private ToggleGroup openShiftGroup;

    // Udhar data for print
    private BigDecimal udharPaidToday        = BigDecimal.ZERO;
    private BigDecimal udharTotalOutstanding = BigDecimal.ZERO;

    // ── Init ─────────────────────────────────────────────────────────────────

    @FXML
    public void initialize() {
        // Permission gate (a salesman works only on their own counter)
        if (!SessionManager.canSee(com.medstore.model.Permission.COUNTER_CLOSE)) {
            AlertUtil.error("Access Denied", "Your role may not open or close counters.");
            Platform.runLater(() ->
                com.medstore.util.Shell.closeScreen(statusLabel));
            return;
        }

        setupCounterSelector();
        setupShiftToggles();
        setupHistoryTable();
        setupUdharTable();
        openingField.textProperty().addListener((o, ov, nv) -> recalculate());
        actualCashField.textProperty().addListener((o, ov, nv) -> recalculate());
        loadCounterState();
    }

    private void setupCounterSelector() {
        for (int i = 1; i <= 10; i++) counterSelectCombo.getItems().add(i);
        counterSelectCombo.setValue(1);
        if (SessionManager.access(com.medstore.model.Permission.COUNTER_CLOSE)
                == com.medstore.model.Permission.Access.OWN) {
            int own = Math.max(1, SessionManager.getCurrentUser().getCounterNumber());
            if (!counterSelectCombo.getItems().contains(own)) counterSelectCombo.getItems().add(own);
            counterSelectCombo.setValue(own);
            counterSelectCombo.setDisable(true);
        }
        counterSelectCombo.setOnAction(e -> {
            alreadyClosed = false;
            loadCounterState();
        });
    }

    private void setupShiftToggles() {
        shiftGroup = new ToggleGroup();
        morningToggle.setToggleGroup(shiftGroup);
        nightToggle.setToggleGroup(shiftGroup);
        morningToggle.setSelected(true);
        shiftGroup.selectedToggleProperty().addListener((o, ov, nv) -> {
            if (nv == null) { morningToggle.setSelected(true); return; }
            loadSummary();
        });

        openShiftGroup = new ToggleGroup();
        openMorningToggle.setToggleGroup(openShiftGroup);
        openNightToggle.setToggleGroup(openShiftGroup);
        openMorningToggle.setSelected(true);
    }

    private int selectedCounterNumber() {
        Integer v = counterSelectCombo.getValue();
        return v != null ? v : 1;
    }

    private String selectedShift() {
        return nightToggle.isSelected() ? "NIGHT" : "MORNING";
    }

    private String openPanelShift() {
        return openNightToggle.isSelected() ? "NIGHT" : "MORNING";
    }

    // ── Load counter status then summary ─────────────────────────────────────

    private void loadCounterState() {
        int counter = selectedCounterNumber();
        dateLabel.setText(LocalDate.now().format(DATE_FMT));

        new Thread(() -> {
            try {
                CounterStatus status = dao.getStatusByCounter(counter);
                String salesmanName  = dao.getUserNameForCounter(counter);
                Platform.runLater(() -> {
                    subHeadLabel.setText("Counter " + counter + "  ·  " + salesmanName);
                    if (status == null || status.isClosed()) {
                        showClosingForm(false);
                        updateStatusBadge(false, null, null);
                        openCounterInfoLabel.setText(
                            status != null && status.closedAt != null
                            ? "Last closed at " + status.closedAt.format(DT_FMT) + ". Select shift to open."
                            : "Counter has not been opened yet. Select shift to open.");
                    } else {
                        showClosingForm(true);
                        updateStatusBadge(true, status.shiftType, status.openedAt);
                    }
                    loadSummary();
                });
            } catch (Exception e) {
                Platform.runLater(() -> loadSummary());
            }
        }, "counter-state-load").start();
    }

    private void showClosingForm(boolean open) {
        closingFormPanel.setManaged(open);
        closingFormPanel.setVisible(open);
        openCounterPanel.setManaged(!open);
        openCounterPanel.setVisible(!open);
        recalcBtn.setDisable(!open);
        saveBtn.setDisable(!open);
        if (open) {
            savePrintBtn.setText("Save & Print");
            savePrintBtn.setOnAction(e -> handleSaveAndPrint());
        }
    }

    private void updateStatusBadge(boolean open, String shiftType, LocalDateTime openedAt) {
        Styles.set(counterStatusBadge);
        counterStatusBadge.getStyleClass().removeAll("pill", "pill-ok", "pill-danger");
        counterStatusBadge.getStyleClass().addAll("pill", open ? "pill-ok" : "pill-danger");
        if (open) {
            String shiftLabel = "NIGHT".equals(shiftType) ? "Night" : "Morning";
            String since = openedAt != null ? "  since " + openedAt.format(DT_FMT) : "";
            counterStatusBadge.setText("● OPEN  " + shiftLabel + since);
        } else {
            counterStatusBadge.setText("● CLOSED");
        }
    }

    // ── Open Counter ─────────────────────────────────────────────────────────

    @FXML
    private void handleOpenCounter() {
        int counter = selectedCounterNumber();
        String shift = openPanelShift();
        String shiftLabel = "NIGHT".equals(shift) ? "Night Shift" : "Morning Shift";
        if (!AlertUtil.confirm("Open Counter",
                "Open Counter " + counter + " for " + shiftLabel + "?\n" +
                "This will allow billing to start on Counter " + counter + ".")) return;

        openCounterBtn.setDisable(true);
        new Thread(() -> {
            try {
                dao.openCounterByNumber(counter, shift, SessionManager.getCurrentUser().getUserId());
                Platform.runLater(() -> {
                    if ("NIGHT".equals(shift)) nightToggle.setSelected(true);
                    else morningToggle.setSelected(true);
                    alreadyClosed = false;
                    showClosingForm(true);
                    updateStatusBadge(true, shift, LocalDateTime.now());
                    unlockForm();
                    statusLabel.setText("Counter " + counter + " opened for " + shiftLabel + " at " +
                                        LocalDateTime.now().format(DT_FMT));
                    openCounterBtn.setDisable(false);
                    loadSummary();
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    openCounterBtn.setDisable(false);
                    AlertUtil.error("Error", e.getMessage());
                });
            }
        }, "counter-open").start();
    }

    // ── Load Summary ─────────────────────────────────────────────────────────

    private void loadSummary() {
        int counter = selectedCounterNumber();
        LocalDate today = LocalDate.now();
        String shift = selectedShift();

        new Thread(() -> {
            try {
                String salesmanId   = dao.getUserIdForCounter(counter);
                String salesmanName = salesmanId != null ? dao.getUserNameForCounter(counter) : "Unassigned";

                CounterClosing existing = salesmanId != null
                    ? dao.findTodaysClosingByShift(salesmanId, today, shift)
                    : null;

                CounterClosing summary;
                if (salesmanId != null) {
                    summary = dao.loadTodaySummary(salesmanId, today);
                } else {
                    summary = new CounterClosing();
                    summary.setClosingDate(today);
                }
                summary.setUserFullName(salesmanName);
                summary.setUserId(salesmanId != null ? salesmanId : "");
                summary.setCounterNumber(counter);
                summary.setBranchCode(AppConfig.getActiveBranchCode().trim());
                summary.setShiftType(shift);

                BigDecimal lastActual = salesmanId != null
                    ? dao.getLastActualCash(salesmanId)
                    : BigDecimal.ZERO;
                List<CounterClosing> history = dao.getAllRecentClosings(200);

                BigDecimal paidToday        = udharPayDAO.getTotalReceivedOnDate(today);
                int        paidCount        = udharPayDAO.getCountOnDate(today);
                List<UdharPayment> payList  = udharPayDAO.findByDate(today);
                BigDecimal totalOutstand    = customerDAO.getTotalOutstanding();
                int        outstandCount    = customerDAO.getOutstandingCustomerCount();

                Platform.runLater(() -> {
                    currentClosing        = summary;
                    udharPaidToday        = paidToday;
                    udharTotalOutstanding = totalOutstand;
                    bindSummary(summary);
                    bindUdharSummary(summary.getCreditSales(), paidToday, paidCount,
                                     totalOutstand, outstandCount, payList);
                    historyTable.setItems(FXCollections.observableArrayList(history));

                    if (existing != null) {
                        alreadyClosed = true;
                        openingField.setText(fmt(existing.getOpeningBalance()));
                        actualCashField.setText(fmt(existing.getActualCash()));
                        notesArea.setText(existing.getNotes() != null ? existing.getNotes() : "");
                        recalculate();
                        lockForm();
                        alreadyClosedBanner.setManaged(true);
                        alreadyClosedBanner.setVisible(true);
                        alreadyClosedLabel.setText(
                            shiftLabel(shift) + " closing saved at " +
                            (existing.getClosedAt() != null ? existing.getClosedAt().format(DT_FMT) : "N/A"));
                        statusLabel.setText("Already closed [" + shiftLabel(shift) + "] for " +
                                            today.format(DATE_FMT));
                    } else {
                        alreadyClosed = false;
                        alreadyClosedBanner.setManaged(false);
                        alreadyClosedBanner.setVisible(false);
                        openingField.setEditable(true);
                        actualCashField.setEditable(true);
                        notesArea.setEditable(true);
                        openingField.setText(fmt(lastActual));
                        recalculate();
                        if (salesmanId == null) {
                            com.medstore.util.Icons.warn(statusLabel, "No salesman assigned to Counter " + counter +
                                                ". Assign in Salesmen settings.");
                        } else {
                            statusLabel.setText("Ready to close [" + shiftLabel(shift) + "] — Counter " +
                                                counter + " (" + salesmanName + ")");
                        }
                    }
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    statusLabel.setText("Error: " + e.getMessage());
                    log.error("Counter closing load error", e);
                });
            }
        }, "closing-load").start();
    }

    private String shiftLabel(String shift) {
        return "NIGHT".equals(shift) ? "Night Shift" : "Morning";
    }

    private void bindSummary(CounterClosing cc) {
        totalBillsLbl.setText(String.valueOf(cc.getTotalBills()));
        totalSalesLbl.setText(cur + " " + fmt(cc.getTotalSales()));
        totalDiscLbl.setText( cur + " " + fmt(cc.getTotalDiscounts()));
        cashSalesLbl.setText( cur + " " + fmt(cc.getCashSales()));
        cardSalesLbl.setText( cur + " " + fmt(cc.getCardSales()));
        upiSalesLbl.setText(  cur + " " + fmt(cc.getUpiSales()));
        creditSalesLbl.setText(cur + " " + fmt(cc.getCreditSales()));
        cashSalesCalcLbl.setText(cur + " " + fmt(cc.getCashSales()));
    }

    private void bindUdharSummary(BigDecimal newCredit, BigDecimal paidToday, int paidCount,
                                   BigDecimal totalOutstanding, int outstandCount,
                                   List<UdharPayment> payList) {
        if (udharNewCreditLbl != null)
            udharNewCreditLbl.setText(cur + " " + fmt(newCredit));
        if (udharPaidTodayLbl != null)
            udharPaidTodayLbl.setText(cur + " " + fmt(paidToday));
        if (udharPaidCountLbl != null)
            udharPaidCountLbl.setText(paidCount + " receipts");
        if (udharNetChangeLbl != null) {
            BigDecimal net = (newCredit != null ? newCredit : BigDecimal.ZERO)
                             .subtract(paidToday != null ? paidToday : BigDecimal.ZERO);
            udharNetChangeLbl.setText(cur + " " + fmt(net));
        }
        if (udharTotalOutstandingLbl != null)
            udharTotalOutstandingLbl.setText(cur + " " + fmt(totalOutstanding));
        if (udharOutstandingCustomersLbl != null)
            udharOutstandingCustomersLbl.setText(outstandCount + " customers");
        if (udharPaymentsTable != null && payList != null)
            udharPaymentsTable.setItems(FXCollections.observableArrayList(payList));
    }

    // ── Lock / Unlock ─────────────────────────────────────────────────────────

    private void lockForm() {
        openingField.setEditable(false);
        Styles.set(openingField, "bg-surface-alt");
        actualCashField.setEditable(false);
        Styles.set(actualCashField, "bg-surface-alt");
        notesArea.setEditable(false);
        Styles.set(notesArea, "bg-surface-alt");
        saveBtn.setDisable(true);
        savePrintBtn.setText("Reprint");
        savePrintBtn.setOnAction(e -> openPrintPreview(currentClosing));
        recalcBtn.setDisable(true);
    }

    private void unlockForm() {
        openingField.setEditable(true);
        Styles.set(openingField);
        actualCashField.setEditable(true);
        Styles.set(actualCashField);
        notesArea.setEditable(true);
        Styles.set(notesArea);
        saveBtn.setDisable(false);
        savePrintBtn.setText("Save & Print");
        savePrintBtn.setOnAction(e -> handleSaveAndPrint());
        recalcBtn.setDisable(false);
    }

    // ── Recalculate ──────────────────────────────────────────────────────────

    @FXML
    private void handleRecalculate() { recalculate(); }

    private void recalculate() {
        if (currentClosing == null) return;
        BigDecimal opening   = parseDec(openingField.getText());
        BigDecimal cashSales = currentClosing.getCashSales() != null
            ? currentClosing.getCashSales() : BigDecimal.ZERO;
        BigDecimal expected  = opening.add(cashSales);
        BigDecimal actual    = parseDec(actualCashField.getText());
        BigDecimal diff      = actual.subtract(expected);

        expectedCashLbl.setText(cur + " " + fmt(expected));
        differenceLbl.setText(cur + " " + fmt(diff));

        if (diff.compareTo(BigDecimal.ZERO) == 0)
            Styles.set(differenceLbl, "fs-14", "fw-bold", "fg-success");
        else if (diff.compareTo(BigDecimal.ZERO) < 0)
            Styles.set(differenceLbl, "fs-14", "fw-bold", "fg-danger");
        else
            Styles.set(differenceLbl, "fs-14", "fw-bold", "fg-warning-hover");
    }

    // ── Save ─────────────────────────────────────────────────────────────────

    @FXML
    private void handleSaveOnly() { saveClosing(false); }

    @FXML
    private void handleSaveAndPrint() {
        if (alreadyClosed) { openPrintPreview(currentClosing); return; }
        saveClosing(true);
    }

    private void saveClosing(boolean print) {
        if (currentClosing == null || alreadyClosed) return;
        int counter = selectedCounterNumber();
        String shift = selectedShift();
        if (!AlertUtil.confirm("Confirm Closing",
            "Close Counter " + counter + " [" + shiftLabel(shift) + "] for " +
            LocalDate.now().format(DATE_FMT) + "?")) return;

        BigDecimal opening   = parseDec(openingField.getText());
        BigDecimal cashSales = currentClosing.getCashSales() != null
            ? currentClosing.getCashSales() : BigDecimal.ZERO;
        BigDecimal expected  = opening.add(cashSales);
        BigDecimal actual    = parseDec(actualCashField.getText());
        BigDecimal diff      = actual.subtract(expected);

        currentClosing.setShiftType(shift);
        currentClosing.setOpeningBalance(opening);
        currentClosing.setExpectedCash(expected);
        currentClosing.setActualCash(actual);
        currentClosing.setCashDifference(diff);
        currentClosing.setNotes(notesArea.getText());
        currentClosing.setClosedAt(LocalDateTime.now());

        saveBtn.setDisable(true);
        savePrintBtn.setDisable(true);

        new Thread(() -> {
            try {
                dao.save(currentClosing);
                dao.closeCounterByNumber(counter, SessionManager.getCurrentUser().getUserId());
                List<CounterClosing> history = dao.getAllRecentClosings(200);
                Platform.runLater(() -> {
                    alreadyClosed = true;
                    historyTable.setItems(FXCollections.observableArrayList(history));
                    statusLabel.setText("Counter " + counter + " closed [" + shiftLabel(shift) +
                                        "] at " + LocalDateTime.now().format(DT_FMT));
                    alreadyClosedBanner.setManaged(true);
                    alreadyClosedBanner.setVisible(true);
                    alreadyClosedLabel.setText(
                        shiftLabel(shift) + " closing saved at " +
                        LocalDateTime.now().format(DT_FMT));
                    lockForm();
                    updateStatusBadge(false, shift, null);
                    // Show "Open Counter" panel so next shift can be opened
                    showClosingForm(false);
                    openCounterInfoLabel.setText(
                        "Closed [" + shiftLabel(shift) + "] at " +
                        LocalDateTime.now().format(DT_FMT) +
                        ". Select next shift to open.");
                    savePrintBtn.setDisable(false);
                    if (print) openPrintPreview(currentClosing);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    saveBtn.setDisable(false);
                    savePrintBtn.setDisable(false);
                    statusLabel.setText("Error: " + e.getMessage());
                    AlertUtil.error("Save Error", e.getMessage());
                });
                log.error("Counter closing save error", e);
            }
        }, "closing-save").start();
    }

    // ── Print preview ─────────────────────────────────────────────────────────

    private void openPrintPreview(CounterClosing cc) {
        if (cc == null) return;
        String[] headers = {"Item", "Value"};
        String[][] rowData = {
            {"Date",             cc.getClosingDate() != null ? cc.getClosingDate().format(DATE_FMT) : ""},
            {"Shift",            shiftLabel(cc.getShiftType())},
            {"Cashier",          cc.getUserFullName() != null ? cc.getUserFullName() : ""},
            {"Counter",          "Counter " + cc.getCounterNumber()},
            {"Branch",           cc.getBranchCode() != null ? cc.getBranchCode() : ""},
            {"Total Bills",      String.valueOf(cc.getTotalBills())},
            {"Total Sales",      cur + " " + fmt(cc.getTotalSales())},
            {"Cash Sales",       cur + " " + fmt(cc.getCashSales())},
            {"Easypaisa Sales",  cur + " " + fmt(cc.getCardSales())},
            {"Credit Sales",     cur + " " + fmt(cc.getCreditSales())},
            {"Total Discounts",  cur + " " + fmt(cc.getTotalDiscounts())},
            {"Opening Balance",  cur + " " + fmt(cc.getOpeningBalance())},
            {"Expected Cash",    cur + " " + fmt(cc.getExpectedCash())},
            {"Actual Cash",      cur + " " + fmt(cc.getActualCash())},
            {"Difference",       cur + " " + fmt(cc.getCashDifference())},
            {"Notes",            cc.getNotes() != null ? cc.getNotes() : ""},
        };

        java.util.List<String[]> rows = new java.util.ArrayList<>();
        for (String[] r : rowData) rows.add(r);
        try {
            FXMLLoader loader = new FXMLLoader(
                getClass().getResource("/fxml/table_print_preview.fxml"));
            Stage stage = new Stage();
            stage.setTitle("Counter Closing — " + shiftLabel(cc.getShiftType()) + " Print");
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setScene(com.medstore.util.FxmlLoader.themed(loader.load()));
            TablePrintPreviewController ctrl = loader.getController();
            ctrl.loadData(
                "Counter Closing — " + shiftLabel(cc.getShiftType()),
                cc.getClosingDate() != null ? cc.getClosingDate().format(DATE_FMT) : "",
                headers, rows);
            stage.show();
        } catch (Exception e) {
            log.error("Print preview error", e);
            AlertUtil.error("Preview Error", e.getMessage());
        }
    }

    // ── Close window ─────────────────────────────────────────────────────────

    @FXML
    private void handleClose() {
        com.medstore.util.Shell.closeScreen(statusLabel);
    }

    // ── History table setup ───────────────────────────────────────────────────

    private void setupHistoryTable() {
        hColDate.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getClosingDate() != null ? c.getValue().getClosingDate().format(DATE_FMT) : ""));
        hColShift.setCellValueFactory(c -> new SimpleStringProperty(
            shiftLabel(c.getValue().getShiftType())));
        hColCounter.setCellValueFactory(c -> new SimpleStringProperty(
            "Counter " + c.getValue().getCounterNumber()));
        hColUser.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getUserFullName() != null ? c.getValue().getUserFullName() : ""));
        hColBills.setCellValueFactory(c -> new SimpleStringProperty(
            String.valueOf(c.getValue().getTotalBills())));
        hColSales.setCellValueFactory(c -> new SimpleStringProperty(
            cur + " " + fmt(c.getValue().getTotalSales())));
        hColCash.setCellValueFactory(c -> new SimpleStringProperty(
            cur + " " + fmt(c.getValue().getActualCash())));
        hColDiff.setCellValueFactory(c -> {
            BigDecimal d = c.getValue().getCashDifference();
            return new SimpleStringProperty(
                (d != null && d.compareTo(BigDecimal.ZERO) >= 0 ? "+" : "") +
                cur + " " + fmt(d));
        });
        hColTime.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getClosedAt() != null ? c.getValue().getClosedAt().format(DT_FMT) : ""));
    }

    private void setupUdharTable() {
        DateTimeFormatter timeFmt = DateTimeFormatter.ofPattern("hh:mm a");
        upColTime.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getReceivedAt() != null ? p.getValue().getReceivedAt().format(timeFmt) : ""));
        upColCustomer.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getCustomerName() != null ? p.getValue().getCustomerName() : ""));
        upColAmount.setCellValueFactory(p -> new SimpleStringProperty(
            cur + " " + fmt(p.getValue().getAmount())));
        upColMode.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getPaymentMode() != null ? p.getValue().getPaymentMode() : ""));
        upColBy.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getReceivedBy() != null ? p.getValue().getReceivedBy() : ""));
        upColNotes.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getNotes() != null ? p.getValue().getNotes() : ""));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private BigDecimal parseDec(String text) {
        if (text == null || text.isBlank()) return BigDecimal.ZERO;
        try { return new BigDecimal(text.trim()); }
        catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }

    private String fmt(BigDecimal v) {
        return v == null ? "0.00" : String.format("%,.2f", v);
    }
}
