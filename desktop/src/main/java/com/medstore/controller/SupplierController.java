package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.dao.PurchaseDAO;
import com.medstore.dao.SupplierDAO;
import com.medstore.model.Purchase;
import com.medstore.model.Supplier;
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
import java.time.format.DateTimeFormatter;
import java.util.List;

public class SupplierController {

    private static final Logger log = LoggerFactory.getLogger(SupplierController.class);

    // ── Table ──────────────────────────────────────────────────────────────────
    @FXML private TextField searchField;
    @FXML private TableView<Supplier> supplierTable;
    @FXML private TableColumn<Supplier, String> colCode;
    @FXML private TableColumn<Supplier, String> colName;
    @FXML private TableColumn<Supplier, String> colCompany;
    @FXML private TableColumn<Supplier, String> colPhone;
    @FXML private TableColumn<Supplier, String> colCity;
    @FXML private TableColumn<Supplier, String> colBalance;
    @FXML private TableColumn<Supplier, String> colCredit;

    // ── Form ───────────────────────────────────────────────────────────────────
    @FXML private TextField nameField;
    @FXML private TextField companyField;
    @FXML private TextField contactField;
    @FXML private TextField phoneField;
    @FXML private TextField emailField;
    @FXML private TextField cityField;
    @FXML private TextArea  addressArea;
    @FXML private TextField creditDaysField;
    @FXML private TextField creditLimitField;
    @FXML private TextArea  notesArea;

    @FXML private Button saveButton;
    @FXML private Button deleteButton;
    @FXML private Label  statusLabel;
    @FXML private Label  codeLabel;

    private final ObservableList<Supplier> suppliers = FXCollections.observableArrayList();
    private final SupplierDAO supplierDAO = new SupplierDAO();
    private Supplier selectedSupplier;

    @FXML
    public void initialize() {
        setupTable();
        loadSuppliers();
        supplierTable.getSelectionModel().selectedItemProperty()
            .addListener((obs, old, s) -> { if (s != null) populateForm(s); });
        searchField.textProperty().addListener((obs, old, val) -> filterTable(val));
    }

