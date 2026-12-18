package com.medstore.controller;

import com.medstore.dao.MedicineDAO;
import com.medstore.model.Medicine;
import com.medstore.model.PurchaseItem;
import com.medstore.service.BillScanService;
import com.medstore.service.BillScanService.ScannedItem;
import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Controller for the bill photo scan dialog.
 * Opens an image, runs Tesseract OCR via BillScanService,
 * displays parsed items, and passes selected PurchaseItems back
 * to PurchaseController via a callback.
 */
public class BillScanController {

    private static final Logger log = LoggerFactory.getLogger(BillScanController.class);

    @FXML private Button         chooseFileBtn;
    @FXML private Button         scanBtn;
    @FXML private ProgressIndicator progress;
    @FXML private Label          fileNameLabel;
    @FXML private ImageView      previewImage;
    @FXML private Label          statusLabel;
    @FXML private Label          matchLabel;
    @FXML private Label          itemCountLabel;
    @FXML private CheckBox       selectAllCheck;
    @FXML private Button         addToInvoiceBtn;

    @FXML private TableView<ScannedRow>         resultsTable;
    @FXML private TableColumn<ScannedRow, Boolean> colSelect;
    @FXML private TableColumn<ScannedRow, String>  colName;
    @FXML private TableColumn<ScannedRow, String>  colCompany;
    @FXML private TableColumn<ScannedRow, String>  colBatch;
    @FXML private TableColumn<ScannedRow, String>  colExpiry;
    @FXML private TableColumn<ScannedRow, String>  colPrice;
    @FXML private TableColumn<ScannedRow, String>  colQty;
    @FXML private TableColumn<ScannedRow, String>  colBonus;

    private final ObservableList<ScannedRow> rows = FXCollections.observableArrayList();
    private final MedicineDAO medicineDAO = new MedicineDAO();
    private final BillScanService scanner = new BillScanService();

    private File selectedFile;
    private Consumer<List<PurchaseItem>> callback;

    // ── DTO wrapping ScannedItem + selected flag + matched Medicine ────────────

    public static class ScannedRow {
        final ScannedItem           item;
        final SimpleBooleanProperty selected = new SimpleBooleanProperty(true);
        Medicine                    matchedMedicine; // null = not matched yet

        ScannedRow(ScannedItem item) { this.item = item; }
    }

    // ── Init ──────────────────────────────────────────────────────────────────

