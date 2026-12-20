package com.medstore.controller;

import com.medstore.config.AppConfig;
import com.medstore.dao.MedicineDAO;
import com.medstore.model.Bill;
import com.medstore.model.BillItem;
import com.medstore.model.Medicine;
import com.medstore.service.BillingService;
import com.medstore.service.PrintService;
import com.medstore.util.AlertUtil;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Modal controller for editing an existing bill.
 *
 * Opened from BillLookupController. Pre-loads the selected bill's items
 * into the cart; cashier can add / remove items, then save.
 * On save: BillingService.editBill() atomically cancels the original bill
 * and creates a new one with the updated items.
 */
public class BillEditController {

    private static final Logger log = LoggerFactory.getLogger(BillEditController.class);

    // ── Header ───────────────────────────────────────────────────────────────
    @FXML private Label  originalBillLabel;
    @FXML private Label  statusLabel;

    // ── Medicine search ──────────────────────────────────────────────────────
    @FXML private TextField        searchField;
    private com.medstore.util.MedicineSearchBox medSearch;
    @FXML private TextField        qtyField;
    @FXML private TextField        discField;

    // ── Cart ─────────────────────────────────────────────────────────────────
    @FXML private TableView<BillItem>           cartTable;
    @FXML private TableColumn<BillItem, String> colMed;
    @FXML private TableColumn<BillItem, String> colQty;
    @FXML private TableColumn<BillItem, String> colRate;
    @FXML private TableColumn<BillItem, String> colDisc;
    @FXML private TableColumn<BillItem, String> colTotal;

    // ── Payment ──────────────────────────────────────────────────────────────
    @FXML private TextField        custNameField;
    @FXML private ComboBox<String> paymentCombo;
    @FXML private TextField        amountPaidField;
    @FXML private Label            totalLabel;
    @FXML private Label            changeLabel;

    @FXML private Button saveButton;

    // ── State ─────────────────────────────────────────────────────────────────
    private final ObservableList<BillItem> cartItems       = FXCollections.observableArrayList();
    private       Medicine                 selectedMedicine;
    private       Bill                     originalBill;
    private       BigDecimal               lastTotal = BigDecimal.ZERO;

    private final MedicineDAO    medicineDAO    = new MedicineDAO();
    private final BillingService billingService = new BillingService();
    private final PrintService   printService   = new PrintService();

    // ── Init ─────────────────────────────────────────────────────────────────

