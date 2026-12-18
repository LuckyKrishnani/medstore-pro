package com.medstore.controller;

import com.medstore.model.User;
import com.medstore.service.AuthService;
import com.medstore.util.AlertUtil;
import com.medstore.util.FxmlLoader;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;

public class LoginController {

    private static final Logger log = LoggerFactory.getLogger(LoginController.class);

    @FXML private TextField     userIdField;
    @FXML private PasswordField passwordField;
    @FXML private Button        loginButton;
    @FXML private Label         errorLabel;
    @FXML private Label         versionLabel;
    @FXML private javafx.scene.image.ImageView loginLogo;

    private final AuthService authService = new AuthService();

    @FXML
    public void initialize() {
        versionLabel.setText("MedStore Pro " + com.medstore.util.AppVersion.label());
        com.medstore.util.StoreLogo.apply(loginLogo);   // the store's own logo.png, if it has one
        errorLabel.setVisible(false);

        // Enter in the password field already triggers handleLogin via onAction in login.fxml
        userIdField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) passwordField.requestFocus();
        });
    }

    /** Guards against a second request while one is in flight (counts toward the server lockout). */
    private volatile boolean loggingIn;

    @FXML
    private void handleLogin() {
        if (loggingIn) return;
        String userId = userIdField.getText().trim().toUpperCase();
        String pass   = passwordField.getText();

        if (userId.isEmpty() || pass.isEmpty()) {
            showError("Please enter User ID and Password.");
            return;
        }

        loggingIn = true;
        loginButton.setDisable(true);
        errorLabel.setVisible(false);

        // Run auth off the FX thread
        new Thread(() -> {
            try {
                User user = authService.login(userId, pass);   // cloud server
                Platform.runLater(() -> {
                    loggingIn = false;
                    loginButton.setDisable(false);
                    openMainWindow(user);
                });
            } catch (com.medstore.remote.RemoteError e) {
                log.warn("Login failed for userId={}: {} ({})", userId, e.getMessage(), e.getType());
                Platform.runLater(() -> {
                    loggingIn = false;
                    loginButton.setDisable(false);
                    if (!e.isNetwork()) passwordField.clear();
                    showError(e.getMessage());
                });
            } catch (Exception e) {
                log.error("Login error", e);
                Platform.runLater(() -> {
                    loggingIn = false;
                    loginButton.setDisable(false);
                    showError("Login failed: " + e.getMessage());
                });
            }
        }, "auth-thread").start();
    }

    private void openMainWindow(User user) {
        try {
            Stage loginStage = (Stage) loginButton.getScene().getWindow();
            // One dashboard for every role; it shows only what the role may use.
            Stage dash = FxmlLoader.openWindow("admin_dashboard.fxml",
                "Darshan Medical Store — " + user.getFullName() + " (" + user.getRole().label() + ")", null);
            dash.setMaximized(true);
            com.medstore.update.UpdateHome.saveLastBranch(user.getBranchCode());
            com.medstore.util.UpdateService.showWhatsNewOnce(dash, user.getUserId());
            dash.setOnCloseRequest(e -> Platform.exit());
            loginStage.close();
        } catch (Exception e) {
            log.error("Failed to open main window", e);
            AlertUtil.error("Error", "Failed to open application: " + e.getMessage());
        }
    }

    private void showError(String msg) {
        errorLabel.setText(msg);
        errorLabel.setVisible(true);
    }
}