    @FXML
    public void initialize() {
        colSelect.setCellValueFactory(c -> c.getValue().selected);
        colSelect.setCellFactory(CheckBoxTableCell.forTableColumn(colSelect));
        colSelect.setEditable(true);
        resultsTable.setEditable(true);

        colName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().item.medicineName));
        colCompany.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().item.companyName));
        colBatch.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().item.batchNumber));
        colExpiry.setCellValueFactory(c -> {
            if (c.getValue().item.expiryDate == null) return new SimpleStringProperty("");
            return new SimpleStringProperty(c.getValue().item.expiryDate
                .format(DateTimeFormatter.ofPattern("MM/yy")));
        });
        colPrice.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().item.purchasePrice.toPlainString()));
        colQty.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().item.qty.toPlainString()));
        colBonus.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().item.bonusQty.toPlainString()));

        resultsTable.setItems(rows);
    }

    // ── Called by PurchaseController before showing the stage ─────────────────

    public void setCallback(Consumer<List<PurchaseItem>> callback) {
        this.callback = callback;
    }

    // ── File chooser ──────────────────────────────────────────────────────────

    @FXML
    private void handleChooseFile() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Choose Bill Photo");
        fc.getExtensionFilters().addAll(
            new FileChooser.ExtensionFilter("Images", "*.jpg", "*.jpeg", "*.png", "*.bmp", "*.tif", "*.tiff"),
            new FileChooser.ExtensionFilter("All Files", "*.*")
        );
        File file = fc.showOpenDialog(chooseFileBtn.getScene().getWindow());
        if (file == null) return;

        selectedFile = file;
        fileNameLabel.setText(file.getName());
        scanBtn.setDisable(false);
        rows.clear();
        addToInvoiceBtn.setDisable(true);
        itemCountLabel.setText("0 items found");
        matchLabel.setText("");

        // Load preview
        try {
            Image img = new Image(file.toURI().toString(), 370, 0, true, true, true);
            previewImage.setImage(img);
        } catch (Exception e) {
            log.warn("Could not load image preview: {}", e.getMessage());
        }

        statusLabel.setText("File loaded — click Run OCR to scan");
    }

    // ── OCR scan ──────────────────────────────────────────────────────────────

    @FXML
    private void handleScan() {
        if (selectedFile == null) return;

        scanBtn.setDisable(true);
        chooseFileBtn.setDisable(true);
        progress.setVisible(true);
        progress.setManaged(true);
        statusLabel.setText("Running OCR… please wait");
        rows.clear();
        addToInvoiceBtn.setDisable(true);

        new Thread(() -> {
            try {
                List<ScannedItem> scanned = scanner.scan(selectedFile);
                // Try to match each item in the medicine DB
                Map<String, Medicine> cache = new HashMap<>();
                List<ScannedRow> rowList = new ArrayList<>();
                int matched = 0;
                for (ScannedItem si : scanned) {
                    ScannedRow row = new ScannedRow(si);
                    String key = si.medicineName.toLowerCase();
                    if (!cache.containsKey(key)) {
                        try {
                            List<Medicine> found = medicineDAO.search(si.medicineName);
                            cache.put(key, found.isEmpty() ? null : found.get(0));
                        } catch (Exception e) {
                            cache.put(key, null);
                        }
                    }
                    row.matchedMedicine = cache.get(key);
                    if (row.matchedMedicine != null) matched++;
                    rowList.add(row);
                }
                int finalMatched = matched;
                Platform.runLater(() -> {
                    rows.setAll(rowList);
                    itemCountLabel.setText(rowList.size() + " items found");
                    matchLabel.setText(finalMatched + " of " + rowList.size()
                        + " matched in inventory  •  "
                        + (rowList.size() - finalMatched) + " new (will be registered)");
                    addToInvoiceBtn.setDisable(rowList.isEmpty());
                    statusLabel.setText("OCR complete — review items below");
                    progress.setVisible(false);
                    progress.setManaged(false);
                    scanBtn.setDisable(false);
                    chooseFileBtn.setDisable(false);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    statusLabel.setText("Error: " + e.getMessage());
                    Alert alert = new Alert(Alert.AlertType.ERROR);
                    alert.setTitle("OCR Error");
                    alert.setHeaderText("Could not scan the bill");
                    alert.setContentText(e.getMessage());
                    alert.showAndWait();
                    progress.setVisible(false);
                    progress.setManaged(false);
                    scanBtn.setDisable(false);
                    chooseFileBtn.setDisable(false);
                });
                log.error("Bill scan failed", e);
            }
        }, "bill-ocr-thread").start();
    }

    // ── Select All toggle ─────────────────────────────────────────────────────

    @FXML
    private void handleSelectAll() {
        boolean all = selectAllCheck.isSelected();
        rows.forEach(r -> r.selected.set(all));
    }

    // ── Add selected items to invoice ─────────────────────────────────────────

    @FXML
    private void handleAddToInvoice() {
        List<ScannedRow> selected = rows.filtered(r -> r.selected.get());
        if (selected.isEmpty()) {
            new Alert(Alert.AlertType.WARNING, "No items selected.").showAndWait();
            return;
        }

        addToInvoiceBtn.setDisable(true);
        statusLabel.setText("Registering new medicines and building invoice items…");

        new Thread(() -> {
            List<PurchaseItem> purchaseItems = new ArrayList<>();
            for (ScannedRow row : selected) {
                try {
                    Medicine med = row.matchedMedicine;
                    if (med == null) {
                        // Register a new stub medicine
                        med = new Medicine();
                        med.setName(row.item.medicineName);
                        med.setManufacturer(
                            row.item.companyName != null && !row.item.companyName.isBlank()
                            ? row.item.companyName : "");
                        med.setActive(true);
                        med.setPackSize(1);
                        med.setPurchasePrice(row.item.purchasePrice);
                        med.setStockQuantity(BigDecimal.ZERO);
                        med.setMinimumStock(BigDecimal.ZERO);
                        medicineDAO.insert(med);
                        log.info("Registered new medicine from bill scan: {}", med.getName());
                    }

                    PurchaseItem pi = new PurchaseItem();
                    pi.setMedicineId(med.getId());
                    pi.setMedicineName(med.getName());
                    pi.setPackSize(1);
                    pi.setPurchasePrice(row.item.purchasePrice);
                    pi.setQuantity(row.item.qty);
                    pi.setBonusQuantity(row.item.bonusQty);
                    pi.setDiscountPercent(BigDecimal.ZERO);
                    pi.setTaxPercent(BigDecimal.ZERO);
                    pi.setBatchNumber(row.item.batchNumber);
                    pi.setExpiryDate(row.item.expiryDate);
                    pi.setSalePrice(BigDecimal.ZERO);
                    pi.setMrp(BigDecimal.ZERO);
                    pi.setCompanyName(row.item.companyName != null ? row.item.companyName : "");
                    pi.setTotalAmount(pi.getNetAmount());
                    purchaseItems.add(pi);
                } catch (Exception e) {
                    log.error("Failed to process scanned item: {}", row.item.medicineName, e);
                }
            }

            List<PurchaseItem> finalItems = purchaseItems;
            Platform.runLater(() -> {
                if (callback != null) callback.accept(finalItems);
                closeStage();
            });
        }, "bill-scan-register").start();
    }

    // ── Cancel ────────────────────────────────────────────────────────────────

    @FXML
    private void handleCancel() {
        closeStage();
    }

    private void closeStage() {
        Stage stage = (Stage) chooseFileBtn.getScene().getWindow();
        stage.close();
    }
}
