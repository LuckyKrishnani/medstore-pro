package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.dao.MedicineDAO;
import com.medstore.dao.SupplierDAO;
import com.medstore.model.Medicine;
import com.medstore.model.MedicineBatch;
import com.medstore.model.SaleUnits;
import com.medstore.model.Supplier;
import com.medstore.service.ExportService;
import com.medstore.util.AlertUtil;
import com.medstore.util.Shell;
import com.medstore.util.Tables;
import com.medstore.util.Toast;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Inventory list page. The table fills the screen; filter chips narrow it to low stock,
 * expiring or expired items. Clicking a row opens a drawer on the right with the medicine's
 * facts, its batches and the edit form; "Add medicine" opens the same drawer empty.
 */
public class InventoryController {

    private static final Logger log = LoggerFactory.getLogger(InventoryController.class);
    private static final int EXPIRING_DAYS = 60;
    private static final DateTimeFormatter EXP_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy");

    @FXML private BorderPane  root;
    @FXML private TextField   searchField;
    @FXML private CheckBox    showCatalogCheck;
    @FXML private ComboBox<String>   companyFilterCombo;
    @FXML private ComboBox<Supplier> distFilterCombo;
    @FXML private ToggleButton chipAll, chipLow, chipExpiring, chipExpired;
    @FXML private TableView<Medicine> medicineTable;
    @FXML private TableColumn<Medicine, String> colBarcode;
    @FXML private TableColumn<Medicine, String> colName;
    @FXML private TableColumn<Medicine, String> colGeneric;
    @FXML private TableColumn<Medicine, String> colCompany;
    @FXML private TableColumn<Medicine, String> colDistributor;
    @FXML private TableColumn<Medicine, Medicine> colStock;
    @FXML private TableColumn<Medicine, String> colSalePrice;
    @FXML private TableColumn<Medicine, Medicine> colExpiry;
    @FXML private TableColumn<Medicine, String> colBatch;
    @FXML private Label emptyLabel;

    // ── Drawer ─────────────────────────────────────────────────────────────────
    @FXML private VBox  drawer;
    @FXML private Label drawerTitle, drawerSub, drawerMsg;
    @FXML private HBox  factsRow;
    @FXML private Label factStock, factPrice, factExpiry;
    @FXML private VBox  batchSection;
    @FXML private TableView<MedicineBatch> batchTable;
    @FXML private Label nameError, companyError;

    // ── Form fields ────────────────────────────────────────────────────────────
    @FXML private TextField barcodeField;
    @FXML private TextField nameField;
    @FXML private TextField genericField;
    @FXML private ComboBox<String> manufacturerCombo;
    @FXML private ComboBox<String> categoryCombo;
    @FXML private TextField unitField;
    @FXML private TextField purchasePriceField;
    @FXML private TextField salePriceField;
    @FXML private TextField mrpField;
    @FXML private TextField taxField;
    @FXML private TextField stockField;
    @FXML private TextField minStockField;
    @FXML private DatePicker expiryPicker;
    @FXML private Label expiryLabel;
    @FXML private Label batchLabel;
    @FXML private Button writeOffButton;
    @FXML private TextField batchField;
    @FXML private TextField rackField;
    @FXML private TextField packSizeField;
    @FXML private TextField stripsPerPackField;
    @FXML private CheckBox sellByStripCheck;
    @FXML private Label stockLabel;
    @FXML private TextField purchaseDiscountField;
    @FXML private TextField cartonSizeField;
    @FXML private TextField bonusThresholdField;
    @FXML private TextField bonusQtyField;
    @FXML private CheckBox isFridgeCheck;
    @FXML private CheckBox isControlledCheck;
    @FXML private ComboBox<Supplier> distributorCombo;

    @FXML private Button saveButton;
    @FXML private Button deleteButton;
    @FXML private Label  statusLabel;
    @FXML private Button importBtn;
    @FXML private Button clearAllBtn;
    @FXML private Button newBtn;

    private final ObservableList<Medicine> medicines = FXCollections.observableArrayList();
    private final FilteredList<Medicine> shown = new FilteredList<>(medicines, m -> true);
    private final ToggleGroup chips = new ToggleGroup();
    private boolean canEdit;

    /** View-only roles lose the edit buttons; price and stock fields need their own permission. */
    private void applyPermissions() {
        canEdit       = com.medstore.util.SessionManager.can(com.medstore.model.Permission.INVENTORY_EDIT);
        boolean price = com.medstore.util.SessionManager.canChange(com.medstore.model.Permission.INVENTORY_PRICE);
        boolean stock = com.medstore.util.SessionManager.canChange(com.medstore.model.Permission.INVENTORY_ADJUST);
        for (Button b : new Button[]{saveButton, deleteButton, importBtn, clearAllBtn, newBtn}) {
            if (b != null) { b.setVisible(canEdit); b.setManaged(canEdit); }
        }
        for (TextField f : new TextField[]{salePriceField, mrpField, stripsPerPackField}) {
            if (f != null && !price) { f.setDisable(true); f.setTooltip(new Tooltip("Needs the Branch Head (price change)")); }
        }
        if (stockField != null && !stock) {
            stockField.setDisable(true);
            stockField.setTooltip(new Tooltip("Stock changes go through Purchase, Returns or a Branch Head adjustment"));
        }
    }
    private final MedicineDAO  medicineDAO  = new MedicineDAO();
    private final SupplierDAO  supplierDAO  = new SupplierDAO();
    private final ExportService exportService = new ExportService();
    private Medicine selectedMedicine;

