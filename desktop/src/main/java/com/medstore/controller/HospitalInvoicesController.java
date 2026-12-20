package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.dao.HospitalCustomerDAO;
import com.medstore.dao.HospitalInvoiceDAO;
import com.medstore.dao.HospitalReportsDAO;
import com.medstore.model.*;
import com.medstore.service.HospitalPrintService;
import com.medstore.service.HospitalReceiptService;
import com.medstore.service.HospitalReportPrinter;
import com.medstore.util.AlertUtil;
import com.medstore.util.FxmlLoader;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Hospital invoices, the cheque register and hospital dues.
 * Money only counts once a cheque has cleared; one receipt can be spread over many invoices with
 * the tax and penalties the hospital deducted; disputes and write-offs close what is never paid.
 */
public class HospitalInvoicesController {

    private static final Logger log = LoggerFactory.getLogger(HospitalInvoicesController.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy");

    private static final Map<String, String> STAGE_LABELS = new LinkedHashMap<>();
    static {
        STAGE_LABELS.put("DELIVERED", "Delivered");
        STAGE_LABELS.put("SUBMITTED", "Submitted");
        STAGE_LABELS.put("UNDER_INSPECTION", "Under inspection");
        STAGE_LABELS.put("APPROVED", "Approved for payment");
    }
    private static final String SHOW_OPEN = "Open (not paid)";
    private static final String SHOW_ALL = "All invoices";

    // ── FXML ──────────────────────────────────────────────────────────────────
    @FXML private Label outstandingLabel, over90Label, chequesLabel;
    @FXML private TabPane tabs;
    @FXML private Tab chequeTab, ageingTab;

    @FXML private ComboBox<String>           statusFilter;
    @FXML private ComboBox<HospitalCustomer> customerFilter;
    @FXML private Label                      invoiceCountLabel;
    @FXML private TableView<HospitalInvoice> invoiceTable;
    @FXML private TableColumn<HospitalInvoice, String> colInvNum, colInvDate, colInvRef, colInvCust, colInvStage,
            colInvTotal, colInvPaid, colInvBalance, colInvAge, colInvStatus;
    @FXML private TableColumn<HospitalInvoice, Void>   colInvActions;

    @FXML private ComboBox<String>           receiptStatusFilter;
    @FXML private ComboBox<HospitalCustomer> paymentCustFilter;
    @FXML private Label totalReceivedLabel, dueLabel;
    @FXML private TableView<HospitalReceipt> paymentTable;
    @FXML private TableColumn<HospitalReceipt, String> colPayNo, colPayDate, colPayCust, colPayMode, colPayCheque,
            colPayBank, colPayChqDate, colPayAmt, colPayOnAcc, colPayStatus, colPayRef;

    @FXML private TableView<HospitalAgeingRow> ageingTable;
    @FXML private TableColumn<HospitalAgeingRow, String> colAgHosp, colAgType, colAgB0, colAgB1, colAgB2, colAgB3, colAgB4,
            colAgTotal, colAgOverdue, colAgOnAcc, colAgPending;

    // ── State ─────────────────────────────────────────────────────────────────
    private final HospitalInvoiceDAO     invDAO    = new HospitalInvoiceDAO();
    private final HospitalCustomerDAO    custDAO   = new HospitalCustomerDAO();
    private final HospitalReceiptService rcptSvc   = new HospitalReceiptService();
    private final HospitalReportsDAO     reports   = new HospitalReportsDAO();
    private final HospitalPrintService   printSvc  = new HospitalPrintService();
    private final HospitalReportPrinter  printer   = new HospitalReportPrinter();

    private final ObservableList<HospitalInvoice> invoiceData = FXCollections.observableArrayList();
    private final ObservableList<HospitalReceipt> paymentData = FXCollections.observableArrayList();
    private List<HospitalInvoice>  allInvoices = new ArrayList<>();
    private List<HospitalCustomer> customers = new ArrayList<>();
    /** Store default for income tax withheld (Settings), used when a hospital has no rate of its own. */
    private volatile BigDecimal defaultWhtRate = BigDecimal.ONE;

    // ══ Init ═════════════════════════════════════════════════════════════════

    @FXML
    public void initialize() {
        setupInvoiceTable();
        setupPaymentTable();
        setupAgeingTable();
        invoiceTable.setItems(invoiceData);
        paymentTable.setItems(paymentData);

        List<String> shows = new ArrayList<>(List.of(SHOW_OPEN, SHOW_ALL));
        shows.addAll(STAGE_LABELS.values());
        shows.addAll(List.of("Partly paid", "Paid", "Disputed", "Cancelled"));
        statusFilter.setItems(FXCollections.observableArrayList(shows));
        statusFilter.setValue(SHOW_OPEN);

        receiptStatusFilter.setItems(FXCollections.observableArrayList(
                "Waiting to clear", "Due to deposit", "All receipts", "Cleared", "Bounced", "Cancelled"));
        receiptStatusFilter.setValue("Waiting to clear");

        ageingTab.setOnSelectionChanged(e -> { if (ageingTab.isSelected()) loadAgeingAsync(); });
        loadCustomersAsync();
        bg("hosp-settings", () -> {
            String r = new com.medstore.dao.SettingsDAO().getAll().get("hospital_wht_rate");
            if (r != null && !r.isBlank()) defaultWhtRate = parse(r);
        });
        reloadAll();
    }

    private void reloadAll() {
        loadInvoicesAsync();
        loadPaymentsAsync();
        loadSummaryAsync();
        if (ageingTab.isSelected()) loadAgeingAsync();
    }

    // ══ Invoices tab ═════════════════════════════════════════════════════════

    @FXML private void handleFilterChange() { applyInvoiceFilter(); }
    @FXML private void handleRefresh()      { reloadAll(); }

    @FXML
    private void handleNewInvoice() {
        var shell = com.medstore.util.Shell.of(invoiceTable);
        if (shell != null) { shell.open("hospital_billing.fxml", "Create Invoice"); return; }
        AlertUtil.warn("New Invoice", "Open Hospital Supply → Create Invoice from the main window.");
    }

    private void applyInvoiceFilter() {
        String show = statusFilter.getValue() == null ? SHOW_OPEN : statusFilter.getValue();
        HospitalCustomer cust = customerFilter.getValue();
        List<HospitalInvoice> rows = allInvoices.stream()
            .filter(inv -> cust == null || inv.getCustomerId() == cust.getId())
            .filter(inv -> matchesShow(inv, show))
            .collect(Collectors.toList());
        invoiceData.setAll(rows);
        invoiceCountLabel.setText(rows.size() + " invoice(s), balance Rs. "
            + fmt(rows.stream().filter(this::counts).map(HospitalInvoice::getBalance).reduce(BigDecimal.ZERO, BigDecimal::add)));
    }

    private boolean matchesShow(HospitalInvoice inv, String show) {
        String st = inv.getStatus() == null ? "" : inv.getStatus();
        return switch (show) {
            case SHOW_ALL -> true;
            case SHOW_OPEN -> counts(inv) && !"PAID".equals(st);
            case "Partly paid" -> "PARTIAL".equals(st);
            case "Paid" -> "PAID".equals(st);
            case "Disputed" -> "DISPUTED".equals(st);
            case "Cancelled" -> "CANCELLED".equals(st);
            default -> counts(inv) && !"PAID".equals(st) && show.equals(STAGE_LABELS.get(inv.getStage()));   // by stage
        };
    }

    private boolean counts(HospitalInvoice inv) {
        return !"CANCELLED".equals(inv.getStatus()) && !"DRAFT".equals(inv.getStatus());
    }

    private void loadInvoicesAsync() {
        bg("hosp-inv-load", () -> {
            List<HospitalInvoice> list = invDAO.findAll();
            Platform.runLater(() -> { allInvoices = list; applyInvoiceFilter(); });
        });
    }

    private void loadSummaryAsync() {
        bg("hosp-summary", () -> {
            HospitalDuesSummary s = reports.duesSummary();
            Platform.runLater(() -> {
                outstandingLabel.setText("Rs. " + fmt(s.getTotalDues()));
                over90Label.setText("Rs. " + fmt(s.getOver90()));
                chequesLabel.setText(s.getChequesToClear() + "  ·  Rs. " + fmt(s.getChequesToClearAmount()));
                com.medstore.util.Icons.warn(dueLabel, s.getChequesDueToday() > 0
                    ? "" + s.getChequesDueToday() + " cheque(s) can be deposited now" : "");
            });
        });
    }

    // ══ Cheque register tab ══════════════════════════════════════════════════

    @FXML private void handlePaymentFilter()   { loadPaymentsAsync(); }
    @FXML private void handleRefreshPayments() { reloadAll(); }

    private void loadPaymentsAsync() {
        String show = receiptStatusFilter.getValue() == null ? "Waiting to clear" : receiptStatusFilter.getValue();
        HospitalCustomer cf = paymentCustFilter.getValue();
        bg("hosp-pay-load", () -> {
            List<HospitalReceipt> list = switch (show) {
                case "Due to deposit" -> rcptSvc.chequesDue();
                case "All receipts" -> rcptSvc.findReceipts(0, "ALL");
                case "Cleared" -> rcptSvc.findReceipts(0, "CLEARED");
                case "Bounced" -> rcptSvc.findReceipts(0, "BOUNCED");
                case "Cancelled" -> rcptSvc.findReceipts(0, "CANCELLED");
                default -> rcptSvc.findReceipts(0, "PENDING");
            };
            List<HospitalReceipt> filtered = cf == null ? list
                : list.stream().filter(p -> p.getCustomerId() == cf.getId()).collect(Collectors.toList());
            BigDecimal total = filtered.stream().map(HospitalReceipt::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            Platform.runLater(() -> {
                paymentData.setAll(filtered);
                totalReceivedLabel.setText(filtered.size() + " receipt(s), Rs. " + fmt(total));
            });
        });
    }

    private HospitalReceipt selectedReceipt() {
        HospitalReceipt r = paymentTable.getSelectionModel().getSelectedItem();
        if (r == null) AlertUtil.warn("Select a receipt", "Select a receipt in the list first.");
        return r;
    }

    @FXML private void handleDeposit() {
        HospitalReceipt r = selectedReceipt(); if (r == null) return;
        LocalDate d = askDate("Cheque deposited", "Date " + label(r) + " was deposited:", LocalDate.now());
        if (d != null) run("Deposit", () -> rcptSvc.deposit(r.getId(), d), "Marked deposited.");
    }

    @FXML private void handleClear() {
        HospitalReceipt r = selectedReceipt(); if (r == null) return;
        LocalDate d = askDate("Cheque cleared", "Date " + label(r) + " cleared in the bank. From now on it reduces\n"
                + r.getCustomerName() + "'s balance and is entered in Cash Flow.", LocalDate.now());
        if (d != null) run("Clear", () -> rcptSvc.clear(r.getId(), d), "Cleared: Rs. " + fmt(r.getAmount()) + " is now counted.");
    }

    @FXML private void handleBounce() {
        HospitalReceipt r = selectedReceipt(); if (r == null) return;
        Dialog<ButtonType> dlg = dialog("Cheque bounced — " + label(r),
            "Everything this cheque paid will reopen" + ("CLEARED".equals(r.getStatus()) ? " and its Cash Flow entry is reversed" : "")
            + ".\n" + r.getCustomerName() + " will be flagged for 6 months.", "Mark bounced");
        DatePicker dp = new DatePicker(LocalDate.now());
        TextField memo = new TextField(); memo.setPromptText("Bank return memo no. / reason");
        dlg.getDialogPane().setContent(grid("Return date", dp, "Return memo *", memo));
        if (ok(dlg)) {
            if (memo.getText().isBlank()) { AlertUtil.warn("Required", "Enter the bank's return memo reference."); return; }
            run("Bounce", () -> rcptSvc.bounce(r.getId(), dp.getValue(), memo.getText().trim()), "Cheque marked bounced.");
        }
    }

    @FXML private void handleCancelReceipt() {
        HospitalReceipt r = selectedReceipt(); if (r == null) return;
        TextInputDialog d = new TextInputDialog();
        d.setTitle("Cancel receipt " + r.getReceiptNo());
        d.setHeaderText("Only a receipt that has not gone to the bank can be cancelled (entered by mistake).");
        d.setContentText("Reason:");
        d.showAndWait().ifPresent(reason ->
            run("Cancel", () -> rcptSvc.cancel(r.getId(), reason), "Receipt cancelled."));
    }

    @FXML private void handleAllocate() {
        HospitalReceipt r = selectedReceipt(); if (r == null) return;
        if (r.getOnAccount().signum() <= 0) { AlertUtil.info("Nothing on account", "All of " + r.getReceiptNo() + " is allocated."); return; }
        HospitalCustomer h = customerById(r.getCustomerId());
        if (h == null) { AlertUtil.warn("Not found", "The hospital is not in your list."); return; }
        bg("hosp-open", () -> {
            List<HospitalInvoice> open = rcptSvc.openInvoices(h.getId());
            Platform.runLater(() -> showReceiptDialog(h, r, open));
        });
    }

    @FXML private void handleShowAllocations() {
        HospitalReceipt r = selectedReceipt(); if (r == null) return;
        bg("hosp-ra", () -> {
            List<HospitalAllocation> list = rcptSvc.receiptAllocations(r.getId());
            Platform.runLater(() -> {
                StringBuilder sb = new StringBuilder();
                for (HospitalAllocation a : list)
                    sb.append("Invoice ").append(a.getInvoiceNumber()).append(": cash Rs. ").append(fmt(a.getAmount()))
                      .append(a.getWhtIncome().signum() > 0 ? ", income tax " + fmt(a.getWhtIncome()) : "")
                      .append(a.getWhtSales().signum() > 0 ? ", sales tax " + fmt(a.getWhtSales()) : "")
                      .append(a.getPenalty().signum() > 0 ? ", penalty " + fmt(a.getPenalty()) : "")
                      .append(a.getTaxCertificate() != null ? " (cert " + a.getTaxCertificate() + ")" : "").append("\n");
                sb.append("\nOn account (not allocated): Rs. ").append(fmt(r.getOnAccount()));
                AlertUtil.info(r.getReceiptNo() + " — " + label(r), list.isEmpty() ? "Not allocated to any invoice yet.\n\n" + sb : sb.toString());
            });
        });
    }

    // ══ Record receipt / allocate ════════════════════════════════════════════

    @FXML
    private void handleNewReceipt() { openReceiptFor(customerFilter.getValue()); }

    private void openReceiptFor(HospitalCustomer preset) {
        if (customers.isEmpty()) { AlertUtil.warn("No hospitals", "Add a hospital customer first."); return; }
        HospitalCustomer h = preset;
        if (h == null) {
            ChoiceDialog<HospitalCustomer> pick = new ChoiceDialog<>(customers.get(0), customers);
            pick.setTitle("Record receipt");
            pick.setHeaderText("Which hospital is the payment from?");
            pick.setContentText("Hospital:");
            h = pick.showAndWait().orElse(null);
            if (h == null) return;
        }
        HospitalCustomer hosp = h;
        bg("hosp-open", () -> {
            List<HospitalInvoice> open = rcptSvc.openInvoices(hosp.getId());
            Platform.runLater(() -> showReceiptDialog(hosp, null, open));
        });
    }

    /**
     * New receipt ({@code existing == null}) or allocation of an existing receipt's on-account part.
     * Lists the hospital's open invoices oldest first; the user types cash / tax / penalty per invoice
     * or presses "Auto-allocate oldest first". Whatever is not allocated stays on account.
     */
    private void showReceiptDialog(HospitalCustomer h, HospitalReceipt existing, List<HospitalInvoice> open) {
        boolean isNew = existing == null;
        Dialog<ButtonType> dlg = dialog(isNew ? "Record receipt — " + h.getName() : "Allocate " + existing.getReceiptNo() + " — " + h.getName(),
            isNew ? "Only cash and bank transfers count at once. A cheque counts when it clears."
                  : label(existing) + ": Rs. " + fmt(existing.getOnAccount()) + " on account.",
            isNew ? "Save receipt" : "Save allocation");
        dlg.getDialogPane().setPrefWidth(1000);
        dlg.getDialogPane().setMinWidth(960);
        dlg.setResizable(true);

        ComboBox<String> mode = new ComboBox<>(FXCollections.observableArrayList("CHEQUE", "PAY_ORDER", "BANK_TRANSFER", "CASH"));
        mode.setValue("CHEQUE");
        TextField chequeNo = new TextField(), bank = new TextField(), amount = new TextField(), notes = new TextField();
        DatePicker chequeDate = new DatePicker(LocalDate.now()), received = new DatePicker(LocalDate.now());
        chequeNo.setPromptText("Cheque / pay order no."); bank.setPromptText("Bank");
        amount.setPromptText("Amount received (net)");
        mode.valueProperty().addListener((o, a, m) -> {
            boolean instr = "CHEQUE".equals(m) || "PAY_ORDER".equals(m);
            chequeNo.setDisable(!instr); chequeDate.setDisable(!instr);
        });
        Label warn = new Label();
        if (h.getLastBounceDate() != null && !h.getLastBounceDate().isBefore(LocalDate.now().minusMonths(6))) {
            com.medstore.util.Icons.warn(warn, "A cheque from this hospital bounced on " + h.getLastBounceDate().format(FMT));
            Styles.set(warn, "fg-danger", "fw-bold");
        }

        BigDecimal incomeRate = h.getWhtRate() != null ? h.getWhtRate() : defaultWhtRate;
        BigDecimal salesRate = h.getSalesWhtRate();
        CheckBox autoTax = new CheckBox("Fill tax withheld: income " + plain(incomeRate) + "%"
                + (salesRate.signum() > 0 ? ", sales " + plain(salesRate) + "%" : "") + " of the gross");
        autoTax.setSelected(incomeRate.signum() > 0 || salesRate.signum() > 0);

        GridPane rows = new GridPane();
        rows.setHgap(6); rows.setVgap(4); rows.setPadding(new Insets(6));
        String[] heads = {"Invoice", "Date", "Age", "Open (Rs.)", "Cash", "Income tax", "Sales tax", "Penalty", "Tax certificate"};
        for (int c = 0; c < heads.length; c++) {
            Label l = new Label(heads[c]); Styles.set(l, "fw-bold"); rows.add(l, c, 0);
        }
        List<AllocRow> allocRows = new ArrayList<>();
        Label summary = new Label();
        Runnable refresh = () -> {
            BigDecimal recv = isNew ? parse(amount.getText()) : existing.getOnAccount();
            BigDecimal cash = allocRows.stream().map(r -> parse(r.cash.getText())).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal left = recv.subtract(cash);
            summary.setText("Allocated Rs. " + fmt(cash) + " of Rs. " + fmt(recv) + "   ·   "
                + (left.signum() >= 0 ? "stays on account: Rs. " + fmt(left) : "OVER by Rs. " + fmt(left.negate())));
            Styles.set(summary, "fw-bold", left.signum() < 0 ? "fg-danger" : "fg-success");
            for (AllocRow r : allocRows)
                Styles.set(r.cash, r.settles().compareTo(r.inv.getOpenForAllocation()) > 0 ? Styles.of("bd-danger") : Styles.of());
        };
        int row = 1;
        for (HospitalInvoice inv : open) {
            AllocRow r = new AllocRow(inv);
            long age = inv.getInvoiceDate() == null ? 0 : ChronoUnit.DAYS.between(inv.getInvoiceDate(), LocalDate.now());
            Label openL = new Label(fmt(inv.getOpenForAllocation())
                + (inv.getPendingAllocated().signum() > 0 ? "  (+" + fmt(inv.getPendingAllocated()) + " on uncleared cheques)" : ""));
            rows.addRow(row++, new Label(inv.getInvoiceNumber() + (inv.getRefNumber() != null && !inv.getRefNumber().isBlank() ? " / " + inv.getRefNumber() : "")),
                new Label(inv.getInvoiceDate() != null ? inv.getInvoiceDate().format(FMT) : ""), new Label(age + " d"),
                openL, r.cash, r.tax, r.stax, r.penalty, r.cert);
            r.cash.textProperty().addListener((o, a, v) -> {
                if (autoTax.isSelected() && r.cash.isFocused()) fillTax(r, incomeRate, salesRate);
                refresh.run();
            });
            for (TextField f : List.of(r.tax, r.stax, r.penalty)) f.textProperty().addListener((o, a, v) -> refresh.run());
            allocRows.add(r);
        }
        if (open.isEmpty()) rows.add(new Label("This hospital has no open invoices: the whole amount stays on account."), 0, 1, 9, 1);
        amount.textProperty().addListener((o, a, v) -> refresh.run());

        Button auto = new Button("Auto-allocate oldest first");
        auto.setOnAction(e -> {
            BigDecimal recv = isNew ? parse(amount.getText()) : existing.getOnAccount();
            BigDecimal rate = autoTax.isSelected() ? incomeRate.add(salesRate) : BigDecimal.ZERO;
            List<HospitalLedgerMath.OpenInvoice> list = allocRows.stream()
                .map(r -> new HospitalLedgerMath.OpenInvoice(r.inv.getId(), r.inv.getOpenForAllocation())).toList();
            Map<Long, HospitalAllocation> res = HospitalLedgerMath.autoAllocate(recv, list, rate).stream()
                .collect(Collectors.toMap(HospitalAllocation::getInvoiceId, a -> a));
            for (AllocRow r : allocRows) {
                HospitalAllocation a = res.get(r.inv.getId());
                r.cash.setText(a == null ? "" : plain(a.getAmount()));
                if (a != null && rate.signum() > 0) {   // split the tax between income and sales by their rates
                    BigDecimal income = a.getWhtIncome().multiply(incomeRate).divide(rate, 2, RoundingMode.HALF_UP);
                    r.tax.setText(income.signum() > 0 ? plain(income) : "");
                    BigDecimal sales = a.getWhtIncome().subtract(income);
                    r.stax.setText(sales.signum() > 0 ? plain(sales) : "");
                } else { r.tax.setText(""); r.stax.setText(""); }
            }
            refresh.run();
        });
        Button clearAll = new Button("Clear");
        clearAll.setOnAction(e -> { allocRows.forEach(r -> { r.cash.clear(); r.tax.clear(); r.stax.clear(); r.penalty.clear(); }); refresh.run(); });

        VBox box = new VBox(10);
        if (isNew) {
            GridPane top = grid("Mode", mode, "Amount (Rs.) *", amount, "Cheque no.", chequeNo, "Bank", bank,
                                "Cheque date", chequeDate, "Received on", received, "Notes", notes);
            box.getChildren().add(top);
        }
        if (!warn.getText().isEmpty()) box.getChildren().add(warn);
        ScrollPane sp = new ScrollPane(rows);
        sp.setFitToWidth(true); sp.setPrefViewportHeight(280);
        box.getChildren().addAll(new Separator(),
            new Label("Allocate to invoices (open invoices, oldest first). Leave blank what this payment does not cover."),
            new HBox(10, auto, clearAll, autoTax), sp, summary);
        dlg.getDialogPane().setContent(box);
        refresh.run();

        Button okBtn = (Button) dlg.getDialogPane().lookupButton(dlg.getDialogPane().getButtonTypes().get(0));
        okBtn.addEventFilter(javafx.event.ActionEvent.ACTION, ev -> {
            String err = null;
            BigDecimal recv = isNew ? parse(amount.getText()) : existing.getOnAccount();
            if (recv.signum() <= 0) err = "Enter the amount received.";
            else if (isNew && ("CHEQUE".equals(mode.getValue()) || "PAY_ORDER".equals(mode.getValue()))
                     && (chequeNo.getText().isBlank() || bank.getText().isBlank() || chequeDate.getValue() == null))
                err = "A cheque or pay order needs its number, bank and date.";
            else if (allocRows.stream().anyMatch(AllocRow::bad)) err = "Amounts must be numbers.";
            else if (allocRows.stream().map(r -> parse(r.cash.getText())).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(recv) > 0)
                err = "More is allocated than was received.";
            else if (allocRows.stream().anyMatch(r -> r.settles().compareTo(r.inv.getOpenForAllocation()) > 0))
                err = "An invoice is given more than is open on it (marked red).";
            else if (!isNew && allocRows.stream().allMatch(r -> r.settles().signum() == 0)) err = "Nothing is allocated.";
            if (err != null) { AlertUtil.warn("Check the receipt", err); ev.consume(); }
        });

        if (!ok(dlg)) return;
        List<HospitalAllocation> allocs = allocRows.stream().filter(r -> r.settles().signum() > 0).map(AllocRow::toAllocation).toList();
        if (isNew) {
            HospitalReceipt r = new HospitalReceipt();
            r.setCustomerId(h.getId());
            r.setMode(mode.getValue());
            r.setChequeNo(chequeNo.isDisabled() ? null : chequeNo.getText().trim());
            r.setBank(bank.getText().trim());
            r.setChequeDate(chequeNo.isDisabled() ? null : chequeDate.getValue());
            r.setReceivedDate(received.getValue());
            r.setAmount(parse(amount.getText()));
            r.setNotes(notes.getText().trim());
            boolean instr = "CHEQUE".equals(r.getMode()) || "PAY_ORDER".equals(r.getMode());
            run("Save receipt", () -> rcptSvc.saveReceipt(r, allocs), instr
                ? "Receipt saved as RECEIVED. Mark it Deposited and then Cleared in the Cheque Register;\n"
                  + "until it clears the hospital's balance does not change."
                : "Receipt saved and counted (cleared).");
        } else {
            run("Allocate", () -> rcptSvc.allocate(existing.getId(), allocs), "Allocated.");
        }
    }

    /** cash = gross − taxes, taxes = rate % of gross → gross = cash × 100 / (100 − rates). */
    private static void fillTax(AllocRow r, BigDecimal incomeRate, BigDecimal salesRate) {
        BigDecimal cash = parse(r.cash.getText());
        BigDecimal total = incomeRate.add(salesRate);
        if (cash.signum() <= 0 || total.signum() <= 0 || total.compareTo(BigDecimal.valueOf(100)) >= 0) {
            r.tax.setText(""); r.stax.setText(""); return;
        }
        BigDecimal gross = cash.multiply(BigDecimal.valueOf(100)).divide(BigDecimal.valueOf(100).subtract(total), 2, RoundingMode.HALF_UP);
        BigDecimal income = gross.multiply(incomeRate).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        BigDecimal sales = gross.subtract(cash).subtract(income).max(BigDecimal.ZERO);
        r.tax.setText(income.signum() > 0 ? plain(income) : "");
        r.stax.setText(sales.signum() > 0 ? plain(sales) : "");
    }

    /** One invoice line of the allocation grid. */
    private static final class AllocRow {
        final HospitalInvoice inv;
        final TextField cash = num(110), tax = num(90), stax = num(80), penalty = num(80), cert = new TextField();
        AllocRow(HospitalInvoice inv) { this.inv = inv; cert.setPrefWidth(120); cert.setPromptText("WHT cert no."); }
        private static TextField num(double w) { TextField t = new TextField(); t.setPrefWidth(w); t.setAlignment(Pos.CENTER_RIGHT); return t; }
        boolean bad() {
            for (TextField t : List.of(cash, tax, stax, penalty)) {
                if (t.getText().isBlank()) continue;
                try { new BigDecimal(t.getText().trim().replace(",", "")); } catch (Exception e) { return true; }
            }
            return false;
        }
        BigDecimal settles() { return parse(cash.getText()).add(parse(tax.getText())).add(parse(stax.getText())).add(parse(penalty.getText())); }
        HospitalAllocation toAllocation() {
            HospitalAllocation a = new HospitalAllocation(inv.getId(), parse(cash.getText()));
            a.setWhtIncome(parse(tax.getText()));
            a.setWhtSales(parse(stax.getText()));
            a.setPenalty(parse(penalty.getText()));
            a.setTaxCertificate(cert.getText().isBlank() ? null : cert.getText().trim());
            return a;
        }
    }

    // ══ Invoice details: history, stage, documents, follow-up, dispute, write-off ══

    private void showDetails(long invoiceId) {
        bg("hosp-detail", () -> {
            HospitalInvoice inv = invDAO.findById(invoiceId).orElse(null);
            if (inv == null) return;
            List<HospitalAllocation> hist = rcptSvc.invoiceHistory(invoiceId);
            List<HospitalInvoiceEvent> events = invDAO.findEvents(invoiceId);
            List<HospitalDocument> docs = invDAO.listDocuments(invoiceId);
            Platform.runLater(() -> showDetailsDialog(inv, hist, events, docs));
        });
    }

    private void showDetailsDialog(HospitalInvoice inv, List<HospitalAllocation> hist,
                                   List<HospitalInvoiceEvent> events, List<HospitalDocument> docs) {
        Stage st = new Stage();
        st.setTitle("Invoice " + inv.getInvoiceNumber() + " — " + inv.getCustomerName());
        boolean cancelled = "CANCELLED".equals(inv.getStatus());

        Label head = new Label("Invoice " + inv.getInvoiceNumber() + "  ·  " + inv.getCustomerName()
            + "  ·  " + (inv.getInvoiceDate() != null ? inv.getInvoiceDate().format(FMT) : "")
            + (inv.getRefNumber() != null && !inv.getRefNumber().isBlank() ? "  ·  PO " + inv.getRefNumber() : ""));
        Styles.set(head, "fs-15", "fw-bold");
        Label money = new Label("Total " + fmt(inv.getTotalAmount()) + "   =   cash received " + fmt(inv.getAmountPaid())
            + "  +  tax / penalty " + fmt(inv.getDeducted()) + "  +  written off " + fmt(inv.getWrittenOff())
            + "  +  outstanding " + fmt(inv.getBalance())
            + (inv.getDisputedAmount().signum() > 0 ? "     (disputed " + fmt(inv.getDisputedAmount()) + ": " + nz(inv.getDisputeReason()) + ")" : ""));
        Styles.set(money, "fs-13");
        Label docsL = new Label("Stage: " + STAGE_LABELS.getOrDefault(inv.getStage(), nz(inv.getStage()))
            + "   ·   Status: " + statusLabel(inv.getStatus())
            + "   ·   Challan " + dash(inv.getChallanNo()) + "   ·   Receiving note " + dash(inv.getGrnNo())
            + "   ·   Submitted " + (inv.getSubmittedOn() != null ? inv.getSubmittedOn().format(FMT) : "—")
            + "   ·   Due " + (inv.getDueDate() != null ? inv.getDueDate().format(FMT) : "—"));

        TableView<HospitalAllocation> ht = new TableView<>(FXCollections.observableArrayList(hist));
        ht.setPrefHeight(170);
        ht.getColumns().addAll(List.of(
            col("Date", a -> a.getReceiptDate() != null ? a.getReceiptDate().format(FMT) : "", 95),
            col("Receipt", a -> nz(a.getReceiptNo()), 85),
            col("Cheque", a -> nz(a.getChequeNo()), 85),
            col("Cheque status", a -> a.getReceiptId() == null ? "—" : nz(a.getReceiptStatus()), 95),
            col("Cash", a -> fmt(a.getAmount()), 95),
            col("Income tax", a -> fmt(a.getWhtIncome()), 85),
            col("Sales tax", a -> fmt(a.getWhtSales()), 80),
            col("Penalty", a -> fmt(a.getPenalty()), 75),
            col("Written off", a -> fmt(a.getWrittenOff()), 85),
            col("Certificate / note", a -> nz(a.getTaxCertificate()) + (a.getNote() != null ? " " + a.getNote() : ""), 210)));
        ht.setPlaceholder(new Label("No payments yet."));

        TableView<HospitalInvoiceEvent> et = new TableView<>(FXCollections.observableArrayList(events));
        et.setPrefHeight(150);
        et.getColumns().addAll(List.of(
            colE("When", e -> e.getCreatedAt() != null ? e.getCreatedAt().format(DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm")) : "", 130),
            colE("What", HospitalInvoicesController::eventLabel, 260),
            colE("Contact / promise", e -> nz(e.getContactPerson()) + (e.getPromiseDate() != null ? "  promised " + e.getPromiseDate().format(FMT) : ""), 210),
            colE("Note", e -> nz(e.getNote()), 260),
            colE("By", e -> nz(e.getUserId()), 80)));

        ListView<HospitalDocument> dl = new ListView<>(FXCollections.observableArrayList(docs));
        dl.setPrefHeight(70);
        dl.setCellFactory(v -> new ListCell<>() {
            @Override protected void updateItem(HospitalDocument d, boolean empty) {
                super.updateItem(d, empty);
                setText(empty || d == null ? null : d.getFileName() + "  (" + (d.getSizeBytes() / 1024 + 1) + " KB, " + nz(d.getUploadedBy()) + ")");
            }
        });
        Button openDoc = new Button("Open scan");
        openDoc.setOnAction(e -> { HospitalDocument d = dl.getSelectionModel().getSelectedItem(); if (d != null) openDocument(d); });
        Button attach = new Button("Attach scan…");
        attach.setOnAction(e -> attachDocument(inv, st));

        ComboBox<String> stageC = new ComboBox<>(FXCollections.observableArrayList(STAGE_LABELS.values()));
        stageC.setValue(STAGE_LABELS.get(inv.getStage()));
        Button stageBtn = new Button("Move to stage");
        stageBtn.setOnAction(e -> {
            String key = STAGE_LABELS.entrySet().stream().filter(x -> x.getValue().equals(stageC.getValue()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
            if (key == null || key.equals(inv.getStage())) return;
            TextInputDialog n = new TextInputDialog();
            n.setTitle("Stage"); n.setHeaderText("Move invoice " + inv.getInvoiceNumber() + " to \"" + stageC.getValue() + "\"");
            n.setContentText("Note (optional):");
            n.showAndWait().ifPresent(note -> runThen(() -> invDAO.setStage(inv.getId(), key, note), st, inv.getId()));
        });
        Button docBtn = new Button("Challan / receiving note…");
        docBtn.setOnAction(e -> editDocuments(inv, st));
        Button follow = new Button("Add follow-up…");
        follow.setOnAction(e -> addFollowUp(inv, st));
        Button receive = new Button("Record receipt…");
        receive.setOnAction(e -> { st.close(); openReceiptFor(customerById(inv.getCustomerId())); });
        Button dispute = new Button("Disputed amount…");
        dispute.setOnAction(e -> markDisputed(inv, st));
        Button writeOff = new Button("Write off…");
        writeOff.setOnAction(e -> writeOff(inv, st));
        Button print = new Button("Print invoice");
        print.setOnAction(e -> loadAndPrint(inv.getId()));
        for (Button b : List.of(stageBtn, docBtn, follow, receive, dispute, writeOff, attach)) b.setDisable(cancelled);
        boolean paid = "PAID".equals(inv.getStatus());
        receive.setDisable(cancelled || paid);
        dispute.setDisable(cancelled || paid);
        writeOff.setDisable(cancelled || paid);

        HBox docsRow = new HBox(8, dl, new VBox(6, openDoc, attach));
        HBox.setHgrow(dl, Priority.ALWAYS);
        VBox root = new VBox(10, head, money, docsL,
            new HBox(8, new Label("Stage:"), stageC, stageBtn, new Separator(javafx.geometry.Orientation.VERTICAL), docBtn, follow),
            new HBox(8, receive, dispute, writeOff, print),
            section("Payments, deductions and write-offs"), ht,
            section("History and follow-ups"), et,
            section("Scanned copies (challan, receiving note, letters)"), docsRow);
        root.setPadding(new Insets(14));
        ScrollPane sp = new ScrollPane(root);
        sp.setFitToWidth(true);
        st.setScene(FxmlLoader.themed(sp));
        st.setWidth(1150); st.setHeight(760);
        st.show();
    }

    private void editDocuments(HospitalInvoice inv, Stage owner) {
        Dialog<ButtonType> dlg = dialog("Documents — invoice " + inv.getInvoiceNumber(), "Paperwork the hospital's accounts office needs.", "Save");
        TextField ch = new TextField(nz(inv.getChallanNo())), grn = new TextField(nz(inv.getGrnNo()));
        DatePicker sub = new DatePicker(inv.getSubmittedOn()), due = new DatePicker(inv.getDueDate());
        dlg.getDialogPane().setContent(grid("Delivery challan no.", ch, "Receiving note (GRN) no.", grn,
                                            "Bill submitted on", sub, "Payment due", due));
        if (ok(dlg)) runThen(() -> invDAO.updateDocuments(inv.getId(), ch.getText(), grn.getText(), sub.getValue(), due.getValue()), owner, inv.getId());
    }

    private void addFollowUp(HospitalInvoice inv, Stage owner) {
        Dialog<ButtonType> dlg = dialog("Follow-up — invoice " + inv.getInvoiceNumber(), "Who did you speak to, and when did they promise to pay?", "Save");
        TextField who = new TextField(); who.setPromptText("e.g. Accounts officer Mr. Khan");
        DatePicker promise = new DatePicker();
        TextField note = new TextField();
        dlg.getDialogPane().setContent(grid("Person contacted", who, "Promised payment on", promise, "Note", note));
        if (ok(dlg)) runThen(() -> invDAO.addFollowUp(inv.getId(), who.getText(), promise.getValue(), note.getText()), owner, inv.getId());
    }

    private void markDisputed(HospitalInvoice inv, Stage owner) {
        Dialog<ButtonType> dlg = dialog("Disputed amount — invoice " + inv.getInvoiceNumber(),
            "The amount the hospital refuses stays outstanding but the invoice shows as Disputed\nuntil it is paid or written off. Enter 0 to remove the dispute.", "Save");
        TextField amt = new TextField(inv.getDisputedAmount().signum() > 0 ? plain(inv.getDisputedAmount()) : "");
        TextField why = new TextField(nz(inv.getDisputeReason()));
        dlg.getDialogPane().setContent(grid("Disputed (Rs.)", amt, "Reason / hospital's letter", why));
        if (ok(dlg)) runThen(() -> rcptSvc.markDisputed(inv.getId(), parse(amt.getText()), why.getText()), owner, inv.getId());
    }

    private void writeOff(HospitalInvoice inv, Stage owner) {
        Dialog<ButtonType> dlg = dialog("Write off — invoice " + inv.getInvoiceNumber(),
            "Closes an amount that will never be paid (shown as a loss). Needs the Branch Head's PIN.", "Write off");
        TextField amt = new TextField(inv.getDisputedAmount().signum() > 0 ? plain(inv.getDisputedAmount()) : "");
        TextField why = new TextField(inv.getDisputeReason() != null ? "Disputed: " + inv.getDisputeReason() : "");
        dlg.getDialogPane().setContent(grid("Amount (Rs.)", amt, "Reason *", why));
        if (ok(dlg)) runThen(() -> rcptSvc.writeOff(inv.getId(), parse(amt.getText()), why.getText()), owner, inv.getId());
    }

    private void attachDocument(HospitalInvoice inv, Stage owner) {
        FileChooser fc = new FileChooser();
        fc.setTitle("Attach scanned copy");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Scans (PDF, images)", "*.pdf", "*.jpg", "*.jpeg", "*.png"));
        File f = fc.showOpenDialog(owner);
        if (f == null) return;
        if (f.length() > 5L * 1024 * 1024) { AlertUtil.warn("Too large", "The file is larger than 5 MB; scan at a lower resolution."); return; }
        runThen(() -> invDAO.addDocument(inv.getId(), f.getName(), Base64.getEncoder().encodeToString(Files.readAllBytes(f.toPath()))), owner, inv.getId());
    }

    private void openDocument(HospitalDocument d) {
        bg("hosp-doc", () -> {
            HospitalDocument full = invDAO.getDocument(d.getId());
            if (full == null || full.getContentBase64() == null) return;
            String name = d.getFileName();
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.')) : ".bin";
            File tmp = File.createTempFile("hospital_doc_", ext);
            tmp.deleteOnExit();
            Files.write(tmp.toPath(), Base64.getDecoder().decode(full.getContentBase64()));
            java.awt.Desktop.getDesktop().open(tmp);
        });
    }

    // ══ Ageing and reports tab ═══════════════════════════════════════════════

    @FXML private void handleRefreshAgeing() { loadAgeingAsync(); loadSummaryAsync(); }

    private void loadAgeingAsync() {
        bg("hosp-ageing", () -> {
            List<HospitalAgeingRow> rows = reports.ageing();
            Platform.runLater(() -> ageingTable.setItems(FXCollections.observableArrayList(rows)));
        });
    }

    @FXML private void handlePrintAgeing() {
        bg("hosp-ageing-print", () -> {
            List<HospitalAgeingRow> rows = reports.ageing();
            Platform.runLater(() -> printer.ageing(rows));
        });
    }

    @FXML private void handleStatement() {
        if (customers.isEmpty()) return;
        Dialog<ButtonType> dlg = dialog("Statement of account", "Invoices, cleared receipts, deductions and the balance, for the accounts office.", "Print");
        ComboBox<HospitalCustomer> hc = new ComboBox<>(FXCollections.observableArrayList(customers));
        HospitalAgeingRow sel = ageingTable.getSelectionModel().getSelectedItem();
        HospitalCustomer pre = sel != null ? customerById(sel.getCustomerId()) : null;
        hc.setValue(pre != null ? pre : customers.get(0));
        DatePicker from = new DatePicker(LocalDate.now().minusMonths(12).withDayOfMonth(1)), to = new DatePicker(LocalDate.now());
        dlg.getDialogPane().setContent(grid("Hospital", hc, "From", from, "To", to));
        if (!ok(dlg) || hc.getValue() == null) return;
        HospitalCustomer h = hc.getValue();
        LocalDate f = from.getValue(), t = to.getValue();
        bg("hosp-stmt", () -> {
            List<HospitalStatementLine> lines = reports.statement(h.getId(), f, t);
            HospitalCustomer fresh = custDAO.findById(h.getId()).orElse(h);
            Platform.runLater(() -> printer.statement(fresh, f, t, lines));
        });
    }

    @FXML private void handleDeductions() {
        Dialog<ButtonType> dlg = dialog("Tax withheld, penalties and write-offs", "For the tax-credit claim (certificates) and the loss report.", "Print");
        LocalDate now = LocalDate.now();
        DatePicker from = new DatePicker(now.getMonthValue() >= 7 ? LocalDate.of(now.getYear(), 7, 1) : LocalDate.of(now.getYear() - 1, 7, 1));
        DatePicker to = new DatePicker(now);
        dlg.getDialogPane().setContent(grid("From", from, "To", to));
        if (!ok(dlg)) return;
        LocalDate f = from.getValue(), t = to.getValue();
        bg("hosp-ded", () -> {
            List<HospitalAllocation> rows = rcptSvc.deductionsReport(f, t);
            Platform.runLater(() -> printer.deductions(f, t, rows));
        });
    }

    @FXML private void handleYearEnd() {
        bg("hosp-ye", () -> {
            List<HospitalInvoice> list = invDAO.findYearEndChaseList();
            int y = LocalDate.now().getMonthValue() > 6 ? LocalDate.now().getYear() + 1 : LocalDate.now().getYear();
            Platform.runLater(() -> {
                if (list.isEmpty()) { AlertUtil.info("Before 30 June", "No approved invoice is waiting for payment."); return; }
                printer.invoiceList("Approved but unpaid — chase before 30 June " + y, list);
            });
        });
    }

    @FXML private void handleDisputedList() {
        bg("hosp-disp", () -> {
            List<HospitalInvoice> list = invDAO.findByStatus("DISPUTED");
            Platform.runLater(() -> {
                if (list.isEmpty()) { AlertUtil.info("Disputed invoices", "No invoice is disputed."); return; }
                printer.invoiceList("Disputed hospital invoices", list);
            });
        });
    }

    // ══ Tables ═══════════════════════════════════════════════════════════════

    private void setupInvoiceTable() {
        colInvNum.setCellValueFactory(d   -> str(d.getValue().getInvoiceNumber()));
        colInvDate.setCellValueFactory(d  -> str(date(d.getValue().getInvoiceDate())));
        colInvRef.setCellValueFactory(d   -> str(d.getValue().getRefNumber()));
        colInvCust.setCellValueFactory(d  -> str(d.getValue().getCustomerName()));
        colInvStage.setCellValueFactory(d -> str(STAGE_LABELS.getOrDefault(d.getValue().getStage(), nz(d.getValue().getStage()))));
        colInvTotal.setCellValueFactory(d -> str(fmt(d.getValue().getTotalAmount())));
        colInvPaid.setCellValueFactory(d  -> str(fmt(d.getValue().getSettled())));
        colInvBalance.setCellValueFactory(d -> str(fmt(d.getValue().getBalance())));
        colInvAge.setCellValueFactory(d -> {
            HospitalInvoice i = d.getValue();
            if (i.getInvoiceDate() == null || "PAID".equals(i.getStatus()) || !counts(i)) return str("");
            long days = ChronoUnit.DAYS.between(i.getInvoiceDate(), LocalDate.now());
            boolean overdue = i.getDueDate() != null && i.getDueDate().isBefore(LocalDate.now());
            return str(days + " d" + (overdue ? " (late)" : ""));
        });
        colInvStatus.setCellValueFactory(d -> str(statusLabel(d.getValue().getStatus())));
        colInvStatus.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String s, boolean empty) {
                super.updateItem(s, empty);
                if (empty || s == null) { setText(null); Styles.set(this); return; }
                setText(s);
                String color = switch (s) {
                    case "Paid" -> "-ms-success"; case "Partly paid" -> "-ms-warning-hover"; case "Disputed" -> "-ms-danger-hover";
                    case "Cancelled" -> "-ms-danger"; default -> "-ms-primary";
                };
                Styles.set(this, "fw-bold", "fg-" + color.substring(4));
            }
        });
        colInvBalance.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                if (empty) { setText(null); Styles.set(this); return; }
                setText(v);
                Styles.set(this, !"0.00".equals(v) ? Styles.of("fg-danger", "fw-bold") : Styles.of("fg-success"));
            }
        });
        colInvActions.setCellFactory(col -> new TableCell<>() {
            private final Button btnPay    = sBtn("Receive",  "-ms-success");
            private final Button btnDet    = sBtn("Details",  "-ms-primary-hover");
            private final Button btnPrint  = sBtn("Print",    "-ms-primary");
            private final Button btnEdit   = sBtn("Edit",     "-ms-warning-hover");
            private final Button btnCancel = sBtn("Cancel",   "-ms-danger");
            private final HBox   box       = new HBox(4, btnPay, btnDet, btnEdit, btnPrint, btnCancel);
            {
                btnPay.setOnAction(e -> openReceiptFor(customerById(row().getCustomerId())));
                btnDet.setOnAction(e -> showDetails(row().getId()));
                btnPrint.setOnAction(e -> loadAndPrint(row().getId()));
                btnEdit.setTooltip(new Tooltip("Add medicines, change or remove lines (same invoice number)"));
                btnEdit.setOnAction(e -> openForEdit(row().getId()));
                btnCancel.setOnAction(e -> {
                    HospitalInvoice inv = row();
                    if (AlertUtil.confirm("Cancel Invoice", "Cancel invoice #" + inv.getInvoiceNumber() + "?"))
                        run("Cancel invoice", () -> invDAO.updateStatus(inv.getId(), "CANCELLED"), "Invoice cancelled.");
                });
            }
            private HospitalInvoice row() { return getTableView().getItems().get(getIndex()); }
            @Override protected void updateItem(Void v, boolean empty) {
                super.updateItem(v, empty);
                if (empty || getIndex() < 0 || getIndex() >= getTableView().getItems().size()) { setGraphic(null); return; }
                HospitalInvoice inv = row();
                boolean live = counts(inv);
                btnPay.setDisable(!live || "PAID".equals(inv.getStatus()));
                btnCancel.setDisable(!live || inv.getSettled().signum() > 0);
                btnEdit.setDisable("CANCELLED".equals(inv.getStatus()));
                setGraphic(box);
            }
        });
        invoiceTable.setRowFactory(tv -> {
            TableRow<HospitalInvoice> r = new TableRow<>();
            r.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !r.isEmpty()) showDetails(r.getItem().getId()); });
            return r;
        });
    }

    private void setupPaymentTable() {
        colPayNo.setCellValueFactory(d      -> str(d.getValue().getReceiptNo()));
        colPayDate.setCellValueFactory(d    -> str(date(d.getValue().getReceivedDate())));
        colPayCust.setCellValueFactory(d    -> str(d.getValue().getCustomerName()));
        colPayMode.setCellValueFactory(d    -> str(modeLabel(d.getValue().getMode())));
        colPayCheque.setCellValueFactory(d  -> str(d.getValue().getChequeNo()));
        colPayBank.setCellValueFactory(d    -> str(d.getValue().getBank()));
        colPayChqDate.setCellValueFactory(d -> str(date(d.getValue().getChequeDate())
            + (d.getValue().isPostDated(LocalDate.now()) && "RECEIVED".equals(d.getValue().getStatus()) ? "  post-dated" : "")));
        colPayAmt.setCellValueFactory(d     -> str(fmt(d.getValue().getAmount())));
        colPayOnAcc.setCellValueFactory(d   -> str(d.getValue().getOnAccount().signum() > 0 ? fmt(d.getValue().getOnAccount()) : ""));
        colPayStatus.setCellValueFactory(d  -> str(d.getValue().getStatus()));
        colPayRef.setCellValueFactory(d -> {
            HospitalReceipt r = d.getValue();
            String s = (r.getDepositDate() != null ? "dep. " + date(r.getDepositDate()) : "")
                + (r.getClearedDate() != null ? "  clr. " + date(r.getClearedDate()) : "")
                + (r.getReturnMemo() != null ? "  memo " + r.getReturnMemo() : "");
            return str(s.trim());
        });
        colPayStatus.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String s, boolean empty) {
                super.updateItem(s, empty);
                if (empty || s == null) { setText(null); Styles.set(this); return; }
                setText(s);
                String color = switch (s) {
                    case "CLEARED" -> "-ms-success"; case "BOUNCED" -> "-ms-danger"; case "CANCELLED" -> "-ms-text-muted";
                    case "DEPOSITED" -> "-ms-primary"; default -> "-ms-warning-hover";
                };
                Styles.set(this, "fw-bold", "fg-" + color.substring(4));
            }
        });
    }

    private void setupAgeingTable() {
        colAgHosp.setCellValueFactory(d -> str(d.getValue().getCustomerName()
            + (d.getValue().getLastBounceDate() != null && !d.getValue().getLastBounceDate().isBefore(LocalDate.now().minusMonths(6)) ? "  · bounced" : "")));
        colAgType.setCellValueFactory(d -> str(d.getValue().getHospitalType()));
        List<TableColumn<HospitalAgeingRow, String>> b = List.of(colAgB0, colAgB1, colAgB2, colAgB3, colAgB4);
        for (int i = 0; i < 5; i++) { int k = i; b.get(i).setCellValueFactory(d -> str(blankZero(d.getValue().getBucket(k)))); }
        colAgTotal.setCellValueFactory(d   -> str(fmt(d.getValue().getTotal())));
        colAgOverdue.setCellValueFactory(d -> str(blankZero(d.getValue().getOverdue())));
        colAgOnAcc.setCellValueFactory(d   -> str(blankZero(d.getValue().getOnAccount())));
        colAgPending.setCellValueFactory(d -> str(blankZero(d.getValue().getPendingCheques())));
    }

    private void loadCustomersAsync() {
        bg("hosp-inv-cust", () -> {
            List<HospitalCustomer> list = custDAO.findAll();
            Platform.runLater(() -> {
                customers = list;
                javafx.util.StringConverter<HospitalCustomer> conv = new javafx.util.StringConverter<>() {
                    public String toString(HospitalCustomer c) { return c == null ? "All hospitals" : c.getName(); }
                    public HospitalCustomer fromString(String s) { return null; }
                };
                List<HospitalCustomer> withAll = new ArrayList<>();
                withAll.add(null);
                withAll.addAll(list);
                customerFilter.setItems(FXCollections.observableArrayList(withAll));
                customerFilter.setPromptText("All hospitals");
                paymentCustFilter.setPromptText("All hospitals");
                customerFilter.setConverter(conv);
                customerFilter.setValue(null);
                paymentCustFilter.setItems(FXCollections.observableArrayList(withAll));
                paymentCustFilter.setConverter(conv);
                paymentCustFilter.setValue(null);
            });
        });
    }

    private void loadAndPrint(long invoiceId) {
        bg("hosp-inv-print", () -> {
            HospitalInvoice inv = invDAO.findById(invoiceId).orElse(null);
            if (inv == null) return;
            Platform.runLater(() -> {
                try { printSvc.printInvoice(inv); }
                catch (Exception e) { AlertUtil.error("Print Error", e.getMessage()); }
            });
        });
    }

    /** Opens a saved invoice on the invoice screen (in this window) to add, change or remove medicines. */
    private void openForEdit(long invoiceId) {
        var shell = com.medstore.util.Shell.of(invoiceTable);
        if (shell == null) { AlertUtil.warn("Edit invoice", "Open Hospital Invoices from the main window to edit."); return; }
        bg("hosp-inv-edit", () -> {
            HospitalInvoice inv = invDAO.findById(invoiceId).orElse(null);
            if (inv == null) return;
            Platform.runLater(() -> {
                HospitalBillingController.startEdit(inv);
                shell.open("hospital_billing.fxml", "Edit Invoice #" + inv.getInvoiceNumber());
            });
        });
    }

    // ══ Helpers ══════════════════════════════════════════════════════════════

    @FunctionalInterface private interface Job { void run() throws Exception; }

    private void bg(String name, Job job) {
        Thread t = new Thread(() -> {
            try { job.run(); }
            catch (Exception e) {
                log.error("{} failed", name, e);
                Platform.runLater(() -> AlertUtil.error("Error", e.getMessage()));
            }
        }, name);
        t.setDaemon(true);
        t.start();
    }

    /** Runs a change in the background, then reloads everything and shows {@code done}. */
    private void run(String what, Job job, String done) {
        bg(what, () -> {
            job.run();
            Platform.runLater(() -> { reloadAll(); if (done != null) AlertUtil.info(what, done); });
        });
    }

    /** Runs a change from the details window, then reopens it with fresh data. */
    private void runThen(Job job, Stage details, long invoiceId) {
        bg("hosp-detail-change", () -> {
            job.run();
            Platform.runLater(() -> { details.close(); reloadAll(); showDetails(invoiceId); });
        });
    }

    private HospitalCustomer customerById(long id) {
        return customers.stream().filter(c -> c.getId() == id).findFirst().orElse(null);
    }

    private static Dialog<ButtonType> dialog(String title, String header, String okText) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(title);
        d.setHeaderText(header);
        d.getDialogPane().getButtonTypes().addAll(new ButtonType(okText, ButtonBar.ButtonData.OK_DONE), ButtonType.CANCEL);
        return d;
    }

    private static boolean ok(Dialog<ButtonType> d) {
        return d.showAndWait().map(b -> b.getButtonData() == ButtonBar.ButtonData.OK_DONE).orElse(false);
    }

    /** Label / field pairs, two pairs per row. */
    private static GridPane grid(Object... labelsAndFields) {
        GridPane g = new GridPane();
        g.setHgap(10); g.setVgap(8); g.setPadding(new Insets(10));
        for (int i = 0; i < labelsAndFields.length; i += 2) {
            int pair = i / 2;
            Label l = new Label((String) labelsAndFields[i]);
            l.setMinWidth(Region.USE_PREF_SIZE);   // never truncate a field label
            g.add(l, (pair % 2) * 2, pair / 2);
            g.add((Node) labelsAndFields[i + 1], (pair % 2) * 2 + 1, pair / 2);
        }
        return g;
    }

    private static LocalDate askDate(String title, String text, LocalDate def) {
        Dialog<ButtonType> d = dialog(title, text, "Save");
        DatePicker dp = new DatePicker(def);
        d.getDialogPane().setContent(grid("Date", dp));
        return ok(d) ? dp.getValue() : null;
    }

    private static Label section(String s) {
        Label l = new Label(s);
        Styles.set(l, "fw-bold", "fg-text", "pad-6-0-0-0");
        return l;
    }

    private static TableColumn<HospitalAllocation, String> col(String t, java.util.function.Function<HospitalAllocation, String> f, double w) {
        TableColumn<HospitalAllocation, String> c = new TableColumn<>(t);
        c.setCellValueFactory(d -> str(f.apply(d.getValue())));
        c.setPrefWidth(w);
        return c;
    }

    private static TableColumn<HospitalInvoiceEvent, String> colE(String t, java.util.function.Function<HospitalInvoiceEvent, String> f, double w) {
        TableColumn<HospitalInvoiceEvent, String> c = new TableColumn<>(t);
        c.setCellValueFactory(d -> str(f.apply(d.getValue())));
        c.setPrefWidth(w);
        return c;
    }

    private static String eventLabel(HospitalInvoiceEvent e) {
        return switch (nz(e.getKind())) {
            case "STAGE" -> (e.getFromValue() == null ? "" : STAGE_LABELS.getOrDefault(e.getFromValue(), e.getFromValue()) + " → ")
                + STAGE_LABELS.getOrDefault(e.getToValue(), statusLabel(e.getToValue()));
            case "FOLLOW_UP" -> "Follow-up";
            case "DISPUTE" -> "Disputed amount " + nz(e.getFromValue()) + " → " + nz(e.getToValue());
            case "WRITE_OFF" -> "Written off Rs. " + nz(e.getToValue());
            case "DOCUMENT" -> "Documents";
            default -> nz(e.getKind());
        };
    }

    private static String statusLabel(String s) {
        if (s == null) return "";
        return switch (s) {
            case "PARTIAL" -> "Partly paid"; case "PAID" -> "Paid"; case "DISPUTED" -> "Disputed";
            case "CANCELLED" -> "Cancelled"; case "DRAFT" -> "Draft"; case "ISSUED" -> "Delivered";
            default -> STAGE_LABELS.getOrDefault(s, s);
        };
    }

    private static String modeLabel(String m) {
        if (m == null) return "";
        return switch (m) { case "BANK_TRANSFER" -> "Transfer"; case "PAY_ORDER" -> "Pay order"; case "CHEQUE" -> "Cheque"; case "CASH" -> "Cash"; default -> m; };
    }

    private static String label(HospitalReceipt r) {
        return modeLabel(r.getMode()) + (r.getChequeNo() != null ? " " + r.getChequeNo() : "") + " Rs. " + fmt(r.getAmount());
    }

    private static SimpleStringProperty str(String s) { return new SimpleStringProperty(s == null ? "" : s); }
    private static String date(LocalDate d) { return d == null ? "" : d.format(FMT); }
    private static String nz(String s) { return s == null ? "" : s; }
    private static String dash(String s) { return s == null || s.isBlank() ? "—" : s; }
    private static String blankZero(BigDecimal v) { return v == null || v.signum() == 0 ? "" : fmt(v); }
    private static String plain(BigDecimal v) { return v == null ? "" : v.stripTrailingZeros().toPlainString(); }

    static BigDecimal parse(String s) {
        if (s == null || s.isBlank()) return BigDecimal.ZERO;
        try { return new BigDecimal(s.trim().replace(",", "")); } catch (Exception e) { return BigDecimal.ZERO; }
    }

    private static Button sBtn(String text, String color) {
        Button b = new Button(text);
        b.getStyleClass().addAll("btn-row", "tone" + color.replace("-ms", ""));
        return b;
    }

    private static String fmt(BigDecimal v) { return v != null ? String.format("%,.2f", v) : "0.00"; }
}
