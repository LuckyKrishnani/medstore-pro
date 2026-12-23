package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.dao.MedicineDAO;
import com.medstore.dao.PurchaseDAO;
import com.medstore.dao.SupplierDAO;
import com.medstore.model.BatchRules;
import com.medstore.model.BillChecks;
import com.medstore.model.BillDraft;
import com.medstore.model.Medicine;
import com.medstore.model.MedicineBatch;
import com.medstore.model.Purchase;
import com.medstore.model.PurchaseItem;
import com.medstore.model.Supplier;
import com.medstore.util.AlertUtil;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.value.ChangeListener;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

public class PurchaseController {

    private static final Logger log = LoggerFactory.getLogger(PurchaseController.class);

    // ── History (built programmatically in handleShowHistory) ────────────────
    private TextField                          historySearchField;
    private ComboBox<String>                   searchTypeCombo;
    private TableView<Purchase>                historyTable;
    private TableColumn<Purchase, String>      hColNumber;
    private TableColumn<Purchase, String>      hColDate;
    private TableColumn<Purchase, String>      hColSupplier;
    private TableColumn<Purchase, String>      hColTotal;
    private TableColumn<Purchase, String>      hColPaid;
    private TableColumn<Purchase, String>      hColStatus;

    // ── Form header ──────────────────────────────────────────────────────────
    @FXML private ComboBox<Supplier> supplierCombo;
    @FXML private TextField          invoiceRefField;
    @FXML private DatePicker         purchaseDatePicker;
    @FXML private ComboBox<String>   paymentCombo;

    // ── Scan / Search ────────────────────────────────────────────────────────
    @FXML private VBox              scannedInfoBox;
    @FXML private Label              scannedNameLabel;
    @FXML private Label              scannedInfoLabel;

    // ── Item entry row ───────────────────────────────────────────────────────
    @FXML private TextField          medicineSearchField;
    private com.medstore.util.MedicineSearchBox medSearch;
    @FXML private TextField          packSizeField;
    @FXML private TextField          discountField;   // Disc % on this line
    @FXML private TextField          discountAmtField; // Discount in Rs (type either; the other follows)
    @FXML private TextField          taxField;        // Sales Tax % on this line
    @FXML private TextField          taxAmtField;     // Sales Tax in Rs (type either; the other follows)
    @FXML private TextField          furtherTaxField;    // Further Tax %
    @FXML private TextField          furtherTaxAmtField; // Further Tax in Rs
    @FXML private TextField          advanceTaxField;    // Advance Tax % (Settings → default, 0.5 %)
    @FXML private TextField          advanceTaxAmtField; // Advance Tax in Rs
    /** Which box of each pair the user typed last: true = the amount, so the % follows it. */
    private boolean discountByAmount, salesTaxByAmount, furtherTaxByAmount, advanceTaxByAmount, syncingTax;
    /** Settings → Default purchase Advance Tax (%), filled in on every new line. */
    private String defaultAdvanceTax = "0.5";
    @FXML private TextField          purchasePriceField;
    @FXML private TextField          qtyField;
    @FXML private TextField          bonusQtyField;
    @FXML private TextField          mfgDateField;
    @FXML private TextField          batchField;
    @FXML private TextField          expiryField;   // MM/YY
    @FXML private TextField          mrpField;
    @FXML private Button             registerNewBtn;

    // ── Auto-calc strip labels ───────────────────────────────────────────────
    @FXML private Label calcMrp;
    @FXML private Label calcTotalQty;
    @FXML private Label calcAmount;
    @FXML private Label calcGross;
    @FXML private Label calcDiscount;
    @FXML private Label calcTax;

    // ── Items table ──────────────────────────────────────────────────────────
    @FXML private TableView<PurchaseItem>            itemsTable;
    @FXML private TableColumn<PurchaseItem, String>  iColSr;
    @FXML private TableColumn<PurchaseItem, String>  iColName;
    @FXML private TableColumn<PurchaseItem, String>  iColPack;
    @FXML private TableColumn<PurchaseItem, String>  iColCompany;
    @FXML private TableColumn<PurchaseItem, String>  iColBatch;
    @FXML private TableColumn<PurchaseItem, String>  iColMfgDate;
    @FXML private TableColumn<PurchaseItem, String>  iColExpiry;
    @FXML private TableColumn<PurchaseItem, String>  iColQty;
    @FXML private TableColumn<PurchaseItem, String>  iColBonus;
    @FXML private TableColumn<PurchaseItem, String>  iColTotalQty;
    @FXML private TableColumn<PurchaseItem, String>  iColRate;
    @FXML private TableColumn<PurchaseItem, String>  iColGross;
    @FXML private TableColumn<PurchaseItem, String>  iColDisc;
    @FXML private TableColumn<PurchaseItem, String>  iColTax;
    @FXML private TableColumn<PurchaseItem, String>  iColFurtherTax;
    @FXML private TableColumn<PurchaseItem, String>  iColAdvanceTax;
    @FXML private TableColumn<PurchaseItem, String>  iColAmount;

    // ── Totals ───────────────────────────────────────────────────────────────
    @FXML private Label     subtotalLabel;
    @FXML private Label     discountAmtLabel;
    @FXML private Label     salesTaxTotalLabel;
    @FXML private Label     furtherTaxTotalLabel;
    @FXML private Label     advanceTaxTotalLabel;
    @FXML private Label     taxAmtLabel;
    @FXML private Label     totalLabel;
    @FXML private TextField amountPaidField;
    @FXML private Label     balanceLabel;
    @FXML private Label     statusLabel;
    @FXML private Button    savePurchaseBtn;
    @FXML private TextField notesField;

    private final ObservableList<Purchase>     history = FXCollections.observableArrayList();
    private final ObservableList<PurchaseItem> items   = FXCollections.observableArrayList();
    private final PurchaseDAO purchaseDAO = new PurchaseDAO();
    private final SupplierDAO supplierDAO = new SupplierDAO();
    private final MedicineDAO medicineDAO = new MedicineDAO();

    private Medicine selectedMedicine;

    @FXML private javafx.scene.control.SplitMenuButton scanBillBtn;
    @FXML private Button addItemBtn;
    /** What is wrong with the selected line of a scanned bill, and what the bill printed. */
    @FXML private Label  lineNoteLabel;
    /** The line open in the entry row: Update puts it back in its place; null while adding a new one. */
    private PurchaseItem replacing;

