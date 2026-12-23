package com.medstore.controller;

import com.medstore.config.AppConfig;
import com.medstore.dao.HospitalCustomerDAO;
import com.medstore.dao.HospitalInvoiceDAO;
import com.medstore.dao.MedicineDAO;
import com.medstore.model.*;
import com.medstore.service.HospitalPrintService;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

public class HospitalBillingController {

    private static final Logger log = LoggerFactory.getLogger(HospitalBillingController.class);

    // ── FXML ──────────────────────────────────────────────────────────────────
    @FXML private TextField   medSearchField;

    @FXML private TextField   descField;
    @FXML private TextField   pakSizeField;
    @FXML private TextField   mfgCompField;
    @FXML private ComboBox<MedicineBatch> batchCombo;
    @FXML private TextField   mfgDateField;
    @FXML private TextField   expDateField;
    @FXML private TextField   qtyField;
    @FXML private ComboBox<String> unitCombo;
    @FXML private TextField   rateField;

    @FXML private ComboBox<HospitalCustomer> customerCombo;
    @FXML private TextField   custAddressField;
    @FXML private TextField   custNtnField, storeNtnField;
    @FXML private Label       invNumberLabel;
    @FXML private DatePicker  invDatePicker;
    @FXML private TextField   refField;
    @FXML private TextField   challanField;
    @FXML private TextField   grnField;
    @FXML private TextArea    notesField;
    /** Print on bill: each optional column on its own (walk-in customers usually do not need them). */
    @FXML private CheckBox    showPakSizeCheck, showMfgCompCheck, showBatchNoCheck, showMfgDateCheck, showExpDateCheck;

    @FXML private TableView<HospitalInvoiceItem> itemsTable;
    @FXML private TableColumn<HospitalInvoiceItem, String> colSno;
    @FXML private TableColumn<HospitalInvoiceItem, String> colDesc;
    @FXML private TableColumn<HospitalInvoiceItem, String> colPakSize;
    @FXML private TableColumn<HospitalInvoiceItem, String> colMfgComp;
    @FXML private TableColumn<HospitalInvoiceItem, String> colBatch;
    @FXML private TableColumn<HospitalInvoiceItem, String> colMfgDate;
    @FXML private TableColumn<HospitalInvoiceItem, String> colExpDate;
    @FXML private TableColumn<HospitalInvoiceItem, String> colQty;
    @FXML private TableColumn<HospitalInvoiceItem, String> colRate;
    @FXML private TableColumn<HospitalInvoiceItem, String> colAmount;
    @FXML private TableColumn<HospitalInvoiceItem, Void>   colDel;

    @FXML private Button saveBtn;
    @FXML private Label subTotalLabel;
    @FXML private Label discAmtLabel;
    @FXML private Label taxAmtLabel;
    @FXML private Label totalLabel;
    @FXML private TextField discRateField;
    @FXML private TextField taxRateField;

    // ── State ─────────────────────────────────────────────────────────────────
    private final HospitalCustomerDAO custDAO    = new HospitalCustomerDAO();
    private final HospitalInvoiceDAO  invDAO     = new HospitalInvoiceDAO();
    private final MedicineDAO         medDAO     = new MedicineDAO();
    private final HospitalPrintService printSvc  = new HospitalPrintService();

    private final ObservableList<HospitalInvoiceItem> items = FXCollections.observableArrayList();
    private Medicine selectedMedicine = null;

    // ── Invoice from a quotation ──────────────────────────────────────────────
    /** Quotation waiting for this screen to open (see startFrom). */
    private static volatile Quotation pendingQuotation;
    private static java.lang.ref.WeakReference<HospitalBillingController> live = new java.lang.ref.WeakReference<>(null);
    /** Quoted lines by Quotation.matchKey: picking such a medicine fills the quoted rate and pak size. */
    private final java.util.Map<String, Quotation.Item> quoted = new java.util.HashMap<>();
    private String quotedNo;
    private String quotedCustomer;

    /**
     * Starts an invoice from a saved quotation: customer, reference and the quoted rates. Batches and
     * quantities are still chosen here, from stock, as for any invoice.
     */
    public static void startFrom(Quotation q) {
        pendingQuotation = q;
        HospitalBillingController c = live.get();
        if (c != null) Platform.runLater(c::applyPendingQuotation);
    }

    // ── Revising a saved invoice ──────────────────────────────────────────────
    /** Invoice waiting for this screen to open in edit mode (see startEdit). */
    private static volatile HospitalInvoice pendingEdit;
    /** The saved invoice being revised; null while making a new one. */
    private HospitalInvoice editing;

