package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.dao.HospitalCustomerDAO;
import com.medstore.model.HospitalCustomer;
import com.medstore.util.AlertUtil;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;

public class HospitalCustomersController {

    private static final Logger log = LoggerFactory.getLogger(HospitalCustomersController.class);

    @FXML private TextField searchField;
    @FXML private TableView<HospitalCustomer> table;
    @FXML private TableColumn<HospitalCustomer, String> colName;
    @FXML private TableColumn<HospitalCustomer, String> colContact;
    @FXML private TableColumn<HospitalCustomer, String> colCity;
    @FXML private TableColumn<HospitalCustomer, String> colPhone;
    @FXML private TableColumn<HospitalCustomer, String> colBalance;
    @FXML private TableColumn<HospitalCustomer, String> colCredit;
    @FXML private TableColumn<HospitalCustomer, String> colNtn;
    @FXML private TableColumn<HospitalCustomer, Void>   colActions;

    private final HospitalCustomerDAO dao = new HospitalCustomerDAO();
    private final ObservableList<HospitalCustomer> data = FXCollections.observableArrayList();
    private List<HospitalCustomer> allData;

    @FXML
    public void initialize() {
        setupTable();
        table.setItems(data);
        showStoreNtn();
        com.medstore.util.ScreenRefresh.whenShownAgain(table, this::showStoreNtn);
        loadAsync();
    }

    @FXML private Label storeNtnLabel;

    private void showStoreNtn() {
        String ntn = com.medstore.config.AppConfig.get("store_ntn", "").trim();
        storeNtnLabel.setText(ntn.isEmpty() ? "Our NTN: not set (Settings)" : "Our NTN: " + ntn);
    }

    @FXML
    private void handleSearch() {
        String q = searchField.getText().toLowerCase().trim();
        if (q.isEmpty()) { data.setAll(allData); return; }
        data.setAll(allData.stream().filter(c ->
            contains(c.getName(), q) || contains(c.getCity(), q) || contains(c.getPhone(), q)
        ).toList());
    }

    @FXML
    private void handleAdd() { showDialog(new HospitalCustomer()); }

    private void loadAsync() {
        new Thread(() -> {
            try {
                allData = dao.findAll();
                Platform.runLater(() -> data.setAll(allData));
            } catch (Exception e) {
                log.error("Load customers failed", e);
            }
        }, "hosp-cust-load").start();
    }

    /** Balance, with on-account credit and a warning after a bounced cheque in the last 6 months. */
    private static String balanceText(HospitalCustomer c) {
        String s = "Rs. " + fmt(c.getCurrentBalance());
        if (c.getOnAccount().signum() > 0) s += "  (on account " + fmt(c.getOnAccount()) + ")";
        if (c.getLastBounceDate() != null && !c.getLastBounceDate().isBefore(java.time.LocalDate.now().minusMonths(6)))
            s += "  · cheque bounced " + c.getLastBounceDate();
        return s;
    }

