package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.dao.CompanyDAO;
import com.medstore.dao.CustomerDAO;
import com.medstore.dao.MedicineDAO;
import com.medstore.dao.SupplierDAO;
import com.medstore.model.Customer;
import com.medstore.model.*;
import com.medstore.service.BillingService;
import com.medstore.service.PrintService;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class BillingController {

    private static final Logger log = LoggerFactory.getLogger(BillingController.class);
    private static final DateTimeFormatter EXP_FMT = DateTimeFormatter.ofPattern("MMM-yy");

    // ── Search / Add Item ───────────────────────────────────────────────────────
    @FXML private TextField       barcodeField;
    @FXML private TextField       searchField;
    @FXML private ListView<String> searchResultList;
    @FXML private TextField       qtyField;
    @FXML private Label           unitInfoLabel;
    @FXML private TextField       rateField;
    @FXML private TextField       discField;
    @FXML private ToggleButton    packetToggle;
    @FXML private ToggleButton    stripToggle;

    // ── Company / Distributor filters ───────────────────────────────────────────
    @FXML private ComboBox<String>   companyFilterCombo;
    @FXML private ComboBox<Supplier> distFilterCombo;
    private boolean companyListener, distListener;   // filter listeners are added once, though the lists reload

    // ── Medicine info strip ─────────────────────────────────────────────────────
    @FXML private HBox   medInfoBox;
    @FXML private Label  medInfoName;
    @FXML private Label  medInfoCompany;
    @FXML private Label  medInfoDist;
    @FXML private Label  medInfoStock;
    @FXML private Label  medInfoPrice;
    @FXML private HBox   medInfoBatches;

    // ── Cart ────────────────────────────────────────────────────────────────────
    @FXML private TableView<BillItem>           cartTable;
    @FXML private TableColumn<BillItem, String> colMed;
    @FXML private TableColumn<BillItem, String> colQty;
    @FXML private TableColumn<BillItem, String> colRate;
    @FXML private TableColumn<BillItem, String> colDisc;
    @FXML private TableColumn<BillItem, String> colTotal;

    // ── Customer ────────────────────────────────────────────────────────────────
    @FXML private TextField        custNameField;
    @FXML private TextField        custPhoneField;
    @FXML private HBox             creditCustomerBox;
    @FXML private TextField        custSearchField;
    @FXML private Label            selectedCustomerLabel;

    // ── Payment ─────────────────────────────────────────────────────────────────
    @FXML private Label     subtotalLabel;
    @FXML private Label     discountLabel;
    @FXML private Label     totalLabel;
    @FXML private TextField amountPaidField;
    @FXML private Label     changeLabel;
    @FXML private ComboBox<String> paymentCombo;   // hidden; the toggles below choose its value
    @FXML private ToggleButton payCash, payEasy, payCredit;
    @FXML private Label billMsg;
    private final ToggleGroup payGroup = new ToggleGroup();
    @FXML private Button    savePrintButton;
    @FXML private Button    clearButton;

    // ── Status / Counter ────────────────────────────────────────────────────────
    @FXML private Label statusLabel;
    @FXML private Label counterLabel;

    // ── State ───────────────────────────────────────────────────────────────────
    private final ObservableList<BillItem> cartItems       = FXCollections.observableArrayList();
    private final List<Medicine>           searchCache     = new ArrayList<>();
    /** Medicine ids in the cart that are controlled drugs (need prescription details). */
    private final java.util.Set<Long>      controlledIds   = new java.util.HashSet<>();
    private final List<Customer>           customerCache   = new ArrayList<>();
    private       Medicine                 selectedMedicine;
    private       Customer                 selectedCustomer;
    /** Batches of the selected medicine that hold stock, first expiry first (expired ones included, shown red). */
    private       List<MedicineBatch>      currentBatches  = new ArrayList<>();
    /** The batch the cashier picked with F4; null = first-expiry-first-out. */
    private       MedicineBatch            pickedBatch;
    /** Batch / expiry read from a GS1 pack barcode, applied once the batches have loaded. */
    private       String                   scannedBatch;
    private       java.time.LocalDate      scannedExpiry;
    /** True once the cashier types a rate: the typed rate is charged instead of the batch price. */
    private       boolean                  manualRate;
    /** Warn before selling a batch that expires within this many days (Settings: near_expiry_days). */
    private       int                      nearExpiryDays  = BatchRules.DEFAULT_NEAR_EXPIRY_DAYS;

    private final MedicineDAO       medicineDAO    = new MedicineDAO();
    private final SupplierDAO       supplierDAO    = new SupplierDAO();
    private final CustomerDAO       customerDAO    = new CustomerDAO();
    private final BillingService    billingService = new BillingService();
    private final PrintService      printService   = new PrintService();
    private com.medstore.dao.CounterClosingDAO counterClosingDAO; // lazy init

    // ── Search debounce (prevents a new DB thread on every keystroke) ────────────
    private final java.util.concurrent.ScheduledExecutorService debounceExec =
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "search-debounce");
            t.setDaemon(true);
            return t;
        });
    private volatile java.util.concurrent.ScheduledFuture<?> pendingMedSearch;
    private volatile java.util.concurrent.ScheduledFuture<?> pendingCustSearch;
    private final java.util.concurrent.atomic.AtomicLong medSearchSeq  = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong custSearchSeq = new java.util.concurrent.atomic.AtomicLong();

    // ── Initialise ──────────────────────────────────────────────────────────────

    @FXML
    /** Open POS screens (weakly held) so the update bar can tell whether a bill is in progress. */
    private static final java.util.Set<BillingController> OPEN =
            java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    /** true while any open POS screen has items in its cart. */
    public static boolean billInProgress() {
        synchronized (OPEN) {
            for (BillingController c : OPEN) {
                if (!c.cartItems.isEmpty()) return true;   // even a POS page that is not on screen right now
            }
        }
        return false;
    }

    public void initialize() {
        OPEN.add(this);
        setupCart();
        setupPaymentCombo();
        setupCustomerSearch();
        setupMedicineSearch();
        setupEnterNavigation();
        loadCompanyFilter();
        loadDistributorFilter();
        // Companies and distributors added elsewhere appear without logging out
        com.medstore.util.ScreenRefresh.whenShownAgain(searchField, () -> { loadCompanyFilter(); loadDistributorFilter(); });
        com.medstore.util.ScreenRefresh.onOpen(companyFilterCombo, this::loadCompanyFilter);
        com.medstore.util.ScreenRefresh.onOpen(distFilterCombo, this::loadDistributorFilter);

        // Strip / Pack toggle — mutually exclusive; whole strips or whole packs only
        ToggleGroup saleTypeGroup = new ToggleGroup();
        packetToggle.setToggleGroup(saleTypeGroup);
        stripToggle.setToggleGroup(saleTypeGroup);
        packetToggle.setSelected(true);
        // Prevent de-selecting both buttons; on toggle change only refresh the rate field
        saleTypeGroup.selectedToggleProperty().addListener((obs, old, nw) -> {
            if (nw == null) { old.setSelected(true); return; }
            if (selectedMedicine != null) refreshRateField(selectedMedicine);
        });

        User u = SessionManager.getCurrentUser();
        counterLabel.setText(u != null ? "Counter " + u.getCounterNumber() + " | " + u.getUserId() : "");
        statusLabel.setText("Ready — scan barcode or search medicine");

        // Wire keyboard shortcuts once scene is available
        // Shortcuts live on this screen (not the whole window), so they stop when another screen is shown
        setupKeyboardShortcuts();
        rateField.setOnKeyTyped(e -> manualRate = true);
        loadNearExpiryDays();

        // On short screens the payment column scrolls: bring "Paid" into view when it gets focus
        amountPaidField.focusedProperty().addListener((o, was, now) -> {
            if (!now) return;
            javafx.scene.Node p = amountPaidField.getParent();
            while (p != null && !(p instanceof javafx.scene.control.ScrollPane)) p = p.getParent();
            if (p instanceof javafx.scene.control.ScrollPane sp) sp.setVvalue(sp.getVmax());
        });
        barcodeField.requestFocus();
    }

    // ── Enter-key field navigation ───────────────────────────────────────────────
    // Enter advances focus through the natural billing workflow:
    //   barcode → searchField → qtyField → discField
    //   → custNameField → custPhoneField → amountPaidField → Save & Print

    private void setupEnterNavigation() {
        // Barcode: Enter already triggers scan via onAction; after scan focus moves to qty
        // searchField: key handling is done in setupMedicineSearch() (DOWN arrow + Enter)
        // qtyField and discField: Enter → handleAddItem (wired in FXML via onAction)

        // custNameField: Enter → custPhoneField
        custNameField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                custPhoneField.requestFocus(); e.consume();
            }
        });

        // custPhoneField: Enter → amountPaidField
        custPhoneField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                amountPaidField.requestFocus(); amountPaidField.selectAll(); e.consume();
            }
        });

        // amountPaidField: Enter → Save & Print
        amountPaidField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                handleSavePrint(); e.consume();
            }
        });
    }

    // ── Keyboard shortcuts ──────────────────────────────────────────────────────

    private void setupKeyboardShortcuts() {
        com.medstore.util.Shell.onKeys(barcodeField, false, e -> {

            KeyCode k = e.getCode();
            if (k == KeyCode.F10) { handleSavePrint(); e.consume(); }
            else if (k == KeyCode.F9) { handleEditItem(); e.consume(); }
            else if (k == KeyCode.ESCAPE) { handleClear(); e.consume(); }
            else if (k == KeyCode.DELETE && cartTable.isFocused()) { handleRemoveItem(); e.consume(); }
            else if (k == KeyCode.F5) { barcodeField.requestFocus(); barcodeField.clear(); e.consume(); }
            else if (k == KeyCode.F6) { qtyField.requestFocus(); qtyField.selectAll(); e.consume(); }
            else if (k == KeyCode.F7) { amountPaidField.requestFocus(); amountPaidField.selectAll(); e.consume(); }
            else if (k == KeyCode.F8) { handleRepeatLastBill(); e.consume(); }
            else if (e.isShortcutDown() && (k == KeyCode.DIGIT1 || k == KeyCode.NUMPAD1)) { payCash.setSelected(true); e.consume(); }
            else if (e.isShortcutDown() && (k == KeyCode.DIGIT2 || k == KeyCode.NUMPAD2)) { payEasy.setSelected(true); e.consume(); }
            else if (e.isShortcutDown() && (k == KeyCode.DIGIT3 || k == KeyCode.NUMPAD3)) {
                payCredit.setSelected(true);
                Platform.runLater(() -> { custSearchField.requestFocus(); });
                e.consume();
            }
            else if (k == KeyCode.F4) { handlePickBatch(); e.consume(); }
            else if (k == KeyCode.F2 || k == KeyCode.F3) {
                // bubble up to dashboard
            }
        });
    }

    // ── Cart setup ──────────────────────────────────────────────────────────────

    private void setupCart() {
        colMed.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getMedicineName()
            + (c.getValue().getBatchNumber() != null && !c.getValue().getBatchNumber().isEmpty()
               ? "  [" + c.getValue().getBatchNumber() + "]" : "")));
        colQty.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getQuantity() != null
                ? com.medstore.model.SaleUnits.quantityText(c.getValue().getQuantity(), c.getValue().getSaleUnit()) : ""));
        colRate.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getUnitPrice() != null ? "Rs." + c.getValue().getUnitPrice().toPlainString() : ""));
        colDisc.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getDiscountPercent() != null
            ? c.getValue().getDiscountPercent().toPlainString() + "%" : "0%"));
        colTotal.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getLineTotal() != null ? "Rs." + c.getValue().getLineTotal().toPlainString() : ""));
        cartTable.setItems(cartItems);
        cartTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);

        // Delete key removes selected row
        cartTable.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE) { handleRemoveItem(); e.consume(); }
            else if (e.getCode() == KeyCode.F9) { handleEditItem(); e.consume(); }
        });

        // Double-click a cart row to edit it
        cartTable.setRowFactory(tv -> {
            TableRow<BillItem> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) handleEditItem();
            });
            return row;
        });
    }

    private void setupPaymentCombo() {
        paymentCombo.setItems(FXCollections.observableArrayList("CASH", "EASYPAISA", "CREDIT"));
        paymentCombo.setValue("CASH");
        payCash.setUserData("CASH"); payEasy.setUserData("EASYPAISA"); payCredit.setUserData("CREDIT");
        for (ToggleButton t : new ToggleButton[]{payCash, payEasy, payCredit}) {
            t.setToggleGroup(payGroup);
            t.setFocusTraversable(false);
        }
        payGroup.selectedToggleProperty().addListener((o, was, now) -> {
            if (now == null) { was.setSelected(true); return; }        // one method is always chosen
            paymentCombo.setValue((String) now.getUserData());
        });
        paymentCombo.valueProperty().addListener((obs, old, method) -> {
            for (Toggle t : payGroup.getToggles()) {                  // Clear / Repeat set the combo directly
                if (t.getUserData().equals(method) && !t.isSelected()) t.setSelected(true);
            }
        });
        paymentCombo.valueProperty().addListener((obs, old, method) -> {
            boolean credit = "CREDIT".equals(method);
            creditCustomerBox.setManaged(credit);
            creditCustomerBox.setVisible(credit);
            if (!credit) {
                selectedCustomer = null;
                selectedCustomerLabel.setManaged(false);
                selectedCustomerLabel.setVisible(false);
                selectedCustomerLabel.setText("");
            }
        });
    }

    // Single reusable popup — prevents stacking on rapid keystrokes
    private final javafx.scene.control.ContextMenu custPopup =
        new javafx.scene.control.ContextMenu();

    private void setupCustomerSearch() {
        custSearchField.textProperty().addListener((obs, old, val) -> {
            // If user clears the field, clear selection too
            if (val == null || val.isBlank()) {
                customerCache.clear();
                custPopup.hide();
                if (selectedCustomer != null
                        && (old != null && !old.equals(selectedCustomer.getName()))) {
                    clearCustomerSelection();
                }
                return;
            }
            // Don't re-search if the user just selected a customer (field was set by code)
            if (selectedCustomer != null && val.equals(selectedCustomer.getName())) return;

            // Debounced: wait 250 ms before hitting the DB
            if (pendingCustSearch != null) pendingCustSearch.cancel(false);
            final long seq = custSearchSeq.incrementAndGet();
            pendingCustSearch = debounceExec.schedule(() -> {
                try {
                    List<Customer> results = customerDAO.search(val);
                    if (seq != custSearchSeq.get()) return;
                    Platform.runLater(() -> {
                        if (seq != custSearchSeq.get()) return;
                        customerCache.clear();
                        customerCache.addAll(results);
                        showCustomerPopup(results, val);
                    });
                } catch (Exception ex) { log.error("Customer search error", ex); }
            }, 250, java.util.concurrent.TimeUnit.MILLISECONDS);
        });

        // Enter on search field: if exactly one match → select it; else open register dialog
        custSearchField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                if (customerCache.size() == 1) {
                    applyCustomerSelection(customerCache.get(0));
                    custPopup.hide();
                } else if (customerCache.isEmpty()) {
                    openRegisterCustomerDialog(custSearchField.getText().trim());
                }
                e.consume();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                custPopup.hide();
                e.consume();
            }
        });
    }

    private void showCustomerPopup(List<Customer> customers, String searchedTerm) {
        custPopup.getItems().clear();

        if (customers.isEmpty()) {
            // Show a single "register new" option so the user can act immediately
            javafx.scene.control.MenuItem registerItem = new javafx.scene.control.MenuItem(
                "+ Register \"" + searchedTerm + "\" as new customer  [Enter]");
            Styles.set(registerItem, "fg-success", "fw-bold");
            registerItem.setOnAction(e -> openRegisterCustomerDialog(searchedTerm));
            custPopup.getItems().add(registerItem);
        } else {
            for (Customer c : customers) {
                String bal = c.getCurrentBalance() != null
                    ? c.getCurrentBalance().toPlainString() : "0.00";
                javafx.scene.control.MenuItem item = new javafx.scene.control.MenuItem(
                    c.getName()
                    + (c.getPhone() != null && !c.getPhone().isBlank() ? "   Tel. " + c.getPhone() : "")
                    + "   |   Balance: Rs." + bal
                );
                item.setOnAction(e -> { applyCustomerSelection(c); custPopup.hide(); });
                custPopup.getItems().add(item);
            }
            // Always offer "register new" at the bottom as an escape hatch
            javafx.scene.control.SeparatorMenuItem sep = new javafx.scene.control.SeparatorMenuItem();
            javafx.scene.control.MenuItem registerNew = new javafx.scene.control.MenuItem(
                "+ Register new customer…");
            Styles.set(registerNew, "fg-primary");
            registerNew.setOnAction(e -> openRegisterCustomerDialog(searchedTerm));
            custPopup.getItems().addAll(sep, registerNew);
        }

        if (!custPopup.isShowing()) {
            custPopup.show(custSearchField, javafx.geometry.Side.BOTTOM, 0, 0);
        }
    }

    private void applyCustomerSelection(Customer c) {
        selectedCustomer = c;
        // Temporarily remove the listener so setting text doesn't re-trigger search
        custSearchField.setText(c.getName());
        custNameField.setText(c.getName());
        if (c.getPhone() != null && !c.getPhone().isBlank())
            custPhoneField.setText(c.getPhone());
        String balStr = c.getCurrentBalance() != null
            ? c.getCurrentBalance().toPlainString() : "0.00";
        String limitStr = c.getCreditLimit() != null
            ? c.getCreditLimit().toPlainString() : "0.00";
        selectedCustomerLabel.setText(
            "" + c.getName()
            + "   |   Code: " + c.getCustomerCode()
            + "   |   Outstanding: Rs." + balStr
            + "   |   Credit Limit: Rs." + limitStr
        );
        selectedCustomerLabel.setManaged(true);
        selectedCustomerLabel.setVisible(true);
        Styles.set(custSearchField);  // clear any error highlight
    }

    private void clearCustomerSelection() {
        selectedCustomer = null;
        selectedCustomerLabel.setText("");
        selectedCustomerLabel.setManaged(false);
        selectedCustomerLabel.setVisible(false);
    }

    /** Opens the register-customer dialog, pre-filling whatever the user already typed. */
    private void openRegisterCustomerDialog(String prefillName) {
        Dialog<Customer> dlg = new Dialog<>();
        dlg.setTitle("Register Credit Customer");
        dlg.setHeaderText("New Udhar customer — fill details and click Save");

        TextField nameF  = new TextField(prefillName);
        TextField phoneF = new TextField();
        TextField limitF = new TextField();
        nameF.setPromptText("Full name  *");
        phoneF.setPromptText("Phone number  *");
        limitF.setPromptText("Credit limit (Rs.)  — leave blank for unlimited");

        javafx.scene.layout.GridPane grid = new javafx.scene.layout.GridPane();
        grid.setHgap(12); grid.setVgap(10);
        grid.setPadding(new Insets(14, 16, 4, 4));
        grid.add(new Label("Name:"),          0, 0); grid.add(nameF,  1, 0);
        grid.add(new Label("Phone:"),         0, 1); grid.add(phoneF, 1, 1);
        grid.add(new Label("Credit Limit:"),  0, 2); grid.add(limitF, 1, 2);
        nameF.setPrefWidth(220);
        phoneF.setPrefWidth(220);
        limitF.setPrefWidth(220);
        if (!SessionManager.canChange(com.medstore.model.Permission.UDHAR_LIMIT)) {
            limitF.setDisable(true);
            limitF.setPromptText("Set by the Branch Head");
        }

        dlg.getDialogPane().setContent(grid);
        dlg.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);

        // Disable Save until name is filled
        Button saveBtn = (Button) dlg.getDialogPane().lookupButton(ButtonType.OK);
        saveBtn.setText("Save & Select");
        saveBtn.setDisable(nameF.getText().isBlank());
        nameF.textProperty().addListener((obs, o, v) -> saveBtn.setDisable(v == null || v.isBlank()));

        // Auto-focus the phone field since name is already filled
        Platform.runLater(() -> (prefillName.isBlank() ? nameF : phoneF).requestFocus());

        dlg.setResultConverter(bt -> {
            if (bt != ButtonType.OK) return null;
            Customer c = new Customer();
            c.setName(nameF.getText().trim());
            c.setPhone(phoneF.getText().trim());
            c.setActive(true);
            if (!limitF.getText().isBlank()) {
                try { c.setCreditLimit(new BigDecimal(limitF.getText().trim())); }
                catch (NumberFormatException ignored) { c.setCreditLimit(BigDecimal.ZERO); }
            } else {
                c.setCreditLimit(BigDecimal.ZERO);
            }
            return c;
        });

        dlg.showAndWait().ifPresent(newCust -> {
            new Thread(() -> {
                try {
                    customerDAO.insert(newCust);
                    Platform.runLater(() -> {
                        applyCustomerSelection(newCust);
                        statusLabel.setText("New customer registered: " + newCust.getName()
                            + "  [" + newCust.getCustomerCode() + "]");
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> AlertUtil.error("Registration Failed", ex.getMessage()));
                    log.error("Customer insert failed", ex);
                }
            }, "register-customer").start();
        });
    }

    // ── Medicine search ─────────────────────────────────────────────────────────

    private void setupMedicineSearch() {
        // Debounced: waits 250 ms after the user stops typing before hitting the DB
        searchField.textProperty().addListener((obs, old, val) ->
            scheduleMedicineSearch(val != null ? val : ""));

        searchResultList.setPlaceholder(new javafx.scene.control.Label("Type to search medicines…"));
        // Same keys as Quotation: keep typing, Down / Up pick a line, Enter takes it (the first when none is picked)
        com.medstore.util.SearchKeys.attach(searchField, searchResultList, this::selectMedicine);
        searchResultList.setOnMouseClicked(e -> { if (e.getClickCount() >= 1) selectMedicine(); });
        searchResultList.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) { selectMedicine(); e.consume(); }
        });

        // Down-arrow from search field moves focus to results list
        searchField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DOWN && !searchResultList.getItems().isEmpty()) {
                searchResultList.requestFocus();
                searchResultList.getSelectionModel().selectFirst();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER) {
                if (selectedMedicine != null) {
                    qtyField.requestFocus(); qtyField.selectAll(); e.consume();
                } else if (!searchResultList.getItems().isEmpty()) {
                    searchResultList.requestFocus();
                    searchResultList.getSelectionModel().selectFirst();
                    e.consume();
                }
            }
        });
        // No startup load — list is populated once the cashier starts typing
    }

    /** Cancels any pending search and schedules a new one after 250 ms. */
    private void scheduleMedicineSearch(String term) {
        if (pendingMedSearch != null) pendingMedSearch.cancel(false);
        pendingMedSearch = debounceExec.schedule(
            () -> performMedicineSearch(term), 250, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private void performMedicineSearch(String term) {
        // Blank term with no filters → do nothing (avoid loading the whole DB)
        String company  = companyFilterCombo != null ? companyFilterCombo.getValue() : null;
        Supplier dist   = distFilterCombo    != null ? distFilterCombo.getValue()    : null;
        long supplierId = dist != null ? dist.getId() : 0;

        if (term.isBlank() && company == null && supplierId == 0) return;

        // Tag this search so stale results from a previous thread are discarded
        final long seq = medSearchSeq.incrementAndGet();

        new Thread(() -> {
            try {
                List<Medicine> results = medicineDAO.searchFiltered(term, company, supplierId);
                // Only update UI if this is still the latest search
                if (seq != medSearchSeq.get()) return;
                Platform.runLater(() -> {
                    if (seq != medSearchSeq.get()) return; // double-check on FX thread
                    searchCache.clear();
                    searchCache.addAll(results);
                    searchResultList.getItems().setAll(
                        results.stream().map(m -> {
                            String price = "Rs." + m.getSalePrice() + (m.perPack() > 1 ? "/pack · " + m.perPack() + " strips" : "/pack");
                            String co = m.getManufacturer() != null && !m.getManufacturer().isBlank()
                                ? "  [" + m.getManufacturer() + "]" : "";
                            boolean empty = m.getStockQuantity() == null
                                || m.getStockQuantity().signum() <= 0;
                            boolean expired = !empty && sellable(m).signum() <= 0;
                            String flag = expired ? "EXPIRED · " : empty ? "OUT OF STOCK · " : "";
                            java.time.LocalDate exp = m.getNextSellableExpiry() != null
                                ? m.getNextSellableExpiry() : m.getExpiryDate();
                            return flag + (m.isControlled() ? "℞ " : "") + m.getName() + co
                                + "  |  Stock: " + stockText(m)
                                + "  |  " + price
                                + (exp != null ? "  |  Exp: " + exp.format(EXP_FMT) : "");
                        }).toList()
                    );
                });
            } catch (Exception ex) { log.error("Medicine search error", ex); }
        }, "med-search").start();
    }

    private void loadCompanyFilter() {
        new Thread(() -> {
            try {
                List<String> names = new CompanyDAO().findAllNames();
                Platform.runLater(() -> {
                    if (names.equals(companyFilterCombo.getItems())) return;
                    String chosen = companyFilterCombo.getValue();
                    companyFilterCombo.getItems().setAll(names);
                    if (chosen != null && names.contains(chosen)) companyFilterCombo.setValue(chosen);
                    if (!companyListener) {
                        companyListener = true;
                        companyFilterCombo.valueProperty().addListener((obs, o, v) -> triggerFilteredSearch());
                    }
                });
            } catch (Exception e) { log.warn("Could not load companies for filter", e); }
        }, "load-company-filter").start();
    }

    private void loadDistributorFilter() {
        new Thread(() -> {
            try {
                List<Supplier> suppliers = supplierDAO.findAll();
                Platform.runLater(() -> {
                    if (PurchaseController.sameSuppliers(distFilterCombo.getItems(), suppliers)) return;
                    Supplier chosen = distFilterCombo.getValue();
                    distFilterCombo.getItems().setAll(suppliers);
                    if (chosen != null) suppliers.stream().filter(s -> s.getId() == chosen.getId()).findFirst()
                            .ifPresent(distFilterCombo::setValue);
                    javafx.util.Callback<javafx.scene.control.ListView<Supplier>,
                                        javafx.scene.control.ListCell<Supplier>> factory =
                        lv -> new javafx.scene.control.ListCell<>() {
                            @Override protected void updateItem(Supplier s, boolean empty) {
                                super.updateItem(s, empty);
                                setText(empty || s == null ? null : s.getName()
                                    + (s.getCompanyName() != null && !s.getCompanyName().isBlank()
                                       ? " [" + s.getCompanyName() + "]" : ""));
                            }
                        };
                    distFilterCombo.setCellFactory(factory);
                    distFilterCombo.setButtonCell(factory.call(null));
                    if (!distListener) {
                        distListener = true;
                        distFilterCombo.valueProperty().addListener((obs, o, v) -> triggerFilteredSearch());
                    }
                });
            } catch (Exception e) { log.warn("Could not load distributors for filter", e); }
        }, "load-dist-filter").start();
    }

    private void triggerFilteredSearch() {
        scheduleMedicineSearch(searchField.getText() != null ? searchField.getText() : "");
    }

    @FXML
    private void clearFilters() {
        companyFilterCombo.setValue(null);
        distFilterCombo.setValue(null);
        triggerFilteredSearch();
    }

    private void selectMedicine() {
        int idx = searchResultList.getSelectionModel().getSelectedIndex();
        if (idx >= 0 && idx < searchCache.size()) {
            selectedMedicine = searchCache.get(idx);
            searchField.setText(selectedMedicine.getName());
            searchResultList.getItems().clear();
            showMedInfo(selectedMedicine);
            qtyField.requestFocus();
            qtyField.selectAll();
        }
    }

    /** Stock that can be sold now (unexpired batches). Falls back to total stock for old servers. */
    private static BigDecimal sellable(Medicine m) {
        if (m.getSellableQuantity() != null) return m.getSellableQuantity();
        return m.getStockQuantity() != null ? m.getStockQuantity() : BigDecimal.ZERO;
    }

    /** "12" or "12 (+3 expired)". */
    private static String stockText(Medicine m) {
        BigDecimal total = m.getStockQuantity() != null ? m.getStockQuantity() : BigDecimal.ZERO;
        BigDecimal sell = sellable(m);
        BigDecimal expired = total.subtract(sell);
        return SaleUnits.describe(sell, m.perPack())
            + (expired.signum() > 0 ? " (+" + SaleUnits.describe(expired, m.perPack()) + " expired)" : "");
    }

    private void showMedInfo(Medicine m) {
        int per = m.perPack();
        String price = per > 1
            ? "Rs." + m.getSalePrice() + " / pack  ·  Rs." + SaleUnits.stripPrice(m.getSalePrice(), null, m.getMrp(), per)
              + " / strip  (" + per + " strips)"
            : "Rs." + m.getSalePrice() + " / pack  (pack only)";
        medInfoName.setText(m.getName());
        medInfoCompany.setText(m.getManufacturer() != null && !m.getManufacturer().isBlank()
            ? "" + m.getManufacturer() : "");
        medInfoDist.setText(m.getSupplierName() != null && !m.getSupplierName().isBlank()
            ? "" + m.getSupplierName() : "");
        medInfoStock.setText("Stock: " + stockText(m) + (m.isControlled() ? "   ℞ CONTROLLED" : ""));
        medInfoPrice.setText(price);
        medInfoBox.setManaged(true);
        medInfoBox.setVisible(true);

        // A new medicine: back to first-expiry-first-out and the batch price
        pickedBatch = null;
        manualRate = false;
        currentBatches = new ArrayList<>();
        renderBatches();
        loadBatches(m);

        // Strip is the default only for medicines sold by strip; syrups, creams etc. are pack only
        stripToggle.setDisable(per <= 1);
        if (per > 1) stripToggle.setSelected(true); else packetToggle.setSelected(true);
        unitInfoLabel.setText(per > 1 ? per + " strips / pack" : "pack only");
        refreshRateField(m);
    }

    // ── Batches (FEFO by default, F4 to pick) ───────────────────────────────────

    private void loadBatches(Medicine m) {
        long id = m.getId();
        new Thread(() -> {
            try {
                List<MedicineBatch> list = medicineDAO.findBatches(id);
                Platform.runLater(() -> {
                    if (selectedMedicine == null || selectedMedicine.getId() != id) return;
                    currentBatches = new ArrayList<>(list);
                    applyScannedBatch();
                    renderBatches();
                    refreshRateField(selectedMedicine);
                });
            } catch (Exception ex) {
                log.warn("Could not load batches for medicine {}: {}", id, ex.getMessage());
            }
        }, "load-batches").start();
    }

    /** After a GS1 scan: pick the batch printed on the pack, or say why it cannot be used. */
    private void applyScannedBatch() {
        String want = scannedBatch;
        java.time.LocalDate packExpiry = scannedExpiry;
        scannedBatch = null;
        scannedExpiry = null;
        if (want == null) return;
        MedicineBatch match = null;
        for (MedicineBatch b : currentBatches) {
            if (want.equals(BatchRules.normaliseBatchNo(b.getBatchNumber()))) { match = b; break; }
        }
        if (match == null) {
            inline("warn", "Batch " + want + " on this pack is not in stock records. Selling first-expiry-first-out; check the pack.");
        } else if (match.isExpired()) {
            inline("error", "Batch " + want + " EXPIRED on " + BatchRules.formatMonthYear(match.getExpiryDate())
                + ". Do not sell this pack.");
        } else {
            pickedBatch = match;
            if (packExpiry != null && match.getExpiryDate() != null
                    && !BatchRules.monthEnd(packExpiry).equals(BatchRules.monthEnd(match.getExpiryDate()))) {
                inline("warn", "Batch " + want + " picked, but the pack says expiry " + BatchRules.formatMonthYear(packExpiry)
                    + " and stock says " + BatchRules.formatMonthYear(match.getExpiryDate()) + ". Check and correct it in Inventory.");
            } else {
                inline("ok", "Batch " + want + " picked from the scan.");
            }
        }
    }

    /** Batch chips in the info strip: number · expiry · qty · price, coloured by how close the expiry is. */
    private void renderBatches() {
        medInfoBatches.getChildren().clear();
        java.time.LocalDate today = java.time.LocalDate.now();
        int shown = 0;
        for (MedicineBatch b : currentBatches) {
            if (shown == 4) {
                Label more = new Label("+" + (currentBatches.size() - 4) + " more (F4)");
                more.getStyleClass().add("med-info-batch");
                medInfoBatches.getChildren().add(more);
                break;
            }
            Label chip = new Label((b == pickedBatch ? "▶ " : "") + batchText(b));
            chip.getStyleClass().addAll("batch-chip", "batch-" + BatchRules.level(b.getExpiryDate(), today).name().toLowerCase());
            chip.setTooltip(new Tooltip(batchTooltip(b)));
            medInfoBatches.getChildren().add(chip);
            shown++;
        }
        if (!currentBatches.isEmpty()) {
            Label hint = new Label(pickedBatch == null ? "FEFO · F4 to pick" : "picked · F4 to change");
            hint.getStyleClass().add("med-info-batch");
            medInfoBatches.getChildren().add(hint);
        }
    }

    private static String batchText(MedicineBatch b) {
        String no = b.getBatchNumber() == null || b.getBatchNumber().isBlank() ? "(no batch)" : b.getBatchNumber();
        BigDecimal price = b.getSalePrice();
        return no + " · " + (b.getExpiryDate() != null ? b.getExpiryDate().format(EXP_FMT) : "no exp")
            + " · " + plain(b.getQuantity())
            + (price != null && price.signum() > 0 ? " · Rs." + plain(price) : "");
    }

    private static String batchTooltip(MedicineBatch b) {
        java.time.LocalDate today = java.time.LocalDate.now();
        long left = BatchRules.daysLeft(b.getExpiryDate(), today);
        return "Batch " + (b.getBatchNumber() == null ? "" : b.getBatchNumber())
            + "\nExpiry: " + (b.getExpiryDate() == null ? "none" : BatchRules.formatMonthYear(b.getExpiryDate())
                + (left < 0 ? "  (EXPIRED — cannot be sold)" : "  (" + left + " days left)"))
            + "\nIn stock: " + plain(b.getQuantity()) + " pack(s)"
            + "\nPrice: " + (b.getSalePrice() == null ? "-" : "Rs." + plain(b.getSalePrice()))
            + (b.getMrp() != null && b.getMrp().signum() > 0 ? "   MRP: Rs." + plain(b.getMrp()) : "");
    }

    private static String plain(BigDecimal v) { return v == null ? "0" : v.stripTrailingZeros().toPlainString(); }

    /** The batch the price comes from: the picked one, else the first usable one (FEFO). */
    private MedicineBatch priceBatch() {
        if (pickedBatch != null) return pickedBatch;
        for (MedicineBatch b : currentBatches) if (!b.isExpired()) return b;
        return null;
    }

    /** Price of one sale unit (pack, or strip) from a batch; null if the batch has none. */
    private static BigDecimal batchUnitPrice(MedicineBatch b, boolean strip, int perPack) {
        if (b == null) return null;
        BigDecimal sale = b.getSalePrice();
        if (!strip) return sale != null && sale.signum() > 0 ? sale : null;
        return SaleUnits.stripPrice(sale, b.getStripPrice(), b.getMrp(), perPack);
    }

    /** F4: choose the batch to sell from (expired batches are shown but cannot be chosen). */
    @FXML
    private void handlePickBatch() {
        if (selectedMedicine == null) { inline("warn", "Pick a medicine first, then press F4 to choose its batch."); return; }
        if (currentBatches.isEmpty()) { inline("warn", selectedMedicine.getName() + " has no batches in stock."); return; }
        MedicineBatch auto = new MedicineBatch();
        auto.setId(-1);
        ListView<MedicineBatch> list = new ListView<>();
        list.getItems().add(auto);
        list.getItems().addAll(currentBatches);
        java.time.LocalDate today = java.time.LocalDate.now();
        list.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(MedicineBatch b, boolean empty) {
                super.updateItem(b, empty);
                getStyleClass().removeIf(s -> s.startsWith("batch-"));
                setDisable(false);
                if (empty || b == null) { setText(null); return; }
                if (b.getId() == -1) { setText("Automatic — first expiry first out"); return; }
                long left = BatchRules.daysLeft(b.getExpiryDate(), today);
                setText(batchText(b) + (b.getMrp() != null && b.getMrp().signum() > 0 ? " · MRP " + plain(b.getMrp()) : "")
                    + (left < 0 ? "   EXPIRED" : left == Long.MAX_VALUE ? "" : "   (" + left + " days)"));
                getStyleClass().add("batch-" + BatchRules.level(b.getExpiryDate(), today).name().toLowerCase());
                setDisable(b.isExpired());
            }
        });
        list.getSelectionModel().select(pickedBatch == null ? auto : pickedBatch);
        list.setPrefSize(520, Math.min(60 + 28 * list.getItems().size(), 360));
        Dialog<ButtonType> dlg = new Dialog<>();
        dlg.setTitle("Choose batch");
        dlg.setHeaderText(selectedMedicine.getName() + " — which batch is being sold?");
        dlg.getDialogPane().setContent(list);
        dlg.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (cartTable.getScene() != null) dlg.initOwner(cartTable.getScene().getWindow());
        list.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) ((Button) dlg.getDialogPane().lookupButton(ButtonType.OK)).fire();
        });
        Optional<ButtonType> r = dlg.showAndWait();
        if (r.isEmpty() || r.get() != ButtonType.OK) return;
        MedicineBatch sel = list.getSelectionModel().getSelectedItem();
        if (sel == null) return;
        if (sel.getId() != -1 && sel.isExpired()) { inline("error", "That batch has expired and cannot be sold."); return; }
        pickedBatch = sel.getId() == -1 ? null : sel;
        renderBatches();
        if (!manualRate) refreshRateField(selectedMedicine);
        qtyField.requestFocus();
        qtyField.selectAll();
    }

    private void loadNearExpiryDays() {
        new Thread(() -> {
            try {
                String v = new com.medstore.dao.SettingsDAO().getAll().get("near_expiry_days");
                if (v != null && !v.isBlank()) {
                    int d = Integer.parseInt(v.trim());
                    Platform.runLater(() -> nearExpiryDays = Math.max(0, d));
                }
            } catch (Exception ex) { log.debug("near_expiry_days not loaded: {}", ex.getMessage()); }
        }, "load-near-expiry").start();
    }

    /** Updates the Rate field based on current Loose/Packet toggle — never touches the toggle. */
    private void refreshRateField(Medicine m) {
        // Strips per pack always comes from the medicine record
        int packSize = m.perPack();
        boolean strip = stripToggle.isSelected() && packSize > 1;

        BigDecimal mrpOrSale = m.getSalePrice() != null && m.getSalePrice().signum() > 0
                               ? m.getSalePrice() : m.getMrp();

        BigDecimal autoPrice;
        BigDecimal fromBatch = batchUnitPrice(priceBatch(), strip, packSize);
        manualRate = false;
        if (fromBatch != null) {
            // Each batch is sold at its own price
            autoPrice = fromBatch;
        } else if (strip) {
            // Strip: pack price ÷ strips per pack, rounded to the rupee (never above the strip MRP)
            autoPrice = SaleUnits.stripPrice(mrpOrSale, null, m.getMrp(), packSize);
        } else {
            autoPrice = mrpOrSale;
        }

        if (autoPrice != null && autoPrice.compareTo(BigDecimal.ZERO) > 0) {
            rateField.setText(autoPrice.toPlainString());
            Styles.set(rateField);
        } else {
            rateField.clear();
            Styles.set(rateField, "bd-danger", "bw-1_5");
        }
    }

    private void hideMedInfo() {
        medInfoBox.setManaged(false);
        medInfoBox.setVisible(false);
        rateField.clear();
        Styles.set(rateField);
    }

    // ── Barcode scan ────────────────────────────────────────────────────────────

    @FXML
    private void handleBarcodeEnter() {
        String bc = barcodeField.getText().trim();
        if (bc.isEmpty()) return;
        // A GS1 pack code carries the batch and expiry too: find the medicine by its product code
        Optional<Gs1Code> gs1 = Gs1Code.parse(barcodeField.getText());
        new Thread(() -> {
            try {
                Optional<Medicine> opt = Optional.empty();
                if (gs1.isPresent()) {
                    for (String code : gs1.get().barcodeCandidates()) {
                        opt = medicineDAO.findByBarcode(code);
                        if (opt.isPresent()) break;
                    }
                } else {
                    opt = medicineDAO.findByBarcode(bc);
                }
                Optional<Medicine> found = opt;
                Platform.runLater(() -> {
                    if (found.isPresent()) {
                        selectedMedicine = found.get();
                        searchField.setText(selectedMedicine.getName());
                        scannedBatch = gs1.map(Gs1Code::batchNo).orElse(null);
                        scannedExpiry = gs1.map(Gs1Code::expiry).orElse(null);
                        showMedInfo(selectedMedicine);
                        qtyField.requestFocus();
                        qtyField.selectAll();
                    } else if (gs1.isPresent()) {
                        inline("warn", "No medicine has product code " + gs1.get().gtin()
                            + ". Add it as the medicine's barcode in Inventory, or search by name.");
                    } else {
                        inline("warn", "No medicine has barcode " + bc + ". Search by name instead.");
                    }
                    barcodeField.clear();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> AlertUtil.error("Error", ex.getMessage()));
            }
        }, "barcode-lookup").start();
    }

    // ── Add / Remove item ───────────────────────────────────────────────────────

    @FXML
    private void handleAddItem() {
        if (selectedMedicine == null) {
            inline("warn", "Search and pick a medicine first.");
            searchField.requestFocus();
            return;
        }
        BigDecimal qty;
        try {
            qty = new BigDecimal(qtyField.getText().trim());
            if (!SaleUnits.isWholePositive(qty)) throw new NumberFormatException();
            qty = qty.setScale(0, RoundingMode.UNNECESSARY);
        } catch (NumberFormatException | ArithmeticException e) {
            inline("error", "Quantity must be a whole number of " + (stripToggle.isSelected() ? "strips" : "packs")
                + " (no part strips or single tablets).");
            qtyField.selectAll(); qtyField.requestFocus();
            return;
        }

        BigDecimal disc = BigDecimal.ZERO;
        try {
            String dt = discField.getText().trim();
            if (!dt.isEmpty()) disc = new BigDecimal(dt);
        } catch (NumberFormatException e) { /* ignore */ }

        // Rate: use rateField value if provided; fall back to medicine's stored price
        BigDecimal unitPrice;
        String rateText = rateField.getText().trim();
        if (!rateText.isEmpty()) {
            try {
                unitPrice = new BigDecimal(rateText);
                if (unitPrice.compareTo(BigDecimal.ZERO) <= 0) throw new NumberFormatException();
                Styles.set(rateField);
            } catch (NumberFormatException e) {
                inline("error", "Unit rate must be a number above 0.");
                rateField.selectAll(); rateField.requestFocus();
                return;
            }
        } else {
            // Rate field is empty — compute from medicine + current toggle
            refreshRateField(selectedMedicine);
            String computed = rateField.getText().trim();
            if (computed.isEmpty()) {
                inline("warn", selectedMedicine.getName() + " has no price set. Type the unit rate.");
                rateField.requestFocus();
                return;
            }
            try {
                unitPrice = new BigDecimal(computed);
            } catch (NumberFormatException e) {
                inline("warn", "Type the unit rate.");
                rateField.requestFocus();
                return;
            }
        }

        // Strip or pack; strips per pack always comes from the medicine record
        int packSize = selectedMedicine.perPack();
        boolean sellLoose = stripToggle.isSelected() && packSize > 1;
        if (stripToggle.isSelected() && !sellLoose) {
            inline("error", selectedMedicine.getName() + " is sold by the pack only.");
            return;
        }

        // ── Safety checks (the server enforces the same rules when the bill is saved) ──
        // Stock is kept per batch: only unexpired batches can be sold (earliest expiry first).
        BigDecimal inStock = sellable(selectedMedicine);
        BigDecimal physical = selectedMedicine.getStockQuantity() != null
            ? selectedMedicine.getStockQuantity() : BigDecimal.ZERO;
        if (inStock.signum() <= 0 && physical.signum() > 0) {
            java.time.LocalDate exp = selectedMedicine.getExpiryDate();
            inline("error", "Expired: all stock of " + selectedMedicine.getName()
                + (exp != null ? " (expired " + exp.format(EXP_FMT) + ")" : "")
                + " cannot be sold. Take it off the shelf and return it to the supplier.");
            searchField.requestFocus(); searchField.selectAll();
            return;
        }
        BigDecimal needed = packsOf(qty, sellLoose, packSize);
        for (BillItem existing : cartItems) {
            if (existing.getMedicineId() == selectedMedicine.getId()) {
                needed = needed.add(packsOf(existing.getQuantity(), existing.isLoose(), existing.getPackSize()));
            }
        }
        if (needed.compareTo(inStock) > 0) {
            inline("error", "Out of stock: " + selectedMedicine.getName() + " has only "
                + SaleUnits.describe(inStock, packSize)
                + " in stock; this bill needs " + SaleUnits.describe(needed, packSize) + ".");
            qtyField.requestFocus(); qtyField.selectAll();
            return;
        }

        // ── Which batches the quantity comes from ──
        List<Object[]> portions = new ArrayList<>();   // {MedicineBatch or null, quantity in sale units}
        if (currentBatches.isEmpty()) {
            portions.add(new Object[] { null, qty });     // batches not loaded: the server picks (FEFO)
        } else {
            List<MedicineBatch> from = new ArrayList<>();
            if (pickedBatch != null) from.add(pickedBatch);
            else for (MedicineBatch b : currentBatches) if (!b.isExpired()) from.add(b);
            BigDecimal left = qty;
            for (MedicineBatch b : from) {
                if (left.signum() <= 0) break;
                BigDecimal free = b.getQuantity().subtract(packsInCart(b.getId())).max(BigDecimal.ZERO);
                // Whole strips; a pack only from a batch that still holds a whole pack
                long strips = SaleUnits.wholeStrips(free, packSize);
                BigDecimal cap = BigDecimal.valueOf(sellLoose ? strips : strips / packSize);
                BigDecimal take = cap.min(left);
                if (take.signum() <= 0) continue;
                portions.add(new Object[] { b, take });
                left = left.subtract(take);
            }
            if (left.signum() > 0) {
                if (pickedBatch != null) {
                    inline("error", "Batch " + pickedBatch.getBatchNumber() + " has only "
                        + SaleUnits.describe(pickedBatch.getQuantity().subtract(packsInCart(pickedBatch.getId())).max(BigDecimal.ZERO), packSize)
                        + " left for this bill. Lower the quantity or press F4 for another batch.");
                } else {
                    inline("error", "Not enough unexpired stock of " + selectedMedicine.getName() + " for this quantity"
                        + (!sellLoose && packSize > 1 ? " in whole packs. Sell strips instead." : "."));
                }
                qtyField.requestFocus(); qtyField.selectAll();
                return;
            }
        }

        // ── Price of each part (the batch's own price unless the cashier typed one) and MRP limit ──
        java.time.LocalDate today = java.time.LocalDate.now();
        StringBuilder nearWarn = new StringBuilder();
        List<BillItem> newLines = new ArrayList<>();
        for (Object[] p : portions) {
            MedicineBatch b = (MedicineBatch) p[0];
            BigDecimal partQty = (BigDecimal) p[1];
            BigDecimal price = unitPrice;
            if (!manualRate && b != null) {
                BigDecimal own = batchUnitPrice(b, sellLoose, packSize);
                if (own != null) price = own;
            }
            if (b != null && b.getMrp() != null && b.getMrp().signum() > 0) {
                BigDecimal limit = sellLoose ? SaleUnits.stripMrp(b.getMrp(), packSize) : b.getMrp();
                if (price.compareTo(limit) > 0) {
                    inline("error", "Rs." + plain(price) + " is above the MRP of batch " + b.getBatchNumber()
                        + " (Rs." + plain(limit) + (sellLoose ? " per strip" : " per pack") + "). Lower the rate.");
                    rateField.requestFocus(); rateField.selectAll();
                    return;
                }
            }
            if (b != null && BatchRules.nearExpiry(b.getExpiryDate(), today, nearExpiryDays)) {
                nearWarn.append("\n• Batch ").append(b.getBatchNumber()).append(" expires ")
                    .append(BatchRules.formatMonthYear(b.getExpiryDate())).append(" (")
                    .append(BatchRules.daysLeft(b.getExpiryDate(), today)).append(" days left)");
            }
            BillItem item = new BillItem();
            item.setMedicineId(selectedMedicine.getId());
            item.setMedicineName(selectedMedicine.getName());
            item.setSaleUnit(sellLoose ? SaleUnits.STRIP : SaleUnits.PACK);
            item.setBarcode(selectedMedicine.getBarcode());
            item.setBatchId(b != null ? b.getId() : null);
            item.setBatchNumber(b != null ? b.getBatchNumber() : null);
            item.setExpiryDate(b != null ? b.getExpiryDate() : null);
            item.setManualPrice(manualRate);
            item.setQuantity(partQty);
            item.setUnitPrice(price);
            item.setLoose(sellLoose);
            item.setPackSize(packSize);
            item.setDiscountPercent(disc.max(BigDecimal.ZERO).min(new BigDecimal("100")));
            item.setTaxPercent(selectedMedicine.getTaxPercent() != null
                ? selectedMedicine.getTaxPercent() : BigDecimal.ZERO);
            item.recalculate();
            newLines.add(item);
        }
        if (nearWarn.length() > 0 && !AlertUtil.confirm("Near expiry",
                selectedMedicine.getName() + " — selling stock close to its expiry:" + nearWarn
                + "\n\nTell the customer. Sell it anyway?")) {
            return;
        }

        if (selectedMedicine.isControlled()) controlledIds.add(selectedMedicine.getId());
        // Merge only with a line of the same medicine, sale type and batch
        for (BillItem item : newLines) {
            BillItem same = null;
            for (BillItem existing : cartItems) {
                if (existing.getMedicineId() == item.getMedicineId() && existing.isLoose() == item.isLoose()
                        && java.util.Objects.equals(existing.getBatchId(), item.getBatchId())
                        && existing.getUnitPrice().compareTo(item.getUnitPrice()) == 0) { same = existing; break; }
            }
            if (same != null) {
                same.setQuantity(same.getQuantity().add(item.getQuantity()));
                same.recalculate();
            } else {
                cartItems.add(item);
            }
        }
        cartTable.refresh();
        hideBillMsg();
        statusLabel.setText("Added: " + selectedMedicine.getName() + " × "
            + SaleUnits.quantityText(qty, sellLoose ? SaleUnits.STRIP : SaleUnits.PACK)
            + (newLines.size() > 1 ? "  (from " + newLines.size() + " batches)" : ""));
        clearAddForm();
        updateTotals();
    }

    /** Packs of a batch already in the cart. */
    private BigDecimal packsInCart(long batchId) {
        BigDecimal n = BigDecimal.ZERO;
        for (BillItem i : cartItems) {
            if (i.getBatchId() != null && i.getBatchId() == batchId) {
                n = n.add(packsOf(i.getQuantity(), i.isLoose(), i.getPackSize()));
            }
        }
        return n;
    }

    /** Quantity in packs, the unit stock is kept in. */
    private static BigDecimal packsOf(BigDecimal qty, boolean loose, int packSize) {
        return loose && packSize > 1
            ? qty.divide(BigDecimal.valueOf(packSize), 4, java.math.RoundingMode.HALF_UP)
            : qty;
    }

    @FXML
    private void handleEditItem() {
        BillItem sel = cartTable.getSelectionModel().getSelectedItem();
        if (sel == null) {
            AlertUtil.warn("No Selection", "Select an item in the cart to edit.");
            return;
        }

        // ── Qty dialog ──────────────────────────────────────────────────────
        TextInputDialog qtyDlg = new TextInputDialog(sel.getQuantity().toPlainString());
        qtyDlg.setTitle("Edit Item");
        qtyDlg.setHeaderText("Editing: " + sel.getMedicineName());
        qtyDlg.setContentText("New Quantity:");
        Optional<String> qtyResult = qtyDlg.showAndWait();
        if (qtyResult.isEmpty()) return;

        BigDecimal newQty;
        try {
            newQty = new BigDecimal(qtyResult.get().trim());
            if (newQty.compareTo(BigDecimal.ZERO) <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Invalid Qty", "Enter a valid positive quantity.");
            return;
        }

        // ── Rate dialog ──────────────────────────────────────────────────────
        TextInputDialog rateDlg = new TextInputDialog(
            sel.getUnitPrice() != null ? sel.getUnitPrice().toPlainString() : "");
        rateDlg.setTitle("Edit Item");
        rateDlg.setHeaderText("Editing: " + sel.getMedicineName());
        rateDlg.setContentText("Unit Rate (leave unchanged to keep current):");
        Optional<String> rateResult = rateDlg.showAndWait();
        if (rateResult.isEmpty()) return;

        BigDecimal newRate = sel.getUnitPrice();
        String rateStr = rateResult.get().trim();
        if (!rateStr.isEmpty()) {
            try {
                newRate = new BigDecimal(rateStr);
                if (newRate.compareTo(BigDecimal.ZERO) <= 0) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                AlertUtil.warn("Invalid Rate", "Enter a valid positive rate.");
                return;
            }
        }

        // ── Discount dialog ─────────────────────────────────────────────────
        TextInputDialog discDlg = new TextInputDialog(
            sel.getDiscountPercent() != null ? sel.getDiscountPercent().toPlainString() : "0");
        discDlg.setTitle("Edit Item");
        discDlg.setHeaderText("Editing: " + sel.getMedicineName());
        discDlg.setContentText("Discount % (0-100):");
        Optional<String> discResult = discDlg.showAndWait();
        if (discResult.isEmpty()) return;

        BigDecimal newDisc = BigDecimal.ZERO;
        try {
            newDisc = new BigDecimal(discResult.get().trim())
                .max(BigDecimal.ZERO).min(new BigDecimal("100"));
        } catch (NumberFormatException e) { /* keep 0 */ }

        sel.setQuantity(newQty);
        sel.setUnitPrice(newRate);
        sel.setDiscountPercent(newDisc);
        sel.recalculate();
        cartTable.refresh();
        updateTotals();
        statusLabel.setText("Updated: " + sel.getMedicineName()
            + " × " + newQty.toPlainString()
            + " @ Rs." + newRate.toPlainString()
            + "  " + newDisc.toPlainString() + "% disc");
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

    // ── Totals ──────────────────────────────────────────────────────────────────

    private void updateTotals() {
        BigDecimal sub = cartItems.stream()
            .map(i -> i.getUnitPrice().multiply(i.getQuantity()))
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal disc = cartItems.stream().map(i -> {
            BigDecimal b = i.getUnitPrice().multiply(i.getQuantity());
            return b.multiply(i.getDiscountPercent() != null ? i.getDiscountPercent() : BigDecimal.ZERO)
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }).reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal total = sub.subtract(disc).setScale(2, RoundingMode.HALF_UP);
        // Round to nearest 10 (405→410, 404→400)
        BigDecimal roundedTotal = total.divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP)
                                       .multiply(BigDecimal.TEN)
                                       .setScale(2, RoundingMode.HALF_UP);

        String cur = AppConfig.get("currency_symbol", "Rs.");
        subtotalLabel.setText(cur + " " + sub.setScale(2).toPlainString());
        discountLabel.setText(cur + " " + disc.setScale(2).toPlainString());
        totalLabel.setText(cur + " " + roundedTotal.toPlainString());

        try {
            BigDecimal paid = new BigDecimal(amountPaidField.getText().trim());
            changeLabel.setText(cur + " " + paid.subtract(roundedTotal).max(BigDecimal.ZERO)
                                                .setScale(2).toPlainString());
        } catch (NumberFormatException e) {
            changeLabel.setText(cur + " 0.00");
        }
    }

    @FXML private void handleAmountPaidChanged() { updateTotals(); }

    // ── Save & Print ────────────────────────────────────────────────────────────

    @FXML
    private void handleSavePrint() {
        // Block billing when salesman's counter is closed
        if (SessionManager.access(com.medstore.model.Permission.COUNTER_CLOSE)
                != com.medstore.model.Permission.Access.FULL) {
            int counterNum = SessionManager.getCurrentUser().getCounterNumber();
            try {
                if (counterClosingDAO == null)
                    counterClosingDAO = new com.medstore.dao.CounterClosingDAO();
                com.medstore.dao.CounterClosingDAO.CounterStatus cs =
                    counterClosingDAO.getStatusByCounter(counterNum);
                if (cs == null || cs.isClosed()) {
                    inline("error", "Counter " + counterNum + " is closed. Ask your Administrator to open it before billing.");
                    return;
                }
            } catch (Exception e) {
                log.warn("Counter status check failed — allowing billing: {}", e.getMessage());
            }
        }

        if (cartItems.isEmpty()) {
            inline("warn", "The bill is empty. Add at least one item.");
            searchField.requestFocus();
            return;
        }

        BigDecimal paid;
        try {
            paid = new BigDecimal(amountPaidField.getText().trim());
        } catch (NumberFormatException e) {
            inline("warn", "Enter the amount the customer paid (F7).");
            amountPaidField.requestFocus();
            return;
        }

        String custName  = custNameField.getText().trim();
        String payment   = paymentCombo.getValue();

        // Enforce customer selection for CREDIT bills
        if ("CREDIT".equals(payment) && selectedCustomer == null) {
            Styles.set(custSearchField, "bd-danger", "bw-2");
            inline("warn", "Udhar bills need a customer. Type the name to search, or press ＋ to register a new one.");
            custSearchField.requestFocus();
            custSearchField.selectAll();
            return;
        }
        Styles.set(custSearchField);

        Long customerId = selectedCustomer != null ? selectedCustomer.getId() : null;

        savePrintButton.setDisable(true);
        statusLabel.setText("Processing bill…");

        // Controlled medicines need patient + prescriber details for the register.
        com.medstore.model.ControlledSaleInfo rxInfo = null;
        String controlledNames = cartItems.stream()
            .filter(i -> controlledIds.contains(i.getMedicineId()))
            .map(BillItem::getMedicineName).distinct()
            .collect(java.util.stream.Collectors.joining(", "));
        if (!controlledNames.isEmpty()) {
            rxInfo = com.medstore.util.ControlledSaleDialog.ask(
                "Controlled medicine(s): " + controlledNames + "\nEnter the patient and prescribing doctor.");
            if (rxInfo == null) {
                savePrintButton.setDisable(false);
                statusLabel.setText("Bill not saved — prescription details are required.");
                return;
            }
        }
        final com.medstore.model.ControlledSaleInfo firstInfo = rxInfo;

        new Thread(() -> {
            try {
                List<BillItem> items = new ArrayList<>(cartItems);
                String name = custName.isEmpty() ? "Walk-in" : custName;
                Bill bill;
                try {
                    bill = billingService.createBill(items, customerId, name, paid, payment, null, firstInfo);
                } catch (com.medstore.remote.RemoteError re) {
                    // e.g. a repeated bill containing a controlled medicine: ask now and retry once
                    if (!"PrescriptionRequired".equals(re.getType())) throw re;
                    com.medstore.model.ControlledSaleInfo info =
                        com.medstore.util.ControlledSaleDialog.ask(re.getMessage());
                    if (info == null) throw new BillingService.BillingException(
                        "Bill not saved — prescription details are required.");
                    bill = billingService.createBill(items, customerId, name, paid, payment, null, info);
                }
                final Bill saved = bill;
                Platform.runLater(() -> {
                    savePrintButton.setDisable(false);
                    statusLabel.setText("Bill saved: " + saved.getInvoiceNumber());
                    String cur = AppConfig.get("currency_symbol", "Rs.");
                    com.medstore.util.Toast.success(cartTable, "Bill " + saved.getInvoiceNumber() + " saved  ·  "
                            + cur + " " + (saved.getTotalAmount() == null ? "" : saved.getTotalAmount().toPlainString()));
                    openPrintPreview(saved);
                    clearAll();
                });
            } catch (BillingService.BillingException be) {
                Platform.runLater(() -> {
                    savePrintButton.setDisable(false);
                    statusLabel.setText("Error: " + be.getMessage());
                    inline("error", "Bill not saved: " + be.getMessage());
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    savePrintButton.setDisable(false);
                    AlertUtil.error("Error", ex.getMessage());
                });
                log.error("Billing error", ex);
            }
        }, "billing-thread").start();
    }

    @FXML
    private void handleRepeatLastBill() {
        if (!cartItems.isEmpty()
                && !AlertUtil.confirm("Repeat Last Bill", "This will replace the current cart. Continue?")) {
            return;
        }
        new Thread(() -> {
            try {
                com.medstore.dao.BillDAO billDAO = new com.medstore.dao.BillDAO();
                java.util.Optional<Bill> lastBill = billDAO.getLastBill();
                Platform.runLater(() -> {
                    if (lastBill.isEmpty()) {
                        AlertUtil.warn("No Bills", "No previous bill found.");
                        return;
                    }
                    clearAll();
                    Bill b = lastBill.get();
                    for (BillItem src : b.getItems()) {
                        BillItem item = new BillItem();
                        item.setMedicineId(src.getMedicineId());
                        item.setMedicineName(src.getMedicineName());
                        item.setBarcode(src.getBarcode());
                        item.setBatchNumber(src.getBatchNumber());
                        item.setQuantity(src.getQuantity());
                        item.setUnitPrice(src.getUnitPrice());
                        item.setDiscountPercent(src.getDiscountPercent() != null
                            ? src.getDiscountPercent() : BigDecimal.ZERO);
                        item.setTaxPercent(src.getTaxPercent() != null
                            ? src.getTaxPercent() : BigDecimal.ZERO);
                        item.recalculate();
                        cartItems.add(item);
                    }
                    updateTotals();
                    statusLabel.setText("Repeated: " + b.getInvoiceNumber()
                        + " (" + b.getItems().size() + " items)");
                });
            } catch (Exception ex) {
                Platform.runLater(() -> AlertUtil.error("Error", ex.getMessage()));
                log.error("Repeat last bill failed", ex);
            }
        }, "repeat-bill").start();
    }

    @FXML
    private void handleAddNewCustomer() {
        // Pre-fill with whatever the user has already typed
        String typed = custSearchField.getText() != null ? custSearchField.getText().trim() : "";
        openRegisterCustomerDialog(typed);
    }

    @FXML
    private void handleExportPdf() {
        AlertUtil.info("Export PDF", "Use the Reports screen to export invoices as PDF.");
    }

    @FXML
    private void handleClear() {
        if (cartItems.isEmpty() || AlertUtil.confirm("Clear Bill", "Clear all items from cart?")) {
            clearAll();
        }
    }

    @FXML
    private void handleShowShortcuts() {
        com.medstore.util.KeyboardHelp.show(cartTable.getScene().getWindow(), "billing.fxml",
                !com.medstore.util.SessionManager.isSalesman());
    }

    // ── Helpers ─────────────────────────────────────────────────────────────────

    private void openPrintPreview(Bill bill) {
        // Respect the print_enabled setting
        boolean printEnabled = Boolean.parseBoolean(AppConfig.get("print_enabled", "true"));
        if (!printEnabled) {
            log.info("Printing is disabled in Settings. Skipping print preview.");
            return;
        }
        try {
            FXMLLoader loader = new FXMLLoader(
                getClass().getResource("/fxml/print_preview.fxml"));
            Scene scene = com.medstore.util.FxmlLoader.themed(loader.load(), 580, 700);

            PrintPreviewController ctrl = loader.getController();
            ctrl.loadBill(bill, printService);

            Stage stage = new Stage();
            stage.setTitle("Print Preview — " + bill.getInvoiceNumber());
            stage.setScene(scene);
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setResizable(false);
            stage.showAndWait();
        } catch (Exception e) {
            log.error("Print preview failed", e);
            // Fallback: print directly without preview
            String printerName = AppConfig.get("thermal_printer_name", "");
            try { printService.printReceipt(bill, printerName); }
            catch (Exception pe) { log.warn("Direct print also failed: {}", pe.getMessage()); }
        }
    }

    private void clearAddForm() {
        selectedMedicine = null;
        pickedBatch = null;
        scannedBatch = null;
        scannedExpiry = null;
        manualRate = false;
        currentBatches = new ArrayList<>();
        barcodeField.clear();
        searchField.clear();
        qtyField.setText("1");
        rateField.clear();
        Styles.set(rateField);
        discField.setText("0");
        searchResultList.getItems().clear();
        hideMedInfo();
        barcodeField.requestFocus();
    }

    private void clearAll() {
        cartItems.clear();
        controlledIds.clear();
        clearAddForm();
        custNameField.clear();
        custPhoneField.clear();
        custSearchField.clear();
        custPopup.hide();
        clearCustomerSelection();
        amountPaidField.clear();
        paymentCombo.setValue("CASH");
        String cur = AppConfig.get("currency_symbol", "Rs.");
        subtotalLabel.setText(cur + " 0.00");
        discountLabel.setText(cur + " 0.00");
        totalLabel.setText(cur + " 0.00");
        changeLabel.setText(cur + " 0.00");
        statusLabel.setText("Ready — scan barcode or search medicine");
        hideBillMsg();
    }

    /** Message under the add-item card instead of a pop-up. kind: error | warn | ok. Click it to hide. */
    private void inline(String kind, String text) {
        billMsg.getStyleClass().removeAll("error", "warn", "ok");
        billMsg.getStyleClass().add(kind);
        billMsg.setText(text);   // the icon is declared in billing.fxml (icons made in code can draw as boxes)
        billMsg.setVisible(true);
        billMsg.setManaged(true);
    }

    @FXML
    private void hideBillMsg() {
        billMsg.setVisible(false);
        billMsg.setManaged(false);
    }
}
