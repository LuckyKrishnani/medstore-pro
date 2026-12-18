package com.medstore.controller;

import com.medstore.dao.CompanyDAO;
import com.medstore.model.Company;
import com.medstore.util.AlertUtil;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public class CompanyController {

    private static final Logger log = LoggerFactory.getLogger(CompanyController.class);

    @FXML private TextField  searchField;
    @FXML private TableView<Company>            companyTable;
    @FXML private TableColumn<Company, String>  colId;
    @FXML private TableColumn<Company, String>  colName;
    @FXML private TableColumn<Company, String>  colDesc;
    @FXML private TableColumn<Company, String>  colCount;

    @FXML private TextField nameField;
    @FXML private TextArea  descField;
    @FXML private HBox      infoBox;
    @FXML private Label     productCountLabel;
    @FXML private Button    saveButton;
    @FXML private Button    deleteButton;
    @FXML private Label     statusLabel;

    private final ObservableList<Company> companies = FXCollections.observableArrayList();
    private final CompanyDAO dao = new CompanyDAO();
    private Company selected;

    @FXML
    public void initialize() {
        setupTable();
        loadCompanies();

        companyTable.getSelectionModel().selectedItemProperty().addListener(
            (obs, old, c) -> { if (c != null) populate(c); }
        );
        searchField.textProperty().addListener((obs, o, val) -> filter(val));
    }

    private void setupTable() {
        colId.setCellValueFactory(c ->
            new SimpleStringProperty(String.valueOf(c.getValue().getId())));
        colName.setCellValueFactory(c ->
            new SimpleStringProperty(c.getValue().getName()));
        colDesc.setCellValueFactory(c ->
            new SimpleStringProperty(
                c.getValue().getDescription() != null ? c.getValue().getDescription() : ""));
        colCount.setCellValueFactory(c -> {
            // show product count (fetched lazily per row)
            try {
                int cnt = dao.countMedicines(c.getValue().getName());
                return new SimpleStringProperty(String.valueOf(cnt));
            } catch (Exception e) {
                return new SimpleStringProperty("—");
            }
        });
        companyTable.setItems(companies);
    }

    private void loadCompanies() {
        new Thread(() -> {
            try {
                List<Company> list = dao.findAll();
                Platform.runLater(() -> {
                    companies.setAll(list);
                    statusLabel.setText(list.size() + " companies registered");
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Load Error", e.getMessage()));
            }
        }, "load-companies").start();
    }

    private void populate(Company c) {
        selected = c;
        nameField.setText(c.getName());
        descField.setText(c.getDescription() != null ? c.getDescription() : "");
        deleteButton.setDisable(false);
        // Show product count info strip
        new Thread(() -> {
            try {
                int cnt = dao.countMedicines(c.getName());
                Platform.runLater(() -> {
                    productCountLabel.setText(String.valueOf(cnt));
                    infoBox.setManaged(true);
                    infoBox.setVisible(true);
                });
            } catch (Exception ignored) {}
        }, "count-products").start();
    }

    @FXML
    private void handleSave() {
        String name = nameField.getText().trim();
        if (name.isEmpty()) {
            AlertUtil.warn("Required", "Company name is required.");
            nameField.requestFocus();
            return;
        }
        try {
            if (selected == null) {
                Company c = new Company();
                c.setName(name);
                c.setDescription(descField.getText().trim());
                dao.insert(c);
                statusLabel.setText("Registered: " + name);
            } else {
                selected.setName(name);
                selected.setDescription(descField.getText().trim());
                dao.update(selected);
                statusLabel.setText("Updated: " + name);
            }
            loadCompanies();
            handleNew();
        } catch (Exception e) {
            AlertUtil.error("Save Error", e.getMessage());
            log.error("Save company failed", e);
        }
    }

    @FXML
    private void handleNew() {
        selected = null;
        nameField.clear();
        descField.clear();
        infoBox.setManaged(false);
        infoBox.setVisible(false);
        deleteButton.setDisable(true);
        nameField.requestFocus();
    }

    @FXML
    private void handleDelete() {
        if (selected == null) return;
        if (!AlertUtil.confirm("Delete Company",
                "Delete \"" + selected.getName() + "\"?\n" +
                "This does NOT remove medicines that reference this company.")) return;
        try {
            dao.delete(selected.getId());
            statusLabel.setText("Deleted: " + selected.getName());
            loadCompanies();
            handleNew();
        } catch (Exception e) {
            AlertUtil.error("Delete Error", e.getMessage());
        }
    }

    @FXML
    private void handleRefresh() { loadCompanies(); }

    private void filter(String text) {
        if (text == null || text.isBlank()) {
            companyTable.setItems(companies);
            return;
        }
        String lower = text.toLowerCase();
        companyTable.setItems(companies.filtered(c ->
            (c.getName() != null && c.getName().toLowerCase().contains(lower)) ||
            (c.getDescription() != null && c.getDescription().toLowerCase().contains(lower))
        ));
    }
}
