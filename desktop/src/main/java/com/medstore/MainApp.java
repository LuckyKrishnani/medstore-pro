package com.medstore;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.local.LocalServer;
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

        String mode = AppConfig.getMode();
        if (mode.isEmpty()) {
            showChoiceScreen(primaryStage);
        } else if (mode.equals("local")) {
            if (LocalServer.isSetUp()) startLocal(primaryStage);
            else showLocalSetup(primaryStage, null);
        } else {
            Remote.setBaseUrl(AppConfig.getApiUrl());
            checkServerThen(primaryStage);
        }
    }

    // ── First start: this PC only, or a server ────────────────────────────────

    private void showChoiceScreen(Stage stage) {
        Label title = new Label("Welcome to MedStore Pro");
        Styles.set(title, "fs-20", "fw-bold", "fg-primary");
        Label subtitle = new Label("How will this PC use MedStore?");
        Styles.set(subtitle, "fs-14", "fg-text-muted");

        boolean localOk = LocalServer.isAvailable();
        Button local = choiceButton("mdi2m-monitor",
                "This PC only (no internet needed)",
                localOk ? "MedStore and its database run on this PC. Free, no domain or cloud server.\n"
                        + "Other PCs in the same shop can connect to this PC."
                        : "Not available in this copy. Install MedStore with the setup program to use it.");
        local.setDisable(!localOk);
        local.setOnAction(e -> {
            if (LocalServer.hasDatabase()) {              // chosen before: just start it again
                AppConfig.setMode("local");
                try { AppConfig.save(); } catch (Exception ex) { log.warn("Config save failed: {}", ex.getMessage()); }
                startLocal(stage);
            } else {
                showLocalSetup(stage, null);
            }
        });

        Button cloud = choiceButton("mdi2c-cloud-outline",
                "Connect to a MedStore server",
                "Use a server on the internet (your domain or address) or the main PC of your shop.\n"
                        + "Choose this for branches in different places.");
        cloud.setOnAction(e -> showConnectScreen(stage, null));

        Button exitBtn = new Button("Exit");
        Styles.set(exitBtn, "bg-transparent", "fg-text-muted", "cursor-hand");
        exitBtn.setOnAction(e -> Platform.exit());

        VBox root = new VBox(16, logo(72), title, subtitle, local, cloud, exitBtn);
        root.setAlignment(Pos.CENTER);
        root.setPadding(new Insets(30, 40, 24, 40));
        Styles.set(root, "bg-bg");
        setScene(stage, new Scene(root, 560, 520), "MedStore Pro — Get started");
    }

    private static Button choiceButton(String icon, String heading, String text) {
        org.kordamp.ikonli.javafx.FontIcon i = new org.kordamp.ikonli.javafx.FontIcon(icon);
        i.setIconSize(30);
        i.setIconColor(javafx.scene.paint.Color.web("#2A7FFF"));
        Label h = new Label(heading);
        Styles.set(h, "fs-14", "fw-bold");
        Label t = new Label(text);
        Styles.set(t, "fs-12", "fg-text-muted");
        t.setWrapText(true);
        t.setMaxWidth(380);
        t.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        VBox words = new VBox(4, h, t);
        javafx.scene.layout.HBox box = new javafx.scene.layout.HBox(14, i, words);
        box.setAlignment(Pos.CENTER_LEFT);
        Button b = new Button();
        b.setGraphic(box);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setPrefWidth(470);
        b.setAlignment(Pos.CENTER_LEFT);
        Styles.set(b, "pad-14-16-14-16", "cursor-hand");
        return b;
    }

    private static javafx.scene.Node logo(double size) {
        javafx.scene.image.ImageView v = new javafx.scene.image.ImageView();
        v.setFitWidth(size);
        v.setFitHeight(size);
        v.setPreserveRatio(true);
        com.medstore.util.StoreLogo.apply(v);
        return v;
    }

    private void showLocalSetup(Stage stage, String errorMessage) {
        Label title = new Label("MedStore on this PC");
        Styles.set(title, "fs-20", "fw-bold", "fg-primary");
        Label intro = new Label("Choose the password for ADMIN, the first user. You sign in with it and then add your staff.");
        Styles.set(intro, "fs-12", "fg-text-muted");
        intro.setWrapText(true);
        intro.setMaxWidth(380);

        TextField branch = new TextField("Head Office");
        branch.setPromptText("Shop / branch name");
        javafx.scene.control.PasswordField pw = new javafx.scene.control.PasswordField();
        pw.setPromptText("ADMIN password (8 or more characters)");
        javafx.scene.control.PasswordField pw2 = new javafx.scene.control.PasswordField();
        pw2.setPromptText("Type the password again");
        javafx.scene.control.CheckBox share = new javafx.scene.control.CheckBox(
                "Let other PCs in this shop connect to this PC");
        for (javafx.scene.control.Control c : new javafx.scene.control.Control[]{branch, pw, pw2}) {
            c.setMaxWidth(340);
            Styles.set(c, "fs-14", "pad-8-12-8-12", "bgr-6");
        }
        boolean existing = LocalServer.isSetUp();
        if (existing) {          // settings exist (e.g. after "Change setup"): the database keeps its own ADMIN
            share.setSelected(LocalServer.sharesWithOtherPcs());
        }

        Label status = new Label(errorMessage == null ? "" : errorMessage);
        Styles.set(status, "fs-12", "fg-danger");
        status.setWrapText(true);
        status.setMaxWidth(380);

        Button start = new Button("  Start  →");
        start.setDefaultButton(true);
        start.getStyleClass().add("btn-primary");
        Styles.set(start, "fs-14", "pad-10-30-10-30");
        start.setOnAction(e -> {
            if (pw.getText().length() < 8) { status.setText("The password needs 8 or more characters."); return; }
            if (!pw.getText().equals(pw2.getText())) { status.setText("The two passwords are different."); return; }
            try {
                LocalServer.setup(pw.getText(), branch.getText(), share.isSelected());
                AppConfig.setMode("local");
                AppConfig.save();
            } catch (Exception ex) {
                status.setText(ex.getMessage());
                return;
            }
            startLocal(stage);
        });

        // Moving the shop from another PC: start from that PC's backup instead of an empty database
        Button restore = new Button("Moving from another PC? Restore a backup instead…");
        Styles.set(restore, "bg-transparent", "fg-primary", "cursor-hand", "fs-12");
        restore.setOnAction(e -> {
            javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
            fc.setTitle("Choose a MedStore backup");
            fc.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("MedStore backup (*.zip)", "*.zip"));
            java.io.File f = fc.showOpenDialog(stage);
            if (f == null) return;
            java.util.Properties info;
            try { info = com.medstore.local.LocalBackup.describe(f.toPath()); }
            catch (Exception ex) { status.setText(ex.getMessage()); return; }
            if (!com.medstore.util.AlertUtil.confirm("Restore a backup",
                    "Backup of \"" + info.getProperty("branch.name", "?") + "\", made "
                    + info.getProperty("created", "?").replace('T', ' ') + ".\n\nStart MedStore on this PC with this data? "
                    + "You will log in with the user IDs and passwords of that backup.")) return;
            showBusy(stage, "Restoring the backup …");
            new Thread(() -> {
                try {
                    com.medstore.local.LocalBackup.restore(f.toPath());
                    LocalServer.setShare(share.isSelected());
                    AppConfig.setMode("local");
                    AppConfig.save();
                    Platform.runLater(() -> startLocal(stage));
                } catch (Exception ex) {
                    log.error("Restore failed", ex);
                    Platform.runLater(() -> showLocalSetup(stage, "Restore failed: " + ex.getMessage()));
                }
            }, "local-restore").start();
        });

        Button back = new Button("← Back");
        Styles.set(back, "bg-transparent", "fg-text-muted", "cursor-hand");
        back.setOnAction(e -> showChoiceScreen(stage));

        VBox root = new VBox(8, title, intro, fieldLabel("Shop or branch name"), branch,
                fieldLabel("ADMIN password"), pw, pw2, share, start, status, restore, back);
        VBox.setMargin(share, new Insets(6, 0, 4, 0));
        root.setAlignment(Pos.CENTER);
        root.setPadding(new Insets(30, 50, 24, 50));
        Styles.set(root, "bg-bg");
        setScene(stage, new Scene(root, 480, 560), "MedStore Pro — This PC only");
    }

    private static Label fieldLabel(String text) {
        Label l = new Label(text);
        Styles.set(l, "fs-12", "fg-text-muted");
        l.setMaxWidth(340);
        return l;
    }

    /** Starts the database and server on this PC, then shows the login screen. */
    private void startLocal(Stage stage) {
        showBusy(stage, "Starting MedStore on this PC …");
        Label status = (Label) stage.getScene().getRoot().lookup("#busyStatus");
        new Thread(() -> {
            try {
                LocalServer.start(msg -> Platform.runLater(() -> { if (status != null) status.setText(msg); }));
                Platform.runLater(() -> showLogin(stage));
            } catch (Exception ex) {
                log.error("Local server failed to start", ex);
                Platform.runLater(() -> showLocalError(stage, ex.getMessage()));
            }
        }, "local-server-start").start();
    }

    private void showLocalError(Stage stage, String message) {
        Label title = new Label("MedStore could not start on this PC");
        Styles.set(title, "fs-16", "fw-bold", "fg-danger");
        Label text = new Label(message == null ? "Unknown error" : message);
        Styles.set(text, "fs-12");
        text.setWrapText(true);
        text.setMaxWidth(400);
        Button retry = new Button("Try again");
        retry.getStyleClass().add("btn-primary");
        retry.setOnAction(e -> startLocal(stage));
        Button other = new Button("Connect to a server instead");
        other.setOnAction(e -> showConnectScreen(stage, null));
        Button exit = new Button("Exit");
        exit.setOnAction(e -> Platform.exit());
        javafx.scene.layout.HBox buttons = new javafx.scene.layout.HBox(10, retry, other, exit);
        buttons.setAlignment(Pos.CENTER);
        VBox root = new VBox(16, title, text, buttons);
        root.setAlignment(Pos.CENTER);
        root.setPadding(new Insets(30));
        Styles.set(root, "bg-bg");
        setScene(stage, new Scene(root, 500, 300), "MedStore Pro");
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
                        AppConfig.setMode("cloud");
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

        Button backBtn = new Button("← Back");
        Styles.set(backBtn, "bg-transparent", "fg-text-muted", "cursor-hand");
        backBtn.setOnAction(e -> showChoiceScreen(stage));

        VBox root = new VBox(14, icon, title, subtitle, urlField, connectBtn, statusLabel, new javafx.scene.layout.HBox(10, backBtn, exitBtn));
        ((javafx.scene.layout.HBox) root.getChildren().get(root.getChildren().size() - 1)).setAlignment(Pos.CENTER);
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
        status.setId("busyStatus");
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
        if (AppConfig.isLocalMode()) LocalServer.stop();
    }

    public static void main(String[] args) {
        com.medstore.util.Theme.applyScaleProperty();
        launch(args);
    }
}