    /**
     * Opens a saved invoice for changes under the same number: add medicines, change or remove
     * lines, then Save Changes. Stock and the hospital's balance follow on the server.
     */
    public static void startEdit(HospitalInvoice inv) {
        pendingEdit = inv;
        // Picked up by the screen opened next (its own window), not one already open with other work
    }

    private void applyPendingEdit() {
        HospitalInvoice inv = pendingEdit;
        pendingEdit = null;
        if (inv == null) return;
        if (!items.isEmpty() && editing == null && !AlertUtil.confirm("Edit invoice",
                "The invoice being made here has " + items.size() + " line(s) not saved yet. Discard them and open invoice #"
                + inv.getInvoiceNumber() + "?")) { com.medstore.util.Shell.goBack(itemsTable); return; }
        handleClear();
        editing = inv;
        quotedCustomer = inv.getCustomerName();   // selected once the hospital list is loaded
        selectQuotedCustomer();
        customerCombo.setDisable(true);
        custAddressField.setText(inv.getCustomerAddress() != null ? inv.getCustomerAddress() : "");
        refField.setText(inv.getRefNumber() != null ? inv.getRefNumber() : "");
        challanField.setText(inv.getChallanNo() != null ? inv.getChallanNo() : "");
        grnField.setText(inv.getGrnNo() != null ? inv.getGrnNo() : "");
        notesField.setText(inv.getNotes() != null ? inv.getNotes() : "");
        setPrintColumns(inv);
        custNtnField.setText(inv.getCustomerNtn() != null ? inv.getCustomerNtn() : "");
        storeNtnField.setText(inv.getStoreNtn() != null ? inv.getStoreNtn() : settingsNtn());
        discRateField.setText(inv.getDiscountRate() != null ? inv.getDiscountRate().stripTrailingZeros().toPlainString() : "0");
        taxRateField.setText(inv.getTaxRate() != null ? inv.getTaxRate().stripTrailingZeros().toPlainString() : "0");
        if (inv.getInvoiceDate() != null) invDatePicker.setValue(inv.getInvoiceDate());
        invDatePicker.setDisable(true);
        items.addAll(inv.getItems());
        invNumberLabel.setText("#" + inv.getInvoiceNumber() + "  (editing)");
        if (saveBtn != null) saveBtn.setText("Save Changes");
        refreshTotals();
        medSearchField.requestFocus();
        com.medstore.util.Toast.info(itemsTable, "Editing invoice #" + inv.getInvoiceNumber()
            + ": add medicines, remove lines with ✕, then Save Changes (F10). Stock is adjusted when you save.");
    }

    private void applyPendingQuotation() {
        Quotation q = pendingQuotation;
        pendingQuotation = null;
        if (q == null) return;
        if (!items.isEmpty() && !AlertUtil.confirm("Invoice from quotation",
                "This invoice already has " + items.size() + " lines. Start again from " + q.quotationNo + "?")) return;
        handleClear();
        for (Quotation.Item it : q.items) quoted.putIfAbsent(Quotation.matchKey(it.medicineName), it);
        quotedNo = q.quotationNo;
        quotedCustomer = q.customerName;
        refField.setText(q.reference != null && !q.reference.isBlank() ? q.reference : q.quotationNo);
        notesField.setText("Against quotation " + q.quotationNo + " dated " + Quotation.date(q.quotationDate));
        selectQuotedCustomer();
        medSearchField.requestFocus();
        com.medstore.util.Toast.info(itemsTable, "Quotation " + q.quotationNo + ": the quoted rates of its " + q.items.size()
            + " medicines are filled in when you pick them. Choose batch and quantity as usual.");
    }

    /** Selects the hospital customer named on the quotation (once the list has loaded). */
    private void selectQuotedCustomer() {
        if (quotedCustomer == null || quotedCustomer.isBlank()) return;
        for (HospitalCustomer hc : customerCombo.getItems()) {
            if (hc.getName() != null && hc.getName().trim().equalsIgnoreCase(quotedCustomer.trim())) {
                customerCombo.setValue(hc);
                handleCustomerSelect();
                return;
            }
        }
    }

    // ── Init ──────────────────────────────────────────────────────────────────