    private void setupTable() {
        colCode.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getSupplierCode()));
        colName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getName()));
        colCompany.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getCompanyName() != null ? c.getValue().getCompanyName() : ""));
        colPhone.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getPhone()));
        colCity.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getCity()));
        colBalance.setCellValueFactory(c -> {
            BigDecimal bal = c.getValue().getCurrentBalance();
            return new SimpleStringProperty(bal != null ? String.format("%.2f", bal) : "0.00");
        });
        colCredit.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getCreditDays() + " days"));
        supplierTable.setItems(suppliers);
    }

    private void loadSuppliers() {
        new Thread(() -> {
            try {
                List<Supplier> list = supplierDAO.findAll();
                Platform.runLater(() -> {
                    suppliers.setAll(list);
                    statusLabel.setText(list.size() + " suppliers");
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Load Error", e.getMessage()));
            }
        }, "load-suppliers").start();
    }

    private void filterTable(String text) {
        if (text == null || text.isBlank()) {
            supplierTable.setItems(suppliers);
            return;
        }
        String lower = text.toLowerCase();
        supplierTable.setItems(suppliers.filtered(s ->
            (s.getName() != null && s.getName().toLowerCase().contains(lower)) ||
            (s.getPhone() != null && s.getPhone().contains(lower)) ||
            (s.getSupplierCode() != null && s.getSupplierCode().toLowerCase().contains(lower))
        ));
    }

    private void populateForm(Supplier s) {
        selectedSupplier = s;
        codeLabel.setText(s.getSupplierCode());
        nameField.setText(s.getName() != null ? s.getName() : "");
        companyField.setText(s.getCompanyName() != null ? s.getCompanyName() : "");
        contactField.setText(s.getContactPerson() != null ? s.getContactPerson() : "");
        phoneField.setText(s.getPhone() != null ? s.getPhone() : "");
        emailField.setText(s.getEmail() != null ? s.getEmail() : "");
        cityField.setText(s.getCity() != null ? s.getCity() : "");
        addressArea.setText(s.getAddress() != null ? s.getAddress() : "");
        creditDaysField.setText(String.valueOf(s.getCreditDays() > 0 ? s.getCreditDays() : 30));
        creditLimitField.setText(s.getCreditLimit() != null ? s.getCreditLimit().toPlainString() : "0");
        notesArea.setText(s.getNotes() != null ? s.getNotes() : "");
        deleteButton.setDisable(false);
    }

    @FXML
    private void handleNew() {
        selectedSupplier = null;
        clearForm();
        codeLabel.setText("(auto)");
        deleteButton.setDisable(true);
        nameField.requestFocus();
    }

    @FXML
    private void handleSave() {
        String name = nameField.getText().trim();
        if (name.isEmpty()) { AlertUtil.warn("Validation", "Supplier name is required."); return; }

        try {
            Supplier s = buildFromForm();
            if (selectedSupplier != null) {
                s.setId(selectedSupplier.getId());
                s.setActive(true);
                supplierDAO.update(s);
                statusLabel.setText("Updated: " + s.getName());
            } else {
                supplierDAO.insert(s);
                statusLabel.setText("Added: " + s.getName());
            }
            loadSuppliers();
            clearForm();
        } catch (Exception e) {
            AlertUtil.error("Save Error", e.getMessage());
        }
    }

    @FXML
    private void handleDelete() {
        if (selectedSupplier == null) return;
        if (AlertUtil.confirm("Deactivate", "Deactivate supplier: " + selectedSupplier.getName() + "?")) {
            try {
                selectedSupplier.setActive(false);
                supplierDAO.update(selectedSupplier);
                loadSuppliers();
                clearForm();
                statusLabel.setText("Deactivated.");
            } catch (Exception e) {
                AlertUtil.error("Error", e.getMessage());
            }
        }
    }

    @FXML
    private void handleRefresh() { loadSuppliers(); }

    @FXML
    private void handleViewPurchases() {
        if (selectedSupplier == null) {
            AlertUtil.warn("Select Supplier", "Select a supplier from the table first.");
            return;
        }
        new Thread(() -> {
            try {
                List<Purchase> purchases = new PurchaseDAO().findBySupplierId(selectedSupplier.getId());
                Platform.runLater(() -> showPurchaseHistory(purchases));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Error", e.getMessage()));
            }
        }, "view-purchases").start();
    }

    private void showPurchaseHistory(List<Purchase> purchases) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd-MMM-yyyy");

        Dialog<Void> dlg = new Dialog<>();
        dlg.setTitle("Purchase History — Distributor: " + selectedSupplier.getName()
            + (selectedSupplier.getCompanyName() != null && !selectedSupplier.getCompanyName().isBlank()
               ? "  [" + selectedSupplier.getCompanyName() + "]" : ""));
        dlg.setHeaderText("All purchases from this supplier");

        TableView<Purchase> table = new TableView<>();
        table.setPrefSize(680, 400);

        TableColumn<Purchase, String> cNum  = new TableColumn<>("Purchase #");
        TableColumn<Purchase, String> cDate = new TableColumn<>("Date");
        TableColumn<Purchase, String> cTot  = new TableColumn<>("Total (Rs.)");
        TableColumn<Purchase, String> cPaid = new TableColumn<>("Paid (Rs.)");
        TableColumn<Purchase, String> cBal  = new TableColumn<>("Balance");
        TableColumn<Purchase, String> cStat = new TableColumn<>("Status");
        TableColumn<Purchase, String> cRef  = new TableColumn<>("Inv Ref");

        cNum.setCellValueFactory(c  -> new SimpleStringProperty(c.getValue().getPurchaseNumber()));
        cDate.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getPurchaseDate() != null ? c.getValue().getPurchaseDate().format(fmt) : ""));
        cTot.setCellValueFactory(c  -> new SimpleStringProperty(
            c.getValue().getTotalAmount() != null ? String.format("%.2f", c.getValue().getTotalAmount()) : "0.00"));
        cPaid.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getAmountPaid() != null ? String.format("%.2f", c.getValue().getAmountPaid()) : "0.00"));
        cBal.setCellValueFactory(c  -> new SimpleStringProperty(
            String.format("%.2f", c.getValue().getBalance())));
        cStat.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getStatus()));
        cRef.setCellValueFactory(c  -> new SimpleStringProperty(
            c.getValue().getInvoiceRef() != null ? c.getValue().getInvoiceRef() : ""));

        cNum.setPrefWidth(100); cDate.setPrefWidth(100); cTot.setPrefWidth(90);
        cPaid.setPrefWidth(90); cBal.setPrefWidth(90);  cStat.setPrefWidth(80); cRef.setPrefWidth(120);
        table.getColumns().addAll(cNum, cDate, cTot, cPaid, cBal, cStat, cRef);
        table.setItems(FXCollections.observableArrayList(purchases));

        java.math.BigDecimal totalSupply = purchases.stream()
            .map(p -> p.getTotalAmount() != null ? p.getTotalAmount() : java.math.BigDecimal.ZERO)
            .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
        Label summary = new Label("Total " + purchases.size() + " purchase(s)  |  Total Supply: Rs. "
            + String.format("%,.2f", totalSupply));
        Styles.set(summary, "fw-bold", "fs-14", "pad-8-0-0-0");

        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8, table, summary);
        dlg.getDialogPane().setContent(content);
        dlg.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dlg.showAndWait();
    }

    private Supplier buildFromForm() {
        Supplier s = new Supplier();
        s.setName(nameField.getText().trim());
        s.setCompanyName(companyField.getText().trim());
        s.setContactPerson(contactField.getText().trim());
        s.setPhone(phoneField.getText().trim());
        s.setEmail(emailField.getText().trim());
        s.setCity(cityField.getText().trim());
        s.setAddress(addressArea.getText().trim());
        try { s.setCreditDays(Integer.parseInt(creditDaysField.getText().trim())); }
        catch (Exception ignored) { s.setCreditDays(30); }
        try { s.setCreditLimit(new BigDecimal(creditLimitField.getText().trim())); }
        catch (Exception ignored) { s.setCreditLimit(BigDecimal.ZERO); }
        s.setNotes(notesArea.getText().trim());
        s.setActive(true);
        return s;
    }

    private void clearForm() {
        selectedSupplier = null;
        codeLabel.setText("(auto)");
        nameField.clear(); companyField.clear();
        contactField.clear(); phoneField.clear();
        emailField.clear(); cityField.clear(); addressArea.clear();
        creditDaysField.setText("30"); creditLimitField.setText("0");
        notesArea.clear();
        deleteButton.setDisable(true);
    }
}