    @FXML
    public void initialize() {
        applyPermissions();
        setupChips();
        setupTable();
        setupBatchTable();
        loadMedicines();
        loadCategories();
        loadCompanyNames();
        loadDistributors();

        medicineTable.getSelectionModel().selectedItemProperty().addListener(
            (obs, old, med) -> { if (med != null) openDrawerFor(med); }
        );

        searchField.textProperty().addListener((obs, old, val) -> applyFilter());
        companyFilterCombo.valueProperty().addListener((obs, old, val) -> applyFilter());
        distFilterCombo.valueProperty().addListener((obs, old, val) -> applyFilter());
        nameField.textProperty().addListener((o, a, b) -> showError(nameField, nameError, false));
        manufacturerCombo.getEditor().textProperty().addListener((o, a, b) -> showError(manufacturerCombo, companyError, false));
        // Company: type and the matching companies drop down ("ge" → GETZ PHARMA), ↓ ↑ Enter takes one
        com.medstore.util.SuggestBox.attach(manufacturerCombo.getEditor(), manufacturerCombo::getItems,
                manufacturerCombo::setValue);

        // Esc closes the drawer, Ctrl+S saves it (only while this screen is showing)
        Shell.onKeys(medicineTable, true, e -> {
            if (!drawer.isVisible()) return;
            if (e.getCode() == KeyCode.ESCAPE) { closeDrawer(); e.consume(); }
            else if (e.isShortcutDown() && e.getCode() == KeyCode.S && canEdit) { handleSave(); e.consume(); }
        });
    }

    // ── Filter chips ───────────────────────────────────────────────────────────

    private void setupChips() {
        for (ToggleButton c : new ToggleButton[]{chipAll, chipLow, chipExpiring, chipExpired}) c.setToggleGroup(chips);
        chips.selectedToggleProperty().addListener((o, was, now) -> {
            if (now == null) { was.setSelected(true); return; }   // one chip is always on
            applyFilter();
        });
    }

    private Predicate<Medicine> chipFilter() {
        Toggle t = chips.getSelectedToggle();
        if (t == chipLow)      return Medicine::isLowStock;
        if (t == chipExpiring) return m -> inStock(m) && m.isExpiringSoon(EXPIRING_DAYS);
        if (t == chipExpired)  return m -> inStock(m) && m.isExpired();
        return m -> true;
    }

    private static boolean inStock(Medicine m) {
        return m.getStockQuantity() != null && m.getStockQuantity().signum() > 0;
    }

    private void updateChipCounts() {
        long low = medicines.stream().filter(Medicine::isLowStock).count();
        long soon = medicines.stream().filter(m -> inStock(m) && m.isExpiringSoon(EXPIRING_DAYS)).count();
        long gone = medicines.stream().filter(m -> inStock(m) && m.isExpired()).count();
        chipAll.setText("All  " + medicines.size());
        chipLow.setText("Low stock  " + low);
        chipExpiring.setText("Expiring ≤ " + EXPIRING_DAYS + " days  " + soon);
        chipExpired.setText("Expired  " + gone);
    }

    // ── Table ──────────────────────────────────────────────────────────────────