    @FXML
    public void initialize() {
        setupItemsTable();
        setupBatchCombo();
        itemsTable.setItems(items);
        // The invoice table shows the batch columns only when they will be printed
        colPakSize.visibleProperty().bind(showPakSizeCheck.selectedProperty());
        colMfgComp.visibleProperty().bind(showMfgCompCheck.selectedProperty());
        colBatch.visibleProperty().bind(showBatchNoCheck.selectedProperty());
        colMfgDate.visibleProperty().bind(showMfgDateCheck.selectedProperty());
        colExpDate.visibleProperty().bind(showExpDateCheck.selectedProperty());
        invDatePicker.setValue(LocalDate.now());
        invNumberLabel.setText("(auto-assigned on save)");
        live = new java.lang.ref.WeakReference<>(this);
        if (pendingQuotation != null) Platform.runLater(this::applyPendingQuotation);
        if (pendingEdit != null) Platform.runLater(this::applyPendingEdit);
        // The screen stays open between visits: an edit asked for on Hospital Invoices is loaded when shown again
        com.medstore.util.ScreenRefresh.whenShownAgain(itemsTable, () -> { if (pendingEdit != null) Platform.runLater(this::applyPendingEdit); });

        fillStoreNtn(true);
        // An NTN just changed in Settings shows here without logging out, unless another was typed
        com.medstore.util.ScreenRefresh.whenShownAgain(storeNtnField, () -> fillStoreNtn(false));

        loadCustomersAsync();
        // Hospitals added on the Hospital Customers screen (or another PC) appear without logging out
        com.medstore.util.ScreenRefresh.whenShownAgain(customerCombo, this::loadCustomersAsync);
        com.medstore.util.ScreenRefresh.onOpen(customerCombo, this::loadCustomersAsync);
        // Medicine search like Quotation: results as you type (names that start with the text first),
        // Down / Up pick a line while you keep typing, Enter takes it (the first when none is picked)
        medSearch = com.medstore.util.MedicineSearchBox.attach(medSearchField, q -> {
            try { return medDAO.search(q); } catch (Exception e) { throw new RuntimeException(e); }
        }, this::pickMedicine);

        // F10 = save, Esc = clear
        com.medstore.util.Shell.onKeys(itemsTable, true, e -> {
                if (e.getCode() == KeyCode.F10)  { handleSave();  e.consume(); }
                else if (e.getCode() == KeyCode.ESCAPE) { handleClear(); e.consume(); }
        });
    }

    // ── Left panel handlers ───────────────────────────────────────────────────

    private com.medstore.util.MedicineSearchBox medSearch;

    private void pickMedicine(Medicine m) {
        if (m == null) return;
        medSearch.setTextQuietly(m.getName());
        selectedMedicine = m;
        descField.setText(m.getName());
        pakSizeField.setText(m.getPackSize() > 0 ? "1*" + m.getPackSize() : "");
        unitCombo.getItems().setAll(m.perPack() > 1 ? java.util.List.of("Pack", "Strip") : java.util.List.of("Pack"));
        unitCombo.setValue("Pack");
        unitCombo.setOnAction(e -> {   // rate follows the unit: a strip is the pack rate / strips per pack
            Quotation.Item qi = quoted.get(Quotation.matchKey(m.getName()));
            BigDecimal base = qi != null ? qi.price : m.getPurchasePrice() != null ? m.getPurchasePrice() : BigDecimal.ZERO;
            rateField.setText("Strip".equals(unitCombo.getValue()) && m.perPack() > 1
                ? base.divide(BigDecimal.valueOf(m.perPack()), 2, java.math.RoundingMode.HALF_UP).toPlainString()
                : base.toPlainString());
            pakSizeField.setText("Strip".equals(unitCombo.getValue()) ? "1 strip"
                : qi != null && qi.pakSize != null && !qi.pakSize.isBlank() ? qi.pakSize
                : (m.getPackSize() > 0 ? "1*" + m.getPackSize() : ""));
        });
        mfgCompField.setText(m.getManufacturer() != null ? m.getManufacturer() : "");
        mfgDateField.setText("");
        expDateField.setText("");
        loadBatches(m);
        rateField.setText(m.getPurchasePrice() != null ? m.getPurchasePrice().toPlainString() : "0");
        Quotation.Item q = quoted.get(Quotation.matchKey(m.getName()));
        if (q != null) {
            rateField.setText(q.price.toPlainString());
            if (q.pakSize != null && !q.pakSize.isBlank()) pakSizeField.setText(q.pakSize);
            com.medstore.util.Toast.info(itemsTable, "Rate " + Quotation.formatPrice(q.price) + " from quotation " + quotedNo);
        }
        qtyField.requestFocus();
        qtyField.selectAll();
    }

