package com.medstore.controller;

import com.medstore.config.AppConfig;
import com.medstore.model.Branch;
import com.medstore.model.User;
import com.medstore.model.UserRole;
import com.medstore.service.AccountService;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.util.StringConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Staff & Users. Who may create whom (the server enforces the same rules):
 * the main-branch Branch Head creates Branch Heads, Administrators, Salesmen and the
 * Order Registerer for any branch; another Branch Head creates Administrators and
 * Salesmen in their own branch; an Administrator creates Salesmen only.
 */
public class SalesmanController {

    private static final Logger log = LoggerFactory.getLogger(SalesmanController.class);

    @FXML private TableView<User>            salesmanTable;
    @FXML private TableColumn<User, String>  colUserId;
    @FXML private TableColumn<User, String>  colName;
    @FXML private TableColumn<User, String>  colRole;
    @FXML private TableColumn<User, String>  colCounter;
    @FXML private TableColumn<User, String>  colActive;

    @FXML private Label     userIdLabel;
    @FXML private HBox      newIdRow;
    @FXML private TextField newUserIdField;
    @FXML private ComboBox<UserRole> roleCombo;
    @FXML private HBox      branchRow;
    @FXML private ComboBox<Branch> branchCombo;
    @FXML private TextField fullNameField;
    @FXML private TextField counterField;
    @FXML private PasswordField passwordField;
    @FXML private PasswordField confirmPassField;
    @FXML private CheckBox  activeCheck;
    @FXML private Label     statusLabel;

    private final ObservableList<User> users = FXCollections.observableArrayList();
    private final AccountService accounts = new AccountService();   // runs on the cloud server
    private User selected;
    private String nextSmId;

