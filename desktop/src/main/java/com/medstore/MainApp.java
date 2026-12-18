package com.medstore;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.remote.Remote;
import com.medstore.util.FxmlLoader;
import com.medstore.util.HotReloadService;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.application.Application;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.Window;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;

/**
 * Darshan Medical Store — desktop client entry point (cloud edition).
 *
 * The desktop app holds no database. Every PC, at every branch, talks over the
 * internet (Wi-Fi / LAN / mobile hotspot) to one MedStore cloud API server.
 *
 * Start-up:
 *   1. Load app.properties and read "api.url".
 *   2. If it is blank or the server is unreachable → "Connect to Cloud Server" screen.
 *   3. Otherwise → Login screen. The login decides the user's branch.
 *   4. If the server rejects the session later (expired / deactivated user),
 *      all windows close and the Login screen re-opens.
 */
public class MainApp extends Application {

    private static final Logger log = LoggerFactory.getLogger(MainApp.class);

    private static String css;

    @Override
    public void start(Stage primaryStage) {
        com.medstore.util.Theme.applyBase();
        HotReloadService.init();
        css = HotReloadService.getCssUrl();
        if (css != null && css.isEmpty()) css = null;

        Remote.setOnSessionExpired(() -> Platform.runLater(MainApp::returnToLogin));
        Remote.setApprovalPrompter(com.medstore.util.ApprovalDialog::ask);
        Remote.setOnUpdateRequired(com.medstore.util.UpdateService::handleUpdateRequired);
        com.medstore.util.WindowFit.installGlobal();

        String url = AppConfig.getApiUrl();
        if (url.isEmpty()) {
            showConnectScreen(primaryStage, null);
            return;
        }
        Remote.setBaseUrl(url);
        checkServerThen(primaryStage);
    }

    /** Pings the server off the FX thread, then shows login or the connect screen. */
    private void checkServerThen(Stage stage) {
        showBusy(stage, "Connecting to " + Remote.getBaseUrl() + " …");
        new Thread(() -> {
            boolean ok = Remote.ping();
            Platform.runLater(() -> {
                if (ok) showLogin(stage);
                else showConnectScreen(stage,
                        "Cannot reach the cloud server at\n" + Remote.getBaseUrl() + "\n\n" +
                        "• Check this PC's internet / Wi-Fi connection\n" +
                        "• Make sure the server address is correct\n" +
                        "• The server itself may be down — contact your administrator");
            });
        }, "server-ping").start();
    }

    // ── Connect-to-cloud screen ───────────────────────────────────────────────

