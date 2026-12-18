package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.dao.CounterClosingDAO;
import com.medstore.dao.ReportsDAO;
import com.medstore.util.AlertUtil;
import com.medstore.util.FxmlLoader;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.util.Map;

public class SalesmanDashboardController {

    private static final Logger log = LoggerFactory.getLogger(SalesmanDashboardController.class);

    @FXML private Label welcomeLabel;
    @FXML private Label counterLabel;
    @FXML private Label subTitleLabel;
    @FXML private Label todaySalesLabel;
    @FXML private Label todayBillsLabel;
    @FXML private Label lowStockLabel;
    @FXML private Label counterStatusLabel;

    private final ReportsDAO         reportsDAO  = new ReportsDAO();
    private final CounterClosingDAO  counterDAO  = new CounterClosingDAO();

    @FXML private Label versionLabel;
    @FXML private javafx.scene.layout.BorderPane shellRoot;
    @FXML private javafx.scene.layout.VBox sidebarNav;
    @FXML private Label pageTitle;
    @FXML private Label branchLabel;
    @FXML private javafx.scene.control.Button homeButton;

    private com.medstore.util.Shell shell;

    @FXML
    public void initialize() {
        versionLabel.setText(com.medstore.util.AppVersion.label() + "  •  Darshan Medical");
        var user = SessionManager.getCurrentUser();
        welcomeLabel.setText(user.getFullName());
        counterLabel.setText("Salesman · Counter " + user.getCounterNumber());
        branchLabel.setText(SessionManager.branchLabel(AppConfig.getActiveBranchCode()));

        shell = new com.medstore.util.Shell(shellRoot, pageTitle, "Dashboard");
        shell.registerNav(sidebarNav);
        shell.setHomeButton(homeButton);
        shell.setOnHome(this::refreshDashboard);
        subTitleLabel.setText("Counter " + user.getCounterNumber() + " — ready to serve customers");
        refreshDashboard();

        // Wire F-key shortcuts after scene is attached
        welcomeLabel.sceneProperty().addListener((obs, old, scene) -> {
            if (scene != null) {
                scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
                    if (e.getCode() == KeyCode.F1) { openBilling();   e.consume(); }
                    else if (e.getCode() == KeyCode.F2) { openInventory(); e.consume(); }
                    else if (e.getCode() == KeyCode.F5 && shell.isHome()) { refreshDashboard(); e.consume(); }
                });
            }
        });
    }

    @FXML
    public void refreshDashboard() {
        int counterNum = SessionManager.getCurrentUser().getCounterNumber();

        // Load sales summary
        new Thread(() -> {
            try {
                Map<String, BigDecimal> summary = reportsDAO.getDashboardSummary();
                String currency = AppConfig.get("currency_symbol", "Rs.");
                Platform.runLater(() -> {
                    todaySalesLabel.setText(currency + " " + fmt(summary.get("todaySales")));
                    todayBillsLabel.setText(String.valueOf(summary.get("todayBillCount").intValue()));
                    lowStockLabel.setText(String.valueOf(summary.get("lowStockCount").intValue()));
                });
            } catch (Exception e) {
                log.error("Dashboard refresh failed", e);
            }
        }, "salesman-dashboard-refresh").start();

        // Load counter status
        new Thread(() -> {
            try {
                CounterClosingDAO.CounterStatus cs = counterDAO.getStatusByCounter(counterNum);
                boolean open = cs != null && cs.isOpen();
                Platform.runLater(() -> {
                    if (counterStatusLabel != null) {
                        counterStatusLabel.setText(open ? "● OPEN" : "● CLOSED");
                        Styles.set(counterStatusLabel, open ? Styles.of("fs-16", "fw-bold", "fg-success") : Styles.of("fs-16", "fw-bold", "fg-danger"));
                    }
                });
            } catch (Exception e) {
                log.debug("Counter status check: {}", e.getMessage());
            }
        }, "salesman-counter-status").start();
    }

    @FXML private void showDashboard() { shell.showHome(); }
    @FXML private void openPalette()   { com.medstore.util.CommandPalette.show(shell, shellRoot.getScene().getWindow()); }

    @FXML
    private void openBilling() {
        openWindow("billing.fxml", "POS Billing", true);
    }

    @FXML
    private void openInventory() {
        openWindow("inventory.fxml", "Inventory", true);
    }

    @FXML
    private void openBillLookup() {
        openWindow("bill_lookup.fxml", "Bill Lookup", true);
    }

    @FXML
    private void handleLogout() {
        if (AlertUtil.confirm("Logout", "Are you sure you want to log out?")) {
            SessionManager.logout();
            // Close every open screen (billing, reports …) so nothing keeps using the old session
            for (javafx.stage.Window w : new java.util.ArrayList<>(javafx.stage.Window.getWindows())) {
                if (w instanceof Stage s) s.close();
            }
            com.medstore.MainApp.showLogin(new Stage());
        }
    }

    /** Opens a screen inside the main window. */
    private void openWindow(String fxml, String title, boolean maximized) {
        shell.open(fxml, title);
    }

    private String fmt(BigDecimal v) {
        return v == null ? "0.00" : String.format("%,.2f", v);
    }
}