    /** Loads the medicine's batches; the first one that is not expired (FEFO) is pre-selected. */
    private void loadBatches(Medicine m) {
        batchCombo.getItems().clear();
        batchCombo.setValue(null); batchCombo.getEditor().clear();
        batchCombo.setPromptText("Loading batches…");
        long id = m.getId();
        new Thread(() -> {
            try {
                List<MedicineBatch> list = medDAO.findBatches(id);
                Platform.runLater(() -> {
                    if (selectedMedicine == null || selectedMedicine.getId() != id) return;
                    batchCombo.getItems().setAll(list);
                    MedicineBatch first = list.stream().filter(b -> !b.isExpired()).findFirst().orElse(null);
                    batchCombo.setValue(first);
                    batchCombo.setPromptText(list.isEmpty() ? "No stock: type a batch or leave empty" : first == null ? "All batches expired: type a batch or leave empty" : "Batch (optional)");
                });
            } catch (Exception e) { log.error("Batch load failed", e); }
        }, "hosp-batches").start();
    }

    private void setupBatchCombo() {
        LocalDate today = LocalDate.now();
        javafx.util.Callback<ListView<MedicineBatch>, ListCell<MedicineBatch>> cells = lv -> new ListCell<>() {
            @Override protected void updateItem(MedicineBatch b, boolean empty) {
                super.updateItem(b, empty);
                getStyleClass().removeIf(s -> s.startsWith("batch-"));
                setDisable(false);
                if (empty || b == null) { setText(null); return; }
                long left = BatchRules.daysLeft(b.getExpiryDate(), today);
                setText((b.getBatchNumber() == null || b.getBatchNumber().isBlank() ? "(no batch)" : b.getBatchNumber())
                    + "  ·  exp " + (b.getExpiryDate() == null ? "-" : BatchRules.formatMonthYear(b.getExpiryDate()))
                    + "  ·  " + b.getQuantity().stripTrailingZeros().toPlainString() + " in stock"
                    + (left < 0 ? "  ·  EXPIRED" : left == Long.MAX_VALUE ? "" : "  ·  " + left + " days"));
                getStyleClass().add("batch-" + BatchRules.level(b.getExpiryDate(), today).name().toLowerCase());
                setDisable(b.isExpired());
            }
        };
        batchCombo.setCellFactory(cells);
        batchCombo.setButtonCell(cells.call(null));
        // Batch is optional: pick one from stock, type a batch number, or leave it empty
        batchCombo.setEditable(true);
        batchCombo.setPromptText("Batch (optional)");
        batchCombo.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(MedicineBatch b) { return b == null || b.getBatchNumber() == null ? "" : b.getBatchNumber(); }
            @Override public MedicineBatch fromString(String s) {
                if (s == null || s.isBlank()) return null;
                for (MedicineBatch b : batchCombo.getItems())
                    if (b.getBatchNumber() != null && b.getBatchNumber().trim().equalsIgnoreCase(s.trim())) return b;
                return null;
            }
        });
        batchCombo.valueProperty().addListener((o, a, b) -> {
            if (b != null) expDateField.setText(BatchRules.formatMonthYear(b.getExpiryDate()));
            if (b != null && b.isExpired()) batchCombo.setValue(a);   // expired batches cannot be chosen
        });
    }

    @FXML
    private void handleAddItem() {
        String desc = descField.getText().trim();
        if (desc.isEmpty()) { AlertUtil.warn("Required", "Enter a description."); return; }

        BigDecimal qty, rate;
        try { qty  = new BigDecimal(qtyField.getText().trim());  } catch (Exception e) { qty  = BigDecimal.ONE; }
        try { rate = new BigDecimal(rateField.getText().trim()); } catch (Exception e) { rate = BigDecimal.ZERO; }
        int per = selectedMedicine != null ? selectedMedicine.perPack() : 1;
        boolean strip = selectedMedicine != null && "Strip".equals(unitCombo.getValue()) && per > 1;
        if (selectedMedicine != null && !SaleUnits.isWholePositive(qty)) {
            AlertUtil.warn("Quantity", "Supply whole " + (strip ? "strips" : "packs") + " only.");
            return;
        }

        HospitalInvoiceItem item = new HospitalInvoiceItem();
        item.setDescription(desc);
        item.setPakSize(pakSizeField.getText().trim());
        item.setMfgComp(mfgCompField.getText().trim());
        // Batch is optional: a batch from stock is checked and taken from; an empty box takes stock
        // first-expiry-first; a medicine without stock (or a batch number not in stock) is still
        // supplied, without taking stock.
        String typedBatch = batchCombo.getEditor() != null && batchCombo.getEditor().getText() != null
                ? batchCombo.getEditor().getText().trim() : "";
        MedicineBatch batch = null;
        boolean withoutStock = false;
        if (selectedMedicine != null) {
            for (MedicineBatch b : batchCombo.getItems()) {
                String no = b.getBatchNumber() == null ? "" : b.getBatchNumber().trim();
                if (!typedBatch.isEmpty() && no.equalsIgnoreCase(typedBatch)) { batch = b; break; }
            }
            if (batch == null && typedBatch.isEmpty()) {
                long stripsInStock = 0;
                for (MedicineBatch b : batchCombo.getItems()) if (!b.isExpired()) stripsInStock += SaleUnits.wholeStrips(b.getQuantity(), per);
                long wanted = strip ? qty.longValue() : qty.longValue() * per;
                withoutStock = stripsInStock < wanted;
            } else if (batch == null) {
                withoutStock = true;
            }
        }
        if (selectedMedicine != null && batch == null) {
            item.setBatchNo(typedBatch);
            item.setSaleUnit(strip ? SaleUnits.STRIP : SaleUnits.PACK);
            if (strip) item.setPakSize("1 strip");
            if (withoutStock) {
                com.medstore.util.Toast.info(itemsTable, desc + ": added without taking stock"
                        + (typedBatch.isEmpty() ? " (not enough in stock)." : " (batch " + typedBatch + " is not in stock)."));
            }
        }
        if (selectedMedicine != null && batch != null) {
            if (batch.isExpired()) { AlertUtil.warn("Expired", "Batch " + batch.getBatchNumber() + " has expired and cannot be supplied."); return; }
            // Strips of this batch already on the invoice
            long usedStrips = 0;
            for (HospitalInvoiceItem i : items) {
                if (batch.getId() == (i.getBatchId() == null ? -1 : i.getBatchId())) {
                    usedStrips += i.getQty().longValue() * SaleUnits.stripsPerUnit(i.getSaleUnit(), per);
                }
            }
            long freeStrips = SaleUnits.wholeStrips(batch.getQuantity(), per) - usedStrips;
            boolean enough = strip ? qty.longValue() <= freeStrips : qty.longValue() <= freeStrips / per;
            if (!enough) {
                AlertUtil.warn("Not enough stock", "Batch " + batch.getBatchNumber() + " has only "
                    + SaleUnits.describe(SaleUnits.packs(Math.max(0, freeStrips), per), per)
                    + " left" + (strip ? "." : " (a pack is supplied only from a whole pack)."));
                return;
            }
            HospitalCustomer hc = customerCombo.getValue();
            if (hc != null && BatchRules.shortForHospital(batch.getExpiryDate(), LocalDate.now(), hc.getMinExpiryDays())
                    && !AlertUtil.confirm("Short expiry", hc.getName() + " accepts only stock with at least "
                        + hc.getMinExpiryDays() + " days of shelf life; batch " + batch.getBatchNumber() + " expires "
                        + BatchRules.formatMonthYear(batch.getExpiryDate()) + ".\nThe invoice will be refused on save. Add it anyway?")) {
                return;
            }
            item.setBatchId(batch.getId());
            item.setBatchNo(batch.getBatchNumber());
            item.setSaleUnit(strip ? SaleUnits.STRIP : SaleUnits.PACK);
            if (strip) item.setPakSize("1 strip");
        }
        item.setMfgDate(mfgDateField.getText().trim());
        item.setExpDate(expDateField.getText().trim());
        item.setQty(qty);
        item.setRate(rate);
        if (selectedMedicine != null && !withoutStock) item.setMedicineId(selectedMedicine.getId());   // no link = no stock taken

        items.add(item);
        refreshTotals();
        clearItemForm();
        medSearchField.requestFocus();
    }

    // ── Right panel handlers ──────────────────────────────────────────────────

    @FXML
    private void handleCustomerSelect() {
        HospitalCustomer c = customerCombo.getValue();
        if (c == null) return;
        custAddressField.setText(c.getAddress() != null ? c.getAddress() : "");
        // A saved invoice being changed keeps the NTN it was printed with
        String ntn = editing != null ? editing.getCustomerNtn() : c.getNtn();
        custNtnField.setText(ntn != null ? ntn : "");
    }

    @FXML
    private void handleTotalsChange() { refreshTotals(); }

    @FXML
    private void handleSave() {
        if (editing != null) { saveChanges(); return; }
        if (customerCombo.getValue() == null) {
            AlertUtil.warn("Required", "Select a hospital/clinic customer."); return;
        }
        if (items.isEmpty()) {
            AlertUtil.warn("Empty Invoice", "Add at least one item."); return;
        }

        HospitalInvoice inv = buildInvoice();
        // Credit controls: warn before invoicing a hospital that is over its limit, has old dues or a
        // recent bounced cheque. The server asks for the Branch Head's PIN if the user is not one.
        try {
            java.util.List<String> warnings = new com.medstore.service.HospitalReceiptService()
                .creditCheck(inv.getCustomerId(), inv.getTotalAmount());
            if (!warnings.isEmpty() && !AlertUtil.confirm("Credit warning",
                    inv.getCustomerName() + ":\n• " + String.join("\n• ", warnings)
                    + "\n\nSave this invoice anyway? An Administrator needs the Branch Head's PIN.")) return;
        } catch (SQLException e) {
            AlertUtil.error("Credit check failed", e.getMessage()); return;
        }
        try {
            long id = invDAO.save(inv);
            inv = invDAO.findById(id).orElse(inv);   // number, due date and stage come from the server
            AlertUtil.info("Saved", "Invoice #" + inv.getInvoiceNumber() + " saved successfully.\n"
                + "Total: Rs. " + fmt(inv.getTotalAmount()));

            boolean print = AlertUtil.confirm("Print", "Open print preview?");
            if (print) printSvc.printInvoice(inv);

            handleClear();
        } catch (SQLException e) {
            AlertUtil.error("Save Failed", e.getMessage());
        }
    }

    @FXML
    private void handlePrint() {
        if (items.isEmpty()) { AlertUtil.warn("Empty", "Add items first."); return; }
        if (customerCombo.getValue() == null) { AlertUtil.warn("Required", "Select a customer."); return; }
        HospitalInvoice inv = buildInvoice();
        inv.setInvoiceNumber("PREVIEW");
        try { printSvc.printInvoice(inv); }
        catch (Exception e) { AlertUtil.error("Print Error", e.getMessage()); }
    }

    private void handleClear() {
        items.clear();
        quoted.clear();
        quotedNo = null;
        quotedCustomer = null;
        customerCombo.setValue(null);
        custAddressField.clear();
        custNtnField.clear();
        fillStoreNtn(true);
        refField.clear();
        challanField.clear();
        grnField.clear();
        notesField.clear();
        setPrintColumns(new HospitalInvoice());   // every column ticked
        discRateField.setText("0");
        taxRateField.setText("0");
        invDatePicker.setValue(LocalDate.now());
        // Leave edit mode: the next invoice is a new one
        editing = null;
        customerCombo.setDisable(false);
        invDatePicker.setDisable(false);
        invNumberLabel.setText("(auto-assigned on save)");
        if (saveBtn != null) saveBtn.setText("Save Invoice");
        refreshTotals();
        clearItemForm();
    }

    /** Saves the changes to the invoice being revised (same number). */
    private void saveChanges() {
        if (items.isEmpty()) {
            AlertUtil.warn("Empty Invoice", "Keep at least one line. To drop the whole invoice, cancel it from Hospital Invoices.");
            return;
        }
        HospitalInvoice inv = new HospitalInvoice();
        inv.setId(editing.getId());
        inv.setInvoiceNumber(editing.getInvoiceNumber());
        inv.setInvoiceDate(editing.getInvoiceDate());
        inv.setCustomerId(editing.getCustomerId());
        inv.setCustomerName(editing.getCustomerName());
        inv.setCustomerAddress(custAddressField.getText().trim());
        readNtn(inv);
        inv.setRefNumber(refField.getText().trim());
        inv.setChallanNo(challanField.getText().trim());
        inv.setGrnNo(grnField.getText().trim());
        inv.setNotes(notesField.getText().trim());
        readPrintColumns(inv);
        inv.setStage(editing.getStage());
        inv.setStatus(editing.getStatus());
        inv.setBranchCode(editing.getBranchCode());
        inv.getItems().addAll(items);
        inv.setDiscountRate(parse(discRateField.getText()));
        inv.setTaxRate(parse(taxRateField.getText()));
        inv.recalcTotals();
        BigDecimal before = editing.getTotalAmount() != null ? editing.getTotalAmount() : BigDecimal.ZERO;
        if (!AlertUtil.confirm("Save Changes", "Save the changes to invoice #" + inv.getInvoiceNumber() + "?\n\n"
                + "Total: Rs. " + fmt(before) + "  →  Rs. " + fmt(inv.getTotalAmount()) + "\n"
                + "Removed lines go back into stock; new lines are taken from stock.")) return;
        try {
            invDAO.revise(inv);
            HospitalInvoice saved = invDAO.findById(inv.getId()).orElse(inv);
            AlertUtil.info("Saved", "Invoice #" + saved.getInvoiceNumber() + " updated.\nTotal: Rs. " + fmt(saved.getTotalAmount()));
            if (AlertUtil.confirm("Print", "Open print preview?")) printSvc.printInvoice(saved);
            handleClear();
            // Opened from Hospital Invoices: back to the list
            com.medstore.util.Shell.goBack(itemsTable);
        } catch (SQLException e) {
            AlertUtil.error("Save Failed", e.getMessage());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Each "Print on bill" box with the invoice column it controls. */
    private java.util.Map<String, CheckBox> printColumnChecks() {
        java.util.Map<String, CheckBox> m = new java.util.LinkedHashMap<>();
        m.put(HospitalInvoice.PAK_SIZE, showPakSizeCheck);
        m.put(HospitalInvoice.MFG_COMP, showMfgCompCheck);
        m.put(HospitalInvoice.BATCH_NO, showBatchNoCheck);
        m.put(HospitalInvoice.MFG_DATE, showMfgDateCheck);
        m.put(HospitalInvoice.EXP_DATE, showExpDateCheck);
        return m;
    }

    /** Ticks the boxes as the invoice prints its columns. */
    private void setPrintColumns(HospitalInvoice inv) {
        printColumnChecks().forEach((col, box) -> box.setSelected(inv.shows(col)));
    }

    /** Puts the ticked boxes on the invoice. */
    private void readPrintColumns(HospitalInvoice inv) {
        printColumnChecks().forEach((col, box) -> inv.setShown(col, box.isSelected()));
    }

    private String filledNtn = "";

    private static String settingsNtn() { return AppConfig.get("store_ntn", "").trim(); }

    /** Puts the store's NTN (Settings) in its box; without {@code always}, only if nobody changed the box. */
    private void fillStoreNtn(boolean always) {
        if (!always && (editing != null || !filledNtn.equals(storeNtnField.getText()))) return;
        filledNtn = settingsNtn();
        storeNtnField.setText(filledNtn);
    }

    /** The NTN numbers as shown; one that is not known yet stays open, so a reprint picks it up later. */
    private void readNtn(HospitalInvoice inv) {
        String ours = storeNtnField.getText().trim(), theirs = custNtnField.getText().trim();
        HospitalCustomer c = customerCombo.getValue();
        boolean customerHasNone = c == null || c.getNtn() == null || c.getNtn().isBlank();
        inv.setStoreNtn(ours.isEmpty() && settingsNtn().isEmpty() ? null : ours);
        inv.setCustomerNtn(theirs.isEmpty() && customerHasNone ? null : theirs);
    }

    private HospitalInvoice buildInvoice() {
        HospitalCustomer cust = customerCombo.getValue();
        HospitalInvoice inv = new HospitalInvoice();
        inv.setInvoiceDate(invDatePicker.getValue() != null ? invDatePicker.getValue() : LocalDate.now());
        inv.setRefNumber(refField.getText().trim());
        inv.setChallanNo(challanField.getText().trim());
        inv.setGrnNo(grnField.getText().trim());
        inv.setStage("DELIVERED");
        inv.setCustomerId(cust.getId());
        inv.setCustomerName(cust.getName());
        inv.setCustomerAddress(custAddressField.getText().trim());
        readNtn(inv);
        inv.setNotes(notesField.getText().trim());
        readPrintColumns(inv);
        inv.setBranchCode(AppConfig.getActiveBranchCode().trim());
        inv.setCreatedBy(SessionManager.getCurrentUser() != null
            ? SessionManager.getCurrentUser().getUserId() : "SYSTEM");
        inv.setStatus("DELIVERED");
        inv.getItems().addAll(items);

        BigDecimal discRate = parse(discRateField.getText());
        BigDecimal taxRate  = parse(taxRateField.getText());
        inv.setDiscountRate(discRate);
        inv.setTaxRate(taxRate);
        inv.recalcTotals();
        return inv;
    }

    private void refreshTotals() {
        BigDecimal sub = items.stream()
            .map(HospitalInvoiceItem::calcAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal discRate = parse(discRateField.getText());
        BigDecimal discAmt  = sub.multiply(discRate).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        BigDecimal taxRate  = parse(taxRateField.getText());
        BigDecimal taxAmt   = sub.subtract(discAmt).multiply(taxRate).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        BigDecimal total    = sub.subtract(discAmt).add(taxAmt);

        subTotalLabel.setText(fmt(sub));
        discAmtLabel.setText(fmt(discAmt));
        taxAmtLabel.setText(fmt(taxAmt));
        totalLabel.setText(fmt(total));
    }

    private void setupItemsTable() {
        colSno.setCellValueFactory(d -> new SimpleStringProperty(
            String.valueOf(itemsTable.getItems().indexOf(d.getValue()) + 1)));
        colDesc.setCellValueFactory(d    -> new SimpleStringProperty(d.getValue().getDescription()));
        colPakSize.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().getPakSize()));
        colMfgComp.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().getMfgComp()));
        colBatch.setCellValueFactory(d   -> new SimpleStringProperty(d.getValue().getBatchNo()));
        colMfgDate.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().getMfgDate()));
        colExpDate.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().getExpDate()));
        colQty.setCellValueFactory(d     -> new SimpleStringProperty(fmt(d.getValue().getQty())
            + (d.getValue().getMedicineId() > 0 && SaleUnits.STRIP.equals(d.getValue().getSaleUnit()) ? " strip" : "")));
        colRate.setCellValueFactory(d    -> new SimpleStringProperty(fmt(d.getValue().getRate())));
        colAmount.setCellValueFactory(d  -> new SimpleStringProperty(fmt(d.getValue().calcAmount())));

        colDel.setCellFactory(col -> new TableCell<>() {
            private final Button btn = new Button("", new org.kordamp.ikonli.javafx.FontIcon("mdi2c-close"));
            { btn.getStyleClass().addAll("btn-row", "tone-danger"); btn.setTooltip(new Tooltip("Remove this line"));
              btn.setOnAction(e -> {
                  items.remove(getTableView().getItems().get(getIndex()));
                  refreshTotals();
              }); }
            @Override protected void updateItem(Void v, boolean empty) {
                super.updateItem(v, empty); setGraphic(empty ? null : btn);
            }
        });
    }

    private static boolean sameCustomers(List<HospitalCustomer> a, List<HospitalCustomer> b) {
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i).getId() != b.get(i).getId()
                    || !java.util.Objects.equals(a.get(i).getName(), b.get(i).getName())) return false;
        }
        return true;
    }

    private void loadCustomersAsync() {
        new Thread(() -> {
            try {
                List<HospitalCustomer> list = custDAO.findAll();
                Platform.runLater(() -> {
                    if (sameCustomers(customerCombo.getItems(), list)) return;   // nothing new
                    HospitalCustomer chosen = customerCombo.getValue();
                    customerCombo.setItems(FXCollections.observableArrayList(list));
                    if (chosen != null) list.stream().filter(h -> h.getId() == chosen.getId()).findFirst()
                            .ifPresent(customerCombo::setValue);
                    customerCombo.setConverter(new javafx.util.StringConverter<>() {
                        public String toString(HospitalCustomer c) { return c == null ? "" : c.getName(); }
                        public HospitalCustomer fromString(String s) { return null; }
                    });
                    selectQuotedCustomer();
                });
            } catch (Exception e) { log.error("Load customers failed", e); }
        }, "hosp-bill-cust").start();
    }

    private void clearItemForm() {
        selectedMedicine = null;
        descField.clear(); pakSizeField.clear(); mfgCompField.clear();
        batchCombo.getItems().clear(); batchCombo.setValue(null); batchCombo.getEditor().clear(); mfgDateField.clear(); expDateField.clear();
        qtyField.clear(); rateField.clear(); unitCombo.getItems().clear();
        medSearch.clear();
    }

    private static BigDecimal parse(String s) {
        try { return new BigDecimal(s.trim()); } catch (Exception e) { return BigDecimal.ZERO; }
    }
    private static String fmt(BigDecimal v) {
        return v != null ? String.format("%,.2f", v) : "0.00";
    }
}