    private void showConnectScreen(Stage stage, String errorMessage) {
        org.kordamp.ikonli.javafx.FontIcon icon = new org.kordamp.ikonli.javafx.FontIcon("mdi2c-cloud-outline");
        icon.setIconSize(52);
        icon.setIconColor(javafx.scene.paint.Color.web("#2A7FFF"));   // splash runs before the theme loads

        Label title = new Label("Darshan Medical Store");
        Styles.set(title, "fs-20", "fw-bold", "fg-primary");

        Label subtitle = new Label("Enter your MedStore cloud server address:");
        Styles.set(subtitle, "fs-14", "fg-text-muted");

        TextField urlField = new TextField(AppConfig.getApiUrl());
        urlField.setPromptText("https://medstore.example.com");
        urlField.setMaxWidth(340);
        Styles.set(urlField, "fs-14", "pad-8-12-8-12", "bgr-6");

        Label statusLabel = new Label(errorMessage != null ? errorMessage : "");
        Styles.set(statusLabel, "fs-12", errorMessage != null ? "fg-danger" : "fg-text-muted");
        statusLabel.setWrapText(true);
        statusLabel.setMaxWidth(360);

        Button connectBtn = new Button("  Connect  →");
        connectBtn.setDefaultButton(true);
        connectBtn.getStyleClass().add("btn-primary"); Styles.set(connectBtn, "fs-14", "pad-10-30-10-30");

        Runnable doConnect = () -> {
            String url = urlField.getText().trim();
            if (url.isEmpty()) {
                statusLabel.setText("Please enter the server address.");
                Styles.set(statusLabel, "fs-12", "fg-danger");
                return;
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
            final String finalUrl = url;
            connectBtn.setDisable(true);
            statusLabel.setText("Connecting to " + finalUrl + " …");
            Styles.set(statusLabel, "fs-12", "fg-primary");

            new Thread(() -> {
                Remote.setBaseUrl(finalUrl);
                boolean ok = Remote.ping();
                Platform.runLater(() -> {
                    if (ok) {
                        AppConfig.setApiUrl(finalUrl);
                        try { AppConfig.save(); } catch (Exception ex) {
                            log.warn("Config save failed: {}", ex.getMessage());
                        }
                        showLogin(stage);
                    } else {
                        connectBtn.setDisable(false);
                        com.medstore.util.Icons.error(statusLabel, "No MedStore server answered at " + finalUrl +
                                "\nCheck the address and this PC's internet connection.");
                        Styles.set(statusLabel, "fs-12", "fg-danger");
                    }
                });
            }, "cloud-connect").start();
        };

        connectBtn.setOnAction(e -> doConnect.run());
        urlField.setOnAction(e -> doConnect.run());

        Button exitBtn = new Button("Exit");
        Styles.set(exitBtn, "bg-transparent", "fg-text-muted", "cursor-hand");
        exitBtn.setOnAction(e -> Platform.exit());

        VBox root = new VBox(14, icon, title, subtitle, urlField, connectBtn, statusLabel, exitBtn);
        root.setAlignment(Pos.CENTER);
        root.setPadding(new Insets(40, 50, 30, 50));
        Styles.set(root, "bg-bg");

        setScene(stage, new Scene(root, 460, 440), "Darshan Medical Store — Connect to Cloud Server");
    }

    private void showBusy(Stage stage, String message) {
        org.kordamp.ikonli.javafx.FontIcon icon = new org.kordamp.ikonli.javafx.FontIcon("mdi2m-medical-bag");
        icon.setIconSize(48);
        icon.setIconColor(javafx.scene.paint.Color.web("#2A7FFF"));
        Label title = new Label("Darshan Medical Store");
        Styles.set(title, "fs-20", "fw-bold", "fg-primary");
        Label status = new Label(message);
        Styles.set(status, "fs-12", "fg-text-muted");
        status.setWrapText(true);
        VBox root = new VBox(16, icon, title, status);
        root.setAlignment(Pos.CENTER);
        root.setPadding(new Insets(40));
        Styles.set(root, "bg-bg");
        setScene(stage, new Scene(root, 420, 240), "Darshan Medical Store");
    }

    // ── Login ─────────────────────────────────────────────────────────────────

    /** Shows the login screen in the given stage. */
    public static void showLogin(Stage stage) {
        try {
            Scene scene = new Scene(FxmlLoader.loadRoot("login.fxml"), 860, 580);
            setScene(stage, scene, "Darshan Medical Store — Login");
        } catch (Exception e) {
            log.error("Cannot load login screen", e);
            Alert a = new Alert(Alert.AlertType.ERROR, e.getMessage());
            a.setHeaderText("Cannot load the login screen");
            a.showAndWait();
            Platform.exit();
        }
    }

    /** Called when the server says the token is no longer valid. */
    private static void returnToLogin() {
        if (!SessionManager.isLoggedIn()) return;          // already on the login screen
        SessionManager.logout();
        for (Window w : new ArrayList<>(Window.getWindows())) {
            if (w instanceof Stage s) s.close();
        }
        Stage login = new Stage();
        showLogin(login);
        Alert a = new Alert(Alert.AlertType.INFORMATION,
                "Your session has ended (signed out by the server or expired).\nPlease log in again.");
        a.setHeaderText("Please log in again");
        a.initOwner(login);
        a.show();
    }

    private static void setScene(Stage stage, Scene scene, String title) {
        if (css != null) scene.getStylesheets().add(css);
        com.medstore.util.UiEnhancer.install(scene.getRoot());
        stage.setTitle(title);
        stage.setScene(scene);
        stage.setResizable(false);
        stage.show();
    }

    @Override
    public void stop() {
        log.info("Application shutting down…");
        Remote.logout();
    }

    public static void main(String[] args) {
        com.medstore.util.Theme.applyScaleProperty();
        launch(args);
    }
}