    @FXML
    public void initialize() {
        colUserId.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getUserId()));
        colName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getFullName()));
        colRole.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getRole() == null ? "" : c.getValue().getRole().label()));
        colCounter.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getRole() == UserRole.SALESMAN ? "Counter " + c.getValue().getCounterNumber() : "—"));
        colActive.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().isActive() ? "Active" : "Inactive"));
        salesmanTable.setItems(users);

        salesmanTable.getSelectionModel().selectedItemProperty()
            .addListener((obs, old, u) -> { if (u != null) populate(u); });

        setupRoleAndBranch();
        loadAll();
        handleNew();
    }

    private static boolean atMain() {
        return AppConfig.getActiveBranchCode().equalsIgnoreCase(SessionManager.getMainBranchCode());
    }

    /** Only the main-branch Branch Head places people in another branch. */
    private static boolean mayPickBranch() {
        return SessionManager.role() == UserRole.BRANCH_HEAD && atMain();
    }

    private void setupRoleAndBranch() {
        roleCombo.setConverter(new StringConverter<>() {
            @Override public String toString(UserRole r) { return r == null ? "" : r.label(); }
            @Override public UserRole fromString(String s) { return null; }
        });
        roleCombo.getItems().setAll(SessionManager.role().canCreate(atMain()));
        roleCombo.valueProperty().addListener((o, ov, nv) -> onRoleChanged());

        branchCombo.getItems().setAll(SessionManager.getBranches());
        selectBranch(AppConfig.getActiveBranchCode());
        branchCombo.setDisable(!mayPickBranch());
    }

    private void selectBranch(String code) {
        if (code == null) return;
        branchCombo.getItems().stream().filter(b -> b.getCode().equalsIgnoreCase(code))
                   .findFirst().ifPresent(branchCombo::setValue);
    }

    /** Salesmen get an automatic SM-nnn id and a counter; other roles need a typed id. */
    private void onRoleChanged() {
        if (selected != null) return;
        UserRole r = roleCombo.getValue();
        boolean sm = r == UserRole.SALESMAN;
        newIdRow.setVisible(!sm);
        newIdRow.setManaged(!sm);
        userIdLabel.setText(sm ? (nextSmId == null ? "(assigned on save)" : nextSmId) : "(type below)");
        counterField.setDisable(!sm);
        if (r == UserRole.ORDER_REGISTERER) {   // the registerer always works at the main branch
            selectBranch(SessionManager.getMainBranchCode());
            branchCombo.setDisable(true);
        } else {
            branchCombo.setDisable(!mayPickBranch());
        }
    }

    private void loadAll() {
        new Thread(() -> {
            try {
                List<User> list = accounts.listUsers();   // own branch (or the branch head office is viewing)
                Platform.runLater(() -> {
                    users.setAll(list);
                    statusLabel.setText(list.size() + " users");
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Load Error", e.getMessage()));
            }
        }, "load-salesmen").start();
    }

    private void populate(User u) {
        selected = u;
        userIdLabel.setText(u.getUserId());
        newIdRow.setVisible(false);
        newIdRow.setManaged(false);
        roleCombo.setDisable(true);        // nobody changes a role or branch after creation
        if (!roleCombo.getItems().contains(u.getRole())) roleCombo.getItems().add(u.getRole());
        roleCombo.setValue(u.getRole());
        selectBranch(u.getBranchCode());
        branchCombo.setDisable(true);
        fullNameField.setText(u.getFullName());
        counterField.setText(String.valueOf(u.getCounterNumber()));
        counterField.setDisable(u.getRole() != UserRole.SALESMAN);
        passwordField.clear();
        confirmPassField.clear();
        passwordField.setPromptText("Leave blank to keep current");
        confirmPassField.setPromptText("Confirm new password");
        boolean self = u.getUserId().equalsIgnoreCase(SessionManager.getCurrentUser().getUserId());
        activeCheck.setSelected(u.isActive());
        activeCheck.setDisable(self);
    }

    @FXML
    private void handleNew() {
        selected = null;
        salesmanTable.getSelectionModel().clearSelection();
        roleCombo.getItems().setAll(SessionManager.role().canCreate(atMain()));
        new Thread(() -> {
            try {
                String id = accounts.nextSalesmanId();
                Platform.runLater(() -> { nextSmId = id; if (selected == null) onRoleChanged(); });
            } catch (Exception e) {
                log.debug("next salesman id: {}", e.getMessage());
            }
        }, "next-sm-id").start();
        roleCombo.setDisable(roleCombo.getItems().isEmpty());
        UserRole def = roleCombo.getItems().contains(UserRole.SALESMAN) ? UserRole.SALESMAN
                     : roleCombo.getItems().isEmpty() ? null : roleCombo.getItems().get(0);
        roleCombo.setValue(def);
        newUserIdField.clear();
        selectBranch(AppConfig.getActiveBranchCode());
        onRoleChanged();
        fullNameField.clear();
        counterField.setText("1");
        passwordField.clear();
        confirmPassField.clear();
        passwordField.setPromptText("Enter password (required)");
        confirmPassField.setPromptText("Confirm password");
        activeCheck.setSelected(true);
        activeCheck.setDisable(false);
        fullNameField.requestFocus();
    }

    @FXML
    private void handleSave() {
        String name = fullNameField.getText().trim();
        if (name.isEmpty()) { AlertUtil.warn("Validation", "Full name is required."); return; }

        int counter;
        try { counter = Integer.parseInt(counterField.getText().trim()); }
        catch (NumberFormatException e) { counter = 1; }

        if (selected == null) {
            UserRole role = roleCombo.getValue();
            if (role == null) { AlertUtil.warn("Validation", "Your role may not create users."); return; }
            String pass = passwordField.getText();
            String conf = confirmPassField.getText();
            if (pass.isEmpty()) { AlertUtil.warn("Validation", "Password is required for a new user."); return; }
            if (!pass.equals(conf)) { AlertUtil.warn("Validation", "Passwords do not match."); return; }
            String id = role == UserRole.SALESMAN ? null : newUserIdField.getText().trim().toUpperCase();
            if (id != null && id.isEmpty()) { AlertUtil.warn("Validation", "Type a User ID for the new " + role.label() + "."); return; }
            String branch = branchCombo.getValue() == null ? null : branchCombo.getValue().getCode();

            statusLabel.setText("Saving…");
            final int finalCounter = counter;
            new Thread(() -> {
                try {
                    User created = accounts.createUser(role.name(), id, name, pass, branch, finalCounter);
                    Platform.runLater(() -> {
                        statusLabel.setText(role.label() + " added: " + created.getUserId());
                        AlertUtil.info(role.label() + " Created",
                            role.label() + " created successfully!\n\n" +
                            "Login User ID : " + created.getUserId() + "\n" +
                            "Name          : " + created.getFullName() + "\n" +
                            "Branch        : " + created.getBranchCode() + "\n\n" +
                            "Give this User ID to them to log in.");
                        loadAll(); handleNew();
                    });
                } catch (Exception e) {
                    log.error("User create error", e);
                    Platform.runLater(() -> { statusLabel.setText(""); AlertUtil.error("Save Error", e.getMessage()); });
                }
            }, "user-create").start();
        } else {
            String pass = passwordField.getText();
            if (!pass.isEmpty() && !pass.equals(confirmPassField.getText())) {
                AlertUtil.warn("Validation", "Passwords do not match."); return;
            }

            final String editId = selected.getUserId();
            final int editCounter = counter;
            final boolean editActive = activeCheck.isSelected();
            final String newPass = pass.isEmpty() ? null : pass;

            statusLabel.setText("Saving…");
            new Thread(() -> {
                try {
                    accounts.updateUser(editId, name, editCounter, editActive);
                    if (newPass != null) {
                        accounts.resetPassword(editId, newPass);   // hashed on the server
                    }
                    Platform.runLater(() -> {
                        statusLabel.setText("Updated: " + name);
                        loadAll(); handleNew();
                    });
                } catch (Exception e) {
                    log.error("User update error", e);
                    Platform.runLater(() -> { statusLabel.setText(""); AlertUtil.error("Save Error", e.getMessage()); });
                }
            }, "user-update").start();
        }
    }

    @FXML
    private void handleRefresh() { loadAll(); }
}
