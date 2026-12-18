package com.medstore.controller;

import com.medstore.dao.AuditDAO;
import com.medstore.model.AuditEntry;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import com.medstore.util.Tables;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;

import java.time.LocalDate;
import java.util.List;

/**
 * Audit log (admin): who changed prices, stock, bills, users — and which manager approved.
 * Follows the dashboard's branch view for the head office.
 */
public class AuditLogController {

    private static final String[] ACTIONS = {
        "", "BILL_EDIT", "BILL_CANCEL", "DISCOUNT_OVER_LIMIT", "SALE_RETURN", "SUPPLIER_RETURN",
        "STOCK_ADJUST", "PRICE_CHANGE", "BATCH_EDIT", "CONTROLLED_FLAG", "INVENTORY_CLEAR",
        "TRANSFER_DISPATCH", "TRANSFER_RECEIVE", "TRANSFER_CANCEL",
        "USER_CHANGE", "PASSWORD_RESET", "PIN_SET"
    };

    @FXML private BorderPane root;
    @FXML private TableView<AuditEntry> table;
    @FXML private DatePicker fromPicker, toPicker;
    @FXML private ComboBox<String> actionCombo;
    @FXML private TextField userField;
    @FXML private Label status, subtitle;

    @FXML
    public void initialize() {
        fromPicker.setValue(LocalDate.now().minusDays(7));
        toPicker.setValue(LocalDate.now());
        actionCombo.getItems().addAll(ACTIONS);
        subtitle.setText("Every price change, stock adjustment, bill edit/cancel and approval — "
                + SessionManager.branchLabel(SessionManager.getViewBranch() != null ? SessionManager.getViewBranch()
                        : com.medstore.config.AppConfig.getActiveBranchCode()));

        Tables.col(table, "When",        130, AuditEntry::getCreatedAt);
        Tables.col(table, "Branch",       70, AuditEntry::getBranchCode);
        Tables.col(table, "User",         90, AuditEntry::getUserId);
        Tables.col(table, "Action",      150, AuditEntry::getAction);
        Tables.col(table, "Record",      110, a -> a.getEntity() + " " + Tables.text(a.getEntityRef()));
        Tables.col(table, "Before",      170, AuditEntry::getOldValue);
        Tables.col(table, "After",       170, AuditEntry::getNewValue);
        Tables.col(table, "Approved by", 100, a -> a.getApprovedBy() != null
                && !a.getApprovedBy().equals(a.getUserId()) ? a.getApprovedBy() : "");
        Tables.col(table, "Details",     260, AuditEntry::getDetails);
        load();
    }

    @FXML
    private void load() {
        LocalDate from = fromPicker.getValue(), to = toPicker.getValue();
        if (from == null || to == null || to.isBefore(from)) {
            AlertUtil.warn("Dates", "Choose a valid date range."); return;
        }
        String action = actionCombo.getValue() == null || actionCombo.getValue().isBlank() ? null : actionCombo.getValue();
        String user = userField.getText().isBlank() ? null : userField.getText().trim().toUpperCase();
        status.setText("Loading…");
        new Thread(() -> {
            try {
                List<AuditEntry> rows = new AuditDAO().search(from, to, action, user);
                Platform.runLater(() -> {
                    table.getItems().setAll(rows);
                    status.setText(rows.size() + " entries" + (rows.size() >= 2000 ? " (first 2000)" : ""));
                });
            } catch (Exception e) {
                Platform.runLater(() -> { status.setText(""); AlertUtil.error("Audit Log", e.getMessage()); });
            }
        }, "audit-load").start();
    }
}