    @FXML
    public void initialize() {
        setupItemsTable();
        setupScan();
        loadHistory();
        loadSuppliers();
        // Suppliers added on the Suppliers screen (or another PC) appear without logging out
        com.medstore.util.ScreenRefresh.whenShownAgain(supplierCombo, this::loadSuppliers);
        com.medstore.util.ScreenRefresh.onOpen(supplierCombo, this::loadSuppliers);

        boolean scan = com.medstore.util.SessionManager.can(com.medstore.model.Permission.PURCHASE_SCAN);
        scanBillBtn.setVisible(scan);
        scanBillBtn.setManaged(scan);
        statusLabel.sceneProperty().addListener((o, was, scene) -> {
            if (scene != null && scan) {
                scene.getAccelerators().put(new javafx.scene.input.KeyCodeCombination(javafx.scene.input.KeyCode.F6),
                        this::handleScanBill);
            }
        });

        purchaseDatePicker.setValue(LocalDate.now());
        if (pendingEdit != null) Platform.runLater(this::applyPendingEdit);
        // The screen stays open between visits: an edit asked for elsewhere is loaded when it is shown again
        com.medstore.util.ScreenRefresh.whenShownAgain(itemsTable, () -> { if (pendingEdit != null) Platform.runLater(this::applyPendingEdit); });
        paymentCombo.setItems(FXCollections.observableArrayList("CREDIT", "CASH", "CHEQUE", "BANK"));
        paymentCombo.setValue("CREDIT");

        // One search bar, as on Quotation: matches drop down under it (starting with the typed text first)
        medSearch = com.medstore.util.MedicineSearchBox.attach(medicineSearchField, term -> {
            try {
                List<Medicine> close = closeMatches(term);
                return close != null ? close : medicineDAO.search(term);
            }
            catch (java.sql.SQLException e) { throw new RuntimeException(e); }
        }, this::fillEntryRow).onResults(n -> {
            boolean none = n == 0 || replacing != null && selectedMedicine == null;   // a scanned name not on record
            registerNewBtn.setVisible(none);
            registerNewBtn.setManaged(none);
            if (n == 0) statusLabel.setText("No medicine found for \"" + medicineSearchField.getText().trim()
                    + "\" — click Register New to add");
        });

        // Discount and each tax: typing the % works out the amount, typing the amount works out the %
        discountField.textProperty().addListener((obs, o, n) -> { if (!syncingTax) { discountByAmount = false; updateCalcStrip(); } });
        discountAmtField.textProperty().addListener((obs, o, n) -> { if (!syncingTax) { discountByAmount = true; updateCalcStrip(); } });
        advanceTaxField.textProperty().addListener((obs, o, n) -> { if (!syncingTax) { advanceTaxByAmount = false; updateCalcStrip(); } });
        advanceTaxAmtField.textProperty().addListener((obs, o, n) -> { if (!syncingTax) { advanceTaxByAmount = true; updateCalcStrip(); } });
        taxField.textProperty().addListener((obs, o, n) -> { if (!syncingTax) { salesTaxByAmount = false; updateCalcStrip(); } });
        taxAmtField.textProperty().addListener((obs, o, n) -> { if (!syncingTax) { salesTaxByAmount = true; updateCalcStrip(); } });
        furtherTaxField.textProperty().addListener((obs, o, n) -> { if (!syncingTax) { furtherTaxByAmount = false; updateCalcStrip(); } });
        furtherTaxAmtField.textProperty().addListener((obs, o, n) -> { if (!syncingTax) { furtherTaxByAmount = true; updateCalcStrip(); } });

        // Auto-calc MRP = TP / 0.85 when TP is typed
        purchasePriceField.textProperty().addListener((obs, o, val) -> {
            BigDecimal tp = parseDec(val);
            if (tp.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal mrp = tp.divide(new BigDecimal("0.85"), 2, RoundingMode.HALF_UP);
                mrpField.setText(mrp.toPlainString());
            } else {
                mrpField.clear();
            }
            updateCalcStrip();
        });

        // Real-time calc strip — fires on every keystroke in the entry row
        ChangeListener<String> calcListener = (obs, o, n) -> updateCalcStrip();
        qtyField.textProperty().addListener(calcListener);
        bonusQtyField.textProperty().addListener(calcListener);
        // Pack size change: re-calc MRP per-tab display AND update strip
        packSizeField.textProperty().addListener((obs, o, n) -> {
            // Re-trigger MRP field update so per-tablet price refreshes
            String tpText = purchasePriceField.getText();
            BigDecimal tp = parseDec(tpText);
            if (tp.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal mrp = tp.divide(new BigDecimal("0.85"), 2, RoundingMode.HALF_UP);
                mrpField.setText(mrp.toPlainString());
            }
            updateCalcStrip();
        });

        amountPaidField.textProperty().addListener((obs, o, n) -> recalcBalance());
        // Settings → Default purchase Advance Tax: read when the screen opens and each time it is shown again
        loadDefaultAdvanceTax();
        com.medstore.util.ScreenRefresh.whenShownAgain(advanceTaxField, this::loadDefaultAdvanceTax);

        // History fields are initialized lazily inside handleShowHistory()

        // Qty → price navigation on Enter
        qtyField.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                purchasePriceField.requestFocus(); purchasePriceField.selectAll(); e.consume();
            }
        });
        // Enter walks Batch → MFG → Expiry → Qty (the boxes in the order they are on screen)
        enterGoesTo(batchField, mfgDateField);
        enterGoesTo(mfgDateField, expiryField);
        enterGoesTo(expiryField, qtyField);
        // Enter walks Rate → Discount → Sales Tax → Further Tax → Advance Tax → adds the line
        enterGoesTo(purchasePriceField, discountField);
        enterGoesTo(discountField, taxField);
        enterGoesTo(discountAmtField, taxField);
        enterGoesTo(taxField, furtherTaxField);
        enterGoesTo(taxAmtField, furtherTaxField);
        enterGoesTo(furtherTaxField, advanceTaxField);
        enterGoesTo(furtherTaxAmtField, advanceTaxField);
        for (TextField f : new TextField[]{advanceTaxField, advanceTaxAmtField}) {
            f.setOnKeyPressed(e -> {
                if (e.getCode() == javafx.scene.input.KeyCode.ENTER) { handleAddItem(); e.consume(); }
            });
        }

        Platform.runLater(medicineSearchField::requestFocus);
    }

    private static void enterGoesTo(TextField from, TextField to) {
        from.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) { to.requestFocus(); to.selectAll(); e.consume(); }
        });
    }

    /** Settings → Default purchase Advance Tax (%): 0.5 when never set. Filled in on the entry row if untouched. */
    private void loadDefaultAdvanceTax() {
        new Thread(() -> {
            String dflt = "0.5";
            try {
                String v = new com.medstore.dao.SettingsDAO().getAll().get("purchase_default_advance_tax");
                if (v != null && !v.isBlank()) dflt = new BigDecimal(v.trim()).stripTrailingZeros().toPlainString();
            } catch (Exception ex) { log.debug("purchase_default_advance_tax not loaded: {}", ex.getMessage()); }
            final String d = dflt;
            Platform.runLater(() -> {
                boolean untouched = !advanceTaxByAmount && (advanceTaxField.getText().isBlank()
                        || advanceTaxField.getText().trim().equals(defaultAdvanceTax));
                defaultAdvanceTax = d;
                if (untouched) advanceTaxField.setText(d);
            });
        }, "load-advance-tax").start();
    }

    /** Line amount: Qty × TP, less Disc %, plus Tax % on what is left. */
    static BigDecimal lineAmount(BigDecimal qty, BigDecimal tp, BigDecimal discPct, BigDecimal taxPct) {
        PurchaseItem p = new PurchaseItem();
        p.setQuantity(qty);
        p.setPurchasePrice(tp);
        p.setDiscountPercent(discPct);
        p.setTaxPercent(taxPct);
        return p.getNetAmount();
    }

    /** The % that gives this amount on the taxable value (null when there is nothing to work it out on). */
    static BigDecimal percentOf(BigDecimal amount, BigDecimal taxable) {
        if (amount == null || taxable == null || taxable.signum() <= 0) return null;
        return amount.multiply(BigDecimal.valueOf(100)).divide(taxable, 2, RoundingMode.HALF_UP);
    }

    /** The amount this % gives on the taxable value. */
    static BigDecimal amountOf(BigDecimal pct, BigDecimal taxable) {
        if (pct == null || taxable == null) return null;
        return taxable.multiply(pct).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    /** The entry row as a line (taxes as typed: by % or by amount), for the live amount. */
    private PurchaseItem entryLine() {
        PurchaseItem p = new PurchaseItem();
        p.setQuantity(parseDec(qtyField.getText()));
        p.setPurchasePrice(parseDec(purchasePriceField.getText()));
        if (discountByAmount) {
            BigDecimal amt = blankOrDec(discountAmtField.getText());
            p.setDiscountAmount(amt);
            p.setDiscountPercent(percentOf(amt, p.getTpAmount()));
        } else {
            p.setDiscountPercent(parseDec(discountField.getText()));
        }
        BigDecimal taxable = p.getTaxableAmount();
        if (salesTaxByAmount) {
            BigDecimal amt = blankOrDec(taxAmtField.getText());
            p.setSalesTaxAmount(amt);
            p.setTaxPercent(percentOf(amt, taxable));
        } else {
            p.setTaxPercent(blankOrDec(taxField.getText()));
        }
        if (furtherTaxByAmount) {
            BigDecimal amt = blankOrDec(furtherTaxAmtField.getText());
            p.setFurtherTaxAmount(amt);
            p.setFurtherTaxPercent(percentOf(amt, taxable));
        } else {
            p.setFurtherTaxPercent(blankOrDec(furtherTaxField.getText()));
        }
        // Advance Tax is on the value after Sales Tax and Further Tax
        if (advanceTaxByAmount) {
            BigDecimal amt = blankOrDec(advanceTaxAmtField.getText());
            p.setAdvanceTaxAmount(amt);
            p.setAdvanceTaxPercent(percentOf(amt, p.getAdvanceTaxBase()));
        } else {
            p.setAdvanceTaxPercent(blankOrDec(advanceTaxField.getText()));
        }
        return p;
    }

    /** Fills the box of each tax the user did not type: the amount from the %, or the % from the amount. */
    private void syncTaxBoxes(PurchaseItem line) {
        BigDecimal taxable = line.getTaxableAmount();
        syncingTax = true;
        try {
            if (discountByAmount) discountField.setText(text(line.getDiscountPercent()));
            else discountAmtField.setText(line.getDiscount().signum() == 0 ? "" : text(line.getDiscount()));
            if (advanceTaxByAmount) advanceTaxField.setText(text(line.getAdvanceTaxPercent()));
            else advanceTaxAmtField.setText(line.getAdvanceTaxPercent() == null ? "" : text(line.getAdvanceTax()));
            if (salesTaxByAmount) taxField.setText(text(line.getTaxPercent()));
            else taxAmtField.setText(line.getTaxPercent() == null ? "" : text(amountOf(line.getTaxPercent(), taxable)));
            if (furtherTaxByAmount) furtherTaxField.setText(text(line.getFurtherTaxPercent()));
            else furtherTaxAmtField.setText(line.getFurtherTaxPercent() == null ? "" : text(amountOf(line.getFurtherTaxPercent(), taxable)));
        } finally {
            syncingTax = false;
        }
    }

    private static BigDecimal blankOrDec(String s) {
        if (s == null || s.isBlank()) return null;
        try { return new BigDecimal(s.trim()); } catch (NumberFormatException e) { return null; }
    }

    private static String text(BigDecimal v) {
        return v == null ? "" : v.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    // ── Real-time auto-calc strip ─────────────────────────────────────────────

    private void updateCalcStrip() {
        try {
            PurchaseItem entry = entryLine();
            syncTaxBoxes(entry);
            int        pack      = parseInt(packSizeField.getText(), 1);
            BigDecimal tp        = parseDec(purchasePriceField.getText());
            BigDecimal qty       = parseDec(qtyField.getText());
            BigDecimal bonus     = parseDec(bonusQtyField.getText());
            BigDecimal totalPacks = qty.add(bonus);
            BigDecimal totalUnits = totalPacks.multiply(BigDecimal.valueOf(pack));
            BigDecimal amount    = entry.getNetAmount();
            BigDecimal mrp       = parseDec(mrpField.getText());

            // MRP per pack + per tablet (if pack > 1)
            if (mrp.compareTo(BigDecimal.ZERO) > 0) {
                if (pack > 1) {
                    BigDecimal perTab = mrp.divide(BigDecimal.valueOf(pack), 2, RoundingMode.HALF_UP);
                    calcMrp.setText("Rs." + mrp.setScale(2, RoundingMode.HALF_UP).toPlainString()
                        + " | tab: Rs." + perTab.toPlainString());
                } else {
                    calcMrp.setText("Rs. " + mrp.setScale(2, RoundingMode.HALF_UP).toPlainString());
                }
            } else {
                calcMrp.setText("—");
            }

            // Total packs + total units
            calcTotalQty.setText(totalPacks.toPlainString() + " packs"
                + (pack > 1 ? " = " + totalUnits.stripTrailingZeros().toPlainString() + " units" : ""));

            calcGross.setText("Rs. " + entry.getTpAmount().toPlainString());
            calcDiscount.setText("− Discount " + entry.getDiscount().toPlainString());
            BigDecimal taxes = entry.getSalesTax().add(entry.getFurtherTax()).add(entry.getAdvanceTax());
            calcTax.setText("+ Tax " + taxes.toPlainString());
            calcAmount.setText("Rs. " + amount.toPlainString());
        } catch (Exception ignored) {}
    }

    // ── Purchase History Dialog ────────────────────────────────────────────────

    @FXML
    private void handleShowHistory() {
        // Build history table columns
        hColNumber   = new TableColumn<>("PUR #");     hColNumber.setPrefWidth(110);
        hColDate     = new TableColumn<>("Date");      hColDate.setPrefWidth(90);
        hColSupplier = new TableColumn<>("Distributor"); hColSupplier.setPrefWidth(160);
        hColTotal    = new TableColumn<>("Total ₨");   hColTotal.setPrefWidth(100);
        hColPaid     = new TableColumn<>("Paid ₨");    hColPaid.setPrefWidth(100);
        hColStatus   = new TableColumn<>("Status");    hColStatus.setPrefWidth(80);

        historyTable = new TableView<>();
        historyTable.getColumns().addAll(
            hColNumber, hColDate, hColSupplier, hColTotal, hColPaid, hColStatus);
        historyTable.setPrefHeight(440);
        setupHistoryTable();
        historyTable.setItems(history);

        // Search bar + type combo
        historySearchField = new TextField();
        historySearchField.setPromptText("Search…");
        historySearchField.setPrefWidth(260);

        searchTypeCombo = new ComboBox<>();
        searchTypeCombo.setItems(FXCollections.observableArrayList(
            "Distributor", "Company", "Product Name"));
        searchTypeCombo.setValue("Distributor");

        historySearchField.textProperty().addListener((obs, o, val) -> filterHistory(val));
        searchTypeCombo.valueProperty().addListener((obs, o, n) -> {
            String term = historySearchField.getText();
            if (term != null && !term.isBlank()) filterHistory(term);
        });

        javafx.scene.layout.HBox searchBar = new javafx.scene.layout.HBox(8,
            historySearchField, searchTypeCombo);
        searchBar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);

        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8, searchBar, historyTable);
        content.setPadding(new javafx.geometry.Insets(12));
        content.setPrefWidth(680);

        Dialog<Void> dlg = new Dialog<>();
        dlg.setTitle("Purchase History");
        dlg.setHeaderText(null);
        dlg.getDialogPane().setContent(content);
        dlg.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dlg.getDialogPane().setPrefWidth(700);
        // Double-click a purchase to change it here (add medicines, change or remove lines)
        historyTable.setRowFactory(tv -> {
            TableRow<Purchase> r = new TableRow<>();
            r.setOnMouseClicked(e -> {
                if (e.getClickCount() != 2 || r.isEmpty()) return;
                if (!items.isEmpty() && !AlertUtil.confirm("Edit purchase",
                        "The purchase being entered has " + items.size() + " line(s). Discard it and open "
                        + r.getItem().getPurchaseNumber() + "?")) return;
                long id = r.getItem().getId();
                dlg.close();
                new Thread(() -> {
                    try {
                        Purchase full = purchaseDAO.findById(id).orElse(null);
                        if (full == null) return;
                        Platform.runLater(() -> { pendingEdit = full; pendingFromElsewhere = false; applyPendingEdit(); });
                    } catch (Exception ex) {
                        Platform.runLater(() -> AlertUtil.error("Edit purchase", ex.getMessage()));
                    }
                }, "purchase-open-edit").start();
            });
            return r;
        });
        Label tip = new Label("Double-click a purchase to change it.");
        Styles.set(tip, "text-muted");
        content.getChildren().add(tip);
        loadHistory();
        dlg.showAndWait();
    }

    private void setupHistoryTable() {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd-MM-yy");
        hColNumber.setCellValueFactory(c   -> new SimpleStringProperty(c.getValue().getPurchaseNumber()));
        hColDate.setCellValueFactory(c     -> new SimpleStringProperty(
            c.getValue().getPurchaseDate() != null ? c.getValue().getPurchaseDate().format(fmt) : ""));
        hColSupplier.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getSupplierName()));
        hColTotal.setCellValueFactory(c    -> new SimpleStringProperty(
            c.getValue().getTotalAmount() != null ? String.format("%.2f", c.getValue().getTotalAmount()) : "0"));
        hColPaid.setCellValueFactory(c     -> new SimpleStringProperty(
            c.getValue().getAmountPaid() != null ? String.format("%.2f", c.getValue().getAmountPaid()) : "0"));
        hColStatus.setCellValueFactory(c   -> new SimpleStringProperty(c.getValue().getStatus()));
        historyTable.setItems(history);
    }

    private void loadHistory() {
        new Thread(() -> {
            try {
                List<Purchase> list = purchaseDAO.findAll();
                Platform.runLater(() -> {
                    history.setAll(list);
                    statusLabel.setText(list.size() + " purchase invoices");
                });
            } catch (Exception e) { log.error("Load purchases failed", e); }
        }, "load-purchases").start();
    }

    private void filterHistory(String text) {
        if (text == null || text.isBlank()) {
            historyTable.setItems(history);
            statusLabel.setText(history.size() + " purchase invoices");
            return;
        }
        String type = searchTypeCombo.getValue();
        new Thread(() -> {
            try {
                List<Purchase> results;
                if ("Company".equals(type)) {
                    results = purchaseDAO.searchByCompany(text);
                } else if ("Product Name".equals(type)) {
                    results = purchaseDAO.searchByProduct(text);
                } else {
                    results = purchaseDAO.searchByDistributor(text);
                }
                List<Purchase> finalResults = results;
                Platform.runLater(() -> {
                    historyTable.setItems(FXCollections.observableArrayList(finalResults));
                    statusLabel.setText(finalResults.size() + " result(s) for \""
                        + text + "\" by " + type);
                });
            } catch (Exception e) {
                log.error("History search failed", e);
                Platform.runLater(() -> statusLabel.setText("Search error: " + e.getMessage()));
            }
        }, "purchase-search").start();
    }

    // ── Suppliers ──────────────────────────────────────────────────────────────

    /** true if both lists hold the same suppliers with the same names, in the same order. */
    static boolean sameSuppliers(List<Supplier> a, List<Supplier> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i).getId() != b.get(i).getId()
                    || !java.util.Objects.equals(a.get(i).getName(), b.get(i).getName())) return false;
        }
        return true;
    }

    private void loadSuppliers() {
        new Thread(() -> {
            try {
                List<Supplier> list = supplierDAO.findAll();
                Platform.runLater(() -> {
                    if (sameSuppliers(supplierCombo.getItems(), list)) return;   // nothing new: keep the open list as it is
                    Supplier chosen = supplierCombo.getValue();
                    supplierCombo.setItems(FXCollections.observableArrayList(list));
                    if (chosen != null) list.stream().filter(s -> s.getId() == chosen.getId()).findFirst()
                            .ifPresent(supplierCombo::setValue);
                    supplierCombo.setCellFactory(lv -> new ListCell<Supplier>() {
                        @Override protected void updateItem(Supplier s, boolean empty) {
                            super.updateItem(s, empty);
                            if (empty || s == null) setText(null);
                            else setText(s.getName()
                                + (s.getCompanyName() != null && !s.getCompanyName().isBlank()
                                   ? "  [" + s.getCompanyName() + "]" : ""));
                        }
                    });
                    supplierCombo.setButtonCell(new ListCell<Supplier>() {
                        @Override protected void updateItem(Supplier s, boolean empty) {
                            super.updateItem(s, empty);
                            if (empty || s == null) setText(null);
                            else setText(s.getName()
                                + (s.getCompanyName() != null && !s.getCompanyName().isBlank()
                                   ? "  [" + s.getCompanyName() + "]" : ""));
                        }
                    });
                });
            } catch (Exception e) { log.error("Load suppliers failed", e); }
        }, "load-suppliers").start();
    }

    // ── Barcode scan ──────────────────────────────────────────────────────────

    /** Enter in the search bar with nothing highlighted: a scanned barcode is looked up, other text searched. */
    @FXML
    private void handleBarcodeScan() {
        String bc = medicineSearchField.getText().trim();
        if (bc.isEmpty()) return;
        if (!looksLikeBarcode(bc)) { medSearch.refresh(); return; }
        new Thread(() -> {
            try {
                java.util.Optional<Medicine> opt = medicineDAO.findByBarcode(bc);
                Platform.runLater(() -> {
                    if (opt.isPresent()) {
                        fillEntryRow(opt.get());
                    } else {
                        com.medstore.util.Icons.warn(statusLabel, "No medicine found for barcode: " + bc);
                        Styles.set(medicineSearchField, "bd-danger", "bw-1_5");
                        medSearch.refresh();
                    }
                });
            } catch (Exception e) {
                Platform.runLater(() -> statusLabel.setText("Scan error: " + e.getMessage()));
                log.error("Barcode scan failed", e);
            }
        }, "pur-barcode-scan").start();
    }

    /** Six or more characters, no spaces, at least half of them digits. */
    static boolean looksLikeBarcode(String s) {
        if (s == null || s.length() < 6 || s.contains(" ")) return false;
        long digits = s.chars().filter(Character::isDigit).count();
        return digits * 2 >= s.length();
    }

    /** Fill the entry row from a Medicine — called from both barcode scan and search selection */
    private void fillEntryRow(Medicine m) {
        selectedMedicine = m;
        medSearch.setTextQuietly(m.getName());
        Styles.set(medicineSearchField);
        registerNewBtn.setVisible(false);
        registerNewBtn.setManaged(false);

        // Show info chip
        String company = m.getManufacturer() != null && !m.getManufacturer().isBlank()
            ? m.getManufacturer() : "—";
        String stock = m.getStockQuantity() != null
            ? "Stock: " + m.stockText() : "";
        if (scan != null) roomForLines(true);
        scannedNameLabel.setText(m.getName());
        scannedInfoLabel.setText("Company: " + company + "  |  " + stock);
        scannedInfoBox.setManaged(true);
        scannedInfoBox.setVisible(true);

        if (replacing != null) {
            // Another medicine for the line being changed: its batch, qty, rate and taxes stay
            if (m.getPackSize() > 0) packSizeField.setText(String.valueOf(m.getPackSize()));
            BillDraft.Line l = scanLines.get(replacing);
            boolean mrpMissing = parseDec(mrpField.getText()).signum() <= 0 || l != null && (l.mrp == null || l.mrpFromRecord);
            if (mrpMissing && m.getMrp() != null && m.getMrp().signum() > 0) mrpField.setText(m.getMrp().toPlainString());
            updateCalcStrip();
            TextField next = expiryField.getText().isBlank() ? expiryField : qtyField;
            next.requestFocus();
            next.selectAll();
            statusLabel.setText("Selected: " + m.getName() + " — check the values, then Update");
            return;
        }

        // Pre-fill entry row from medicine data
        if (m.getPackSize() > 0)
            packSizeField.setText(String.valueOf(m.getPackSize()));
        if (m.getPurchasePrice() != null && m.getPurchasePrice().compareTo(BigDecimal.ZERO) > 0)
            purchasePriceField.setText(m.getPurchasePrice().toPlainString());
        // Batch and expiry are not pre-filled: every delivery is typed from the pack (a wrong
        // old batch/expiry carried over was a source of mixed-up batches)
        batchField.clear();
        expiryField.clear();
        if (m.getMrp() != null && m.getMrp().compareTo(BigDecimal.ZERO) > 0)
            mrpField.setText(m.getMrp().toPlainString());

        updateCalcStrip();
        // Expiry first (it is on every pack), then Enter goes on to Qty → Rate → … → adds the line
        expiryField.requestFocus();
        expiryField.selectAll();
        statusLabel.setText("Selected: " + m.getName() + "  — enter Expiry, then Qty and Rate; Enter moves on and adds the line");
    }

    // ── Items table ────────────────────────────────────────────────────────────

    private void setupItemsTable() {
        DateTimeFormatter expFmt = DateTimeFormatter.ofPattern("MM/yy");
        iColSr.setCellValueFactory(c -> {
            int idx = itemsTable.getItems().indexOf(c.getValue());
            return new SimpleStringProperty(String.valueOf(idx + 1));
        });
        iColName.setCellValueFactory(c      -> new SimpleStringProperty(c.getValue().getMedicineName()));
        iColPack.setCellValueFactory(c      -> new SimpleStringProperty(
            c.getValue().getPackSize() > 0 ? String.valueOf(c.getValue().getPackSize()) : "1"));
        iColCompany.setCellValueFactory(c   -> new SimpleStringProperty(
            c.getValue().getCompanyName() != null ? c.getValue().getCompanyName() : ""));
        iColBatch.setCellValueFactory(c     -> new SimpleStringProperty(
            c.getValue().getBatchNumber() != null ? c.getValue().getBatchNumber() : ""));
        iColMfgDate.setCellValueFactory(c   -> new SimpleStringProperty(
            c.getValue().getMfgDate() != null ? c.getValue().getMfgDate() : ""));
        iColExpiry.setCellValueFactory(c    -> new SimpleStringProperty(
            c.getValue().getExpiryDate() != null ? c.getValue().getExpiryDate().format(expFmt) : ""));
        iColQty.setCellValueFactory(c       -> new SimpleStringProperty(
            c.getValue().getQuantity() != null ? c.getValue().getQuantity().toPlainString() : "0"));
        iColBonus.setCellValueFactory(c     -> new SimpleStringProperty(
            c.getValue().getBonusQuantity() != null ? c.getValue().getBonusQuantity().toPlainString() : "0"));
        iColTotalQty.setCellValueFactory(c  -> new SimpleStringProperty(
            c.getValue().getTotalPacks().toPlainString()));
        iColRate.setCellValueFactory(c      -> new SimpleStringProperty(
            c.getValue().getPurchasePrice() != null
                ? c.getValue().getPurchasePrice().toPlainString() : "0"));
        iColGross.setCellValueFactory(c     -> new SimpleStringProperty(
            c.getValue().getTpAmount().toPlainString()));
        iColDisc.setCellValueFactory(c      -> new SimpleStringProperty(
            taxCell(c.getValue().getDiscountPercent(), c.getValue().getDiscount())));
        iColTax.setCellValueFactory(c       -> new SimpleStringProperty(
            taxCell(c.getValue().getTaxPercent(), c.getValue().getSalesTax())));
        iColFurtherTax.setCellValueFactory(c -> new SimpleStringProperty(
            taxCell(c.getValue().getFurtherTaxPercent(), c.getValue().getFurtherTax())));
        iColAdvanceTax.setCellValueFactory(c -> new SimpleStringProperty(
            taxCell(c.getValue().getAdvanceTaxPercent(), c.getValue().getAdvanceTax())));
        iColAmount.setCellValueFactory(c    -> new SimpleStringProperty(
            c.getValue().getNetAmount().toPlainString()));
        itemsTable.setItems(items);
        // every column up to the net stays on the screen, whatever its size
        for (TableColumn<PurchaseItem, ?> c : List.of(iColRate, iColGross, iColDisc, iColAmount)) c.setMinWidth(c.getPrefWidth() * 0.88);
        itemsTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        // Double-click a line to change it: it goes back into the entry row, Enter adds it again
        itemsTable.setRowFactory(tv -> {
            TableRow<PurchaseItem> r = new TableRow<>() {
                @Override protected void updateItem(PurchaseItem it, boolean empty) {
                    super.updateItem(it, empty);
                    BillChecks.Level level = empty || it == null ? null : scanLevel(it);
                    getStyleClass().removeAll("scan-row-red", "scan-row-yellow");
                    if (level != null) getStyleClass().add(level == BillChecks.Level.RED ? "scan-row-red" : "scan-row-yellow");
                }
            };
            r.setOnMouseClicked(e -> { if (e.getClickCount() == 2 && !r.isEmpty()) editLine(r.getItem()); });
            return r;
        });
        itemsTable.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) { handleEditItem(); e.consume(); }
        });
        itemsTable.getSelectionModel().selectedItemProperty().addListener((o, was, now) -> showLineNote());
        com.medstore.util.Shell.onKeys(itemsTable, false, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE && replacing != null) { clearItemRow(); e.consume(); }
        });
    }

    @FXML
    private void handleEditItem() {
        PurchaseItem sel = itemsTable.getSelectionModel().getSelectedItem();
        if (sel != null) editLine(sel);
        else statusLabel.setText("Select a line first, then Edit");
    }

    /** Opens a line in the entry row for changes; it stays in the list until Update puts it back changed. */
    private void editLine(PurchaseItem it) {
        replacing = it;
        addItemBtn.setText("Update");
        if (scan != null) roomForLines(true);
        new Thread(() -> {
            Medicine m;
            try { m = it.getMedicineId() <= 0 ? null : medicineDAO.findById(it.getMedicineId()).orElse(null); }
            catch (Exception e) { m = null; }
            final Medicine med = m;
            Platform.runLater(() -> {
                if (replacing != it) return;          // another line was opened meanwhile
                BillDraft.Line scanned = scanLines.get(it);
                if (med == null && scanned == null) {
                    clearItemRow();
                    AlertUtil.warn("Change line", "This medicine was not found in your branch.");
                    return;
                }
                if (med != null) fillEntryRow(med);
                else {
                    selectedMedicine = null;
                    scannedInfoBox.setManaged(false);
                    scannedInfoBox.setVisible(false);
                    registerNewBtn.setVisible(true);
                    registerNewBtn.setManaged(true);
                }
                packSizeField.setText(String.valueOf(it.getPackSize() > 0 ? it.getPackSize() : 1));
                purchasePriceField.setText(plainOrEmpty(it.getPurchasePrice()));
                if (it.getMrp() != null && it.getMrp().signum() > 0) mrpField.setText(plainOrEmpty(it.getMrp()));   // else worked out from the rate
                qtyField.setText(plainOrEmpty(it.getQuantity()));
                bonusQtyField.setText(it.getBonusQuantity() != null ? it.getBonusQuantity().stripTrailingZeros().toPlainString() : "0");
                // discount and each tax back as typed: by amount when the bill's amount was kept, else by %
                discountField.clear(); discountAmtField.clear(); advanceTaxField.clear(); advanceTaxAmtField.clear();
                taxField.clear(); taxAmtField.clear(); furtherTaxField.clear(); furtherTaxAmtField.clear();
                discountByAmount = false; advanceTaxByAmount = false;
                salesTaxByAmount = false; furtherTaxByAmount = false;
                discountField.setText(it.getDiscountPercent() != null && it.getDiscountPercent().signum() > 0
                        ? text(it.getDiscountPercent()) : "");
                if (it.getDiscountAmount() != null) discountAmtField.setText(text(it.getDiscountAmount()));
                advanceTaxField.setText(it.getAdvanceTaxPercent() != null ? text(it.getAdvanceTaxPercent()) : "");
                if (it.getAdvanceTaxAmount() != null) advanceTaxAmtField.setText(text(it.getAdvanceTaxAmount()));
                taxField.setText(it.getTaxPercent() != null && it.getTaxPercent().signum() > 0
                        ? it.getTaxPercent().stripTrailingZeros().toPlainString() : "");
                if (it.getSalesTaxAmount() != null) taxAmtField.setText(text(it.getSalesTaxAmount()));
                furtherTaxField.setText(it.getFurtherTaxPercent() != null && it.getFurtherTaxPercent().signum() > 0
                        ? text(it.getFurtherTaxPercent()) : "");
                if (it.getFurtherTaxAmount() != null) furtherTaxAmtField.setText(text(it.getFurtherTaxAmount()));
                batchField.setText(it.getBatchNumber() != null ? it.getBatchNumber() : "");
                expiryField.setText(it.getExpiryDate() != null ? it.getExpiryDate().format(DateTimeFormatter.ofPattern("MM/yy")) : "");
                mfgDateField.setText(it.getMfgDate() != null ? it.getMfgDate() : "");
                updateCalcStrip();
                if (med == null) {
                    // not recognised: its printed name in the search box, the close matches (if any) under it
                    medicineSearchField.requestFocus();
                    medicineSearchField.setText(searchText(scanned));
                    medicineSearchField.selectAll();
                    statusLabel.setText("\"" + it.getMedicineName() + "\" is not matched — pick the medicine, or Register New");
                    return;
                }
                qtyField.requestFocus();
                qtyField.selectAll();
                statusLabel.setText("Changing " + it.getMedicineName() + " — edit the values, then Update (Esc leaves it as it was).");
            });
        }, "purchase-edit-line").start();
    }

    private static String plainOrEmpty(BigDecimal v) {
        return v == null || v.signum() == 0 ? "" : v.stripTrailingZeros().toPlainString();
    }

    @FXML
    private void handleAddItem() {
        if (selectedMedicine == null) {
            AlertUtil.warn("Select Medicine", "Search and select a medicine first.");
            return;
        }
        try {
            int        pack  = parseInt(packSizeField.getText(), 1);
            BigDecimal price = parseDec(purchasePriceField.getText());
            BigDecimal qty   = parseDec(qtyField.getText());
            BigDecimal bonus = parseDec(bonusQtyField.getText());

            boolean freeGoods = scan != null && qty.signum() == 0 && bonus.signum() > 0;   // a bonus-only line of a bill
            if (!freeGoods && qty.compareTo(BigDecimal.ZERO) <= 0) {
                AlertUtil.warn("Qty", "Quantity must be > 0"); return;
            }
            if (!freeGoods && price.compareTo(BigDecimal.ZERO) <= 0) {
                AlertUtil.warn("Price", "Purchase price must be > 0"); return;
            }
            BigDecimal hundred = BigDecimal.valueOf(100);
            PurchaseItem taxes = entryLine();
            BigDecimal disc = taxes.getDiscountPercent() != null ? taxes.getDiscountPercent() : BigDecimal.ZERO;
            if (taxes.getDiscount().signum() < 0 || taxes.getDiscount().compareTo(taxes.getTpAmount()) > 0
                    || disc.signum() < 0 || disc.compareTo(hundred) > 0) {
                AlertUtil.warn("Discount", "Discount must be between 0 and 100 % of Qty × TP.");
                (discountByAmount ? discountAmtField : discountField).requestFocus(); return;
            }
            BigDecimal adv = taxes.getAdvanceTaxPercent() != null ? taxes.getAdvanceTaxPercent() : BigDecimal.ZERO;
            if (taxes.getAdvanceTax().signum() < 0 || adv.signum() < 0 || adv.compareTo(hundred) > 0) {
                AlertUtil.warn("Advance Tax", "Advance Tax must be between 0 and 100 % of the amount.");
                (advanceTaxByAmount ? advanceTaxAmtField : advanceTaxField).requestFocus(); return;
            }
            BigDecimal tax = taxes.getTaxPercent() != null ? taxes.getTaxPercent() : BigDecimal.ZERO;
            BigDecimal furtherTax = taxes.getFurtherTaxPercent() != null ? taxes.getFurtherTaxPercent() : BigDecimal.ZERO;
            if (taxes.getSalesTax().signum() < 0 || tax.signum() < 0 || tax.compareTo(hundred) > 0) {
                AlertUtil.warn("Sales Tax", "Sales Tax must be between 0 and 100 % of the amount.");
                (salesTaxByAmount ? taxAmtField : taxField).requestFocus(); return;
            }
            if (taxes.getFurtherTax().signum() < 0 || furtherTax.signum() < 0 || furtherTax.compareTo(hundred) > 0) {
                AlertUtil.warn("Further Tax", "Further Tax must be between 0 and 100 % of the amount.");
                (furtherTaxByAmount ? furtherTaxAmtField : furtherTaxField).requestFocus(); return;
            }

            // MRP = TP / 0.85 (auto if blank)
            BigDecimal mrp = parseDec(mrpField.getText());
            if (mrp.compareTo(BigDecimal.ZERO) <= 0)
                mrp = price.divide(new BigDecimal("0.85"), 2, RoundingMode.HALF_UP);

            // ── Batch and expiry checks ──
            String batchNo = BatchRules.normaliseBatchNo(batchField.getText());
            LocalDate expiry = BatchRules.parseMonthYear(expiryField.getText());
            if (expiry == null) {
                AlertUtil.warn("Expiry", "Enter the expiry printed on the pack as month/year, e.g. 03/27.");
                expiryField.requestFocus(); return;
            }
            switch (BatchRules.checkPurchaseExpiry(expiry, LocalDate.now())) {
                case PAST -> {
                    AlertUtil.warn("Expired", "Expiry " + BatchRules.formatMonthYear(expiry)
                        + " has already passed. Expired stock cannot be received — return it to the distributor.");
                    expiryField.requestFocus(); return;
                }
                case SHORT -> {
                    if (!AlertUtil.confirm("Short expiry", selectedMedicine.getName() + " expires "
                            + BatchRules.formatMonthYear(expiry) + " — less than " + BatchRules.SHORT_EXPIRY_MONTHS
                            + " months away.\nAccept this stock anyway?")) return;
                }
                default -> { }
            }
            boolean correctExpiry = false;
            if (!batchNo.isEmpty()) {
                MedicineBatch other = null;
                for (MedicineBatch b : medicineDAO.findBatchesByNumber(selectedMedicine.getId(), batchNo)) {
                    if (!expiry.equals(b.getExpiryDate())) { other = b; break; }
                }
                for (PurchaseItem p : items) {   // same batch typed twice on this invoice
                    if (p == replacing) continue;
                    if (p.getMedicineId() == selectedMedicine.getId() && batchNo.equals(p.getBatchNumber())
                            && p.getExpiryDate() != null && !expiry.equals(p.getExpiryDate())) {
                        AlertUtil.warn("Batch", "Batch " + batchNo + " is already on this invoice with expiry "
                            + BatchRules.formatMonthYear(p.getExpiryDate()) + ". One batch has one expiry.");
                        return;
                    }
                }
                if (other != null) {
                    ButtonType same = new ButtonType("Same batch — correct expiry", ButtonBar.ButtonData.YES);
                    ButtonType diff = new ButtonType("Different batch", ButtonBar.ButtonData.NO);
                    Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                        "Batch " + batchNo + " of " + selectedMedicine.getName() + " is already in stock with expiry "
                        + BatchRules.formatMonthYear(other.getExpiryDate()) + " (" + other.getQuantity().stripTrailingZeros().toPlainString()
                        + " packs).\nYou entered " + BatchRules.formatMonthYear(expiry) + ".\n\n"
                        + "Same batch, correct the expiry to " + BatchRules.formatMonthYear(expiry) + "?",
                        same, diff, ButtonType.CANCEL);
                    a.setHeaderText("Same batch number, different expiry");
                    java.util.Optional<ButtonType> r = a.showAndWait();
                    if (r.isEmpty() || r.get() == ButtonType.CANCEL) return;
                    correctExpiry = r.get() == same;
                }
            }

            PurchaseItem item = new PurchaseItem();
            item.setCorrectExpiry(correctExpiry);
            item.setMedicineId(selectedMedicine.getId());
            item.setMedicineName(selectedMedicine.getName());
            item.setPackSize(pack);
            item.setPurchasePrice(price);
            item.setQuantity(qty);
            item.setBonusQuantity(bonus);
            item.setDiscountPercent(disc);
            item.setDiscountAmount(taxes.getDiscountAmount());
            item.setAdvanceTaxPercent(adv.signum() == 0 ? null : adv);
            item.setAdvanceTaxAmount(taxes.getAdvanceTaxAmount());
            item.setTaxPercent(tax);
            item.setFurtherTaxPercent(furtherTax.signum() == 0 ? null : furtherTax);
            // a tax typed as an amount is kept to the paisa; one typed as % is worked out from it
            item.setSalesTaxAmount(taxes.getSalesTaxAmount());
            item.setFurtherTaxAmount(taxes.getFurtherTaxAmount());
            item.setBatchNumber(batchNo);
            item.setMfgDate(mfgDateField.getText().trim());
            item.setExpiryDate(expiry);
            item.setSalePrice(mrp);   // sale price = MRP
            item.setMrp(mrp);
            item.setTotalAmount(item.getNetAmount());
            item.setCompanyName(selectedMedicine.getManufacturer() != null ? selectedMedicine.getManufacturer() : "");

            int at = replacing == null ? -1 : items.indexOf(replacing);
            boolean updated = at >= 0;
            putOnScan(replacing, item);
            if (updated) items.set(at, item); else items.add(item);
            replacing = null;
            recalcTotals();
            clearItemRow();
            if (updated) { itemsTable.getSelectionModel().select(at); itemsTable.scrollTo(Math.max(0, at - 3)); }
            statusLabel.setText((updated ? "Updated: " : "Added: ") + item.getMedicineName()
                + "  ×" + qty.toPlainString() + " packs  →  "
                + item.getTotalUnits().toPlainString() + " units  |  Net Rs." + item.getNetAmount());
        } catch (NumberFormatException ex) {
            AlertUtil.error("Invalid Input", "Check Pack Size, Price, Qty, and Discount fields.");
        } catch (java.sql.SQLException ex) {
            AlertUtil.error("Batch check failed", ex.getMessage());
        }
    }

    @FXML
    private void handleRemoveItem() {
        PurchaseItem sel = itemsTable.getSelectionModel().getSelectedItem();
        if (sel == null) return;
        items.remove(sel);
        scanLines.remove(sel);
        if (sel == replacing) clearItemRow();
        recalcTotals();
    }

    // ── Totals ─────────────────────────────────────────────────────────────────

    /** Invoice totals: each line's discount, Sales Tax, Further Tax and Advance Tax, added up. */
    record Totals(BigDecimal subtotal, BigDecimal discount, BigDecimal salesTax, BigDecimal furtherTax,
                  BigDecimal advanceTax, BigDecimal total) {
        /** Every tax on the invoice: Sales Tax + Further Tax + Advance Tax of the lines. */
        BigDecimal tax() { return salesTax.add(furtherTax).add(advanceTax); }
    }

    static Totals totals(List<PurchaseItem> lines) {
        BigDecimal sub = BigDecimal.ZERO, disc = BigDecimal.ZERO, net = BigDecimal.ZERO;
        BigDecimal sales = BigDecimal.ZERO, further = BigDecimal.ZERO, advance = BigDecimal.ZERO;
        for (PurchaseItem i : lines) {
            sub = sub.add(i.getTpAmount());
            disc = disc.add(i.getDiscount());
            sales = sales.add(i.getSalesTax());
            further = further.add(i.getFurtherTax());
            advance = advance.add(i.getAdvanceTax());
            net = net.add(i.getNetAmount());
        }
        RoundingMode h = RoundingMode.HALF_UP;
        return new Totals(sub.setScale(2, h), disc.setScale(2, h), sales.setScale(2, h),
                further.setScale(2, h), advance.setScale(2, h), net.setScale(2, h));
    }

    /**
     * Purchases saved before Advance Tax was a column kept it as one figure on the bill. When such a
     * purchase is opened for changes, that leftover tax is shared out to its lines (as rupees, in
     * proportion to each line's amount, the last line taking the paisa left over), so the total stays as saved.
     */
    static void spreadBillTax(List<PurchaseItem> lines, BigDecimal savedTax) {
        if (lines.isEmpty() || savedTax == null) return;
        Totals t = totals(lines);
        BigDecimal left = savedTax.subtract(t.tax()).setScale(2, RoundingMode.HALF_UP);
        if (left.compareTo(new BigDecimal("0.01")) < 0) return;
        BigDecimal base = t.total();
        BigDecimal given = BigDecimal.ZERO;
        for (int k = 0; k < lines.size(); k++) {
            PurchaseItem i = lines.get(k);
            boolean last = k == lines.size() - 1;
            BigDecimal share = last ? left.subtract(given)
                    : base.signum() <= 0 ? BigDecimal.ZERO
                    : left.multiply(i.getNetAmount()).divide(base, 2, RoundingMode.HALF_UP);
            given = given.add(share);
            BigDecimal amt = i.getAdvanceTax().add(share);
            i.setAdvanceTaxAmount(amt);
            i.setAdvanceTaxPercent(percentOf(amt, i.getAdvanceTaxBase()));
        }
    }

    /** The lines, plus what a scanned bill charges or takes off for the whole invoice. */
    private Totals currentTotals() {
        Totals t = totals(items);
        if (scan == null) return t;
        BigDecimal charges = nz(scan.billExtraCharges), off = nz(scan.billInvoiceDiscount);
        return new Totals(t.subtotal(), t.discount().add(off), t.salesTax(), t.furtherTax(), t.advanceTax().add(charges),
                t.total().add(charges).subtract(off));
    }

    private void recalcTotals() {
        Totals t = currentTotals();
        subtotalLabel.setText(String.format("Rs. %.2f", t.subtotal()));
        discountAmtLabel.setText(String.format("Rs. %.2f", t.discount()));
        salesTaxTotalLabel.setText(String.format("Rs. %.2f", t.salesTax()));
        furtherTaxTotalLabel.setText(String.format("Rs. %.2f", t.furtherTax()));
        advanceTaxTotalLabel.setText(String.format("Rs. %.2f", t.advanceTax()));
        taxAmtLabel.setText(String.format("Rs. %.2f", t.tax()));
        totalLabel.setText(String.format("Rs. %.2f", t.total()));
        if (scan != null && !loadingScan) scanChanged();
        itemsTable.refresh();
        recalcBalance();
    }

    /** "17% · Rs 45.90", or "—" when the line has none of this tax. */
    private static String taxCell(BigDecimal pct, BigDecimal amount) {
        if (amount == null || amount.signum() == 0) return "—";
        return (pct != null && pct.signum() > 0 ? pct.stripTrailingZeros().toPlainString() + "% · " : "")
                + amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private void recalcBalance() {
        try {
            BigDecimal total = parseLabelDec(totalLabel.getText());
            BigDecimal paid  = amountPaidField.getText().isBlank() ? BigDecimal.ZERO
                             : new BigDecimal(amountPaidField.getText().trim());
            BigDecimal bal   = total.subtract(paid);
            balanceLabel.setText(String.format("Rs. %.2f", bal));
            Styles.set(balanceLabel, "fw-bold", "fs-14", bal.compareTo(BigDecimal.ZERO) > 0 ? "fg-danger" : "fg-success");
        } catch (Exception ignored) {}
    }

    // ── Save ───────────────────────────────────────────────────────────────────

    @FXML
    private void handleSavePurchase() {
        if (items.isEmpty()) { AlertUtil.warn("Empty", "Add at least one item."); return; }
        if (replacing != null) {
            AlertUtil.warn("Line open", "\"" + replacing.getMedicineName() + "\" is still being changed: press Update first (or Esc to leave it as it was).");
            return;
        }
        if (scan != null) { saveScan(); return; }
        try {
            Totals t = currentTotals();
            BigDecimal net     = t.total();
            BigDecimal paid   = amountPaidField.getText().isBlank() ? BigDecimal.ZERO
                               : new BigDecimal(amountPaidField.getText().trim());
            Supplier sup = supplierCombo.getValue();

            Purchase p = new Purchase();
            p.setPurchaseDate(LocalDateTime.of(purchaseDatePicker.getValue(), java.time.LocalTime.now()));
            if (sup != null) { p.setSupplierId(sup.getId()); p.setSupplierName(sup.getName()); }
            p.setInvoiceRef(invoiceRefField.getText().trim());
            p.setSubtotal(t.subtotal());
            p.setDiscountAmount(t.discount());
            p.setTaxAmount(t.tax());
            p.setTotalAmount(net);
            p.setAmountPaid(paid);
            p.setPaymentMethod(paymentCombo.getValue());
            p.setStatus(paid.compareTo(net) >= 0 ? "RECEIVED" : "PARTIAL");
            p.setNotes(notesField.getText().trim());
            p.setItems(new java.util.ArrayList<>(items));

            if (editing != null) {
                p.setId(editing.getId());
                p.setPurchaseNumber(editing.getPurchaseNumber());
                BigDecimal before = editing.getTotalAmount() != null ? editing.getTotalAmount() : BigDecimal.ZERO;
                if (!AlertUtil.confirm("Save Changes", "Save the changes to purchase " + editing.getPurchaseNumber() + "?\n\n"
                        + String.format("Total: Rs. %.2f  →  Rs. %.2f", before, net) + "\n"
                        + "Only the differences change stock: added or increased lines come in, "
                        + "removed or reduced lines go out of their batch. The distributor's balance follows.")) return;
                purchaseDAO.revise(p);
                statusLabel.setText("Updated: " + p.getPurchaseNumber()
                    + "  |  Net Payable: Rs. " + String.format("%.2f", net));
                AlertUtil.info("Saved", "Purchase " + p.getPurchaseNumber() + " updated.");
                boolean goBack = editOpenedFromElsewhere;
                clearAll();
                loadHistory();
                if (goBack) com.medstore.util.Shell.goBack(itemsTable);
                return;
            }

            purchaseDAO.save(p);
            statusLabel.setText("Saved: " + p.getPurchaseNumber()
                + "  |  Net Payable: Rs. " + String.format("%.2f", net));
            loadHistory();
            clearAll();
        } catch (Exception e) {
            AlertUtil.error("Save Error", e.getMessage());
            log.error("Save purchase failed", e);
        }
    }

    @FXML private void handleNewPurchase() {
        if (scan == null) { clearAll(); return; }
        ButtonType keep = new ButtonType("Close, finish later", ButtonBar.ButtonData.YES);
        ButtonType delete = new ButtonType("Delete scanned bill", ButtonBar.ButtonData.NO);
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Close scanned bill #" + scan.scanId + "?\n\nYour changes are kept under "
                + "Scan bill → Unfinished scanned bills. Nothing has been added to stock.", keep, delete, ButtonType.CANCEL);
        a.setHeaderText(null);
        a.setTitle("Scanned bill");
        ButtonType answer = a.showAndWait().orElse(ButtonType.CANCEL);
        if (answer == ButtonType.CANCEL) return;
        long id = scan.scanId;
        if (answer == delete) {
            scanTimer.stop();
            inBackground(() -> scanService.deleteDraft(id), "Not deleted");
        } else {
            keepScan();
        }
        clearAll();
    }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private void clearItemRow() {
        boolean wasChanging = replacing != null;
        replacing = null;
        addItemBtn.setText("Add");
        if (wasChanging && scan != null) scanTimer.playFromStart();   // an answer that arrived meanwhile was skipped
        selectedMedicine = null;
        medSearch.clear();
        packSizeField.setText("1");
        discountField.clear();
        discountAmtField.clear();
        taxField.clear();
        taxAmtField.clear();
        furtherTaxField.clear();
        furtherTaxAmtField.clear();
        advanceTaxAmtField.clear();
        advanceTaxField.setText(defaultAdvanceTax);   // Settings → default purchase Advance Tax
        discountByAmount = false;
        salesTaxByAmount = false;
        furtherTaxByAmount = false;
        advanceTaxByAmount = false;
        qtyField.clear();
        bonusQtyField.setText("0");
        purchasePriceField.clear();
        mfgDateField.clear();
        batchField.clear();
        expiryField.clear();
        mrpField.clear();
        calcMrp.setText("—");
        calcTotalQty.setText("—");
        calcAmount.setText("—");
        Styles.set(medicineSearchField);
        scannedInfoBox.setManaged(false);
        scannedInfoBox.setVisible(false);
        registerNewBtn.setVisible(false);
        registerNewBtn.setManaged(false);
        if (scan != null) roomForLines(true);
        medicineSearchField.requestFocus();
    }

    // ── Revising a saved purchase ──────────────────────────────────────────────

    /** Purchase waiting for this screen to open in edit mode (see startEdit). */
    private static volatile Purchase pendingEdit;
    /** The saved purchase being revised; null while entering a new one. */
    private Purchase editing;

    /**
     * Opens a saved purchase (with its lines) for changes under the same number: add medicines,
     * change or remove lines, then Save Changes. Picked up by the Purchase screen opened next.
     */
    public static void startEdit(Purchase p) {
        pendingEdit = p;
        pendingFromElsewhere = true;
    }

    private static volatile boolean pendingFromElsewhere;
    /** Opened from another screen (Purchase Analytics): Save goes back there. */
    private boolean editOpenedFromElsewhere;

    private void applyPendingEdit() {
        Purchase p = pendingEdit;
        pendingEdit = null;
        if (p == null) return;
        boolean fromElsewhere = pendingFromElsewhere;
        pendingFromElsewhere = false;
        if (!items.isEmpty() && editing == null && fromElsewhere && !AlertUtil.confirm("Edit purchase",
                "The purchase being entered here has " + items.size() + " line(s) not saved yet. Discard them and open "
                + p.getPurchaseNumber() + "?")) { com.medstore.util.Shell.goBack(itemsTable); return; }
        clearAll();
        editing = p;
        editOpenedFromElsewhere = fromElsewhere;
        Supplier s = null;
        for (Supplier x : supplierCombo.getItems()) if (x.getId() == p.getSupplierId()) s = x;
        if (s == null && p.getSupplierId() > 0) { s = new Supplier(); s.setId(p.getSupplierId()); s.setName(p.getSupplierName()); }
        supplierCombo.setValue(s);
        supplierCombo.setDisable(true);
        invoiceRefField.setText(p.getInvoiceRef() != null ? p.getInvoiceRef() : "");
        if (p.getPurchaseDate() != null) purchaseDatePicker.setValue(p.getPurchaseDate().toLocalDate());
        purchaseDatePicker.setDisable(true);
        if (p.getPaymentMethod() != null) paymentCombo.setValue(p.getPaymentMethod());
        notesField.setText(p.getNotes() != null ? p.getNotes() : "");
        for (PurchaseItem it : p.getItems()) {
            if (it.getPackSize() <= 0) it.setPackSize(1);
            it.setTotalAmount(it.getNetAmount());
        }
        // Saved before Advance Tax was per line: its bill-level tax goes onto the lines, total unchanged
        spreadBillTax(p.getItems(), p.getTaxAmount());
        for (PurchaseItem it : p.getItems()) it.setTotalAmount(it.getNetAmount());
        items.setAll(p.getItems());
        amountPaidField.setText(p.getAmountPaid() != null ? p.getAmountPaid().stripTrailingZeros().toPlainString() : "0");
        recalcTotals();
        if (savePurchaseBtn != null) savePurchaseBtn.setText("Save Changes");
        statusLabel.setText("Editing purchase " + p.getPurchaseNumber() + " — add medicines, remove a line with Remove Selected, "
                + "then Save Changes.");
        medicineSearchField.requestFocus();
    }

    private void clearAll() {
        editing = null;
        scan = null;
        scanTimer.stop();
        scanLines.clear();
        scanIssues = List.of();
        showScanBar();
        editOpenedFromElsewhere = false;
        supplierCombo.setDisable(false);
        purchaseDatePicker.setDisable(false);
        if (savePurchaseBtn != null) savePurchaseBtn.setText("Save Purchase");
        items.clear();
        supplierCombo.setValue(null);
        invoiceRefField.clear();
        purchaseDatePicker.setValue(LocalDate.now());
        paymentCombo.setValue("CREDIT");
        amountPaidField.clear();
        notesField.clear();
        subtotalLabel.setText("Rs. 0.00");
        discountAmtLabel.setText("Rs. 0.00");
        salesTaxTotalLabel.setText("Rs. 0.00");
        furtherTaxTotalLabel.setText("Rs. 0.00");
        advanceTaxTotalLabel.setText("Rs. 0.00");
        taxAmtLabel.setText("Rs. 0.00");
        totalLabel.setText("Rs. 0.00");
        balanceLabel.setText("Rs. 0.00");
        clearItemRow();
    }

    private int parseInt(String s, int def) {
        if (s == null || s.isBlank()) return def;
        try { int v = Integer.parseInt(s.trim()); return v > 0 ? v : def; }
        catch (Exception e) { return def; }
    }

    private BigDecimal parseDec(String s) {
        if (s == null || s.isBlank()) return BigDecimal.ZERO;
        try { return new BigDecimal(s.trim()); }
        catch (Exception e) { return BigDecimal.ZERO; }
    }

    private BigDecimal parseLabelDec(String text) {
        try { return new BigDecimal(text.replace("Rs.", "").trim()); }
        catch (Exception e) { return BigDecimal.ZERO; }
    }

    @FXML
    private void handleRegisterNewMedicine() {
        String searchText = medicineSearchField.getText().trim();

        Dialog<Medicine> dlg = new Dialog<>();
        dlg.setTitle("Register New Medicine");
        dlg.setHeaderText("Register new product in inventory");

        javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
        grid.setHgap(10); grid.setVgap(8);

        TextField nameF  = new TextField(searchText); nameF.setPrefWidth(200);
        BillDraft.Line onBill = replacing == null ? null : scanLines.get(replacing);
        TextField mfgF   = new TextField(onBill != null && onBill.company != null ? onBill.company : "");
        mfgF.setPromptText("Type to search, e.g. getz");
        // Company: type and the registered companies drop down, ↓ ↑ Enter takes one (a new name can still be typed)
        java.util.List<String> companyNames = new java.util.concurrent.CopyOnWriteArrayList<>();
        com.medstore.util.SuggestBox.attach(mfgF, () -> companyNames, s -> {});
        Thread loadCompanies = new Thread(() -> {
            try { companyNames.addAll(new com.medstore.dao.CompanyDAO().findAllNames()); }
            catch (Exception ex) { log.warn("Could not load company names: {}", ex.getMessage()); }
        }, "company-names");
        loadCompanies.setDaemon(true);
        loadCompanies.start();
        TextField salePF = new TextField();
        TextField mrpF   = new TextField(onBill != null ? mrpField.getText() : "");
        if (onBill != null) salePF.setText(mrpField.getText());
        TextField packF  = new TextField(onBill != null && onBill.newPackSize > 0 ? String.valueOf(onBill.newPackSize) : "1");

        grid.add(new Label("Name *"),    0, 0); grid.add(nameF,  1, 0);
        grid.add(new Label("Company"),   0, 1); grid.add(mfgF,   1, 1);
        grid.add(new Label("Sale Price"),   0, 2); grid.add(salePF, 1, 2);
        grid.add(new Label("MRP"),          0, 3); grid.add(mrpF,   1, 3);
        grid.add(new Label("Pack Size"),    0, 4); grid.add(packF,  1, 4);

        dlg.getDialogPane().setContent(grid);
        dlg.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);

        dlg.setResultConverter(btn -> {
            if (btn == ButtonType.OK) {
                String name = nameF.getText().trim();
                if (name.isEmpty()) return null;
                Medicine m = new Medicine();
                m.setName(name);
                m.setActive(true);
                m.setManufacturer(mfgF.getText().trim());
                m.setPurchasePrice(parseDec(purchasePriceField.getText()));   // the server needs every price: 0 when not known
                m.setSalePrice(BigDecimal.ZERO);
                m.setMrp(BigDecimal.ZERO);
                try { m.setSalePrice(new BigDecimal(salePF.getText().trim())); } catch (Exception ignored) {}
                try { m.setMrp(new BigDecimal(mrpF.getText().trim())); } catch (Exception ignored) {}
                try { m.setPackSize(Integer.parseInt(packF.getText().trim())); }
                catch (Exception e) { m.setPackSize(1); }
                if (supplierCombo.getValue() != null) {
                    m.setSupplierId(supplierCombo.getValue().getId());
                    if (m.getManufacturer().isEmpty() && supplierCombo.getValue().getCompanyName() != null) {
                        m.setManufacturer(supplierCombo.getValue().getCompanyName());
                    }
                }
                return m;
            }
            return null;
        });

        dlg.showAndWait().ifPresent(newMed -> {
            if (newMed == null || newMed.getName().isEmpty()) return;
            new Thread(() -> {
                try {
                    long newId = medicineDAO.insert(newMed);
                    newMed.setId(newId);
                    newMed.setStockQuantity(BigDecimal.ZERO);
                    Platform.runLater(() -> {
                        fillEntryRow(newMed);
                        statusLabel.setText("Registered new medicine: " + newMed.getName());
                    });
                } catch (Exception e) {
                    Platform.runLater(() -> AlertUtil.error("Register Error", e.getMessage()));
                }
            }, "register-medicine").start();
        });
    }

    // ── Bill photo scan ────────────────────────────────────────────────────────

    /**
     * Scan bill (F6): the photos / PDF are read into a draft whose lines then fill this screen, to be
     * checked, changed and saved like any purchase. Nothing reaches stock until Save Purchase.
     */
    @FXML
    private void handleScanBill() {
        if (!com.medstore.util.SessionManager.can(com.medstore.model.Permission.PURCHASE_SCAN)) return;
        BillReviewController.scanNew(statusLabel.getScene().getWindow(), this::loadHistory);
    }

    @FXML
    private void handleScanDrafts() {
        BillReviewController.chooseDraft(statusLabel.getScene().getWindow(), this::loadHistory);
    }

    // ── A scanned bill on this screen ──────────────────────────────────────────

    @FXML private javafx.scene.layout.HBox scanBar;
    @FXML private Label     scanTitle, scanRedPill, scanYellowPill, scanTotalsLabel;
    @FXML private Button    scanNextBtn, scanNewSupplierBtn;
    @FXML private TextField scanBillNetField, scanChargesField;

    private static final com.google.gson.Gson GSON = com.medstore.rpc.Json.gson();
    private static java.lang.ref.WeakReference<PurchaseController> live = new java.lang.ref.WeakReference<>(null);
    /** A read bill waiting for this screen to show it. */
    private static BillDraft pendingScan;

    private final com.medstore.service.PurchaseScanService scanService = new com.medstore.service.PurchaseScanService();
    /** The scanned bill whose lines are in the table; null for a purchase typed by hand. */
    private BillDraft scan;
    /** Each table line's line on the scanned bill. */
    private final java.util.Map<PurchaseItem, BillDraft.Line> scanLines = new java.util.IdentityHashMap<>();
    private List<BillChecks.Issue> scanIssues = List.of();
    private boolean loadingScan, savingScan;
    private int scanVersion;
    /** Sends the corrections to the server shortly after the last change, so nothing is lost. */
    private final javafx.animation.PauseTransition scanTimer = new javafx.animation.PauseTransition(javafx.util.Duration.millis(1200));

    /** Shows a read bill on the Purchase screen (false when there is no main window to show it in). */
    static boolean startScan(com.medstore.util.Shell shell, BillDraft d) {
        if (shell == null) return false;
        pendingScan = d;
        PurchaseController c = live.get();
        if (c != null && c.itemsTable.getScene() != null) { c.applyPendingScan(); return true; }
        if (shell.openInstead("purchase.fxml", "Purchase Invoice") != null) return true;
        pendingScan = null;
        return false;
    }

    /** The same bill was changed, saved or deleted on its photo screen. */
    static void scanLeft(BillDraft d) {
        PurchaseController c = live.get();
        if (c == null || c.scan == null || c.scan.scanId != d.scanId) return;
        if (BillDraft.STATUS_DRAFT.equals(d.status)) c.loadScan(d); else c.clearAll();
    }

    private void setupScan() {
        live = new java.lang.ref.WeakReference<>(this);
        if (pendingScan != null) Platform.runLater(this::applyPendingScan);
        com.medstore.util.ScreenRefresh.whenShownAgain(itemsTable, () -> { if (pendingScan != null) Platform.runLater(this::applyPendingScan); });
        scanTimer.setOnFinished(e -> syncScan());
        ChangeListener<Object> header = (o, a, b) -> { if (scan != null && !loadingScan) scanChanged(); };
        supplierCombo.valueProperty().addListener(header);
        invoiceRefField.textProperty().addListener(header);
        purchaseDatePicker.valueProperty().addListener(header);
        paymentCombo.valueProperty().addListener(header);
        amountPaidField.textProperty().addListener(header);
        notesField.textProperty().addListener(header);
        ChangeListener<Object> money = (o, a, b) -> {
            if (scan == null || loadingScan) return;
            scan.billNet = money(scanBillNetField);
            scan.billExtraCharges = money(scanChargesField);
            recalcTotals();
        };
        scanBillNetField.textProperty().addListener(money);
        scanChargesField.textProperty().addListener(money);
        iColName.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String name, boolean empty) {
                super.updateItem(name, empty);
                setText(empty ? null : name);
                PurchaseItem it = empty || getTableRow() == null ? null : getTableRow().getItem();
                BillDraft.Line l = it == null ? null : scanLines.get(it);
                boolean unknown = l != null && l.medicineId <= 0 && !l.isConfirmed(BillDraft.Field.NEW_MEDICINE);
                getStyleClass().remove("scan-cell-red");
                if (unknown) getStyleClass().add("scan-cell-red");
                setTooltip(empty || name == null ? null : new Tooltip(l != null && l.nameOnBill != null && !l.nameOnBill.isBlank()
                        ? name + "\nOn the bill: " + l.nameOnBill : name));
            }
        });
    }

    private void applyPendingScan() {
        BillDraft d = pendingScan;
        pendingScan = null;
        if (d == null) return;
        if (scan == null && (!items.isEmpty() || editing != null) && !AlertUtil.confirm("Scanned bill",
                "The purchase being entered here has " + items.size() + " line(s) not saved yet. Discard them and open scanned bill #"
                + d.scanId + "?")) {
            statusLabel.setText("Scanned bill #" + d.scanId + " waits under Scan bill → Unfinished scanned bills");
            return;
        }
        if (scan != null && scan.scanId != d.scanId) keepScan();
        clearAll();
        loadScan(d);
        long red = scanLinesWith(BillChecks.Level.RED);
        statusLabel.setText("Scanned bill #" + d.scanId + ": " + items.size() + " items read"
                + (red > 0 ? " — fix the " + red + " red one" + (red == 1 ? "" : "s") + ", then Save Purchase" : " — check them, then Save Purchase"));
        if (red == 0) itemsTable.requestFocus();
        handleSelectWorst();
    }

    /** Puts the bill's details and lines in the boxes and the table. */
    private void loadScan(BillDraft d) {
        int sel = itemsTable.getSelectionModel().getSelectedIndex();
        loadingScan = true;
        try {
            scan = d;
            Supplier s = null;
            if (d.supplierId > 0) {
                for (Supplier x : supplierCombo.getItems()) if (x.getId() == d.supplierId) s = x;
                if (s == null) { s = new Supplier(); s.setId(d.supplierId); s.setName(d.supplierName); }
            }
            supplierCombo.setValue(s);
            put(invoiceRefField, d.invoiceNo);
            if (d.purchaseDate != null) purchaseDatePicker.setValue(d.purchaseDate);
            if (d.paymentMethod != null) paymentCombo.setValue(d.paymentMethod);
            if (!java.util.Objects.equals(money(amountPaidField), d.amountPaid)) put(amountPaidField, plainOrEmpty(d.amountPaid));
            put(notesField, d.notes);
            if (!java.util.Objects.equals(money(scanBillNetField), d.billNet)) put(scanBillNetField, plainOrEmpty(d.billNet));
            if (!java.util.Objects.equals(money(scanChargesField), d.billExtraCharges)) put(scanChargesField, plainOrEmpty(d.billExtraCharges));
            scanLines.clear();
            List<PurchaseItem> list = new java.util.ArrayList<>();
            for (BillDraft.Line l : d.lines) {
                PurchaseItem it = ScannedLines.item(l);
                scanLines.put(it, l);
                list.add(it);
            }
            items.setAll(list);
            checkScan();
            recalcTotals();
        } finally {
            loadingScan = false;
        }
        if (sel >= 0 && sel < items.size()) itemsTable.getSelectionModel().select(sel);
        showLineNote();
    }

    private static void put(TextField f, String text) {
        String t = text == null ? "" : text;
        if (!t.equals(f.getText())) f.setText(t);
    }

    private static BigDecimal money(TextField f) {
        return f.getText() == null ? null : blankOrDec(f.getText().replace(",", ""));
    }

    private static BigDecimal nz(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    /** The new or changed line {@code now} (in place of {@code was}) on the scanned bill. */
    private void putOnScan(PurchaseItem was, PurchaseItem now) {
        if (scan == null) return;
        BillDraft.Line l = was == null ? null : scanLines.remove(was);
        if (l == null) { scanLines.put(now, ScannedLines.added(now)); return; }
        boolean unknown = l.medicineId <= 0;
        ScannedLines.put(now, l);
        scanLines.put(now, l);
        if (!unknown || l.nameOnBill == null || l.nameOnBill.isBlank()) return;
        // the same name printed on other lines (another batch) is the same medicine
        for (int i = 0; i < items.size(); i++) {
            PurchaseItem p = items.get(i);
            BillDraft.Line x = scanLines.get(p);
            if (p == was || x == null || x.medicineId > 0 || !l.nameOnBill.equalsIgnoreCase(x.nameOnBill)) continue;
            x.medicineId = l.medicineId;
            x.medicineName = l.medicineName;
            x.medicineCompany = l.medicineCompany;
            x.packSize = l.packSize;
            x.match = BillDraft.MATCHED;
            x.matchedBy = "MANUAL";
            x.confirm(BillDraft.Field.MEDICINE);
            PurchaseItem same = ScannedLines.item(x);
            scanLines.remove(p);
            scanLines.put(same, x);
            items.set(i, same);
        }
    }

    /** The bill as it stands on the screen. */
    private BillDraft currentScan() {
        Supplier s = supplierCombo.getValue();
        if (s != null && s.getId() != scan.supplierId) {
            scan.supplierId = s.getId();
            scan.supplierName = s.getName();
            scan.createDistributor = false;
            scan.distributorMatch = BillDraft.MATCHED;
            scan.distributorMatchedBy = "MANUAL";
        }
        scan.invoiceNo = invoiceRefField.getText().trim();
        scan.purchaseDate = LocalDate.now().equals(purchaseDatePicker.getValue()) ? null : purchaseDatePicker.getValue();   // null = the day it is saved
        scan.paymentMethod = paymentCombo.getValue();
        scan.amountPaid = money(amountPaidField);
        scan.notes = notesField.getText().trim();
        List<BillDraft.Line> lines = new java.util.ArrayList<>();
        for (PurchaseItem it : items) {
            BillDraft.Line l = scanLines.computeIfAbsent(it, ScannedLines::added);
            l.no = lines.size() + 1;
            lines.add(l);
        }
        scan.lines = lines;
        return scan;
    }

    private BillDraft copyOfScan() { return GSON.fromJson(GSON.toJson(currentScan()), BillDraft.class); }

    private void scanChanged() {
        scanVersion++;
        checkScan();
        itemsTable.refresh();
        scanTimer.playFromStart();
    }

    private void checkScan() {
        scanIssues = BillChecks.check(currentScan(), LocalDate.now());
        showScanBar();
        showLineNote();
    }

    private BillChecks.Level scanLevel(PurchaseItem it) {
        BillDraft.Line l = scan == null ? null : scanLines.get(it);
        return l == null ? null : BillChecks.worst(scanIssues, l.no);
    }

    private long scanLinesWith(BillChecks.Level level) {
        return items.stream().filter(i -> scanLevel(i) == level).count();
    }

    private void showScanBar() {
        boolean on = scan != null;
        scanBar.setVisible(on);
        scanBar.setManaged(on);
        roomForLines(on);
        if (!on) { lineNoteLabel.setText(""); return; }
        scanTitle.setText("Scanned bill #" + scan.scanId
                + (scan.supplierId <= 0 && scan.distributorName != null ? " · " + scan.distributorName
                   + (scan.createDistributor ? " (new)" : "") : ""));
        long red = scanLinesWith(BillChecks.Level.RED), yellow = scanLinesWith(BillChecks.Level.YELLOW);
        scanRedPill.setText(red + " to fix");
        scanRedPill.setOpacity(red > 0 ? 1 : 0.45);
        scanYellowPill.setText(yellow + " to look at");
        scanYellowPill.setOpacity(yellow > 0 ? 1 : 0.45);
        scanNextBtn.setText(red > 0 ? "Next to fix" : "Next to check");
        scanNextBtn.setDisable(red + yellow == 0);
        boolean noSupplier = scan.supplierId <= 0 && com.medstore.util.SessionManager.access(com.medstore.model.Permission.MASTER_SUPPLIERS)
                == com.medstore.model.Permission.Access.FULL;
        scanNewSupplierBtn.setVisible(noSupplier);
        scanNewSupplierBtn.setManaged(noSupplier);
        scanTotalsLabel.getStyleClass().removeAll("scan-totals-ok", "scan-totals-bad");
        BigDecimal diff = BillChecks.difference(scan);
        if (scan.billNet == null || diff == null) {
            scanTotalsLabel.setText("Total not read");
        } else if (BillChecks.totalsMatch(scan)) {
            scanTotalsLabel.setText("✔ Matches the bill");
            scanTotalsLabel.getStyleClass().add("scan-totals-ok");
        } else {
            scanTotalsLabel.setText("Rs " + BillChecks.money(diff.abs()) + (diff.signum() > 0 ? " over the bill" : " under the bill"));
            scanTotalsLabel.getStyleClass().add("scan-totals-bad");
        }
    }

    @FXML private javafx.scene.layout.HBox headerBox, calcStrip;
    @FXML private Label headerIcon, headerSub;

    /**
     * A scanned bill has 10 to 45 lines at once: shorter rows, wide names, no columns the bill leaves
     * empty, and the running calculation only while a line is being typed. Back to normal without one.
     */
    private void roomForLines(boolean on) {
        for (javafx.scene.Node n : List.of(headerIcon, headerSub)) { n.setVisible(!on); n.setManaged(!on); }
        headerBox.getStyleClass().remove("scan-compact-header");
        itemsTable.getStyleClass().remove("scan-compact");
        if (on) { headerBox.getStyleClass().add("scan-compact-header"); itemsTable.getStyleClass().add("scan-compact"); }
        boolean strip = !on || replacing != null || selectedMedicine != null;
        calcStrip.setVisible(strip);
        calcStrip.setManaged(strip);
        show(iColMfgDate, !on || items.stream().anyMatch(i -> i.getMfgDate() != null && !i.getMfgDate().isBlank()));
        show(iColTotalQty, !on);
        show(iColDisc, !on || items.stream().anyMatch(i -> i.getDiscount().signum() != 0));
        show(iColTax, !on || items.stream().anyMatch(i -> i.getSalesTax().signum() != 0));
        show(iColFurtherTax, !on || items.stream().anyMatch(i -> i.getFurtherTax().signum() != 0));
        show(iColAdvanceTax, !on || items.stream().anyMatch(i -> i.getAdvanceTax().signum() != 0));
        double name = on ? 230 : 126;
        if (on != wideNames) {
            iColName.setPrefWidth(name);
            // the widths the other columns were given for the scanned bill (or before it) do not stay
            for (TableColumn<PurchaseItem, ?> c : itemsTable.getColumns()) {
                double w = c.getPrefWidth();
                c.setPrefWidth(w + 1);
                c.setPrefWidth(w);
            }
        }
        wideNames = on;
    }

    private boolean wideNames;

    private static void show(TableColumn<?, ?> c, boolean visible) { if (c.isVisible() != visible) c.setVisible(visible); }

    /** Under the table: what is wrong with the selected line, and the name the bill printed. */
    private void showLineNote() {
        PurchaseItem it = itemsTable.getSelectionModel().getSelectedItem();
        BillDraft.Line l = scan == null || it == null ? null : scanLines.get(it);
        lineNoteLabel.getStyleClass().removeAll("fg-danger", "fg-success", "scan-issue-yellow");
        if (l == null) { lineNoteLabel.setText(""); lineNoteLabel.setTooltip(null); return; }
        StringBuilder sb = new StringBuilder();
        for (BillChecks.Issue i : scanIssues) if (i.line == l.no) sb.append(sb.length() > 0 ? "  ·  " : "").append(i.text);
        BillChecks.Level level = scanLevel(it);
        lineNoteLabel.getStyleClass().add(level == null ? "fg-success" : level == BillChecks.Level.RED ? "fg-danger" : "scan-issue-yellow");
        String text = "Line " + l.no + (l.nameOnBill != null && !l.nameOnBill.isBlank() ? " (bill: " + l.nameOnBill + ")" : "") + ":  "
                + (sb.length() > 0 ? sb : "everything checks out");
        lineNoteLabel.setText(text);
        Tooltip whole = new Tooltip(text);
        whole.setWrapText(true);
        whole.setMaxWidth(520);
        lineNoteLabel.setTooltip(whole);
    }

    private void handleSelectWorst() {
        PurchaseItem next = nextScanLine();
        if (next == null) return;
        itemsTable.getSelectionModel().select(next);
        itemsTable.scrollTo(Math.max(0, items.indexOf(next) - 3));
    }

    /** The next red line after the selected one (round to the top), else the next yellow one. */
    private PurchaseItem nextScanLine() {
        int from = itemsTable.getSelectionModel().getSelectedIndex(), n = items.size();
        for (BillChecks.Level level : BillChecks.Level.values()) {
            for (int k = 1; k <= n; k++) {
                PurchaseItem it = items.get(Math.floorMod(from + k, n));
                if (scanLevel(it) == level) return it;
            }
        }
        return null;
    }

    @FXML private void handleNextScanLine() {
        PurchaseItem next = scan == null ? null : nextScanLine();
        if (next == null) return;
        itemsTable.getSelectionModel().select(next);
        itemsTable.scrollTo(Math.max(0, items.indexOf(next) - 3));
        editLine(next);
    }

    /** What to type in the search box for a name the reader could not match: its brand word. */
    static String searchText(BillDraft.Line l) {
        if (l == null) return "";
        String name = l.nameOnBill == null ? "" : l.nameOnBill.trim();
        return l.candidates != null && !l.candidates.isEmpty() ? name : name.split("\\s+")[0];
    }

    /** The close matches found for the scanned line in the entry row, while its printed name is in the search box. */
    private List<Medicine> closeMatches(String term) throws java.sql.SQLException {
        PurchaseItem it = replacing;
        BillDraft.Line l = it == null ? null : scanLines.get(it);
        if (l == null || l.medicineId > 0 || l.candidates.isEmpty() || !term.equals(searchText(l).trim())) return null;
        List<Medicine> found = new java.util.ArrayList<>();
        for (BillDraft.Choice c : l.candidates) medicineDAO.findById(c.id).ifPresent(found::add);
        return found.isEmpty() ? null : found;
    }

    /** Sends the corrections; the answer brings facts (last price, same batch in stock, bill entered before). */
    private void syncScan() {
        if (scan == null || savingScan) return;
        int version = scanVersion;
        long id = scan.scanId;
        BillDraft copy = copyOfScan();
        Thread t = new Thread(() -> {
            try {
                BillDraft fresh = scanService.refresh(copy);
                Platform.runLater(() -> {
                    if (scan != null && scan.scanId == id && version == scanVersion && replacing == null && !savingScan) loadScan(fresh);
                });
            } catch (Exception e) {
                log.warn("Scanned bill not synced: {}", e.getMessage());
                Platform.runLater(() -> statusLabel.setText("Changes not sent to the server yet: " + BillReviewController.message(e)));
            }
        }, "purchase-scan-sync");
        t.setDaemon(true);
        t.start();
    }

    /** Keeps the corrections of the bill that is leaving the screen. */
    private void keepScan() {
        scanTimer.stop();
        BillDraft copy = copyOfScan();
        inBackground(() -> scanService.refresh(copy), "Changes to scanned bill #" + copy.scanId + " not kept");
    }

    private interface Job { void run() throws Exception; }

    private static void inBackground(Job job, String failed) {
        Thread t = new Thread(() -> {
            try { job.run(); }
            catch (Exception e) { Platform.runLater(() -> AlertUtil.error(failed, BillReviewController.message(e))); }
        }, "purchase-scan-bg");
        t.setDaemon(true);
        t.start();
    }

    /** The bill beside its photo; changes made there come back here. */
    @FXML private void handleScanPhoto() {
        if (scan == null || savingScan) return;
        if (replacing != null) clearItemRow();
        scanTimer.stop();
        javafx.stage.Window window = itemsTable.getScene().getWindow();
        BillDraft copy = copyOfScan();
        scanBar.setDisable(true);
        Thread t = new Thread(() -> {
            BillDraft d = copy;
            String problem = null;
            try { d = scanService.refresh(copy); } catch (Exception e) { problem = BillReviewController.message(e); }
            BillDraft show = d;
            String why = problem;
            Platform.runLater(() -> {
                scanBar.setDisable(false);
                if (why != null) { AlertUtil.error("Bill photo", why); return; }
                BillReviewController.openReview(window, show, List.of(), this::loadHistory);
            });
        }, "purchase-scan-photo");
        t.setDaemon(true);
        t.start();
    }

    @FXML private void handleScanNewSupplier() {
        if (scan == null) return;
        TextInputDialog dlg = new TextInputDialog(scan.distributorName == null ? "" : scan.distributorName);
        dlg.setTitle("New distributor");
        dlg.setHeaderText("Add this distributor when the purchase is saved?"
                + (scan.distributorNtn != null ? "\nNTN " + scan.distributorNtn : "")
                + (scan.distributorPhone != null ? "\nPhone " + scan.distributorPhone : ""));
        dlg.setContentText("Name:");
        dlg.initOwner(itemsTable.getScene().getWindow());
        dlg.showAndWait().map(String::trim).filter(s -> !s.isEmpty()).ifPresent(name -> {
            scan.distributorName = name;
            scan.createDistributor = true;
            scan.supplierId = 0;
            scan.supplierName = null;
            scanChanged();
        });
    }

    /** Saves the scanned bill as a purchase, with the checks of a scanned bill (expiry, MRP, same bill twice). */
    private void saveScan() {
        if (savingScan) return;
        checkScan();
        List<BillChecks.Issue> red = scanIssues.stream().filter(i -> i.level == BillChecks.Level.RED
                && !BillDraft.Field.TOTALS.equals(i.field) && !BillDraft.Field.BILL_NET.equals(i.field)).toList();
        if (!red.isEmpty()) {
            StringBuilder sb = new StringBuilder("Please fix first:\n");
            red.stream().limit(8).forEach(i -> sb.append("\n• ").append(i));
            if (red.size() > 8) sb.append("\n… and ").append(red.size() - 8).append(" more");
            AlertUtil.warn("Not saved yet", sb.toString());
            handleSelectWorst();
            return;
        }
        BillDraft copy = copyOfScan();
        BigDecimal total = BillChecks.expectedTotal(copy);
        long look = scanLinesWith(BillChecks.Level.YELLOW);
        StringBuilder ask = new StringBuilder("Save ").append(items.size()).append(" items as a purchase of Rs ").append(BillChecks.money(total)).append("?");
        if (!BillChecks.totalsMatch(copy)) {
            if (copy.billNet == null || copy.billNet.signum() <= 0) {
                ask.append("\n\nThe bill's total was not read, so the items could not be checked against it.");
            } else {
                ask.append("\n\nThe bill's total reads Rs ").append(BillChecks.money(copy.billNet)).append(", a difference of Rs ")
                   .append(BillChecks.money(BillChecks.difference(copy).abs())).append(". Check that no item is missing or misread.");
                copy.notes = ((copy.notes == null || copy.notes.isBlank() ? "" : copy.notes + ". ")
                        + "Bill total read as Rs " + BillChecks.money(copy.billNet));
            }
            copy.billNet = total;       // the person saves what the items add up to
        }
        if (look > 0) ask.append("\n\n").append(look).append(" yellow line").append(look == 1 ? " is" : "s are").append(" not checked yet.");
        ask.append("\n\nStock, prices and the distributor's balance will be updated.");
        if (!AlertUtil.confirm("Save purchase", ask.toString())) return;

        savingScan = true;
        scanTimer.stop();
        savePurchaseBtn.setDisable(true);
        statusLabel.setText("Saving…");
        Thread t = new Thread(() -> {
            try {
                BillDraft done = scanService.confirm(copy);
                Platform.runLater(() -> {
                    savingScan = false;
                    savePurchaseBtn.setDisable(false);
                    clearAll();
                    loadHistory();
                    com.medstore.util.Toast.success(itemsTable, "Saved as purchase " + done.purchaseNumber
                            + " — stock, prices and the distributor's balance are updated.");
                });
                openNextScan();
            } catch (Exception e) {
                Platform.runLater(() -> {
                    savingScan = false;
                    savePurchaseBtn.setDisable(false);
                    statusLabel.setText("Not saved");
                    AlertUtil.error("Purchase not saved", BillReviewController.message(e));
                });
            }
        }, "purchase-scan-save");
        t.setDaemon(true);
        t.start();
    }

    /** A day's bills one after another: the next unfinished one opens after a save. */
    private void openNextScan() {
        try {
            List<BillDraft> open = scanService.findOpenDrafts();
            if (open.isEmpty()) return;
            BillDraft next = open.stream().filter(x -> BillDraft.STATUS_DRAFT.equals(x.status)).findFirst().orElse(open.get(0));
            Platform.runLater(() -> {
                if (itemsTable.getScene() == null || scan != null || !items.isEmpty()) return;
                BillReviewController.open(itemsTable.getScene().getWindow(), next, List.of(), this::loadHistory);
            });
        } catch (Exception e) {
            log.debug("Next scanned bill not found: {}", e.getMessage());
        }
    }
}
