package com.medstore.controller;

import com.medstore.dao.MedicineDAO;
import com.medstore.dao.SupplierDAO;
import com.medstore.dao.SupplierReturnDAO;
import com.medstore.model.BatchRules;
import com.medstore.model.Medicine;
import com.medstore.model.MedicineBatch;
import com.medstore.model.Supplier;
import com.medstore.model.SupplierReturn;
import com.medstore.model.SupplierReturnItem;
import com.medstore.util.AlertUtil;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class SupplierReturnController {

    private static final Logger log = LoggerFactory.getLogger(SupplierReturnController.class);

    // ── Header ────────────────────────────────────────────────────────────────
    @FXML private Label  statusLabel;

    // ── History ───────────────────────────────────────────────────────────────
    @FXML private TextField                              historySearchField;
    @FXML private TableView<SupplierReturn>              historyTable;
    @FXML private TableColumn<SupplierReturn, String>    hColNumber;
    @FXML private TableColumn<SupplierReturn, String>    hColDate;
    @FXML private TableColumn<SupplierReturn, String>    hColSupplier;
    @FXML private TableColumn<SupplierReturn, String>    hColTotal;
    @FXML private TableColumn<SupplierReturn, String>    hColRefund;
    @FXML private TableColumn<SupplierReturn, String>    hColStatus;

    // ── Form ──────────────────────────────────────────────────────────────────
    @FXML private ComboBox<String>  supplierCombo;
    @FXML private DatePicker        returnDatePicker;
    @FXML private TextField         purchaseRefField;
    @FXML private ComboBox<String>  refundMethodCombo;
    @FXML private TextArea          reasonArea;

    // ── Medicine search & items ───────────────────────────────────────────────
    @FXML private TextField         medicineSearchField;
    @FXML private ListView<String>  medicineSuggestions;
    @FXML private TextField         qtyField;
    @FXML private TextField         purchasePriceField;

    @FXML private TableView<SupplierReturnItem>              itemsTable;
    @FXML private TableColumn<SupplierReturnItem, String>    iColName;
    @FXML private TableColumn<SupplierReturnItem, String>    iColBatch;
    @FXML private TableColumn<SupplierReturnItem, String>    iColQty;
    @FXML private TableColumn<SupplierReturnItem, String>    iColPrice;
    @FXML private TableColumn<SupplierReturnItem, String>    iColTotal;

    @FXML private Label  totalLabel;

    // ── State ─────────────────────────────────────────────────────────────────
    private final ObservableList<SupplierReturn>     history     = FXCollections.observableArrayList();
    private final ObservableList<SupplierReturnItem> returnItems = FXCollections.observableArrayList();
    private final List<Medicine>                     medCache    = new ArrayList<>();
    private final List<Supplier>                     supCache    = new ArrayList<>();
    private Medicine selectedMedicine;
    private boolean  suppressSearch = false;

    private final SupplierReturnDAO supReturnDAO = new SupplierReturnDAO();
    private final SupplierDAO       supplierDAO  = new SupplierDAO();
    private final MedicineDAO       medicineDAO  = new MedicineDAO();

    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    @FXML
    public void initialize() {
        setupHistoryTable();
        setupItemsTable();
        setupSupplierCombo();
        setupMedicineSearch();
        refundMethodCombo.setItems(FXCollections.observableArrayList("CREDIT", "CASH", "ADJUSTMENT"));
        refundMethodCombo.setValue("CREDIT");
        returnDatePicker.setValue(LocalDate.now());
        loadHistory();

        historySearchField.textProperty().addListener((obs, old, val) -> filterHistory(val));
    }

    // ── History table ─────────────────────────────────────────────────────────

    private void setupHistoryTable() {
        hColNumber.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getReturnNumber()));
        hColDate.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getReturnDate() != null
            ? c.getValue().getReturnDate().format(DT_FMT) : ""));
        hColSupplier.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getSupplierName() != null ? c.getValue().getSupplierName() : ""));
        hColTotal.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getTotalAmount() != null
            ? "Rs. " + c.getValue().getTotalAmount().toPlainString() : "0"));
        hColRefund.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getRefundMethod() != null ? c.getValue().getRefundMethod() : ""));
        hColStatus.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getStatus() != null ? c.getValue().getStatus() : ""));
        historyTable.setItems(history);
    }

    private void loadHistory() {
        new Thread(() -> {
            try {
                List<SupplierReturn> list = supReturnDAO.findAll();
                Platform.runLater(() -> {
                    history.setAll(list);
                    statusLabel.setText(list.size() + " supplier returns");
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Load Error", e.getMessage()));
            }
        }, "sup-ret-load").start();
    }

    private void filterHistory(String term) {
        if (term == null || term.isBlank()) {
            historyTable.setItems(history);
            return;
        }
        String lower = term.toLowerCase();
        historyTable.setItems(history.filtered(r ->
            (r.getReturnNumber() != null && r.getReturnNumber().toLowerCase().contains(lower)) ||
            (r.getSupplierName() != null && r.getSupplierName().toLowerCase().contains(lower)) ||
            (r.getPurchaseRef()  != null && r.getPurchaseRef().toLowerCase().contains(lower))
        ));
    }

    // ── Items table ───────────────────────────────────────────────────────────

    private void setupItemsTable() {
        iColName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getMedicineName()));
        iColBatch.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getBatchNumber() != null ? c.getValue().getBatchNumber() : ""));
        iColQty.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getQuantity() != null ? c.getValue().getQuantity().toPlainString() : "0"));
        iColPrice.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getPurchasePrice() != null
            ? "Rs." + c.getValue().getPurchasePrice().toPlainString() : "0"));
        iColTotal.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getTotalAmount() != null
            ? "Rs." + c.getValue().getTotalAmount().toPlainString() : "0"));
        itemsTable.setItems(returnItems);
    }

    // ── Supplier combo ────────────────────────────────────────────────────────

    private void setupSupplierCombo() {
        new Thread(() -> {
            try {
                List<Supplier> list = supplierDAO.findAll();
                Platform.runLater(() -> {
                    supCache.clear();
                    supCache.addAll(list);
                    supplierCombo.setItems(FXCollections.observableArrayList(
                        list.stream().map(Supplier::getName).toList()));
                });
            } catch (Exception e) { log.warn("Could not load suppliers", e); }
        }, "sup-load").start();
    }

    // ── Medicine search ───────────────────────────────────────────────────────

    private void setupMedicineSearch() {
        medicineSearchField.textProperty().addListener((obs, old, val) -> {
            if (suppressSearch) return;
            if (val != null && val.length() >= 2) {
                new Thread(() -> {
                    try {
                        List<Medicine> list = medicineDAO.search(val);
                        Platform.runLater(() -> {
                            medCache.clear(); medCache.addAll(list);
                            medicineSuggestions.setItems(FXCollections.observableArrayList(
                                list.stream().map(m -> m.getName()
                                    + "  [" + (m.getBatchNumber() != null ? m.getBatchNumber() : "") + "]"
                                    + "  Stock:" + m.getStockQuantity()
                                    + "  PurRs." + (m.getPurchasePrice() != null
                                        ? m.getPurchasePrice().toPlainString() : "0"))
                                .toList()));
                            medicineSuggestions.setVisible(!list.isEmpty());
                            medicineSuggestions.setManaged(!list.isEmpty());
                        });
                    } catch (Exception e) { log.error("Med search error", e); }
                }, "sup-ret-med-search").start();
            } else {
                medicineSuggestions.setVisible(false);
                medicineSuggestions.setManaged(false);
            }
        });
        medicineSuggestions.setOnMouseClicked(e -> selectMedicine());
    }

    private void selectMedicine() {
        int idx = medicineSuggestions.getSelectionModel().getSelectedIndex();
        if (idx >= 0 && idx < medCache.size()) {
            selectedMedicine = medCache.get(idx);
            suppressSearch = true;
            medicineSearchField.setText(selectedMedicine.getName());
            suppressSearch = false;
            purchasePriceField.setText(selectedMedicine.getPurchasePrice() != null
                ? selectedMedicine.getPurchasePrice().toPlainString() : "0");
            medicineSuggestions.getItems().clear();
            medicineSuggestions.setVisible(false);
            medicineSuggestions.setManaged(false);
            qtyField.requestFocus();
        }
    }

    // ── Add / Remove items ────────────────────────────────────────────────────

    @FXML
    private void handleAddItem() {
        if (selectedMedicine == null) {
            AlertUtil.warn("No Medicine", "Search and select a medicine first.");
            return;
        }
        BigDecimal qty;
        try {
            qty = new BigDecimal(qtyField.getText().trim());
            if (qty.compareTo(BigDecimal.ZERO) <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Invalid Qty", "Enter a valid positive quantity.");
            return;
        }
        BigDecimal price = BigDecimal.ZERO;
        try { price = new BigDecimal(purchasePriceField.getText().trim()); }
        catch (NumberFormatException ignored) {}

        // Batch-wise: the exact batch going back (expired batches included)
        MedicineBatch batch;
        try {
            List<MedicineBatch> batches = medicineDAO.findBatches(selectedMedicine.getId());
            if (batches.isEmpty()) { AlertUtil.warn("No stock", selectedMedicine.getName() + " has no stock to return."); return; }
            if (batches.size() == 1) {
                batch = batches.get(0);
            } else {
                java.util.Map<String, MedicineBatch> byLabel = new java.util.LinkedHashMap<>();
                for (MedicineBatch b : batches) byLabel.put(batchLabel(b), b);
                ChoiceDialog<String> cd = new ChoiceDialog<>(byLabel.keySet().iterator().next(), byLabel.keySet());
                cd.setTitle("Which batch?");
                cd.setHeaderText("Choose the batch of " + selectedMedicine.getName() + " being returned.");
                java.util.Optional<String> pick = cd.showAndWait();
                if (pick.isEmpty()) return;
                batch = byLabel.get(pick.get());
            }
        } catch (Exception e) {
            AlertUtil.error("Batches", e.getMessage());
            return;
        }
        BigDecimal inCart = returnItems.stream()
            .filter(i -> i.getBatchId() != null && i.getBatchId() == batch.getId())
            .map(SupplierReturnItem::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (inCart.add(qty).compareTo(batch.getQuantity()) > 0) {
            AlertUtil.warn("Not enough stock", "Batch " + batch.getBatchNumber() + " has only "
                + batch.getQuantity().subtract(inCart).stripTrailingZeros().toPlainString() + " pack(s).");
            return;
        }
        if (price.signum() <= 0 && batch.getPurchasePrice() != null) price = batch.getPurchasePrice();
        addReturnLine(selectedMedicine.getId(), selectedMedicine.getName(), batch, qty, price);

        // Reset medicine search
        selectedMedicine = null;
        suppressSearch = true;
        medicineSearchField.clear();
        suppressSearch = false;
        medicineSuggestions.getItems().clear();
        medicineSuggestions.setVisible(false);
        medicineSuggestions.setManaged(false);
        qtyField.setText("1");
        purchasePriceField.setText("0");
    }

    private static String batchLabel(MedicineBatch b) {
        return (b.getBatchNumber() == null || b.getBatchNumber().isBlank() ? "(no batch)" : b.getBatchNumber())
            + "  ·  exp " + BatchRules.formatMonthYear(b.getExpiryDate())
            + (b.isExpired() ? " (EXPIRED)" : "")
            + "  ·  " + b.getQuantity().stripTrailingZeros().toPlainString() + " in stock"
            + (b.getSupplierName() != null ? "  ·  from " + b.getSupplierName() : "");
    }

    private void addReturnLine(long medicineId, String name, MedicineBatch batch, BigDecimal qty, BigDecimal price) {
        SupplierReturnItem item = new SupplierReturnItem();
        item.setMedicineId(medicineId);
        item.setMedicineName(name);
        item.setBatchId(batch.getId());
        item.setBatchNumber(batch.getBatchNumber());
        item.setExpiryDate(batch.getExpiryDate());
        item.setQuantity(qty);
        item.setPurchasePrice(price == null ? BigDecimal.ZERO : price);
        item.recalculate();
        returnItems.add(item);
        updateTotal();
    }

    /**
     * "Return to distributor" list: batches expired or expiring within N days (default 90),
     * grouped by distributor. Picking a distributor fills this return with all its batches.
     */
    @FXML
    private void handleExpiringList() {
        TextInputDialog days = new TextInputDialog("90");
        days.setTitle("Expiring stock");
        days.setHeaderText("List batches that are expired or expire within how many days?");
        days.setContentText("Days:");
        java.util.Optional<String> dr = days.showAndWait();
        if (dr.isEmpty()) return;
        int n;
        try { n = Math.max(0, Integer.parseInt(dr.get().trim())); } catch (NumberFormatException e) { n = 90; }
        List<java.util.Map<String, Object>> rows;
        try { rows = new com.medstore.dao.ReportsDAO().getReturnToDistributor(n); }
        catch (Exception e) { AlertUtil.error("Expiring stock", e.getMessage()); return; }
        if (rows.isEmpty()) { AlertUtil.info("Expiring stock", "No batches expire within " + n + " days."); return; }

        java.util.Map<String, List<java.util.Map<String, Object>>> byDist = new java.util.LinkedHashMap<>();
        for (var r : rows) byDist.computeIfAbsent(String.valueOf(r.get("distributor")), k -> new ArrayList<>()).add(r);

        TreeItem<String> root = new TreeItem<>("root");
        for (var e : byDist.entrySet()) {
            BigDecimal value = e.getValue().stream().map(r -> num(r.get("value"))).reduce(BigDecimal.ZERO, BigDecimal::add);
            TreeItem<String> d = new TreeItem<>(e.getKey() + "  —  " + e.getValue().size() + " batch(es), Rs. "
                + value.setScale(0, java.math.RoundingMode.HALF_UP).toPlainString());
            d.setExpanded(true);
            for (var r : e.getValue()) {
                long left = num(r.get("days_left")).longValue();
                d.getChildren().add(new TreeItem<>(r.get("name") + "   batch " + r.get("batch_number")
                    + "   exp " + BatchRules.formatMonthYear(date(r.get("expiry_date")))
                    + (left < 0 ? "   EXPIRED" : "   (" + left + " days)")
                    + "   qty " + num(r.get("quantity")).stripTrailingZeros().toPlainString()));
            }
            root.getChildren().add(d);
        }
        TreeView<String> tree = new TreeView<>(root);
        tree.setShowRoot(false);
        tree.setPrefSize(720, 420);
        Dialog<ButtonType> dlg = new Dialog<>();
        dlg.setTitle("Return to distributor");
        dlg.setHeaderText("Batches expired or expiring within " + n + " days, by distributor.\n"
            + "Select a distributor and press \"Add to return\" to return all its listed batches.");
        dlg.getDialogPane().setContent(tree);
        ButtonType add = new ButtonType("Add to return", ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(add, ButtonType.CLOSE);
        if (itemsTable.getScene() != null) dlg.initOwner(itemsTable.getScene().getWindow());
        java.util.Optional<ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get() != add) return;
        TreeItem<String> sel = tree.getSelectionModel().getSelectedItem();
        if (sel == null) return;
        if (sel.getParent() != root) sel = sel.getParent();
        int idx = root.getChildren().indexOf(sel);
        if (idx < 0) return;
        String dist = new ArrayList<>(byDist.keySet()).get(idx);
        if (supplierCombo.getItems().contains(dist)) supplierCombo.setValue(dist);
        int added = 0;
        for (var r : byDist.get(dist)) {
            long batchId = num(r.get("batch_id")).longValue();
            boolean already = returnItems.stream().anyMatch(i -> i.getBatchId() != null && i.getBatchId() == batchId);
            if (already) continue;
            MedicineBatch b = new MedicineBatch();
            b.setId(batchId);
            b.setBatchNumber(String.valueOf(r.get("batch_number")));
            b.setExpiryDate(date(r.get("expiry_date")));
            addReturnLine(num(r.get("medicine_id")).longValue(), String.valueOf(r.get("name")), b,
                num(r.get("quantity")), num(r.get("purchase_price")));
            added++;
        }
        reasonArea.setText(reasonArea.getText().isBlank() ? "Expired / near-expiry stock" : reasonArea.getText());
        statusLabel.setText(added + " batch(es) from " + dist + " added to the return");
    }

    private static BigDecimal num(Object o) {
        if (o == null) return BigDecimal.ZERO;
        if (o instanceof BigDecimal b) return b;
        try { return new BigDecimal(o.toString()); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }

    private static LocalDate date(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        try { return LocalDate.parse(o.toString().substring(0, 10)); } catch (Exception e) { return null; }
    }

    @FXML
    private void handleRemoveItem() {
        SupplierReturnItem sel = itemsTable.getSelectionModel().getSelectedItem();
        if (sel != null) { returnItems.remove(sel); updateTotal(); }
    }

    private void updateTotal() {
        BigDecimal total = returnItems.stream()
            .map(i -> i.getTotalAmount() != null ? i.getTotalAmount() : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        totalLabel.setText("Rs. " + total.setScale(2).toPlainString());
    }

    // ── Save ──────────────────────────────────────────────────────────────────

    @FXML
    private void handleSaveReturn() {
        if (returnItems.isEmpty()) {
            AlertUtil.warn("No Items", "Add at least one item to return.");
            return;
        }
        SupplierReturn ret = new SupplierReturn();
        ret.setReturnDate(returnDatePicker.getValue() != null
            ? returnDatePicker.getValue().atStartOfDay() : java.time.LocalDateTime.now());
        ret.setPurchaseRef(purchaseRefField.getText().trim());
        ret.setRefundMethod(refundMethodCombo.getValue());
        ret.setReason(reasonArea.getText().trim());
        ret.setItems(new ArrayList<>(returnItems));

        // Set supplier
        int supIdx = supplierCombo.getSelectionModel().getSelectedIndex();
        if (supIdx >= 0 && supIdx < supCache.size()) {
            Supplier sup = supCache.get(supIdx);
            ret.setSupplierId(sup.getId());
            ret.setSupplierName(sup.getName());
        } else {
            ret.setSupplierName(supplierCombo.getValue());
        }

        new Thread(() -> {
            try {
                SupplierReturn saved = supReturnDAO.save(ret);
                Platform.runLater(() -> {
                    AlertUtil.info("Saved", "Supplier return " + saved.getReturnNumber() + " recorded.");
                    handleNewReturn();
                    loadHistory();
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Save Error", e.getMessage()));
                log.error("Supplier return save failed", e);
            }
        }, "sup-ret-save").start();
    }

    @FXML
    private void handleNewReturn() {
        selectedMedicine = null;
        supplierCombo.getSelectionModel().clearSelection();
        returnDatePicker.setValue(LocalDate.now());
        purchaseRefField.clear();
        refundMethodCombo.setValue("CREDIT");
        reasonArea.clear();
        suppressSearch = true;
        medicineSearchField.clear();
        suppressSearch = false;
        medicineSuggestions.getItems().clear();
        medicineSuggestions.setVisible(false);
        medicineSuggestions.setManaged(false);
        qtyField.setText("1");
        purchasePriceField.setText("0");
        returnItems.clear();
        totalLabel.setText("Rs. 0.00");
    }
}
