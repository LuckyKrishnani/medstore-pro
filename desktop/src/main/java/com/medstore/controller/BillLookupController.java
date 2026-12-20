package com.medstore.controller;

import com.medstore.dao.BillDAO;
import com.medstore.model.Bill;
import com.medstore.model.BillItem;
import com.medstore.service.BillingService;
import com.medstore.util.AlertUtil;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class BillLookupController {

    private static final Logger log = LoggerFactory.getLogger(BillLookupController.class);
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy  HH:mm");

    // ── Search bar ──────────────────────────────────────────────────────────────
    @FXML private TextField   searchField;
    @FXML private RadioButton radioInvoice;
    @FXML private RadioButton radioPhone;
    @FXML private RadioButton radioName;
    @FXML private Label       statusLabel;

    // ── Bills table ─────────────────────────────────────────────────────────────
    @FXML private TableView<Bill>           billTable;
    @FXML private TableColumn<Bill, String> colInvoice;
    @FXML private TableColumn<Bill, String> colDate;
    @FXML private TableColumn<Bill, String> colCustomer;
    @FXML private TableColumn<Bill, String> colItems;
    @FXML private TableColumn<Bill, String> colTotal;
    @FXML private TableColumn<Bill, String> colPayment;
    @FXML private TableColumn<Bill, String> colStatus;

    // ── Detail labels ────────────────────────────────────────────────────────────
    @FXML private Label dInvoice;
    @FXML private Label dDate;
    @FXML private Label dCustomer;
    @FXML private Label dPayment;
    @FXML private Label dSubtotal;
    @FXML private Label dDiscount;
    @FXML private Label dTotal;
    @FXML private Label dPaid;
    @FXML private Label dChange;

    // ── Items table ──────────────────────────────────────────────────────────────
    @FXML private TableView<BillItem>           itemTable;
    @FXML private TableColumn<BillItem, String> iColMed;
    @FXML private TableColumn<BillItem, String> iColQty;
    @FXML private TableColumn<BillItem, String> iColRate;
    @FXML private TableColumn<BillItem, String> iColDisc;
    @FXML private TableColumn<BillItem, String> iColTotal;

    private final ObservableList<Bill>     bills = FXCollections.observableArrayList();
    private final ObservableList<BillItem> items = FXCollections.observableArrayList();
    private final BillDAO billDAO = new BillDAO();
    private       Bill    selectedBill;

    @FXML
    public void initialize() {
        setupBillTable();
        setupItemTable();
        searchField.setOnAction(e -> handleSearch());
        // Kept open between visits: back from Edit Bill the list shows the new status
        com.medstore.util.ScreenRefresh.whenShownAgain(billTable, () -> { if (!searchField.getText().isBlank()) handleSearch(); });

        // Barcode scanner support: if the typed text is all digits, auto-select
        // Invoice No radio so scanning a bill barcode goes straight to that bill.
        // (Phone stays chosen once picked: phone numbers are digits too.)
        searchField.textProperty().addListener((obs, oldVal, newVal) -> {
            if (newVal != null && newVal.matches("\\d+") && radioName.isSelected()) {
                radioInvoice.setSelected(true);
            }
        });

        // Search as you type (no need to press Search): waits a moment after the last key
        javafx.animation.PauseTransition typing = new javafx.animation.PauseTransition(javafx.util.Duration.millis(300));
        typing.setOnFinished(e -> {
            String q = searchField.getText() == null ? "" : searchField.getText().trim();
            if (q.length() >= 2) handleSearch();
            else if (q.isEmpty()) { searchSeq.incrementAndGet(); bills.clear(); items.clear(); clearDetail(); statusLabel.setText(""); }
        });
        searchField.textProperty().addListener((o, a, b) -> typing.playFromStart());
        for (RadioButton r : new RadioButton[] { radioInvoice, radioPhone, radioName }) {
            r.selectedProperty().addListener((o, was, on) -> { if (on) typing.playFromStart(); });
        }
    }

    private final java.util.concurrent.atomic.AtomicLong searchSeq = new java.util.concurrent.atomic.AtomicLong();

    /** Names that start with the typed text first, the rest after (each group keeps its order). */
    static List<Bill> nameStartsFirst(List<Bill> found, String query) {
        String q = query.trim().toLowerCase(java.util.Locale.ROOT);
        List<Bill> starts = new ArrayList<>(), rest = new ArrayList<>();
        for (Bill b : found) {
            String n = b.getCustomerName() == null ? "" : b.getCustomerName().trim().toLowerCase(java.util.Locale.ROOT);
            (n.startsWith(q) ? starts : rest).add(b);
        }
        starts.addAll(rest);
        return starts;
    }

    // ── Table setup ──────────────────────────────────────────────────────────────

    private void setupBillTable() {
        colInvoice.setCellValueFactory(c  -> new SimpleStringProperty(c.getValue().getInvoiceNumber()));
        colDate.setCellValueFactory(c     -> new SimpleStringProperty(
            c.getValue().getBillDate() != null ? c.getValue().getBillDate().format(DT_FMT) : ""));
        colCustomer.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getCustomerName()));
        colItems.setCellValueFactory(c    -> new SimpleStringProperty(
            c.getValue().getItems() != null ? String.valueOf(c.getValue().getItems().size()) : "0"));
        colTotal.setCellValueFactory(c    -> new SimpleStringProperty(
            c.getValue().getTotalAmount() != null ? "Rs. " + c.getValue().getTotalAmount().toPlainString() : ""));
        colPayment.setCellValueFactory(c  -> new SimpleStringProperty(c.getValue().getPaymentMethod()));
        colStatus.setCellValueFactory(c   -> new SimpleStringProperty(c.getValue().getStatus()));

        billTable.setItems(bills);
        billTable.getSelectionModel().selectedItemProperty().addListener(
            (obs, old, bill) -> { if (bill != null) showDetail(bill); });
    }

    private void setupItemTable() {
        iColMed.setCellValueFactory(c   -> new SimpleStringProperty(c.getValue().getMedicineName()));
        iColQty.setCellValueFactory(c   -> new SimpleStringProperty(
            c.getValue().getQuantity() != null ? c.getValue().getQuantity().toPlainString() : ""));
        iColRate.setCellValueFactory(c  -> new SimpleStringProperty(
            c.getValue().getUnitPrice() != null ? "Rs." + c.getValue().getUnitPrice().toPlainString() : ""));
        iColDisc.setCellValueFactory(c  -> new SimpleStringProperty(
            c.getValue().getDiscountPercent() != null
                ? c.getValue().getDiscountPercent().toPlainString() + "%" : "0%"));
        iColTotal.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getLineTotal() != null ? "Rs." + c.getValue().getLineTotal().toPlainString() : ""));
        itemTable.setItems(items);
    }

    // ── Search ───────────────────────────────────────────────────────────────────

    @FXML
    private void handleSearch() {
        String query = searchField.getText().trim();
        if (query.isEmpty()) {
            statusLabel.setText("Enter a value to search.");
            return;
        }

        statusLabel.setText("Searching…");
        long mine = searchSeq.incrementAndGet();
        boolean byInvoice = radioInvoice.isSelected(), byPhone = radioPhone.isSelected();

        new Thread(() -> {
            try {
                List<Bill> results = new ArrayList<>();
                if (byInvoice) {
                    try {
                        results = new ArrayList<>(billDAO.findByInvoicePrefix(query));   // invoices starting with the text
                    } catch (Exception older) {                                         // a server without it: exact match
                        Optional<Bill> b = billDAO.findByInvoiceStandalone(query);
                        b.ifPresent(results::add);
                    }
                    // the exact invoice first
                    results.sort(java.util.Comparator.comparing((Bill b) -> !query.equalsIgnoreCase(b.getInvoiceNumber())));
                } else if (byPhone) {
                    results = billDAO.findByCustomerPhone(query);
                } else {
                    results = nameStartsFirst(billDAO.findByCustomerName(query), query);
                }

                final List<Bill> found = results;
                Platform.runLater(() -> {
                    if (mine != searchSeq.get()) return;   // a newer search is on its way
                    items.clear();
                    clearDetail();
                    bills.setAll(found);
                    if (found.isEmpty()) {
                        statusLabel.setText("No bills found for: " + query);
                    } else {
                        statusLabel.setText("Found " + found.size() + " bill(s)  —  click a row to see details");
                        billTable.getSelectionModel().selectFirst();
                    }
                });
            } catch (Exception ex) {
                log.error("Bill lookup error", ex);
                Platform.runLater(() -> statusLabel.setText("Error: " + ex.getMessage()));
            }
        }, "bill-lookup").start();
    }

    @FXML
    private void handleClear() {
        searchField.clear();
        bills.clear();
        items.clear();
        clearDetail();
        statusLabel.setText("");
        searchField.requestFocus();
    }

    // ── Reprint Receipt ───────────────────────────────────────────────────────

    @FXML
    private void handleReprintBill() {
        if (selectedBill == null) {
            statusLabel.setText("Select a bill first.");
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(
                getClass().getResource("/fxml/print_preview.fxml"));
            Scene scene = com.medstore.util.FxmlLoader.themed(loader.load(), 580, 700);

            PrintPreviewController ctrl = loader.getController();
            ctrl.loadBill(selectedBill, new com.medstore.service.PrintService());

            Stage stage = new Stage();
            stage.setTitle("Reprint \u2014 " + selectedBill.getInvoiceNumber());
            stage.setScene(scene);
            stage.initOwner(billTable.getScene().getWindow());
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setResizable(false);
            stage.showAndWait();
        } catch (Exception e) {
            log.error("Reprint failed", e);
            AlertUtil.error("Reprint Error", e.getMessage());
        }
    }

    // ── Edit Bill ─────────────────────────────────────────────────────────────

    @FXML
    private void handleEditBill() {
        Bill selected = billTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            statusLabel.setText("Select a bill from the list first.");
            return;
        }
        if (!"COMPLETED".equals(selected.getStatus())) {
            AlertUtil.warn("Cannot Edit",
                "Only COMPLETED bills can be edited.\n" +
                "This bill's status is: " + selected.getStatus());
            return;
        }
        // After a return the revised invoice starts from what the customer kept
        Bill current;
        try {
            current = billDAO.findForRevision(selected.getInvoiceNumber()).orElse(selected);
        } catch (Exception e) {
            log.warn("Could not load returns for {}", selected.getInvoiceNumber(), e);
            current = selected;
        }
        if (current.getItems() == null || current.getItems().isEmpty()) {
            if (!AlertUtil.confirm("Everything Returned",
                    "Every medicine on " + selected.getInvoiceNumber() + " has been returned.\n\n"
                    + "Make a revised invoice with new medicines only?")) return;
        }
        // Opens in this window; Back (or Save / Cancel) returns here with the list refreshed
        var shell = com.medstore.util.Shell.of(billTable);
        if (shell == null) { AlertUtil.warn("Edit Bill", "Open Bill Lookup from the main window to edit a bill."); return; }
        BillEditController.startWith(current);
        shell.open("bill_edit.fxml", "Edit Bill " + selected.getInvoiceNumber());
    }

    // ── Cancel Bill ───────────────────────────────────────────────────────────

    @FXML
    private void handleCancelBill() {
        Bill selected = billTable.getSelectionModel().getSelectedItem();
        if (selected == null) {
            statusLabel.setText("Select a bill from the list first.");
            return;
        }
        if (!"COMPLETED".equals(selected.getStatus())) {
            AlertUtil.warn("Cannot Cancel",
                "Only COMPLETED bills can be cancelled.\n" +
                "This bill's status is: " + selected.getStatus());
            return;
        }
        if (!AlertUtil.confirm("Cancel Bill",
                "Cancel bill " + selected.getInvoiceNumber() + "?\n\n" +
                "All items will be restocked and a refund entry will be added to cash flow.")) {
            return;
        }

        statusLabel.setText("Cancelling\u2026");
        new Thread(() -> {
            try {
                new BillingService().cancelBill(selected.getInvoiceNumber());
                Platform.runLater(() -> {
                    statusLabel.setText("\u2714 Bill cancelled: " + selected.getInvoiceNumber());
                    if (!searchField.getText().isBlank()) handleSearch();
                });
            } catch (Exception ex) {
                log.error("Cancel bill failed", ex);
                Platform.runLater(() -> AlertUtil.error("Cancel Error", ex.getMessage()));
            }
        }, "cancel-bill").start();
    }

    // ── Detail panel ─────────────────────────────────────────────────────────────

    private void showDetail(Bill b) {
        selectedBill = b;
        dInvoice.setText(b.getInvoiceNumber());
        dDate.setText(b.getBillDate() != null ? b.getBillDate().format(DT_FMT) : "");
        dCustomer.setText(b.getCustomerName());
        dPayment.setText(b.getPaymentMethod());
        dSubtotal.setText(b.getSubtotal()        != null ? "Rs. " + b.getSubtotal().toPlainString()        : "");
        dDiscount.setText(b.getDiscountAmount()  != null ? "Rs. " + b.getDiscountAmount().toPlainString() : "");
        dTotal.setText(b.getTotalAmount()         != null ? "Rs. " + b.getTotalAmount().toPlainString()    : "");
        dPaid.setText(b.getAmountPaid()           != null ? "Rs. " + b.getAmountPaid().toPlainString()     : "");
        dChange.setText(b.getChangeAmount()       != null ? "Rs. " + b.getChangeAmount().toPlainString()   : "");

        items.setAll(b.getItems() != null ? b.getItems() : List.of());
    }

    private void clearDetail() {
        dInvoice.setText(""); dDate.setText(""); dCustomer.setText("");
        dPayment.setText(""); dSubtotal.setText(""); dDiscount.setText("");
        dTotal.setText(""); dPaid.setText(""); dChange.setText("");
        items.clear();
    }
}