    private void setupTable() {
        colName.setCellValueFactory(d    -> new SimpleStringProperty(d.getValue().getName()));
        colContact.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().getContactPerson()));
        colCity.setCellValueFactory(d    -> new SimpleStringProperty(d.getValue().getCity()));
        colPhone.setCellValueFactory(d   -> new SimpleStringProperty(d.getValue().getPhone()));
        colBalance.setCellValueFactory(d -> new SimpleStringProperty(balanceText(d.getValue())));
        colCredit.setCellValueFactory(d  -> new SimpleStringProperty(
            d.getValue().getCreditDays() + " days"));
        colNtn.setCellValueFactory(d     -> new SimpleStringProperty(d.getValue().getNtn()));

        colBalance.setCellFactory(col -> new TableCell<>() {
            @Override protected void updateItem(String v, boolean empty) {
                super.updateItem(v, empty);
                setText(empty ? null : v);
                if (!empty && getTableRow() != null && getTableRow().getItem() != null) {
                    BigDecimal bal = ((HospitalCustomer) getTableRow().getItem()).getCurrentBalance();
                    boolean due = bal != null && bal.compareTo(BigDecimal.ZERO) > 0;
                    Styles.set(this, due ? Styles.of("fg-danger", "fw-bold") : Styles.of("fg-success"));
                } else { Styles.set(this); }
            }
        });

        colActions.setCellFactory(col -> new TableCell<>() {
            private final Button editBtn = btn("Edit", "-ms-primary");
            private final Button delBtn  = btn("Delete", "-ms-danger");
            private final HBox   box     = new HBox(6, editBtn, delBtn);
            {
                editBtn.setOnAction(e -> showDialog(getTableView().getItems().get(getIndex())));
                delBtn.setOnAction(e  -> deleteRow(getTableView().getItems().get(getIndex())));
            }
            @Override protected void updateItem(Void v, boolean empty) {
                super.updateItem(v, empty);
                setGraphic(empty ? null : box);
            }
        });
    }

    private void showDialog(HospitalCustomer hc) {
        boolean isNew = hc.getId() == 0;
        Dialog<ButtonType> dlg = new Dialog<>();
        dlg.setTitle(isNew ? "Add Hospital Customer" : "Edit Customer");
        dlg.getDialogPane().getButtonTypes().addAll(
            new ButtonType("Save", ButtonBar.ButtonData.OK_DONE), ButtonType.CANCEL);
        dlg.getDialogPane().setPrefWidth(480);
        dlg.getDialogPane().setPrefHeight(640);
        dlg.setResizable(true);

        TextField nameF    = field(hc.getName());
        TextField contactF = field(hc.getContactPerson());
        TextField addrF    = field(hc.getAddress());
        TextField cityF    = field(hc.getCity());
        TextField phoneF   = field(hc.getPhone());
        TextField emailF   = field(hc.getEmail());
        TextField ntnF     = field(hc.getNtn());
        TextField creditF  = field(hc.getCreditDays() > 0 ? String.valueOf(hc.getCreditDays()) : "30");
        TextField limitF   = field(hc.getCreditLimit() != null ? hc.getCreditLimit().toPlainString() : "0");
        TextField minExpF  = field(hc.getMinExpiryDays() > 0 ? String.valueOf(hc.getMinExpiryDays()) : "0");
        minExpF.setPromptText("e.g. 180 = at least 6 months left; 0 = no rule");
        ComboBox<String> typeC = new ComboBox<>(javafx.collections.FXCollections.observableArrayList("GOVERNMENT", "PRIVATE"));
        typeC.setValue(hc.getHospitalType() != null ? hc.getHospitalType() : "PRIVATE");
        typeC.setMaxWidth(Double.MAX_VALUE);
        TextField whtF     = field(hc.getWhtRate() != null ? hc.getWhtRate().stripTrailingZeros().toPlainString() : "");
        whtF.setPromptText("blank = store default (Settings)");
        TextField swhtF    = field(hc.getSalesWhtRate().signum() > 0 ? hc.getSalesWhtRate().stripTrailingZeros().toPlainString() : "0");
        // FIX: null-safe TextArea initialization
        TextArea notesA = new TextArea(hc.getNotes() != null ? hc.getNotes() : "");
        notesA.setPrefRowCount(2);
        notesA.setMaxWidth(Double.MAX_VALUE);

        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(10);
        g.setPadding(new Insets(14));
        // FIX: column constraints so fields actually fill the available width
        javafx.scene.layout.ColumnConstraints labelCol = new javafx.scene.layout.ColumnConstraints();
        labelCol.setMinWidth(110);
        labelCol.setPrefWidth(110);
        javafx.scene.layout.ColumnConstraints fieldCol = new javafx.scene.layout.ColumnConstraints();
        fieldCol.setHgrow(javafx.scene.layout.Priority.ALWAYS);
        fieldCol.setFillWidth(true);
        g.getColumnConstraints().addAll(labelCol, fieldCol);

        addRow(g, 0, "Name *",         nameF);
        addRow(g, 1, "Contact Person", contactF);
        addRow(g, 2, "Address",        addrF);
        addRow(g, 3, "City",           cityF);
        addRow(g, 4, "Phone",          phoneF);
        addRow(g, 5, "Email",          emailF);
        addRow(g, 6, "Customer NTN #", ntnF);
        addRow(g, 7, "Credit Days",    creditF);
        addRow(g, 8, "Credit Limit",   limitF);
        addRow(g, 9, "Hospital Type",  typeC);
        addRow(g, 10, "Income tax it withholds %", whtF);
        addRow(g, 11, "Sales tax it withholds %",  swhtF);
        Label taxNote = new Label("Rates change each budget: check them with your tax adviser.");
        Styles.set(taxNote, "fg-text-muted", "fs-11");
        g.add(taxNote, 1, 12);
        addRow(g, 13, "Min. shelf life (days)", minExpF);
        addRow(g, 14, "Notes",          notesA);

        javafx.scene.control.ScrollPane scroll = new javafx.scene.control.ScrollPane(g);
        scroll.setFitToWidth(true);
        Styles.set(scroll, "bg-transparent", "vp-transparent");
        dlg.getDialogPane().setContent(scroll);

        // Auto-focus name field
        Platform.runLater(nameF::requestFocus);

        dlg.showAndWait().ifPresent(bt -> {
            if (bt.getButtonData() != ButtonBar.ButtonData.OK_DONE) return;
            String name = nameF.getText().trim();
            if (name.isEmpty()) { AlertUtil.warn("Validation", "Name is required."); return; }
            hc.setName(name);
            hc.setContactPerson(contactF.getText().trim());
            hc.setAddress(addrF.getText().trim());
            hc.setCity(cityF.getText().trim());
            hc.setPhone(phoneF.getText().trim());
            hc.setEmail(emailF.getText().trim());
            hc.setNtn(ntnF.getText().trim());
            try { hc.setCreditDays(Integer.parseInt(creditF.getText().trim())); }
            catch (Exception ignored) { hc.setCreditDays(30); }
            try { hc.setCreditLimit(new BigDecimal(limitF.getText().trim())); }
            catch (Exception ignored) { hc.setCreditLimit(BigDecimal.ZERO); }
            try { hc.setMinExpiryDays(minExpF.getText().isBlank() ? 0 : Integer.parseInt(minExpF.getText().trim())); }
            catch (Exception ex) { AlertUtil.warn("Validation", "Minimum shelf life must be a whole number of days."); return; }
            hc.setNotes(notesA.getText().trim());
            hc.setHospitalType(typeC.getValue());
            try { hc.setWhtRate(whtF.getText().isBlank() ? null : new BigDecimal(whtF.getText().trim())); }
            catch (Exception ex) { AlertUtil.warn("Validation", "Income tax rate must be a number."); return; }
            try { hc.setSalesWhtRate(swhtF.getText().isBlank() ? BigDecimal.ZERO : new BigDecimal(swhtF.getText().trim())); }
            catch (Exception ex) { AlertUtil.warn("Validation", "Sales tax rate must be a number."); return; }
            hc.setActive(true);
            try {
                dao.save(hc);
                loadAsync();
            } catch (SQLException e) {
                log.error("Save customer failed", e);
                AlertUtil.error("Save Failed", e.getMessage());
            }
        });
    }

    private void deleteRow(HospitalCustomer hc) {
        if (!AlertUtil.confirm("Delete", "Remove " + hc.getName() + "?")) return;
        try { dao.delete(hc.getId()); loadAsync(); }
        catch (SQLException e) { AlertUtil.error("Error", e.getMessage()); }
    }

    private static Button btn(String text, String color) {
        Button b = new Button(text);
        b.getStyleClass().addAll("btn-row", "tone" + color.replace("-ms", ""));
        return b;
    }
    private static TextField field(String val) {
        TextField tf = new TextField(val != null ? val : ""); tf.setMaxWidth(Double.MAX_VALUE); return tf;
    }
    private static void addRow(GridPane g, int row, String label, javafx.scene.Node field) {
        g.add(new Label(label), 0, row);
        g.add(field, 1, row);
        GridPane.setHgrow(field, javafx.scene.layout.Priority.ALWAYS);
    }
    private static String fmt(BigDecimal v) { return v != null ? String.format("%,.2f", v) : "0.00"; }
    private static boolean contains(String s, String q) { return s != null && s.toLowerCase().contains(q); }
}