    @FXML
    public void initialize() {
        setupCart();

        paymentCombo.setItems(FXCollections.observableArrayList("CASH", "EASYPAISA", "CREDIT"));
        paymentCombo.setValue("CASH");

        // Medicine search
        // One search bar, as on Quotation: matches drop down under it (↓ ↑ Enter)
        medSearch = com.medstore.util.MedicineSearchBox.attach(searchField, term -> {
            try { return medicineDAO.search(term); } catch (Exception e) { throw new RuntimeException(e); }
        }, this::selectMedicine).text(m -> m.getName()
                + "  |  Stock: " + (m.getStockQuantity() != null ? m.stockText() : "0")
                + "  |  Rs." + m.getSalePrice());
        searchField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER && selectedMedicine != null) {
                qtyField.requestFocus(); qtyField.selectAll(); e.consume();
            }
        });

        // Enter in qty → add item
        qtyField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) { handleAddItem(); e.consume(); }
        });

        // Amount paid → update change
        amountPaidField.textProperty().addListener((obs, old, val) -> updateTotals());

        Bill b = pendingBill;
        pendingBill = null;
        if (b != null) Platform.runLater(() -> loadOriginalBill(b));
    }

    /** Bill to load when this screen opens in the main window (see {@link #startWith}). */
    private static volatile Bill pendingBill;

    /** Opens the bill on this screen when it is next loaded (Bill Lookup → Edit / Add Medicines). */
    public static void startWith(Bill bill) { pendingBill = bill; }

    private void setupCart() {
        colMed.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getMedicineName()
            + (c.getValue().getBatchNumber() != null && !c.getValue().getBatchNumber().isEmpty()
               ? "  [" + c.getValue().getBatchNumber() + "]" : "")));
        colQty.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getQuantity() != null ? c.getValue().getQuantity().toPlainString() : ""));
        colRate.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getUnitPrice() != null ? "Rs." + c.getValue().getUnitPrice().toPlainString() : ""));
        colDisc.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getDiscountPercent() != null
                ? c.getValue().getDiscountPercent().toPlainString() + "%" : "0%"));
        colTotal.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getLineTotal() != null ? "Rs." + c.getValue().getLineTotal().toPlainString() : ""));
        cartTable.setItems(cartItems);

        // Delete key removes selected row
        cartTable.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE) { handleRemoveItem(); e.consume(); }
        });

        // Double-click to edit qty/disc inline
        cartTable.setRowFactory(tv -> {
            TableRow<BillItem> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) handleEditCartItem();
            });
            return row;
        });
    }

    // ── Public API: called by BillLookupController ────────────────────────────

    public void loadOriginalBill(Bill bill) {
        this.originalBill = bill;

        String cur = AppConfig.get("currency_symbol", "Rs.");
        originalBillLabel.setText(
            "Editing:  " + bill.getInvoiceNumber() +
            "   \u2022   " + bill.getCustomerName() +
            "   \u2022   Original Total: " + cur + " " +
            (bill.getTotalAmount() != null ? bill.getTotalAmount().toPlainString() : "0.00"));

        custNameField.setText(bill.getCustomerName() != null ? bill.getCustomerName() : "");
        if (bill.getPaymentMethod() != null) paymentCombo.setValue(bill.getPaymentMethod());

        // Pre-fill cart with a copy of each original item
        for (BillItem src : bill.getItems()) {
            BillItem copy = new BillItem();
            copy.setMedicineId(src.getMedicineId());
            copy.setMedicineName(src.getMedicineName());
            copy.setBarcode(src.getBarcode());
            copy.setBatchNumber(src.getBatchNumber());
            copy.setQuantity(src.getQuantity());
            copy.setSaleUnit(src.getSaleUnit());
            copy.setUnitPrice(src.getUnitPrice());
            copy.setDiscountPercent(src.getDiscountPercent() != null
                ? src.getDiscountPercent() : BigDecimal.ZERO);
            copy.setTaxPercent(src.getTaxPercent() != null
                ? src.getTaxPercent() : BigDecimal.ZERO);
            copy.recalculate();
            cartItems.add(copy);
        }

        updateTotals();
        amountPaidField.setText(lastTotal.toPlainString());

        statusLabel.setText("Loaded " + bill.getItems().size() +
            " item(s) — double-click a line to change its quantity (0 = returned), add new ones, then save.");
        Platform.runLater(searchField::requestFocus);
    }

    // ── Medicine search ───────────────────────────────────────────────────────

    private void selectMedicine(Medicine m) {
        selectedMedicine = m;
        medSearch.setTextQuietly(m.getName());
        qtyField.requestFocus();
        qtyField.selectAll();
    }

    // ── Cart actions ─────────────────────────────────────────────────────────

    @FXML
    private void handleAddItem() {
        if (selectedMedicine == null) {
            AlertUtil.warn("No Medicine", "Search and select a medicine first.");
            searchField.requestFocus();
            return;
        }

        BigDecimal qty;
        try {
            qty = new BigDecimal(qtyField.getText().trim());
            if (!com.medstore.model.SaleUnits.isWholePositive(qty)) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Invalid Qty", "Enter a whole number of packs (lines added here are sold by the pack).");
            qtyField.selectAll(); qtyField.requestFocus();
            return;
        }

        BigDecimal disc = BigDecimal.ZERO;
        try {
            String dt = discField.getText().trim();
            if (!dt.isEmpty()) disc = new BigDecimal(dt);
        } catch (NumberFormatException e) { /* keep 0 */ }

        BigDecimal unitPrice = selectedMedicine.getSalePrice();   // per pack; the server charges each batch its own price

        BillItem item = new BillItem();
        item.setMedicineId(selectedMedicine.getId());
        item.setMedicineName(selectedMedicine.getName());
        item.setBarcode(selectedMedicine.getBarcode());
        item.setBatchNumber(selectedMedicine.getBatchNumber());
        item.setQuantity(qty);
        item.setUnitPrice(unitPrice);
        item.setDiscountPercent(disc.max(BigDecimal.ZERO).min(new BigDecimal("100")));
        item.setTaxPercent(selectedMedicine.getTaxPercent() != null
            ? selectedMedicine.getTaxPercent() : BigDecimal.ZERO);
        item.recalculate();

        // Merge if same medicine already in cart
        for (BillItem existing : cartItems) {
            if (existing.getMedicineId() == item.getMedicineId() && !existing.isStrip()) {
                existing.setQuantity(existing.getQuantity().add(qty));
                existing.recalculate();
                cartTable.refresh();
                updateTotals();
                clearAddForm();
                statusLabel.setText("Updated qty: " + selectedMedicine.getName());
                return;
            }
        }

        cartItems.add(item);
        updateTotals();
        clearAddForm();
        statusLabel.setText("Added: " + item.getMedicineName() + " \u00d7 " + qty.toPlainString());
    }

    @FXML
    private void handleRemoveItem() {
        BillItem sel = cartTable.getSelectionModel().getSelectedItem();
        if (sel != null) {
            cartItems.remove(sel);
            updateTotals();
            statusLabel.setText("Removed: " + sel.getMedicineName());
        }
    }

    private void handleEditCartItem() {
        BillItem sel = cartTable.getSelectionModel().getSelectedItem();
        if (sel == null) return;

        TextInputDialog dlg = new TextInputDialog(sel.getQuantity().toPlainString());
        dlg.setTitle("Edit Item");
        dlg.setHeaderText("Editing: " + sel.getMedicineName());
        dlg.setContentText("New Quantity (0 = returned):");
        dlg.showAndWait().ifPresent(val -> {
            try {
                BigDecimal newQty = new BigDecimal(val.trim());
                if (newQty.signum() < 0) throw new NumberFormatException();   // 0 = the customer returned it all
                sel.setQuantity(newQty);
                sel.recalculate();
                cartTable.refresh();
                updateTotals();
            } catch (NumberFormatException e) {
                AlertUtil.warn("Invalid Qty", "Enter a quantity of 0 or more (0 = returned).");
            }
        });
    }

    // ── Totals ────────────────────────────────────────────────────────────────

    private void updateTotals() {
        BigDecimal sub = cartItems.stream()
            .map(i -> i.getUnitPrice() != null && i.getQuantity() != null
                ? i.getUnitPrice().multiply(i.getQuantity()) : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal disc = cartItems.stream().map(i -> {
            if (i.getUnitPrice() == null || i.getQuantity() == null) return BigDecimal.ZERO;
            BigDecimal b = i.getUnitPrice().multiply(i.getQuantity());
            return b.multiply(i.getDiscountPercent() != null ? i.getDiscountPercent() : BigDecimal.ZERO)
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }).reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal total = sub.subtract(disc).setScale(2, RoundingMode.HALF_UP);
        BigDecimal rounded = total.divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP)
                                   .multiply(BigDecimal.TEN)
                                   .setScale(2, RoundingMode.HALF_UP);

        String cur = AppConfig.get("currency_symbol", "Rs.");
        totalLabel.setText(cur + " " + rounded.toPlainString());
        lastTotal = rounded;

        try {
            BigDecimal paid = new BigDecimal(amountPaidField.getText().trim());
            changeLabel.setText(cur + " " +
                paid.subtract(rounded).max(BigDecimal.ZERO).setScale(2).toPlainString());
        } catch (NumberFormatException e) {
            changeLabel.setText(cur + " 0.00");
        }
    }

    // ── Save ─────────────────────────────────────────────────────────────────

    @FXML
    private void handleSave() {
        // Lines set to 0 were returned: they go back into stock and leave the bill
        List<BillItem> kept = new ArrayList<>();
        for (BillItem it : cartItems) if (it.getQuantity() != null && it.getQuantity().signum() > 0) kept.add(it);
        if (kept.isEmpty()) { returnWholeBill(); return; }

        BigDecimal paid;
        try {
            paid = new BigDecimal(amountPaidField.getText().trim());
        } catch (NumberFormatException e) {
            AlertUtil.warn("Invalid Amount", "Enter the amount paid.");
            amountPaidField.requestFocus();
            return;
        }

        if (!AlertUtil.confirm("Confirm Edit",
                "This will mark the original bill (" + originalBill.getInvoiceNumber() +
                ") as EDITED and create a new bill.\n\nContinue?")) {
            return;
        }

        saveButton.setDisable(true);
        statusLabel.setText("Saving edited bill\u2026");

        String custName = custNameField.getText().trim();
        String payment  = paymentCombo.getValue();

        new Thread(() -> {
            try {
                List<BillItem> items = kept;
                String name = custName.isEmpty() ? "Walk-in" : custName;
                Bill edited;
                try {
                    edited = billingService.editBill(originalBill.getInvoiceNumber(), items,
                        originalBill.getCustomerId(), name, paid, payment, null);
                } catch (com.medstore.remote.RemoteError re) {
                    // Bill contains a controlled medicine: collect prescription details and retry once
                    if (!"PrescriptionRequired".equals(re.getType())) throw re;
                    com.medstore.model.ControlledSaleInfo info =
                        com.medstore.util.ControlledSaleDialog.ask(re.getMessage());
                    if (info == null) throw new BillingService.BillingException(
                        "Bill not saved — prescription details are required.");
                    edited = billingService.editBill(originalBill.getInvoiceNumber(), items,
                        originalBill.getCustomerId(), name, paid, payment, null, info);
                }
                final Bill saved = edited;
                Platform.runLater(() -> {
                    saveButton.setDisable(false);
                    statusLabel.setText("\u2714 Bill saved: " + saved.getInvoiceNumber());
                    openPrintPreview(saved);
                    closeWindow();
                });
            } catch (BillingService.BillingException be) {
                Platform.runLater(() -> {
                    saveButton.setDisable(false);
                    statusLabel.setText("Error: " + be.getMessage());
                    AlertUtil.error("Edit Bill Error", be.getMessage());
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    saveButton.setDisable(false);
                    AlertUtil.error("Error", ex.getMessage());
                });
                log.error("Edit bill error", ex);
            }
        }, "edit-bill-thread").start();
    }

    /** Every line is 0: the customer returned everything, so the whole bill is voided (stock back, refund). */
    private void returnWholeBill() {
        if (cartItems.isEmpty()) {
            AlertUtil.warn("Empty Cart", "Add at least one item to the edited bill.");
            return;
        }
        if (!AlertUtil.confirm("Everything Returned",
                "All quantities are 0: the customer is returning everything on bill "
                + originalBill.getInvoiceNumber() + ".\n\nCancel the whole bill? All medicines go back into stock "
                + "and the refund is entered in cash flow.")) return;
        saveButton.setDisable(true);
        new Thread(() -> {
            try {
                billingService.cancelBill(originalBill.getInvoiceNumber());
                Platform.runLater(() -> {
                    AlertUtil.info("Bill Cancelled", "Bill " + originalBill.getInvoiceNumber() + " cancelled; all items restocked.");
                    closeWindow();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    saveButton.setDisable(false);
                    AlertUtil.error("Cancel Bill Error", ex.getMessage());
                });
            }
        }, "edit-bill-cancel").start();
    }

    @FXML
    private void handleCancel() {
        closeWindow();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private void openPrintPreview(Bill bill) {
        if (!AppConfig.getBool("print_enabled", true)) return;
        try {
            FXMLLoader loader = new FXMLLoader(
                getClass().getResource("/fxml/print_preview.fxml"));
            Scene scene = com.medstore.util.FxmlLoader.themed(loader.load(), 580, 700);
            PrintPreviewController ctrl = loader.getController();
            ctrl.loadBill(bill, printService);
            Stage stage = new Stage();
            stage.setTitle("Print Preview \u2014 " + bill.getInvoiceNumber());
            stage.setScene(scene);
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setResizable(false);
            stage.showAndWait();
        } catch (Exception e) {
            log.error("Print preview failed", e);
        }
    }

    private void clearAddForm() {
        selectedMedicine = null;
        medSearch.clear();
        qtyField.setText("1");
        discField.setText("0");
        searchField.requestFocus();
    }

    /** Back to the screen this was opened from (Bill Lookup). */
    private void closeWindow() {
        com.medstore.util.Shell.goBack(saveButton);
    }
}
