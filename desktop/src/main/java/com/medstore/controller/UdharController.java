package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.dao.BillDAO;
import com.medstore.dao.CustomerDAO;
import com.medstore.dao.UdharPaymentDAO;
import com.medstore.model.Bill;
import com.medstore.model.Customer;
import com.medstore.model.UdharPayment;
import com.medstore.service.UdharReminderService;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public class UdharController {

    private static final Logger log = LoggerFactory.getLogger(UdharController.class);
    private static final DateTimeFormatter DATE_FMT     = DateTimeFormatter.ofPattern("dd-MMM-yyyy");
    private static final DateTimeFormatter DATETIME_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy  hh:mm a");

    // ── Customer list ─────────────────────────────────────────────────────────
    @FXML private TextField                        customerSearchField;
    @FXML private TableView<Customer>              customerTable;
    @FXML private TableColumn<Customer, String>    colCustCode;
    @FXML private TableColumn<Customer, String>    colCustName;
    @FXML private TableColumn<Customer, String>    colCustPhone;
    @FXML private TableColumn<Customer, String>    colCustBalance;
    @FXML private TableColumn<Customer, String>    colCustLimit;

    @FXML private Button filterAllBtn;
    @FXML private Button filterOutstandBtn;
    @FXML private Button filterClearedBtn;

    // ── Customer detail card ──────────────────────────────────────────────────
    @FXML private VBox   customerDetailBox;
    @FXML private VBox   noSelectionBox;
    @FXML private VBox   detailPanelBox;
    @FXML private Label  detailName;
    @FXML private Label  detailCode;
    @FXML private Label  detailPhone;
    @FXML private Label  detailBalance;
    @FXML private Label  detailLimit;
    @FXML private Label  detailAddress;

    // ── Collect payment ───────────────────────────────────────────────────────
    @FXML private TextField        paymentAmountField;
    @FXML private ComboBox<String> paymentModeCombo;
    @FXML private TextField        paymentNotesField;

    // ── Tab buttons ───────────────────────────────────────────────────────────
    @FXML private Button tabBillsBtn;
    @FXML private Button tabPaymentsBtn;

    // ── Credit Bills table ────────────────────────────────────────────────────
    @FXML private TableView<Bill>             billsTable;
    @FXML private TableColumn<Bill, String>   colBillNo;
    @FXML private TableColumn<Bill, String>   colBillDate;
    @FXML private TableColumn<Bill, String>   colBillTotal;
    @FXML private TableColumn<Bill, String>   colBillPaid;
    @FXML private TableColumn<Bill, String>   colBillDue;
    @FXML private TableColumn<Bill, String>   colBillStatus;

    // ── Payment History table ─────────────────────────────────────────────────
    @FXML private TableView<UdharPayment>             paymentsTable;
    @FXML private TableColumn<UdharPayment, String>   colPayDate;
    @FXML private TableColumn<UdharPayment, String>   colPayAmount;
    @FXML private TableColumn<UdharPayment, String>   colPayMode;
    @FXML private TableColumn<UdharPayment, String>   colPayBy;
    @FXML private TableColumn<UdharPayment, String>   colPayNotes;

    // ── Summary ───────────────────────────────────────────────────────────────
    @FXML private Label totalOutstandingLabel;
    @FXML private Label summaryTotalLabel;
    @FXML private Label summaryDueCountLabel;
    @FXML private Label summaryHighestLabel;
    @FXML private Label summaryHighestNameLabel;
    @FXML private Label summaryClearedLabel;

    // ── State ─────────────────────────────────────────────────────────────────
    private final ObservableList<Customer>     allCustomers      = FXCollections.observableArrayList();
    private final FilteredList<Customer>       filteredCustomers = new FilteredList<>(allCustomers, c -> true);
    private       Customer                     selectedCustomer;

    private final CustomerDAO         customerDAO      = new CustomerDAO();
    private final BillDAO             billDAO          = new BillDAO();
    private final UdharPaymentDAO     udharPaymentDAO  = new UdharPaymentDAO();
    private final UdharReminderService reminderService = new UdharReminderService();

    // ── Initialize ────────────────────────────────────────────────────────────

    @FXML
    public void initialize() {
        setupCustomerTable();
        setupBillsTable();
        setupPaymentsTable();
        setupPaymentCombo();
        setupCustomerSearch();
        loadCustomers();

        customerTable.getSelectionModel().selectedItemProperty().addListener(
            (obs, old, cust) -> { if (cust != null) showCustomerDetail(cust); });

        // Auto-prompt at start of month if reminders not yet sent
        checkAutoReminder();
    }

    private void checkAutoReminder() {
        new Thread(() -> {
            try {
                if (reminderService.shouldSendReminder()) {
                    List<Customer> due = reminderService.getOutstandingCustomers();
                    if (!due.isEmpty()) {
                        Platform.runLater(() -> {
                            String month = LocalDate.now().getMonth().name().charAt(0)
                                + LocalDate.now().getMonth().name().substring(1).toLowerCase()
                                + " " + LocalDate.now().getYear();
                            boolean send = AlertUtil.confirm(
                                "Monthly Udhar Reminders — " + month,
                                due.size() + " customer(s) have outstanding dues.\n"
                                + "Do you want to send WhatsApp payment reminders now?");
                            if (send) openReminderDialog(due);
                        });
                    }
                }
            } catch (Exception e) {
                log.warn("Auto-reminder check failed: {}", e.getMessage());
            }
        }, "auto-reminder-check").start();
    }

    private void setupCustomerTable() {
        colCustCode.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getCustomerCode()));
        colCustName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getName()));
        colCustPhone.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getPhone() != null ? c.getValue().getPhone() : ""));
        colCustBalance.setCellValueFactory(c -> new SimpleStringProperty(
            "Rs. " + fmt(c.getValue().getCurrentBalance())));
        colCustLimit.setCellValueFactory(c -> new SimpleStringProperty(
            "Rs. " + fmt(c.getValue().getCreditLimit())));

        customerTable.setRowFactory(tv -> new TableRow<>() {
            @Override protected void updateItem(Customer c, boolean empty) {
                super.updateItem(c, empty);
                if (empty || c == null) Styles.set(this);
                else if (c.getCurrentBalance() != null
                        && c.getCurrentBalance().compareTo(BigDecimal.ZERO) > 0)
                    Styles.set(this, "bg-danger-soft");
                else
                    Styles.set(this, "bg-success-soft");
            }
        });

        customerTable.setItems(filteredCustomers);
    }

    private void setupBillsTable() {
        colBillNo.setCellValueFactory(c    -> new SimpleStringProperty(c.getValue().getInvoiceNumber()));
        colBillDate.setCellValueFactory(c  -> new SimpleStringProperty(
            c.getValue().getBillDate() != null ? c.getValue().getBillDate().format(DATE_FMT) : ""));
        colBillTotal.setCellValueFactory(c -> new SimpleStringProperty(
            "Rs. " + fmt(c.getValue().getTotalAmount())));
        colBillPaid.setCellValueFactory(c  -> new SimpleStringProperty(
            "Rs. " + fmt(c.getValue().getAmountPaid())));
        colBillDue.setCellValueFactory(c   -> {
            BigDecimal total = nvl(c.getValue().getTotalAmount());
            BigDecimal paid  = nvl(c.getValue().getAmountPaid());
            return new SimpleStringProperty("Rs. " + fmt(total.subtract(paid).max(BigDecimal.ZERO)));
        });
        colBillStatus.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getStatus()));
    }

    private void setupPaymentsTable() {
        colPayDate.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getReceivedAt() != null
                ? p.getValue().getReceivedAt().format(DATETIME_FMT) : ""));
        colPayAmount.setCellValueFactory(p -> new SimpleStringProperty(
            "Rs. " + fmt(p.getValue().getAmount())));
        colPayMode.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getPaymentMode() != null ? p.getValue().getPaymentMode() : ""));
        colPayBy.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getReceivedBy() != null ? p.getValue().getReceivedBy() : ""));
        colPayNotes.setCellValueFactory(p -> new SimpleStringProperty(
            p.getValue().getNotes() != null ? p.getValue().getNotes() : ""));

        // Highlight each row green
        paymentsTable.setRowFactory(tv -> new TableRow<>() {
            @Override protected void updateItem(UdharPayment p, boolean empty) {
                super.updateItem(p, empty);
                Styles.set(this, empty || p == null ? Styles.of() : Styles.of("bg-success-soft"));
            }
        });
    }

    private void setupPaymentCombo() {
        paymentModeCombo.setItems(FXCollections.observableArrayList("CASH", "CARD", "UPI", "CHEQUE"));
        paymentModeCombo.setValue("CASH");
    }

    private void setupCustomerSearch() {
        customerSearchField.textProperty().addListener((obs, old, val) -> {
            String lower = val == null ? "" : val.toLowerCase();
            filteredCustomers.setPredicate(c ->
                lower.isBlank()
                || c.getName().toLowerCase().contains(lower)
                || (c.getPhone() != null && c.getPhone().contains(lower))
                || (c.getCustomerCode() != null && c.getCustomerCode().toLowerCase().contains(lower))
            );
        });
    }

    private void loadCustomers() {
        new Thread(() -> {
            try {
                List<Customer> list = customerDAO.findAll();

                BigDecimal totalOut = BigDecimal.ZERO;
                BigDecimal highest  = BigDecimal.ZERO;
                String highestName  = "";
                long dueCount       = 0;
                long clearedCount   = 0;

                for (Customer c : list) {
                    BigDecimal bal = c.getCurrentBalance() != null ? c.getCurrentBalance() : BigDecimal.ZERO;
                    if (bal.compareTo(BigDecimal.ZERO) > 0) {
                        totalOut = totalOut.add(bal);
                        dueCount++;
                        if (bal.compareTo(highest) > 0) {
                            highest     = bal;
                            highestName = c.getName();
                        }
                    } else {
                        clearedCount++;
                    }
                }

                final BigDecimal fTotal    = totalOut;
                final BigDecimal fHighest  = highest;
                final String     fHName    = highestName;
                final long       fDue      = dueCount;
                final long       fCleared  = clearedCount;

                Platform.runLater(() -> {
                    allCustomers.setAll(list);
                    totalOutstandingLabel.setText("Total Outstanding: Rs. " +
                        fTotal.setScale(2, RoundingMode.HALF_UP).toPlainString());
                    summaryTotalLabel.setText("Rs. " + fTotal.setScale(2, RoundingMode.HALF_UP).toPlainString());
                    summaryDueCountLabel.setText(String.valueOf(fDue));
                    summaryHighestLabel.setText("Rs. " + fHighest.setScale(2, RoundingMode.HALF_UP).toPlainString());
                    summaryHighestNameLabel.setText(fHName);
                    summaryClearedLabel.setText(String.valueOf(fCleared));
                });
            } catch (Exception ex) { log.error("Failed to load customers", ex); }
        }, "load-customers").start();
    }

    // ── Filter buttons ────────────────────────────────────────────────────────

    @FXML private void filterAll() {
        filteredCustomers.setPredicate(c -> true);
        setActiveFilter(filterAllBtn);
    }

    @FXML private void filterOutstanding() {
        filteredCustomers.setPredicate(c ->
            c.getCurrentBalance() != null && c.getCurrentBalance().compareTo(BigDecimal.ZERO) > 0);
        setActiveFilter(filterOutstandBtn);
    }

    @FXML private void filterCleared() {
        filteredCustomers.setPredicate(c ->
            c.getCurrentBalance() == null || c.getCurrentBalance().compareTo(BigDecimal.ZERO) <= 0);
        setActiveFilter(filterClearedBtn);
    }

    private void setActiveFilter(Button active) {
        for (Button b : new Button[]{filterAllBtn, filterOutstandBtn, filterClearedBtn})
            b.getStyleClass().remove("step-active");
        active.getStyleClass().add("step-active");
    }

    // ── Tab switching ─────────────────────────────────────────────────────────

    @FXML private void showBillsTab() {
        billsTable.setManaged(true);   billsTable.setVisible(true);
        paymentsTable.setManaged(false); paymentsTable.setVisible(false);
        tabBillsBtn.getStyleClass().add("step-active");
        tabPaymentsBtn.getStyleClass().remove("step-active");
    }

    @FXML private void showPaymentsTab() {
        billsTable.setManaged(false);  billsTable.setVisible(false);
        paymentsTable.setManaged(true);  paymentsTable.setVisible(true);
        tabPaymentsBtn.getStyleClass().add("step-active");
        tabBillsBtn.getStyleClass().remove("step-active");
        // Reload history when switching to this tab
        if (selectedCustomer != null) loadPaymentHistory(selectedCustomer.getId());
    }

    // ── Customer detail ───────────────────────────────────────────────────────

    private void showCustomerDetail(Customer c) {
        selectedCustomer = c;

        detailName.setText(c.getName());
        detailCode.setText(c.getCustomerCode());
        detailPhone.setText(c.getPhone() != null && !c.getPhone().isBlank() ? "Tel. " + c.getPhone() : "");
        detailAddress.setText(c.getAddress() != null && !c.getAddress().isBlank() ? c.getAddress() : "—");

        BigDecimal balance = nvl(c.getCurrentBalance());
        detailBalance.setText("Rs. " + fmt(balance));
        Styles.set(detailBalance, "fs-20", "fw-bold", balance.compareTo(BigDecimal.ZERO) > 0 ? "fg-danger" : "fg-success");
        detailLimit.setText("Rs. " + fmt(c.getCreditLimit()));

        customerDetailBox.setManaged(true);  customerDetailBox.setVisible(true);
        noSelectionBox.setManaged(false);    noSelectionBox.setVisible(false);
        detailPanelBox.setManaged(true);     detailPanelBox.setVisible(true);

        paymentAmountField.clear();
        paymentAmountField.setPromptText("Rs. " + fmt(balance));

        // Always land on Bills tab when switching customers
        showBillsTab();
        loadCustomerBills(c.getId());
    }

    private void loadCustomerBills(long customerId) {
        new Thread(() -> {
            try {
                List<Bill> bills = billDAO.findByCustomerId(customerId);
                Platform.runLater(() ->
                    billsTable.setItems(FXCollections.observableArrayList(bills)));
            } catch (Exception ex) { log.error("Failed to load bills", ex); }
        }, "load-bills").start();
    }

    private void loadPaymentHistory(long customerId) {
        new Thread(() -> {
            try {
                List<UdharPayment> payments = udharPaymentDAO.findByCustomer(customerId);
                Platform.runLater(() ->
                    paymentsTable.setItems(FXCollections.observableArrayList(payments)));
            } catch (Exception ex) { log.error("Failed to load payment history", ex); }
        }, "load-pay-hist").start();
    }

    // ── Receive Payment ───────────────────────────────────────────────────────

    @FXML
    private void handleReceivePayment() {
        if (selectedCustomer == null) { AlertUtil.warn("No Customer", "Select a customer first."); return; }

        BigDecimal amount;
        try {
            amount = new BigDecimal(paymentAmountField.getText().trim());
            if (amount.compareTo(BigDecimal.ZERO) <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Invalid Amount", "Enter a valid positive amount.");
            paymentAmountField.requestFocus(); return;
        }

        BigDecimal balance = nvl(selectedCustomer.getCurrentBalance());
        if (amount.compareTo(balance) > 0 && !AlertUtil.confirm("Overpayment",
                "Payment Rs." + fmt(amount) + " exceeds balance Rs." + fmt(balance) + ". Continue?"))
            return;

        String mode  = paymentModeCombo.getValue();
        String notes = paymentNotesField.getText().trim();
        String user  = SessionManager.getCurrentUser() != null
            ? SessionManager.getCurrentUser().getFullName() : "Admin";
        long custId  = selectedCustomer.getId();
        String custName = selectedCustomer.getName();

        new Thread(() -> {
            try {
                // 1. Deduct from customer balance
                customerDAO.receivePayment(custId, amount);

                // 2. Record the payment receipt
                UdharPayment record = new UdharPayment();
                record.setCustomerId(custId);
                record.setCustomerName(custName);
                record.setAmount(amount);
                record.setPaymentMode(mode);
                record.setNotes(notes.isEmpty() ? null : notes);
                record.setReceivedBy(user);
                udharPaymentDAO.insert(record);

                Platform.runLater(() -> {
                    AlertUtil.info("Payment Received",
                        "Rs. " + fmt(amount) + " received from " + custName
                        + "\nMode: " + mode
                        + "\nNew Balance: Rs. " + fmt(balance.subtract(amount).max(BigDecimal.ZERO)));
                    paymentAmountField.clear();
                    paymentNotesField.clear();
                    loadCustomers();
                    new Thread(() -> {
                        try {
                            customerDAO.findById(custId).ifPresent(updated ->
                                Platform.runLater(() -> {
                                    showCustomerDetail(updated);
                                    // Jump to payment history tab so they can see the record
                                    showPaymentsTab();
                                }));
                        } catch (Exception ex) { log.error("Refresh failed", ex); }
                    }, "refresh-after-pay").start();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> AlertUtil.error("Error", ex.getMessage()));
                log.error("Receive payment failed", ex);
            }
        }, "receive-payment").start();
    }

    // ── Add / Edit Customer ───────────────────────────────────────────────────

    @FXML private void handleAddCustomer()  { openCustomerDialog(null); }

    @FXML
    private void handleEditCustomer() {
        Customer sel = customerTable.getSelectionModel().getSelectedItem();
        if (sel == null) { AlertUtil.warn("No Selection", "Select a customer to edit."); return; }
        openCustomerDialog(sel);
    }

    private void openCustomerDialog(Customer existing) {
        boolean isNew = existing == null;
        Dialog<Customer> dlg = new Dialog<>();
        dlg.setTitle(isNew ? "Add Credit Customer" : "Edit Customer");
        dlg.setHeaderText(isNew ? "Register new Udhar customer" : "Edit: " + existing.getName());

        TextField nameF    = new TextField(isNew ? "" : existing.getName());
        TextField phoneF   = new TextField(isNew ? "" : nvlS(existing.getPhone()));
        TextField emailF   = new TextField(isNew ? "" : nvlS(existing.getEmail()));
        TextField addressF = new TextField(isNew ? "" : nvlS(existing.getAddress()));
        TextField limitF   = new TextField(isNew ? "" :
            (existing.getCreditLimit() != null ? existing.getCreditLimit().toPlainString() : ""));
        TextField notesF   = new TextField(isNew ? "" : nvlS(existing.getNotes()));
        if (!com.medstore.util.SessionManager.canChange(com.medstore.model.Permission.UDHAR_LIMIT)) {
            limitF.setDisable(true);   // only the Branch Head (or an Administrator with the PIN) sets credit limits
            limitF.setTooltip(new Tooltip("Your role may not set credit limits"));
        }

        nameF.setPromptText("Full name *");
        phoneF.setPromptText("Phone number");
        emailF.setPromptText("Email (optional)");
        addressF.setPromptText("Address (optional)");
        limitF.setPromptText("0.00");
        notesF.setPromptText("Notes (optional)");

        GridPane grid = new GridPane();
        grid.setHgap(10); grid.setVgap(8);
        grid.add(new Label("Name:"),         0, 0); grid.add(nameF,    1, 0);
        grid.add(new Label("Phone:"),        0, 1); grid.add(phoneF,   1, 1);
        grid.add(new Label("Email:"),        0, 2); grid.add(emailF,   1, 2);
        grid.add(new Label("Address:"),      0, 3); grid.add(addressF, 1, 3);
        grid.add(new Label("Credit Limit:"), 0, 4); grid.add(limitF,   1, 4);
        grid.add(new Label("Notes:"),        0, 5); grid.add(notesF,   1, 5);
        dlg.getDialogPane().setContent(grid);
        dlg.getDialogPane().setPrefWidth(400);
        dlg.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);

        dlg.setResultConverter(bt -> {
            if (bt != ButtonType.OK) return null;
            if (nameF.getText().isBlank()) { AlertUtil.warn("Required", "Name is required."); return null; }
            Customer c = isNew ? new Customer() : existing;
            c.setName(nameF.getText().trim());
            c.setPhone(phoneF.getText().trim());
            c.setEmail(emailF.getText().trim());
            c.setAddress(addressF.getText().trim());
            c.setNotes(notesF.getText().trim());
            try {
                c.setCreditLimit(limitF.getText().isBlank()
                    ? BigDecimal.ZERO : new BigDecimal(limitF.getText().trim()));
            } catch (NumberFormatException e) { c.setCreditLimit(BigDecimal.ZERO); }
            c.setActive(true);
            return c;
        });

        dlg.showAndWait().ifPresent(c -> {
            new Thread(() -> {
                try {
                    if (isNew) customerDAO.insert(c);
                    else       customerDAO.update(c);
                    Platform.runLater(() -> { loadCustomers(); if (!isNew) showCustomerDetail(c); });
                } catch (Exception ex) {
                    Platform.runLater(() -> AlertUtil.error("Error", ex.getMessage()));
                }
            }, "save-customer").start();
        });
    }

    @FXML
    private void handleViewBills() {
        Customer sel = customerTable.getSelectionModel().getSelectedItem();
        if (sel == null) { AlertUtil.warn("No Selection", "Select a customer first."); return; }
        showCustomerDetail(sel);
    }

    // ── WhatsApp Monthly Reminders ────────────────────────────────────────────

    @FXML
    private void handleSendReminders() {
        new Thread(() -> {
            try {
                List<Customer> due = reminderService.getOutstandingCustomers();
                Platform.runLater(() -> {
                    if (due.isEmpty()) {
                        AlertUtil.info("No Outstanding Dues", "All customers have cleared their balances.");
                        return;
                    }
                    openReminderDialog(due);
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Error", e.getMessage()));
                log.error("Failed to load outstanding customers", e);
            }
        }, "load-reminder-list").start();
    }

    private void openReminderDialog(List<Customer> customers) {
        String storeName  = AppConfig.get("store_name",  "Darshan Medical Store");
        String storePhone = AppConfig.get("store_phone", "");

        long withPhone    = reminderService.countWithPhone(customers);
        long noPhone      = customers.size() - withPhone;

        Dialog<Void> dlg = new Dialog<>();
        dlg.setTitle("Send Monthly WhatsApp Reminders");
        dlg.setHeaderText(null);
        dlg.getDialogPane().setPrefWidth(620);
        dlg.getDialogPane().setPrefHeight(500);

        // ── Summary bar ──
        Label summary = new Label(
            "" + customers.size() + " customers with dues   |   "
            + "" + withPhone + " have WhatsApp numbers   |   "
            + "" + noPhone + " no number");
        Styles.set(summary, "fs-12", "fw-bold", "fg-text", "bg-primary-soft", "pad-8-12-8-12", "bgr-6");

        // ── Customer rows ──
        VBox rows = new VBox(6);
        rows.setPadding(new Insets(6));

        Label sentCountLabel = new Label("Sent: 0 / " + withPhone);
        Styles.set(sentCountLabel, "fs-12", "fg-success", "fw-bold");

        AtomicInteger sentCount = new AtomicInteger(0);

        for (Customer c : customers) {
            HBox row = new HBox(10);
            Styles.set(row, "bg-surface", "pad-8-10-8-10", "bgr-6", "bd-border", "bdr-6");
            row.setAlignment(javafx.geometry.Pos.CENTER_LEFT);

            Label name    = new Label(c.getName());
            Styles.set(name, "fw-bold", "minw-160");
            Label phone   = new Label(c.getPhone() != null && !c.getPhone().isBlank()
                ? "" + c.getPhone() : "No number");
            Styles.set(phone, "fg-text-muted", "minw-130");
            Label balance = new Label("Rs. " + fmt(c.getCurrentBalance()));
            Styles.set(balance, "fg-danger", "fw-bold", "minw-100");

            HBox spacer = new HBox(); HBox.setHgrow(spacer, Priority.ALWAYS);

            Button sendBtn = new Button("Send WhatsApp");
            sendBtn.getStyleClass().add("btn-whatsapp");
            sendBtn.setDisable(c.getPhone() == null || c.getPhone().isBlank());

            sendBtn.setOnAction(e -> {
                boolean ok = reminderService.openWhatsApp(c, storeName, storePhone);
                if (ok) {
                    sendBtn.setText("Sent");
                    sendBtn.getStyleClass().setAll("button", "btn-success");
                    sendBtn.setDisable(true);
                    sentCountLabel.setText("Sent: " + sentCount.incrementAndGet() + " / " + withPhone);
                } else {
                    AlertUtil.warn("Cannot Open WhatsApp",
                        "Could not open WhatsApp for " + c.getName()
                        + ".\nMake sure a browser is available.");
                }
            });

            row.getChildren().addAll(name, phone, balance, spacer, sendBtn);
            rows.getChildren().add(row);
        }

        ScrollPane scroll = new ScrollPane(rows);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("scroll-clear");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        // ── Send All button ──
        Button sendAllBtn = new Button("  Send to All (" + withPhone + " customers)");
        sendAllBtn.getStyleClass().addAll("btn-whatsapp", "btn-whatsapp-lg");
        sendAllBtn.setDisable(withPhone == 0);
        sendAllBtn.setOnAction(e -> {
            sendAllBtn.setDisable(true);
            sendAllBtn.setText("Opening WhatsApp...");
            new Thread(() -> {
                for (Customer c : customers) {
                    if (c.getPhone() == null || c.getPhone().isBlank()) continue;
                    reminderService.openWhatsApp(c, storeName, storePhone);
                    try { Thread.sleep(600); } catch (InterruptedException ignored) {}
                }
                reminderService.markReminderSent();
                Platform.runLater(() -> {
                    sendAllBtn.setText("All Opened");
                    sentCountLabel.setText("Sent: " + withPhone + " / " + withPhone);
                    AlertUtil.info("Reminders Sent",
                        "WhatsApp opened for " + withPhone + " customer(s).\n"
                        + "Reminders will not auto-prompt again this month.");
                });
            }, "send-all-reminders").start();
        });

        VBox content = new VBox(10, summary, sentCountLabel, scroll, sendAllBtn);
        content.setPadding(new Insets(12));
        VBox.setVgrow(scroll, Priority.ALWAYS);

        dlg.getDialogPane().setContent(content);
        dlg.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        dlg.setOnHidden(e -> {
            // If at least one was sent, mark this month done
            if (sentCount.get() > 0) reminderService.markReminderSent();
        });

        dlg.showAndWait();
    }

    @FXML
    private void handleRefresh() {
        loadCustomers();
        if (selectedCustomer != null) {
            new Thread(() -> {
                try {
                    customerDAO.findById(selectedCustomer.getId()).ifPresent(updated ->
                        Platform.runLater(() -> showCustomerDetail(updated)));
                } catch (Exception ex) { log.error("Refresh failed", ex); }
            }, "refresh-detail").start();
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String fmt(BigDecimal v) {
        return v == null ? "0.00" : v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private BigDecimal nvl(BigDecimal v) { return v != null ? v : BigDecimal.ZERO; }
    private String     nvlS(String s)    { return s != null ? s : ""; }
}
