package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.dao.MedicineDAO;
import com.medstore.dao.MedicineSupplierDAO;
import com.medstore.dao.SupplierDAO;
import com.medstore.model.Medicine;
import com.medstore.model.MedicineSupplier;
import com.medstore.model.PurchaseOrder;
import com.medstore.model.Supplier;
import com.medstore.service.SmartOrderService;
import com.medstore.service.SmartOrderService.ConflictItem;
import com.medstore.service.SmartOrderService.ResolvedItem;
import com.medstore.service.SmartOrderService.StockAnalysis;
import com.medstore.util.AlertUtil;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.control.cell.ComboBoxTableCell;
import javafx.scene.layout.HBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class SmartOrderController {

    private static final Logger log = LoggerFactory.getLogger(SmartOrderController.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm");

    // ── Top bar ────────────────────────────────────────────────────────────────
    @FXML private Label summaryLabel;
    @FXML private TabPane mainTabs;
    @FXML private Button  sendMainBtn;
    @FXML private Button  generateBtn;

    // ── Tab 4: Branch requirements (built in code) ───────────────────────────
    private final ObservableList<com.medstore.model.OrderRequirement> reqData = FXCollections.observableArrayList();
    private TableView<com.medstore.model.OrderRequirement> reqTable;
    private ComboBox<String>   reqStatus;
    private ComboBox<Supplier> reqSupplier;
    private Label              reqInfo;
    private Tab                reqTab;

    // ── Tab 1: Analyse ────────────────────────────────────────────────────────
    @FXML private Label conflictCountLabel;
    @FXML private Label resolvedCountLabel;
    @FXML private Label noSupplierLabel;
    @FXML private Label generateSummaryLabel;

    @FXML private TableView<ConflictItem>  conflictTable;
    @FXML private TableColumn<ConflictItem, String> colConflictMed;
    @FXML private TableColumn<ConflictItem, String> colConflictStock;
    @FXML private TableColumn<ConflictItem, String> colConflictMin;
    @FXML private TableColumn<ConflictItem, MedicineSupplier> colConflictChoose;

    @FXML private TableView<ResolvedItem>  resolvedTable;
    @FXML private TableColumn<ResolvedItem, String> colResMed;
    @FXML private TableColumn<ResolvedItem, String> colResStock;
    @FXML private TableColumn<ResolvedItem, String> colResMin;
    @FXML private TableColumn<ResolvedItem, String> colResQty;
    @FXML private TableColumn<ResolvedItem, String> colResSupplier;
    @FXML private TableColumn<ResolvedItem, String> colResPrice;
    @FXML private TableColumn<ResolvedItem, String> colResTotal;

    // ── Tab 2: Existing Orders ─────────────────────────────────────────────────
    @FXML private ComboBox<String>          statusFilter;
    @FXML private TableView<PurchaseOrder>  ordersTable;
    @FXML private TableColumn<PurchaseOrder, String> colOrdNum;
    @FXML private TableColumn<PurchaseOrder, String> colOrdDate;
    @FXML private TableColumn<PurchaseOrder, String> colOrdSupplier;
    @FXML private TableColumn<PurchaseOrder, String> colOrdItems;
    @FXML private TableColumn<PurchaseOrder, String> colOrdTotal;
    @FXML private TableColumn<PurchaseOrder, String> colOrdStatus;
    @FXML private TableColumn<PurchaseOrder, Void>   colOrdActions;

    // ── Tab 3: Mappings ────────────────────────────────────────────────────────
    @FXML private TextField                       mappingSearch;
    @FXML private TableView<MedicineSupplier>     mappingsTable;
    @FXML private TableColumn<MedicineSupplier, String> colMapMed;
    @FXML private TableColumn<MedicineSupplier, String> colMapSupplier;
    @FXML private TableColumn<MedicineSupplier, String> colMapPhone;
    @FXML private TableColumn<MedicineSupplier, String> colMapPrice;
    @FXML private TableColumn<MedicineSupplier, String> colMapDiscount;
    @FXML private TableColumn<MedicineSupplier, String> colMapEffective;
    @FXML private TableColumn<MedicineSupplier, String> colMapPref;

    // ── State ──────────────────────────────────────────────────────────────────
    private final SmartOrderService         service      = new SmartOrderService();
    private final MedicineSupplierDAO       msDAO        = new MedicineSupplierDAO();
    private final MedicineDAO               medicineDAO  = new MedicineDAO();
    private final SupplierDAO               supplierDAO  = new SupplierDAO();
    private StockAnalysis                   lastAnalysis = null;
    private List<ResolvedItem>              resolvedAll  = new ArrayList<>();

    private final ObservableList<ConflictItem>    conflictData  = FXCollections.observableArrayList();
    private final ObservableList<ResolvedItem>    resolvedData  = FXCollections.observableArrayList();
    private final ObservableList<PurchaseOrder>   ordersData    = FXCollections.observableArrayList();
    private final ObservableList<MedicineSupplier> mappingsData = FXCollections.observableArrayList();
    private       List<MedicineSupplier>           allMappings  = new ArrayList<>();

    // ── Initialise ─────────────────────────────────────────────────────────────

    @FXML
    public void initialize() {
        setupConflictTable();
        setupResolvedTable();
        setupOrdersTable();
        setupMappingsTable();

        statusFilter.setItems(FXCollections.observableArrayList(
            "ALL", "DRAFT", "SENT", "RECEIVED", "CANCELLED"));
        statusFilter.setValue("ALL");

        conflictTable.setItems(conflictData);
        resolvedTable.setItems(resolvedData);
        ordersTable.setItems(ordersData);
        mappingsTable.setItems(mappingsData);

        loadOrdersAsync();
        loadMappingsAsync();
        setupRequirements();
    }

    // ── Ordering flow: branches send needs to main, main registers the POs ───

    /** Main branch Branch Head / Order Registerer: sees every branch's needs and registers POs. */
    private static boolean registers() {
        return com.medstore.util.SessionManager.can(com.medstore.model.Permission.ORDERS_REGISTER);
    }

    private static boolean requests() {
        return com.medstore.util.SessionManager.can(com.medstore.model.Permission.ORDERS_REQUEST);
    }

    private void setupRequirements() {
        boolean reg = registers();
        // Only the main branch places orders with distributors; a branch sends its list to main.
        generateBtn.setVisible(reg);
        generateBtn.setManaged(reg);
        boolean send = !reg && requests();
        sendMainBtn.setVisible(send);
        sendMainBtn.setManaged(send);
        if (!reg && !requests() && !com.medstore.util.SessionManager.canSee(com.medstore.model.Permission.ORDERS_REQUEST)) return;

        reqTable = new TableView<>(reqData);
        reqTable.getStyleClass().add("data-table");
        reqTable.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        reqTable.setPlaceholder(new Label("No requirements"));
        if (reg) reqTable.getColumns().add(reqCol("Branch", 80, r -> r.getBranchCode()));
        reqTable.getColumns().add(reqCol("Medicine", 230, r -> r.getMedicineName()));
        reqTable.getColumns().add(reqCol("Company", 140, r -> nz(r.getManufacturer())));
        reqTable.getColumns().add(reqCol("Qty", 70, r -> fmt(r.getQuantity())));
        reqTable.getColumns().add(reqCol("Stock then", 80, r -> fmt(r.getCurrentStock())));
        reqTable.getColumns().add(reqCol("Status", 90, r -> r.getStatus()));
        reqTable.getColumns().add(reqCol("Requested by", 110, r -> nz(r.getCreatedBy())));
        reqTable.getColumns().add(reqCol("Date", 130, r -> r.getCreatedAt() == null ? "" : r.getCreatedAt().format(FMT)));
        reqTable.getColumns().add(reqCol("PO", 110, r -> nz(r.getOrderNumber())));
        reqTable.getColumns().add(reqCol("Distributor", 150, r -> nz(r.getSupplierName())));

        reqStatus = new ComboBox<>(FXCollections.observableArrayList("REQUESTED", "ORDERED", "RECEIVED", "CANCELLED", "ALL"));
        reqStatus.setValue("REQUESTED");
        reqStatus.setOnAction(e -> loadRequirements());
        Button refresh = new Button("Refresh");
        refresh.getStyleClass().add("btn-secondary");
        refresh.setOnAction(e -> loadRequirements());
        reqInfo = new Label();
        Styles.set(reqInfo, "fs-12", "fg-text-muted");

        HBox bar = new HBox(10, new Label("Status:"), reqStatus, refresh, reqInfo);
        bar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        Styles.set(bar, "pad-10-14-10-14");
        javafx.scene.layout.Region grow = new javafx.scene.layout.Region();
        HBox.setHgrow(grow, javafx.scene.layout.Priority.ALWAYS);
        bar.getChildren().add(grow);

        if (reg) {
            reqSupplier = new ComboBox<>();
            reqSupplier.setPromptText("Choose distributor…");
            reqSupplier.setPrefWidth(240);
            Button register = new Button("Register PO for selected");
            register.getStyleClass().add("btn-dark-green");
            register.setOnAction(e -> handleRegister());
            bar.getChildren().addAll(reqSupplier, register);
            new Thread(() -> {
                try {
                    var sups = supplierDAO.findAll();
                    Platform.runLater(() -> reqSupplier.getItems().setAll(sups));
                } catch (Exception ex) { log.warn("Suppliers load failed: {}", ex.getMessage()); }
            }, "req-suppliers").start();
        }
        if (requests()) {
            Button cancel = new Button("Cancel selected");
            cancel.getStyleClass().add("btn-danger-sm");
            cancel.setOnAction(e -> handleCancelRequirements());
            bar.getChildren().add(cancel);
        }

        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(bar, reqTable);
        javafx.scene.layout.VBox.setVgrow(reqTable, javafx.scene.layout.Priority.ALWAYS);
        reqTab = new Tab(reg ? "Branch Requirements" : "Sent to Main", box);
        reqTab.setGraphic(new org.kordamp.ikonli.javafx.FontIcon(reg ? "mdi2c-clipboard-list-outline" : "mdi2s-send"));
        mainTabs.getTabs().add(reqTab);
        if (com.medstore.util.SessionManager.role() == com.medstore.model.UserRole.ORDER_REGISTERER) {
            mainTabs.getSelectionModel().select(reqTab);   // the registerer's landing list
        }
        loadRequirements();
    }

    private static TableColumn<com.medstore.model.OrderRequirement, String> reqCol(
            String title, double w, java.util.function.Function<com.medstore.model.OrderRequirement, String> f) {
        TableColumn<com.medstore.model.OrderRequirement, String> c = new TableColumn<>(title);
        c.setPrefWidth(w);
        c.setCellValueFactory(d -> new SimpleStringProperty(f.apply(d.getValue())));
        return c;
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private void loadRequirements() {
        if (reqTable == null) return;
        String st = reqStatus.getValue();
        new Thread(() -> {
            try {
                var list = service.findRequirements("ALL".equals(st) ? null : st);
                Platform.runLater(() -> {
                    reqData.setAll(list);
                    reqInfo.setText(list.size() + " item(s)");
                    if (reqTab != null) reqTab.setText((registers() ? "Branch Requirements" : "Sent to Main")
                        + ("REQUESTED".equals(st) && !list.isEmpty() ? " (" + list.size() + ")" : ""));
                });
            } catch (Exception e) {
                log.error("Load requirements failed", e);
                Platform.runLater(() -> reqInfo.setText("Could not load: " + e.getMessage()));
            }
        }, "req-load").start();
    }

    /** Branch: send what the stock scan says is short to the main branch's Order Registerer. */
    @FXML
    private void handleSendToMain() {
        if (lastAnalysis == null) {
            AlertUtil.warn("Scan First", "Click 'Scan Stock' first to find what is running short.");
            return;
        }
        List<Medicine> meds = new ArrayList<>();
        resolvedAll.forEach(r -> meds.add(r.medicine));
        lastAnalysis.conflicts.forEach(c -> meds.add(c.medicine));
        meds.addAll(lastAnalysis.noSupplier);
        if (meds.isEmpty()) { AlertUtil.info("Nothing Short", "No medicine is below its minimum stock."); return; }

        List<com.medstore.model.OrderRequirement> reqs = new ArrayList<>();
        for (Medicine m : meds) {
            com.medstore.model.OrderRequirement r = new com.medstore.model.OrderRequirement();
            r.setMedicineId(m.getId());
            r.setMedicineName(m.getName());
            r.setQuantity(suggestedQty(m));
            reqs.add(r);
        }
        if (!AlertUtil.confirm("Send to Main Branch",
                reqs.size() + " item(s) below minimum stock will be sent to the main branch.\n"
                + "The Order Registerer orders them from a distributor and they are delivered here.\n\nSend now?")) return;

        new Thread(() -> {
            try {
                int n = service.sendRequirements(reqs);
                Platform.runLater(() -> {
                    AlertUtil.info("Sent", n + " item(s) sent to the main branch.\nTrack them on the 'Sent to Main' tab.");
                    loadRequirements();
                    if (reqTab != null) mainTabs.getSelectionModel().select(reqTab);
                });
            } catch (Exception e) {
                log.error("Send requirements failed", e);
                Platform.runLater(() -> AlertUtil.error("Send Failed", e.getMessage()));
            }
        }, "req-send").start();
    }

    /** Same rule as the draft orders: fill up to twice the minimum, rounded up to whole cartons. */
    private static BigDecimal suggestedQty(Medicine m) {
        BigDecimal cur = m.getStockQuantity() != null ? m.getStockQuantity() : BigDecimal.ZERO;
        BigDecimal min = m.getMinimumStock()  != null ? m.getMinimumStock()  : BigDecimal.ZERO;
        BigDecimal shortfall = min.multiply(new BigDecimal("2")).subtract(cur).max(BigDecimal.ZERO);
        int carton = m.getCartonSize();
        if (carton > 1 && shortfall.signum() > 0) {
            long packs = (shortfall.longValue() + carton - 1) / carton;
            shortfall = BigDecimal.valueOf(packs * carton);
        }
        return shortfall.max(BigDecimal.ONE);
    }

    private void handleRegister() {
        var sel = new ArrayList<>(reqTable.getSelectionModel().getSelectedItems());
        sel.removeIf(r -> !com.medstore.model.OrderRequirement.REQUESTED.equals(r.getStatus()));
        if (sel.isEmpty()) { AlertUtil.warn("Register PO", "Select one or more REQUESTED items."); return; }
        Supplier sup = reqSupplier.getValue();
        if (sup == null) { AlertUtil.warn("Register PO", "Choose the distributor to order from."); return; }
        long branches = sel.stream().map(com.medstore.model.OrderRequirement::getBranchCode).distinct().count();
        if (!AlertUtil.confirm("Register Purchase Order",
                sel.size() + " item(s) will be ordered from " + sup + ".\n"
                + "One purchase order per branch (" + branches + "), each delivered to the branch that asked for it.\n\nRegister now?")) return;
        List<Long> ids = sel.stream().map(com.medstore.model.OrderRequirement::getId).collect(Collectors.toList());
        new Thread(() -> {
            try {
                List<String> nums = service.registerRequirements(ids, sup.getId());
                Platform.runLater(() -> {
                    AlertUtil.info("Registered", "Purchase order(s) registered:\n" + String.join("\n", nums));
                    loadRequirements();
                    loadOrdersAsync();
                });
            } catch (Exception e) {
                log.error("Register requirements failed", e);
                Platform.runLater(() -> AlertUtil.error("Register Failed", e.getMessage()));
            }
        }, "req-register").start();
    }

    private void handleCancelRequirements() {
        var sel = new ArrayList<>(reqTable.getSelectionModel().getSelectedItems());
        sel.removeIf(r -> !com.medstore.model.OrderRequirement.REQUESTED.equals(r.getStatus()));
        if (sel.isEmpty()) { AlertUtil.warn("Cancel", "Select one or more REQUESTED items (ordered items cannot be cancelled here)."); return; }
        if (!AlertUtil.confirm("Cancel Requirements", "Cancel " + sel.size() + " requested item(s)?")) return;
        new Thread(() -> {
            try {
                for (var r : sel) service.cancelRequirement(r.getId());
                Platform.runLater(this::loadRequirements);
            } catch (Exception e) {
                log.error("Cancel requirement failed", e);
                Platform.runLater(() -> { AlertUtil.error("Cancel Failed", e.getMessage()); loadRequirements(); });
            }
        }, "req-cancel").start();
    }

    // ── Tab 1 : Scan ──────────────────────────────────────────────────────────

    @FXML
    private void handleScan() {
        summaryLabel.setText("Scanning…");
        new Thread(() -> {
            try {
                StockAnalysis analysis = service.analyzeStock();
                Platform.runLater(() -> {
                    lastAnalysis = analysis;
                    resolvedAll  = new ArrayList<>(analysis.resolved);

                    conflictData.setAll(analysis.conflicts);
                    resolvedData.setAll(analysis.resolved);

                    conflictCountLabel.setText(String.valueOf(analysis.conflicts.size()));
                    resolvedCountLabel.setText(String.valueOf(analysis.resolved.size()));

                    String noSup = analysis.noSupplier.isEmpty() ? "(none)"
                        : analysis.noSupplier.stream()
                              .map(m -> m.getName()).collect(Collectors.joining(", "));
                    noSupplierLabel.setText(noSup);

                    int total = analysis.resolved.size() + analysis.conflicts.size()
                              + analysis.noSupplier.size();
                    summaryLabel.setText(total + " low-stock  |  "
                        + analysis.conflicts.size() + " conflicts  |  "
                        + analysis.noSupplier.size() + " unmapped");

                    refreshGenerateSummary();
                });
            } catch (Exception e) {
                log.error("Scan failed", e);
                Platform.runLater(() -> AlertUtil.error("Scan Failed", e.getMessage()));
            }
        }, "smart-order-scan").start();
    }

    @FXML
    private void handleGenerate() {
        if (lastAnalysis == null) {
            AlertUtil.warn("Scan First", "Click 'Scan Stock' before generating orders.");
            return;
        }

        // Merge conflict-resolved items into the list
        List<ResolvedItem> allResolved = new ArrayList<>(resolvedAll);
        for (ConflictItem ci : lastAnalysis.conflicts) {
            if (ci.chosen != null) {
                allResolved.add(new ResolvedItem(ci.medicine, ci.chosen));
            }
        }

        if (allResolved.isEmpty()) {
            AlertUtil.warn("Nothing to Order", "No items ready to order. Resolve conflicts first.");
            return;
        }

        // Warn about unresolved conflicts
        long unresolved = lastAnalysis.conflicts.stream().filter(c -> c.chosen == null).count();
        if (unresolved > 0) {
            boolean cont = AlertUtil.confirm("Unresolved Conflicts",
                unresolved + " conflict(s) have no supplier chosen and will be SKIPPED.\n"
                + "Continue with the remaining " + allResolved.size() + " item(s)?");
            if (!cont) return;
        }

        List<PurchaseOrder> orders = service.buildDraftOrders(allResolved);
        if (orders.isEmpty()) {
            AlertUtil.info("Nothing to Generate", "No orders could be built from the selected items.");
            return;
        }

        String preview = orders.stream()
            .map(o -> "• " + o.getSupplierName() + " — " + o.getItems().size() + " item(s), Rs. "
                    + (o.getTotalAmount() != null ? o.getTotalAmount().toPlainString() : "0.00"))
            .collect(Collectors.joining("\n"));

        boolean confirm = AlertUtil.confirm("Generate Draft Orders",
            "The following DRAFT orders will be saved:\n\n" + preview
            + "\n\nTotal orders: " + orders.size() + ". Proceed?");
        if (!confirm) return;

        new Thread(() -> {
            try {
                List<Long> ids = service.saveDraftOrders(orders);
                Platform.runLater(() -> {
                    AlertUtil.info("Success",
                        ids.size() + " draft order(s) saved successfully.\n"
                        + "Switch to 'Existing Orders' tab to view them.");
                    loadOrdersAsync();
                });
            } catch (Exception e) {
                log.error("Save draft orders failed", e);
                Platform.runLater(() -> AlertUtil.error("Save Failed", e.getMessage()));
            }
        }, "smart-order-save").start();
    }

    // ── Tab 2 : Existing Orders ───────────────────────────────────────────────

    @FXML private void handleStatusFilter()   { loadOrdersAsync(); }
    @FXML private void handleRefreshOrders()  { loadOrdersAsync(); }

    private void loadOrdersAsync() {
        new Thread(() -> {
            try {
                List<PurchaseOrder> all = service.loadAllOrders();
                String filter = statusFilter != null ? statusFilter.getValue() : "ALL";
                List<PurchaseOrder> filtered = "ALL".equals(filter) ? all
                    : all.stream().filter(o -> filter.equals(o.getStatus())).collect(Collectors.toList());
                Platform.runLater(() -> ordersData.setAll(filtered));
            } catch (Exception e) {
                log.error("Load orders failed", e);
            }
        }, "smart-order-load").start();
    }

    // ── Tab 3 : Mappings ─────────────────────────────────────────────────────

    @FXML private void handleRefreshMappings() { loadMappingsAsync(); }

    @FXML
    private void handleMappingSearch() {
        String q = mappingSearch.getText().toLowerCase().trim();
        if (q.isEmpty()) {
            mappingsData.setAll(allMappings);
        } else {
            mappingsData.setAll(allMappings.stream().filter(ms ->
                (ms.getMedicineName()  != null && ms.getMedicineName().toLowerCase().contains(q))  ||
                (ms.getSupplierName()  != null && ms.getSupplierName().toLowerCase().contains(q))
            ).collect(Collectors.toList()));
        }
    }

    @FXML
    private void handleSetPreferred() {
        MedicineSupplier sel = mappingsTable.getSelectionModel().getSelectedItem();
        if (sel == null) {
            AlertUtil.warn("No Selection", "Select a supplier mapping to mark as preferred.");
            return;
        }
        try {
            msDAO.setPreferred(sel.getMedicineId(), sel.getSupplierId());
            AlertUtil.info("Updated", sel.getSupplierName() + " is now the preferred supplier for "
                + sel.getMedicineName() + ".");
            loadMappingsAsync();
        } catch (SQLException e) {
            AlertUtil.error("DB Error", e.getMessage());
        }
    }

    @FXML
    private void handleBulkAssign() {
        new Thread(() -> {
            try {
                List<Supplier>  suppliers = supplierDAO.findAll();
                List<Medicine>  unmapped  = medicineDAO.findUnmapped();

                if (suppliers.isEmpty()) {
                    Platform.runLater(() -> AlertUtil.warn("No Suppliers",
                        "Add at least one supplier before assigning medicines."));
                    return;
                }
                if (unmapped.isEmpty()) {
                    Platform.runLater(() -> AlertUtil.info("All Mapped",
                        "Every medicine already has a supplier mapped."));
                    return;
                }

                Platform.runLater(() -> showBulkAssignDialog(suppliers, unmapped));
            } catch (Exception e) {
                log.error("Bulk assign load failed", e);
                Platform.runLater(() -> AlertUtil.error("Error", e.getMessage()));
            }
        }, "bulk-assign-load").start();
    }

    private void showBulkAssignDialog(List<Supplier> suppliers, List<Medicine> unmapped) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Bulk Assign Supplier");
        dialog.setHeaderText("Assign " + unmapped.size() + " unmapped medicine(s) to a supplier.\n"
            + "You can search and select individual medicines, or assign all at once.");
        dialog.getDialogPane().setPrefSize(680, 520);

        // Supplier picker
        ComboBox<Supplier> supplierBox = new ComboBox<>();
        supplierBox.setItems(FXCollections.observableArrayList(suppliers));
        supplierBox.setConverter(new javafx.util.StringConverter<>() {
            public String toString(Supplier s)  { return s == null ? "" : s.getName(); }
            public Supplier fromString(String s){ return null; }
        });
        supplierBox.getSelectionModel().selectFirst();
        supplierBox.setPrefWidth(260);

        // Price field
        TextField priceField = new TextField("0.00");
        priceField.setPrefWidth(100);
        priceField.setPromptText("Purchase price");

        // Search box
        TextField searchBox = new TextField();
        searchBox.setPromptText("Filter medicines…");
        searchBox.setPrefWidth(260);

        // ListView with checkboxes
        ObservableList<Medicine> filtered = FXCollections.observableArrayList(unmapped);
        ListView<Medicine> listView = new ListView<>(filtered);
        listView.setPrefHeight(320);
        listView.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        listView.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(Medicine m, boolean empty) {
                super.updateItem(m, empty);
                setText(empty || m == null ? null : m.getName());
            }
        });
        listView.getSelectionModel().selectAll();

        searchBox.textProperty().addListener((obs, old, q) -> {
            String lower = q.toLowerCase().trim();
            filtered.setAll(lower.isEmpty() ? unmapped
                : unmapped.stream().filter(m -> m.getName().toLowerCase().contains(lower))
                          .collect(Collectors.toList()));
            listView.getSelectionModel().selectAll();
        });

        Button selectAllBtn = new Button("Select All");
        selectAllBtn.setOnAction(e -> listView.getSelectionModel().selectAll());
        Button clearBtn = new Button("Clear");
        clearBtn.setOnAction(e -> listView.getSelectionModel().clearSelection());

        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(10,
            new javafx.scene.layout.HBox(10,
                new Label("Supplier:"), supplierBox,
                new Label("Price (Rs.):"), priceField),
            new javafx.scene.layout.HBox(10, searchBox, selectAllBtn, clearBtn),
            new Label("Select medicines to assign:"),
            listView
        );
        content.setPadding(new javafx.geometry.Insets(12));

        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().addAll(
            new ButtonType("Assign Selected", ButtonBar.ButtonData.OK_DONE),
            ButtonType.CANCEL);

        dialog.showAndWait().ifPresent(bt -> {
            if (bt.getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
            Supplier chosen = supplierBox.getValue();
            if (chosen == null) { AlertUtil.warn("No Supplier", "Pick a supplier first."); return; }

            List<Medicine> selected = new ArrayList<>(listView.getSelectionModel().getSelectedItems());
            if (selected.isEmpty()) { AlertUtil.warn("Nothing Selected", "Select at least one medicine."); return; }

            BigDecimal price;
            try { price = new BigDecimal(priceField.getText().trim()); }
            catch (NumberFormatException ex) { price = BigDecimal.ZERO; }
            final BigDecimal finalPrice = price;

            new Thread(() -> {
                try {
                    int count = 0;
                    for (Medicine m : selected) {
                        MedicineSupplier ms = new MedicineSupplier();
                        ms.setMedicineId(m.getId());
                        ms.setSupplierId(chosen.getId());
                        ms.setPurchasePrice(finalPrice.compareTo(BigDecimal.ZERO) == 0
                            ? (m.getPurchasePrice() != null ? m.getPurchasePrice() : BigDecimal.ZERO)
                            : finalPrice);
                        ms.setPurchaseDiscount(BigDecimal.ZERO);
                        ms.setPreferred(true);
                        msDAO.save(ms);
                        count++;
                    }
                    final int done = count;
                    Platform.runLater(() -> {
                        AlertUtil.info("Done", done + " medicine(s) linked to " + chosen.getName() + ".");
                        loadMappingsAsync();
                    });
                } catch (Exception ex) {
                    log.error("Bulk assign failed", ex);
                    Platform.runLater(() -> AlertUtil.error("Error", ex.getMessage()));
                }
            }, "bulk-assign-save").start();
        });
    }

    private void loadMappingsAsync() {
        new Thread(() -> {
            try {
                List<MedicineSupplier> list = msDAO.findAll();
                Platform.runLater(() -> {
                    allMappings = list;
                    String q = mappingSearch != null ? mappingSearch.getText() : "";
                    if (q.isEmpty()) {
                        mappingsData.setAll(list);
                    } else {
                        handleMappingSearch();
                    }
                });
            } catch (Exception e) {
                log.error("Load mappings failed", e);
            }
        }, "smart-mapping-load").start();
    }

    // ── Table setup ───────────────────────────────────────────────────────────

    private void setupConflictTable() {
        colConflictMed.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().medicine.getName()));
        colConflictStock.setCellValueFactory(d ->
            new SimpleStringProperty(fmt(d.getValue().medicine.getStockQuantity())));
        colConflictMin.setCellValueFactory(d ->
            new SimpleStringProperty(fmt(d.getValue().medicine.getMinimumStock())));

        // ComboBox column — user picks a supplier
        colConflictChoose.setCellValueFactory(d ->
            new javafx.beans.property.SimpleObjectProperty<>(d.getValue().chosen));

        colConflictChoose.setCellFactory(col -> new TableCell<>() {
            private final ComboBox<MedicineSupplier> combo = new ComboBox<>();
            {
                combo.setMaxWidth(Double.MAX_VALUE);
                combo.setOnAction(e -> {
                    ConflictItem item = getTableView().getItems().get(getIndex());
                    item.chosen = combo.getValue();
                    refreshGenerateSummary();
                });
            }
            @Override
            protected void updateItem(MedicineSupplier ms, boolean empty) {
                super.updateItem(ms, empty);
                if (empty || getTableRow() == null || getTableRow().getItem() == null) {
                    setGraphic(null);
                } else {
                    ConflictItem ci = (ConflictItem) getTableRow().getItem();
                    combo.setItems(FXCollections.observableArrayList(ci.suppliers));
                    combo.setValue(ci.chosen != null ? ci.chosen : null);
                    setGraphic(combo);
                }
            }
        });
    }

    private void setupResolvedTable() {
        colResMed.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().medicine.getName()));
        colResStock.setCellValueFactory(d ->
            new SimpleStringProperty(fmt(d.getValue().medicine.getStockQuantity())));
        colResMin.setCellValueFactory(d ->
            new SimpleStringProperty(fmt(d.getValue().medicine.getMinimumStock())));
        colResSupplier.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().supplier.getSupplierName()));
        colResPrice.setCellValueFactory(d ->
            new SimpleStringProperty("Rs." + fmt(d.getValue().supplier.getEffectivePrice())));

        // Qty and total computed the same way the service would compute them
        colResQty.setCellValueFactory(d -> {
            var item = d.getValue();
            BigDecimal cur = item.medicine.getStockQuantity() != null ? item.medicine.getStockQuantity() : BigDecimal.ZERO;
            BigDecimal min = item.medicine.getMinimumStock()  != null ? item.medicine.getMinimumStock()  : BigDecimal.ZERO;
            BigDecimal shortfall = min.multiply(new BigDecimal("2")).subtract(cur).max(BigDecimal.ZERO);
            int carton = item.medicine.getCartonSize();
            if (carton > 1 && shortfall.compareTo(BigDecimal.ZERO) > 0) {
                long units = shortfall.longValue();
                long packs = (units + carton - 1) / carton;
                shortfall  = BigDecimal.valueOf(packs * carton);
            }
            BigDecimal qty = shortfall.max(BigDecimal.ONE);
            return new SimpleStringProperty(fmt(qty));
        });

        colResTotal.setCellValueFactory(d -> {
            var item = d.getValue();
            BigDecimal cur = item.medicine.getStockQuantity() != null ? item.medicine.getStockQuantity() : BigDecimal.ZERO;
            BigDecimal min = item.medicine.getMinimumStock()  != null ? item.medicine.getMinimumStock()  : BigDecimal.ZERO;
            BigDecimal shortfall = min.multiply(new BigDecimal("2")).subtract(cur).max(BigDecimal.ZERO).max(BigDecimal.ONE);
            BigDecimal price = item.supplier.getEffectivePrice();
            if (price == null) price = item.medicine.getPurchasePrice() != null ? item.medicine.getPurchasePrice() : BigDecimal.ZERO;
            return new SimpleStringProperty("Rs." + fmt(shortfall.multiply(price)));
        });
    }

    private void setupOrdersTable() {
        colOrdNum.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().getOrderNumber()));
        colOrdDate.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().getOrderDate() != null
                ? d.getValue().getOrderDate().format(FMT) : ""));
        colOrdSupplier.setCellValueFactory(d -> {
            PurchaseOrder o = d.getValue();
            String forB = o.getForBranch();
            boolean other = forB != null && !forB.equalsIgnoreCase(com.medstore.config.AppConfig.getActiveBranchCode());
            return new SimpleStringProperty(o.getSupplierName() + (other ? "  → for " + forB : ""));
        });
        colOrdItems.setCellValueFactory(d ->
            new SimpleStringProperty(String.valueOf(d.getValue().getItems().size())));
        colOrdTotal.setCellValueFactory(d ->
            new SimpleStringProperty("Rs." + fmt(d.getValue().getTotalAmount())));
        colOrdStatus.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().getStatus()));

        // Style status cells
        colOrdStatus.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String status, boolean empty) {
                super.updateItem(status, empty);
                if (empty || status == null) { setText(null); Styles.set(this); return; }
                setText(status);
                String color = switch (status) {
                    case "DRAFT"     -> "-ms-warning-hover";
                    case "SENT"      -> "-ms-primary";
                    case "RECEIVED"  -> "-ms-success";
                    case "CANCELLED" -> "-ms-danger";
                    default          -> "-ms-text-muted";
                };
                Styles.set(this, "fw-bold", "fg-" + color.substring(4), "align-center");
            }
        });

        // Actions column: SENT | RECEIVED | Cancel | Delete buttons
        colOrdActions.setCellFactory(col -> new TableCell<>() {
            private final Button btnSent   = smallBtn("Send",     "-ms-primary");
            private final Button btnRecv   = smallBtn("Received", "-ms-success");
            private final Button btnCancel = smallBtn("Cancel",   "-ms-danger");
            private final Button btnDel    = smallBtn("Delete",   "-ms-text-muted");
            private final HBox   box       = new HBox(4, btnSent, btnRecv, btnCancel, btnDel);
            {
                btnSent.setOnAction(e -> changeStatus(getTableRow().getItem(), "SENT"));
                btnRecv.setOnAction(e -> changeStatus(getTableRow().getItem(), "RECEIVED"));
                btnCancel.setOnAction(e -> changeStatus(getTableRow().getItem(), "CANCELLED"));
                btnDel.setOnAction(e -> deleteOrder(getTableRow().getItem()));
            }
            @Override protected void updateItem(Void v, boolean empty) {
                super.updateItem(v, empty);
                PurchaseOrder po = empty || getTableRow() == null ? null : getTableRow().getItem();
                if (po == null) { setGraphic(null); return; }
                String own = com.medstore.config.AppConfig.getActiveBranchCode();
                String dest = po.getForBranch() == null ? own : po.getForBranch();
                boolean forUs = dest.equalsIgnoreCase(own);
                boolean reg = registers();
                // The registerer manages the order; the branch it is for confirms delivery.
                show(btnSent, reg);
                show(btnCancel, reg);
                show(btnDel, reg);
                show(btnRecv, forUs && (reg || "SENT".equals(po.getStatus())));
                setGraphic(box);
            }
            private void show(Button b, boolean on) { b.setVisible(on); b.setManaged(on); }
        });
    }

    private void setupMappingsTable() {
        colMapMed.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().getMedicineName()));
        colMapSupplier.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().getSupplierName()));
        colMapPhone.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().getSupplierPhone()));
        colMapPrice.setCellValueFactory(d ->
            new SimpleStringProperty("Rs." + fmt(d.getValue().getPurchasePrice())));
        colMapDiscount.setCellValueFactory(d ->
            new SimpleStringProperty(fmt(d.getValue().getPurchaseDiscount()) + "%"));
        colMapEffective.setCellValueFactory(d ->
            new SimpleStringProperty("Rs." + fmt(d.getValue().getEffectivePrice())));
        colMapPref.setCellValueFactory(d ->
            new SimpleStringProperty(d.getValue().isPreferred() ? "Preferred" : "—"));
        colMapPref.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                Styles.set(this, empty ? Styles.of() : (v != null && v.equals("Preferred") ? Styles.of("fg-warning-hover", "fw-bold") : Styles.of("fg-text-muted")));
            }
        });
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private void changeStatus(PurchaseOrder po, String status) {
        if (po == null) return;
        try {
            if (!registers() && "RECEIVED".equals(status)) {
                service.markOrderReceived(po.getId());   // destination branch confirms delivery
                AlertUtil.info("Order Received", po.getOrderNumber()
                    + " marked received.\nBook the stock with the distributor's invoice in Purchase.");
                loadRequirements();
            } else {
                service.updateOrderStatus(po.getId(), status);
            }
            loadOrdersAsync();
        } catch (Exception e) {
            AlertUtil.error("Order Status", e.getMessage());
        }
    }

    private void deleteOrder(PurchaseOrder po) {
        if (po == null) return;
        if (!AlertUtil.confirm("Delete Order",
                "Delete order " + po.getOrderNumber() + " and all its items?")) return;
        try {
            service.deleteOrder(po.getId());
            loadOrdersAsync();
        } catch (SQLException e) {
            AlertUtil.error("DB Error", e.getMessage());
        }
    }

    private void refreshGenerateSummary() {
        if (lastAnalysis == null) { generateSummaryLabel.setText(""); return; }
        long resolved  = lastAnalysis.resolved.size();
        long chosen    = lastAnalysis.conflicts.stream().filter(c -> c.chosen != null).count();
        long total     = resolved + chosen;
        long conflicts = lastAnalysis.conflicts.size() - chosen;
        generateSummaryLabel.setText(
            total + " item(s) ready  |  " + conflicts + " conflict(s) pending");
    }

    private static Button smallBtn(String text, String color) {
        Button b = new Button(text);
        b.getStyleClass().addAll("btn-row", "tone" + color.replace("-ms", ""));
        return b;
    }

    private static String fmt(BigDecimal v) {
        if (v == null) return "0.00";
        return String.format("%.2f", v);
    }
}