    private void setupTable() {
        colName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getName()));
        colGeneric.setCellValueFactory(c -> new SimpleStringProperty(nz(c.getValue().getGenericName())));
        colBarcode.setCellValueFactory(c -> new SimpleStringProperty(nz(c.getValue().getBarcode())));
        colCompany.setCellValueFactory(c -> new SimpleStringProperty(nz(c.getValue().getManufacturer())));
        colDistributor.setCellValueFactory(c -> new SimpleStringProperty(nz(c.getValue().getSupplierName())));
        colSalePrice.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getSalePrice() != null ? String.format("%,.2f", c.getValue().getSalePrice()) : ""));
        colSalePrice.getStyleClass().add("num-cell");
        colBatch.setCellValueFactory(c -> new SimpleStringProperty(nz(c.getValue().getBatchNumber())));

        // Stock: number + pill (Out / Low / OK)
        colStock.setCellValueFactory(c -> new javafx.beans.property.SimpleObjectProperty<>(c.getValue()));
        colStock.setComparator(java.util.Comparator.comparing(m -> m.getStockQuantity() == null ? BigDecimal.ZERO : m.getStockQuantity()));
        colStock.setCellFactory(col -> new TableCell<>() {
            private final Label pill = new Label();
            { pill.getStyleClass().add("pill"); setContentDisplay(ContentDisplay.RIGHT); setGraphicTextGap(8); }
            @Override protected void updateItem(Medicine m, boolean empty) {
                super.updateItem(m, empty);
                if (empty || m == null) { setText(null); setGraphic(null); return; }
                BigDecimal q = m.getStockQuantity() == null ? BigDecimal.ZERO : m.getStockQuantity();
                BigDecimal ex = m.getExpiredQuantity() == null ? BigDecimal.ZERO : m.getExpiredQuantity();
                setText(SaleUnits.describe(q, m.perPack())
                    + (ex.signum() > 0 ? "  (+" + SaleUnits.describe(ex, m.perPack()) + " expired)" : ""));
                pill.getStyleClass().removeAll("pill-ok", "pill-warn", "pill-danger", "pill-muted");
                if (m.isFromCatalog() && q.signum() == 0) { pill.setText("Catalogue"); pill.getStyleClass().add("pill-muted"); }
                else if (q.signum() <= 0)  { pill.setText("Out");  pill.getStyleClass().add("pill-danger"); }
                else if (m.isLowStock())   { pill.setText("Low");  pill.getStyleClass().add("pill-warn"); }
                else                       { pill.setText("OK");   pill.getStyleClass().add("pill-ok"); }
                setGraphic(pill);
            }
        });

        // Expiry: date in colour, with an "Expired" pill
        colExpiry.setCellValueFactory(c -> new javafx.beans.property.SimpleObjectProperty<>(c.getValue()));
        colExpiry.setComparator(java.util.Comparator.comparing(m -> m.getExpiryDate() == null ? LocalDate.MAX : m.getExpiryDate()));
        colExpiry.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(Medicine m, boolean empty) {
                super.updateItem(m, empty);
                getStyleClass().removeAll("text-danger", "text-warn");
                setGraphic(null);
                if (empty || m == null || m.getExpiryDate() == null) { setText(empty ? null : "—"); return; }
                setText(m.getExpiryDate().format(EXP_FMT));
                if (m.isExpired()) {
                    getStyleClass().add("text-danger");
                    Label p = new Label("Expired"); p.getStyleClass().addAll("pill", "pill-danger");
                    setGraphic(p); setContentDisplay(ContentDisplay.RIGHT); setGraphicTextGap(6);
                } else if (m.isExpiringSoon(EXPIRING_DAYS)) {
                    getStyleClass().add("text-warn");
                }
            }
        });

        SortedListHolder.bind(medicineTable, shown);
        medicineTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
    }

    /** Keeps column sorting working on top of the filtered list. */
    private static final class SortedListHolder {
        static void bind(TableView<Medicine> t, FilteredList<Medicine> f) {
            javafx.collections.transformation.SortedList<Medicine> s = new javafx.collections.transformation.SortedList<>(f);
            s.comparatorProperty().bind(t.comparatorProperty());
            t.setItems(s);
        }
    }

    private void setupBatchTable() {
        LocalDate today = LocalDate.now();
        Tables.col(batchTable, "Batch",   100, MedicineBatch::getBatchNumber);
        Tables.col(batchTable, "Expiry",   95, b -> b.getExpiryDate() == null ? "" : Tables.text(b.getExpiryDate())
                + (b.getExpiryDate().isBefore(today) ? "  EXPIRED" : ""));
        Tables.col(batchTable, "Qty",      95, MedicineBatch::quantityText);
        Tables.col(batchTable, "Price",    60, MedicineBatch::getSalePrice);
        Tables.col(batchTable, "MRP",      55, MedicineBatch::getMrp);
        Tables.col(batchTable, "Cost",     60, MedicineBatch::getPurchasePrice);
        Tables.col(batchTable, "Supplier", 100, b -> b.getSupplierName() != null ? b.getSupplierName() : "");
        Tables.col(batchTable, "Source",   75, b -> nz(b.getSource()) + (b.getPurchaseRef() != null ? " " + b.getPurchaseRef() : ""));
        Tables.col(batchTable, "Received", 110, MedicineBatch::getReceivedAt);
        batchTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        batchTable.setRowFactory(tv -> {
            TableRow<MedicineBatch> row = new TableRow<>() {
                @Override protected void updateItem(MedicineBatch b, boolean empty) {
                    super.updateItem(b, empty);
                    getStyleClass().removeAll("row-expired");
                    if (!empty && b != null && b.isExpired()) getStyleClass().add("row-expired");
                }
            };
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) editBatch(row.getItem());
            });
            return row;
        });
    }

    private void showBatches(List<MedicineBatch> batches) {
        batchTable.getItems().setAll(batches);
        boolean anyExpired = batches.stream().anyMatch(MedicineBatch::isExpired);
        show(writeOffButton, anyExpired && com.medstore.util.SessionManager.can(com.medstore.model.Permission.INVENTORY_ADJUST));
    }

    /** Opening batch / expiry fields: only when adding a medicine; existing batches are edited in the batch list. */
    private void showOpeningBatch(boolean on) {
        show(expiryPicker, on); show(batchField, on);
        show(expiryLabel, on);  show(batchLabel, on);
    }

    /** Correct one batch: number, expiry (month/year), its own selling price and MRP. Audited on the server. */
    private void editBatch(MedicineBatch b) {
        if (!canEdit) return;
        TextField no    = new TextField(nz(b.getBatchNumber()));
        TextField exp   = new TextField(com.medstore.model.BatchRules.formatMonthYear(b.getExpiryDate()));
        exp.setPromptText("MM/YYYY");
        TextField price = new TextField(b.getSalePrice() == null ? "" : b.getSalePrice().toPlainString());
        TextField mrp   = new TextField(b.getMrp() == null ? "" : b.getMrp().toPlainString());
        javafx.scene.layout.GridPane g = new javafx.scene.layout.GridPane();
        g.setHgap(10); g.setVgap(8); g.setPadding(new javafx.geometry.Insets(12));
        g.addRow(0, new Label("Batch no."), no);
        g.addRow(1, new Label("Expiry (MM/YYYY)"), exp);
        g.addRow(2, new Label("Sale price (pack)"), price);
        g.addRow(3, new Label("MRP (pack)"), mrp);
        Label note = new Label("In stock: " + b.getQuantity().stripTrailingZeros().toPlainString()
            + " pack(s). Changes are written to the audit log.");
        note.getStyleClass().add("muted");
        g.add(note, 0, 4, 2, 1);
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle("Correct batch");
        d.setHeaderText((selectedMedicine != null ? selectedMedicine.getName() + " — " : "") + "batch " + nz(b.getBatchNumber()));
        d.getDialogPane().setContent(g);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (batchTable.getScene() != null) d.initOwner(batchTable.getScene().getWindow());
        java.util.Optional<ButtonType> r = d.showAndWait();
        if (r.isEmpty() || r.get() != ButtonType.OK) return;
        LocalDate e = com.medstore.model.BatchRules.parseMonthYear(exp.getText());
        if (e == null) { showMsg("Expiry must be month/year, e.g. 03/2027."); return; }
        try {
            BigDecimal sp = price.getText().isBlank() ? null : new BigDecimal(price.getText().trim());
            BigDecimal mp = mrp.getText().isBlank() ? null : new BigDecimal(mrp.getText().trim());
            if (e.isBefore(LocalDate.now()) && !AlertUtil.confirm("Expired",
                    "Expiry " + exp.getText().trim() + " has passed: this batch will count as expired stock. Save?")) return;
            medicineDAO.updateBatch(b.getId(), no.getText(), e, sp, mp);
            Toast.success(medicineTable, "Batch corrected");
            reloadSelected();
        } catch (NumberFormatException nfe) {
            showMsg("Price and MRP must be numbers.");
        } catch (Exception ex) {
            showMsg(ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
    }

    @FXML
    private void handleWriteOffExpired() {
        if (selectedMedicine == null) return;
        Medicine m = selectedMedicine;
        BigDecimal ex = batchTable.getItems().stream().filter(MedicineBatch::isExpired)
            .map(MedicineBatch::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (!AlertUtil.confirm("Write off expired stock",
                "Remove " + ex.stripTrailingZeros().toPlainString() + " expired pack(s) of " + m.getName()
                + " from stock (destroyed / not returnable)?\nTo send it back to the distributor use Supplier Return instead.")) return;
        try {
            BigDecimal n = medicineDAO.writeOffExpired(m.getId(), "Expired stock written off in Inventory");
            Toast.success(medicineTable, n.stripTrailingZeros().toPlainString() + " expired pack(s) written off");
            loadMedicines();
            reloadSelected();
        } catch (Exception e) {
            showMsg(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /**
     * Recount list: batches holding a part strip (or part pack) left over from the old loose-tablet
     * sales. The Branch Head counts the shelf and enters the whole strips actually there; the
     * difference is recorded as a stock adjustment and in the audit log.
     */
    @FXML
    private void handleRecountList() {
        List<MedicineBatch> list;
        try {
            list = medicineDAO.findRecountList();
        } catch (Exception e) {
            showMsg(e.getMessage() == null ? e.toString() : e.getMessage());
            return;
        }
        if (list.isEmpty()) {
            Toast.success(medicineTable, "Nothing to recount: every batch is whole strips or packs.");
            return;
        }
        ListView<MedicineBatch> view = new ListView<>(FXCollections.observableArrayList(list));
        view.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(MedicineBatch b, boolean empty) {
                super.updateItem(b, empty);
                setText(empty || b == null ? null
                    : b.getMedicineName() + "   ·   batch " + (b.getBatchNumber() == null || b.getBatchNumber().isBlank() ? "-" : b.getBatchNumber())
                      + (b.getExpiryDate() != null ? "  exp " + com.medstore.model.BatchRules.formatMonthYear(b.getExpiryDate()) : "")
                      + "   ·   " + b.getQuantity().stripTrailingZeros().toPlainString() + " packs = "
                      + SaleUnits.exactStrips(b.getQuantity(), b.getPerPack()).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                      + (b.getPerPack() > 1 ? " strips" : " packs"));
            }
        });
        view.setPrefSize(720, 360);
        Dialog<ButtonType> dlg = new Dialog<>();
        dlg.setTitle("Recount list");
        dlg.setHeaderText(list.size() + " batch(es) are not a whole number of strips (left over from loose-tablet sales).\n"
            + "Count the shelf, then choose a batch and enter what is really there.");
        ButtonType correct = new ButtonType("Enter count…", ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(correct, ButtonType.CLOSE);
        dlg.getDialogPane().setContent(view);
        if (medicineTable.getScene() != null) dlg.initOwner(medicineTable.getScene().getWindow());
        view.getSelectionModel().selectFirst();
        java.util.Optional<ButtonType> r = dlg.showAndWait();
        if (r.isEmpty() || r.get() != correct) return;
        MedicineBatch b = view.getSelectionModel().getSelectedItem();
        if (b == null) return;
        String unit = b.getPerPack() > 1 ? "strips" : "packs";
        TextInputDialog count = new TextInputDialog(String.valueOf(SaleUnits.wholeStrips(b.getQuantity(), b.getPerPack())));
        count.setTitle("Recount " + b.getMedicineName());
        count.setHeaderText("Batch " + b.getBatchNumber() + ": stock shows "
            + SaleUnits.exactStrips(b.getQuantity(), b.getPerPack()).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            + " " + unit + ".\nEnter the whole " + unit + " on the shelf (the part " + unit.substring(0, unit.length() - 1)
            + " is written off).");
        count.setContentText("Whole " + unit + ":");
        if (medicineTable.getScene() != null) count.initOwner(medicineTable.getScene().getWindow());
        java.util.Optional<String> v = count.showAndWait();
        if (v.isEmpty()) return;
        long n;
        try { n = Long.parseLong(v.get().trim()); if (n < 0) throw new NumberFormatException(); }
        catch (NumberFormatException e) { showMsg("Enter a whole number of " + unit + "."); return; }
        try {
            medicineDAO.recountBatch(b.getId(), n, "Recount: part strip from old loose sales");
            Toast.success(medicineTable, b.getMedicineName() + " batch " + b.getBatchNumber() + " set to " + n + " " + unit);
            loadMedicines();
            reloadSelected();
            handleRecountList();   // next one
        } catch (Exception e) {
            showMsg(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** Reloads the open medicine's batches. */
    private void reloadSelected() {
        if (selectedMedicine == null) return;
        long id = selectedMedicine.getId();
        new Thread(() -> {
            try {
                List<MedicineBatch> batches = medicineDAO.findBatches(id);
                Platform.runLater(() -> { if (selectedMedicine != null && selectedMedicine.getId() == id) showBatches(batches); });
            } catch (Exception e) { log.warn("Batches reload failed: {}", e.getMessage()); }
        }, "reload-batches").start();
    }

    private void loadMedicines() {
        statusLabel.setText("Loading…");
        new Thread(() -> {
            try {
                List<Medicine> list = showCatalogCheck != null && showCatalogCheck.isSelected()
                    ? medicineDAO.findAll() : medicineDAO.findInUse();
                Platform.runLater(() -> { medicines.setAll(list); updateChipCounts(); applyFilter(); });
            } catch (Exception e) {
                Platform.runLater(() -> { statusLabel.setText(""); AlertUtil.error("Load Error", e.getMessage()); });
            }
        }, "load-medicines").start();
    }

    private void loadCategories() {
        new Thread(() -> {
            try {
                java.util.List<String> cats = new com.medstore.dao.CategoryDAO().findAllNames();
                Platform.runLater(() -> categoryCombo.setItems(FXCollections.observableArrayList(cats)));
            } catch (Exception e) {
                log.warn("Could not load categories", e);
            }
        }, "load-categories").start();
    }

    private void loadDistributors() {
        new Thread(() -> {
            try {
                List<Supplier> list = supplierDAO.findAll();
                Platform.runLater(() -> {
                    Supplier current = distributorCombo.getValue();
                    distributorCombo.setItems(FXCollections.observableArrayList(list));
                    // Cell factory: show  Name  [CompanyName]
                    javafx.util.Callback<ListView<Supplier>, ListCell<Supplier>> factory =
                        lv -> new ListCell<>() {
                            @Override protected void updateItem(Supplier s, boolean empty) {
                                super.updateItem(s, empty);
                                if (empty || s == null) { setText(null); return; }
                                setText(s.getName()
                                    + (s.getCompanyName() != null && !s.getCompanyName().isBlank()
                                       ? "  [" + s.getCompanyName() + "]" : ""));
                            }
                        };
                    distributorCombo.setCellFactory(factory);
                    distributorCombo.setButtonCell(factory.call(null));
                    if (current != null) distributorCombo.setValue(current);
                    // Also wire table filter combo with same cell factory
                    distFilterCombo.setItems(FXCollections.observableArrayList(list));
                    distFilterCombo.setCellFactory(factory);
                    distFilterCombo.setButtonCell(factory.call(null));
                });
            } catch (Exception e) {
                log.warn("Could not load distributors", e);
            }
        }, "load-distributors").start();
    }

    private void loadCompanyNames() {
        new Thread(() -> {
            try {
                java.util.List<String> names =
                    new com.medstore.dao.CompanyDAO().findAllNames();
                Platform.runLater(() -> {
                    String current = manufacturerCombo.getEditor().getText();
                    manufacturerCombo.setItems(FXCollections.observableArrayList(names));
                    if (current != null && !current.isBlank())
                        manufacturerCombo.getEditor().setText(current);
                    // Also populate the table filter combo
                    companyFilterCombo.setItems(FXCollections.observableArrayList(names));
                });
            } catch (Exception e) {
                log.warn("Could not load company names", e);
            }
        }, "load-companies").start();
    }

    private void applyFilter() {
        String lower = searchField.getText() != null ? searchField.getText().toLowerCase().trim() : "";
        String companyFilter = companyFilterCombo.getValue();
        Supplier distFilter  = distFilterCombo.getValue();
        Predicate<Medicine> chip = chipFilter();
        shown.setPredicate(m -> {
            boolean textOk = lower.isBlank() ||
                (m.getName()         != null && m.getName().toLowerCase().contains(lower)) ||
                (m.getBarcode()      != null && m.getBarcode().toLowerCase().contains(lower)) ||
                (m.getGenericName()  != null && m.getGenericName().toLowerCase().contains(lower)) ||
                (m.getManufacturer() != null && m.getManufacturer().toLowerCase().contains(lower)) ||
                (m.getSupplierName() != null && m.getSupplierName().toLowerCase().contains(lower));
            boolean companyOk = companyFilter == null || companyFilter.equalsIgnoreCase(m.getManufacturer());
            boolean distOk = distFilter == null || distFilter.getId() == m.getSupplierId();
            return textOk && companyOk && distOk && chip.test(m);
        });
        statusLabel.setText(shown.size() == medicines.size() ? medicines.size() + " medicines"
                : shown.size() + " of " + medicines.size() + " medicines");
        emptyLabel.setText(medicines.isEmpty() ? "No medicines yet. Use “Add medicine” or Import CSV."
                : "No medicines match these filters.");
    }

    // ── Drawer ─────────────────────────────────────────────────────────────────

    private void openDrawerFor(Medicine m) {
        populateForm(m);
        drawerTitle.setText(m.getName());
        drawerSub.setText(String.join("  ·  ", java.util.stream.Stream.of(m.getGenericName(), m.getManufacturer(), m.getSupplierName())
                .filter(s -> s != null && !s.isBlank()).toList()));
        BigDecimal q = m.getStockQuantity() == null ? BigDecimal.ZERO : m.getStockQuantity();
        factStock.setText(q.stripTrailingZeros().toPlainString() + " " + nz(m.getUnit()).toLowerCase()
                + (m.isLowStock() ? "  (low)" : ""));
        factStock.getStyleClass().removeAll("text-danger", "text-warn");
        if (q.signum() <= 0) factStock.getStyleClass().add("text-danger");
        else if (m.isLowStock()) factStock.getStyleClass().add("text-warn");
        factPrice.setText(m.getSalePrice() == null ? "—" : "Rs. " + String.format("%,.2f", m.getSalePrice()));
        factExpiry.setText(m.getExpiryDate() == null ? "—" : m.getExpiryDate().format(EXP_FMT));
        factExpiry.getStyleClass().removeAll("text-danger", "text-warn");
        if (m.isExpired()) factExpiry.getStyleClass().add("text-danger");
        else if (m.isExpiringSoon(EXPIRING_DAYS)) factExpiry.getStyleClass().add("text-warn");
        show(factsRow, true);
        show(batchSection, true);
        showOpeningBatch(false);
        deleteButton.setVisible(canEdit); deleteButton.setManaged(canEdit);
        batchTable.getItems().clear();
        long id = m.getId();
        new Thread(() -> {
            try {
                List<MedicineBatch> batches = medicineDAO.findBatches(id);
                Platform.runLater(() -> { if (selectedMedicine != null && selectedMedicine.getId() == id) showBatches(batches); });
            } catch (Exception e) {
                log.warn("Batches load failed: {}", e.getMessage());
            }
        }, "load-batches").start();
        showDrawer();
    }

    @FXML
    private void handleNew() {
        medicineTable.getSelectionModel().clearSelection();
        clearForm();
        drawerTitle.setText("Add medicine");
        drawerSub.setText("Fields with * are required. Stock normally comes in through Purchase.");
        show(factsRow, false);
        show(batchSection, false);
        showOpeningBatch(true);
        deleteButton.setVisible(false); deleteButton.setManaged(false);
        showDrawer();
        Platform.runLater(nameField::requestFocus);
    }

    private void showDrawer() {
        hideMsg();
        if (drawer.isVisible()) return;
        show(drawer, true);
        setWideColumns(false);
        drawer.setTranslateX(drawer.getPrefWidth());
        TranslateTransition t = new TranslateTransition(Duration.millis(180), drawer);
        t.setToX(0);
        t.play();
    }

    @FXML
    private void closeDrawer() {
        show(drawer, false);
        setWideColumns(true);
        medicineTable.getSelectionModel().clearSelection();
        selectedMedicine = null;
        medicineTable.requestFocus();
    }

    private static void show(javafx.scene.Node n, boolean on) { n.setVisible(on); n.setManaged(on); }

    /** While the drawer is open the table is narrower: keep name, company, stock, price and expiry. */
    private void setWideColumns(boolean wide) {
        for (TableColumn<Medicine, ?> c : List.of(colGeneric, colDistributor, colBatch, colBarcode)) c.setVisible(wide);
    }

    private void showError(javafx.scene.control.Control field, Label err, boolean on) {
        show(err, on);
        Styles.set(field, on ? Styles.of("bd-danger", "bdr-6") : Styles.of());
    }

    private void showMsg(String text) {
        drawerMsg.setText(text);
        show(drawerMsg, true);
    }

    private void hideMsg() { show(drawerMsg, false); }

    private void populateForm(Medicine m) {
        selectedMedicine = m;
        barcodeField.setText(m.getBarcode() != null ? m.getBarcode() : "");
        nameField.setText(m.getName());
        genericField.setText(m.getGenericName() != null ? m.getGenericName() : "");
        manufacturerCombo.setValue(m.getManufacturer() != null ? m.getManufacturer() : "");
        categoryCombo.setValue(m.getCategoryName());
        // Select distributor by supplierId
        if (m.getSupplierId() > 0) {
            distributorCombo.getItems().stream()
                .filter(s -> s.getId() == m.getSupplierId())
                .findFirst()
                .ifPresent(distributorCombo::setValue);
        } else {
            distributorCombo.setValue(null);
        }
        unitField.setText(m.getUnit() != null ? m.getUnit() : "PCS");
        purchasePriceField.setText(m.getPurchasePrice() != null ? m.getPurchasePrice().toPlainString() : "0");
        salePriceField.setText(m.getSalePrice() != null ? m.getSalePrice().toPlainString() : "0");
        mrpField.setText(m.getMrp() != null ? m.getMrp().toPlainString() : "");
        taxField.setText(m.getTaxPercent() != null ? m.getTaxPercent().toPlainString() : "0");
        stockField.setText(m.getStockQuantity() != null ? m.getStockQuantity().toPlainString() : "0");
        minStockField.setText(m.getMinimumStock() != null ? m.getMinimumStock().toPlainString() : "10");
        expiryPicker.setValue(m.getExpiryDate());
        batchField.setText(m.getBatchNumber() != null ? m.getBatchNumber() : "");
        rackField.setText(m.getRackLocation() != null ? m.getRackLocation() : "");
        packSizeField.setText(String.valueOf(m.getPackSize() > 0 ? m.getPackSize() : 1));
        stripsPerPackField.setText(String.valueOf(Math.max(1, m.getStripsPerPack())));
        sellByStripCheck.setSelected(m.isSellByStrip());
        if (stockLabel != null) stockLabel.setText(m.perPack() > 1 ? "Stock (packs) — " + m.stockText() : "Stock (packs)");
        purchaseDiscountField.setText(m.getPurchaseDiscount() != null ? m.getPurchaseDiscount().toPlainString() : "0");
        cartonSizeField.setText(String.valueOf(m.getCartonSize()));
        bonusThresholdField.setText(String.valueOf(m.getBonusThreshold()));
        bonusQtyField.setText(String.valueOf(m.getBonusQty()));
        isFridgeCheck.setSelected(m.isFridge());
        isControlledCheck.setSelected(m.isControlled());
    }

    @FXML
    private void handleSave() {
        hideMsg();
        boolean noName = nameField.getText() == null || nameField.getText().isBlank();
        String co = manufacturerCombo.getEditor().getText();
        // required for new medicines; many older records have no company and must stay editable
        boolean noCompany = selectedMedicine == null
                && (co == null || co.isBlank()) && (manufacturerCombo.getValue() == null || manufacturerCombo.getValue().isBlank());
        showError(nameField, nameError, noName);
        showError(manufacturerCombo, companyError, noCompany);
        if (noName || noCompany) { showMsg("Fill in the required fields marked in red."); return; }
        try {
            Medicine m = buildFromForm();
            boolean update = selectedMedicine != null;
            if (update) {
                m.setId(selectedMedicine.getId());
                m.setStockAsLoaded(selectedMedicine.getStockQuantity());
                medicineDAO.update(m);
            } else {
                medicineDAO.insert(m);
            }
            closeDrawer();
            clearForm();
            loadMedicines();
            Toast.success(medicineTable, (update ? "Saved changes to " : "Added ") + m.getName());
        } catch (Exception e) {
            showMsg(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    @FXML
    private void handleDelete() {
        if (selectedMedicine == null) return;
        Medicine m = selectedMedicine;
        if (!AlertUtil.confirm("Deactivate medicine", "Deactivate " + m.getName()
                + "?\nIt disappears from the list and from billing. Past bills are kept.")) return;
        try {
            m.setActive(false);
            m.setStockAsLoaded(m.getStockQuantity());
            medicineDAO.update(m);
            closeDrawer();
            clearForm();
            loadMedicines();
            Toast.success(medicineTable, m.getName() + " deactivated");
        } catch (Exception e) {
            showMsg(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    @FXML
    private void handleExportExcel() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Save Inventory Report");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel", "*.xlsx"));
        fc.setInitialFileName("inventory.xlsx");
        java.io.File f = fc.showSaveDialog(medicineTable.getScene().getWindow());
        if (f == null) return;
        try {
            exportService.exportInventoryExcel(f.toPath());
            AlertUtil.info("Exported", "Inventory exported to " + f.getAbsolutePath());
        } catch (Exception e) {
            AlertUtil.error("Export Error", e.getMessage());
        }
    }

    @FXML
    private void handlePrint() {
        List<Medicine> items = medicineTable.getItems();
        if (items == null || items.isEmpty()) {
            AlertUtil.warn("No Data", "No medicines to print."); return;
        }
        String[] headers = {"Barcode", "Name", "Category", "Stock", "Sale Price", "Expiry", "Batch"};
        List<String[]> rows = new ArrayList<>();
        for (Medicine m : items) {
            rows.add(new String[]{
                m.getBarcode()    != null ? m.getBarcode()    : "",
                m.getName()       != null ? m.getName()       : "",
                m.getCategoryName() != null ? m.getCategoryName() : "",
                m.getStockQuantity() != null ? m.getStockQuantity().toPlainString() : "0",
                m.getSalePrice()  != null ? "Rs." + m.getSalePrice().toPlainString() : "",
                m.getExpiryDate() != null ? m.getExpiryDate().format(DateTimeFormatter.ofPattern("dd-MMM-yyyy")) : "",
                m.getBatchNumber()!= null ? m.getBatchNumber(): ""
            });
        }
        openTablePreview("Inventory List", "", headers, rows);
    }

    private void openTablePreview(String title, String dateRange, String[] headers, List<String[]> rows) {
        try {
            FXMLLoader loader = new FXMLLoader(
                getClass().getResource("/fxml/table_print_preview.fxml"));
            Stage stage = new Stage();
            stage.setTitle("Print Preview — " + title);
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setScene(com.medstore.util.FxmlLoader.themed(loader.load()));
            TablePrintPreviewController ctrl = loader.getController();
            ctrl.loadData(title, dateRange, headers, rows);
            stage.show();
        } catch (Exception e) {
            log.error("Print preview error", e);
            AlertUtil.error("Preview Error", e.getMessage());
        }
    }

    @FXML
    private void handleRefresh() { loadMedicines(); }

    @FXML
    private void handleClearAll() {
        if (!AlertUtil.confirm("Clear All Medicines",
                "This will permanently delete ALL medicines from inventory.\nThis cannot be undone. Continue?")) return;
        new Thread(() -> {
            try {
                medicineDAO.deleteAll();
                Platform.runLater(() -> {
                    statusLabel.setText("All medicines deleted.");
                    loadMedicines();
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Error", e.getMessage()));
            }
        }, "clear-medicines").start();
    }

    @FXML
    private void handleImportCsv() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Select Medicine CSV File");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV Files", "*.csv"));
        java.io.File file = fc.showOpenDialog(medicineTable.getScene().getWindow());
        if (file == null) return;

        statusLabel.setText("Importing…");
        new Thread(() -> {
            int imported = 0, skipped = 0;
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(file),
                            java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                boolean header = true;
                while ((line = br.readLine()) != null) {
                    if (header) { header = false; continue; }
                    String[] c = parseCsvLine(line);
                    if (c.length < 3) continue;
                    String regNo    = c[0].trim();
                    String company  = c[1].trim();
                    String brand    = c[2].trim();
                    String formula  = c.length > 3 ? c[3].trim() : "";
                    String packSize = c.length > 4 ? c[4].trim() : "";
                    String mrpRaw   = c.length > 5 ? c[5].trim() : "";
                    if (brand.isEmpty()) continue;

                    BigDecimal mrp = parseMrp(mrpRaw);

                    Medicine m = new Medicine();
                    m.setBarcode(regNo.isEmpty() ? null : regNo + (packSize.isEmpty() ? "" : "-" + packSize.replaceAll("[^A-Za-z0-9]", "")));
                    m.setName(brand);
                    m.setGenericName(formula);
                    m.setManufacturer(company);
                    m.setUnit(packSize);
                    m.setMrp(mrp);
                    m.setSalePrice(mrp);
                    m.setPurchasePrice(BigDecimal.ZERO);
                    m.setStockQuantity(BigDecimal.ZERO);
                    m.setMinimumStock(BigDecimal.TEN);
                    m.setTaxPercent(BigDecimal.ZERO);
                    m.setDiscountPercent(BigDecimal.ZERO);
                    m.setPackSize(1);
                    m.setSellByStrip(false);
                    m.setStripsPerPack(1);
                    m.setActive(true);
                    try {
                        medicineDAO.insert(m);
                        imported++;
                    } catch (Exception e) {
                        skipped++;
                    }
                }
            } catch (Exception e) {
                log.error("CSV import failed", e);
                Platform.runLater(() -> AlertUtil.error("Import Error", e.getMessage()));
                return;
            }
            final int imp = imported, skip = skipped;
            Platform.runLater(() -> {
                statusLabel.setText("Import complete: " + imp + " added, " + skip + " skipped.");
                loadMedicines();
            });
        }, "csv-import").start();
    }

    private String[] parseCsvLine(String line) {
        java.util.List<String> tokens = new java.util.ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                inQuotes = !inQuotes;
            } else if (ch == ',' && !inQuotes) {
                tokens.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        tokens.add(sb.toString());
        return tokens.toArray(new String[0]);
    }

    private BigDecimal parseMrp(String raw) {
        if (raw == null || raw.isBlank()) return BigDecimal.ZERO;
        // Strip "Rs. ", commas, spaces
        String cleaned = raw.replaceAll("Rs\\.?\\s*", "").replaceAll(",", "").trim();
        try { return new BigDecimal(cleaned); } catch (Exception e) { return BigDecimal.ZERO; }
    }

    private Medicine buildFromForm() {
        Medicine m = new Medicine();
        m.setBarcode(barcodeField.getText().trim().isEmpty() ? null : barcodeField.getText().trim());
        m.setName(nameField.getText().trim());
        m.setGenericName(genericField.getText().trim());
        String mfg = manufacturerCombo.getEditor().getText().trim();
        if (mfg.isEmpty() && manufacturerCombo.getValue() != null)
            mfg = manufacturerCombo.getValue().trim();
        m.setManufacturer(mfg.isEmpty() ? null : mfg);
        m.setUnit(unitField.getText().trim().isEmpty() ? "PCS" : unitField.getText().trim());
        m.setPurchasePrice(parseBD(purchasePriceField.getText()));
        m.setSalePrice(parseBD(salePriceField.getText()));
        m.setMrp(parseBD(mrpField.getText()));
        m.setTaxPercent(parseBD(taxField.getText()));
        m.setStockQuantity(parseBD(stockField.getText()));
        m.setMinimumStock(parseBD(minStockField.getText()));
        m.setExpiryDate(expiryPicker.getValue());
        m.setBatchNumber(batchField.getText().trim());
        m.setRackLocation(rackField.getText().trim());
        try { m.setPackSize(Integer.parseInt(packSizeField.getText().trim())); }
        catch (NumberFormatException e) { m.setPackSize(1); }
        try { m.setStripsPerPack(Integer.parseInt(stripsPerPackField.getText().trim())); }
        catch (NumberFormatException e) { m.setStripsPerPack(1); }
        m.setSellByStrip(sellByStripCheck.isSelected());
        m.setPurchaseDiscount(parseBD(purchaseDiscountField.getText()));
        try { m.setCartonSize(Integer.parseInt(cartonSizeField.getText().trim())); }
        catch (NumberFormatException e) { m.setCartonSize(0); }
        try { m.setBonusThreshold(Integer.parseInt(bonusThresholdField.getText().trim())); }
        catch (NumberFormatException e) { m.setBonusThreshold(0); }
        try { m.setBonusQty(Integer.parseInt(bonusQtyField.getText().trim())); }
        catch (NumberFormatException e) { m.setBonusQty(0); }
        m.setFridge(isFridgeCheck.isSelected());
        m.setControlled(isControlledCheck.isSelected());
        Supplier dist = distributorCombo.getValue();
        if (dist != null) { m.setSupplierId(dist.getId()); m.setSupplierName(dist.getName()); }
        m.setActive(true);
        return m;
    }

    private BigDecimal parseBD(String s) {
        try { return new BigDecimal(s.trim()); }
        catch (Exception e) { return BigDecimal.ZERO; }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private void clearForm() {
        selectedMedicine = null;
        barcodeField.clear(); nameField.clear(); genericField.clear();
        manufacturerCombo.setValue(null);
        manufacturerCombo.getEditor().clear();
        categoryCombo.setValue(null);
        unitField.setText("PCS");
        purchasePriceField.setText("0"); salePriceField.setText("0");
        mrpField.clear(); taxField.setText("0"); stockField.setText("0");
        minStockField.setText("10"); expiryPicker.setValue(null);
        batchField.clear(); rackField.clear();
        packSizeField.setText("1"); stripsPerPackField.setText("1");
        sellByStripCheck.setSelected(false);
        if (stockLabel != null) stockLabel.setText("Stock (packs)");
        purchaseDiscountField.setText("0"); cartonSizeField.setText("0");
        bonusThresholdField.setText("0"); bonusQtyField.setText("0");
        isFridgeCheck.setSelected(false);
        isControlledCheck.setSelected(false);
        distributorCombo.setValue(null);
        showError(nameField, nameError, false);
        showError(manufacturerCombo, companyError, false);
    }
}
