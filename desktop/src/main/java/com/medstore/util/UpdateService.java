package com.medstore.util;

import com.google.gson.JsonObject;
import com.medstore.remote.Remote;
import com.medstore.update.UpdateHome;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.prefs.Preferences;

/**
 * The app's side of automatic updates. Installing is the launcher's job; the app only
 *  - shows "What's new" once per user after an update,
 *  - checks every 30 minutes and shows a yellow bar when a new version is waiting
 *    (it never restarts by itself, and never while a bill is open),
 *  - answers the server's "Please update" (HTTP 426) with a single Update now button.
 */
public final class UpdateService {

    private static final Logger log = LoggerFactory.getLogger(UpdateService.class);
    private static final Duration CHECK_EVERY = Duration.minutes(30);
    private static final AtomicBoolean REQUIRED_SHOWN = new AtomicBoolean();
    private static Timeline timer;

    private UpdateService() {}

    // ── "Please update" (426) ────────────────────────────────────────────────

    /** Install once at start-up: Remote calls it from any thread. */
    public static void handleUpdateRequired(String message) {
        if (!REQUIRED_SHOWN.compareAndSet(false, true)) return;
        Platform.runLater(() -> {
            ButtonType updateNow = new ButtonType("Update now", ButtonBar.ButtonData.OK_DONE);
            Alert a = new Alert(Alert.AlertType.WARNING, message, updateNow);
            a.setHeaderText("Please update MedStore");
            a.setTitle("Update required");
            a.showAndWait();
            restartForUpdate();
        });
    }

    /** Exits so the launcher can install the update and start the new version. */
    private static void restartForUpdate() {
        log.info("Restarting for update (launcher: {})", UpdateHome.startedByLauncher());
        if (UpdateHome.startedByLauncher()) {
            Platform.exit();
            System.exit(UpdateHome.EXIT_RESTART_FOR_UPDATE);
        } else {
            Alert a = new Alert(Alert.AlertType.INFORMATION,
                    "This copy was not started by the MedStore launcher, so it cannot update itself.\n" +
                    "Install the latest MedStore setup, or start MedStore from its desktop shortcut.");
            a.setHeaderText("Update by installing the new version");
            a.showAndWait();
            Platform.exit();
            System.exit(0);
        }
    }

    // ── What's new ───────────────────────────────────────────────────────────

    /** Shows the notes of the running version once per user (after login). */
    public static void showWhatsNewOnce(Window owner, String userId) {
        String version = AppVersion.get();
        if ("dev".equals(version) || userId == null) return;
        Preferences prefs = Preferences.userRoot().node("medstore/whatsnew");
        if (version.equals(prefs.get(userId, ""))) return;
        new Thread(() -> {
            JsonObject r = Remote.getJson("/api/app/release/" + enc(version));
            if (r == null) return;                       // offline or not a published release: try next time
            String en = str(r, "notesEn"), ur = str(r, "notesUr");
            prefs.put(userId, version);
            if (en.isBlank() && ur.isBlank()) return;
            Platform.runLater(() -> {
                TextArea text = new TextArea(en + (ur.isBlank() ? "" : "\n\n" + ur));
                text.setEditable(false);
                text.setWrapText(true);
                text.setPrefSize(520, 300);
                Alert a = new Alert(Alert.AlertType.INFORMATION);
                a.setTitle("What's new");
                a.setHeaderText("What's new in MedStore " + version);
                a.getDialogPane().setContent(text);
                if (owner != null) a.initOwner(owner);
                a.show();
            });
        }, "whats-new").start();
    }

    // ── 30-minute check and the yellow bar ──────────────────────────────────

    /** Puts a hidden update bar above the dashboard's top bar and starts the checks. */
    public static void install(BorderPane shellRoot, String branch) {
        Label text = new Label();
        text.setWrapText(true);
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        Button restart = new Button("Restart and update");
        restart.getStyleClass().add("btn-warn");
        Button later = new Button("Later");
        HBox bar = new HBox(text, gap, restart, later);
        bar.getStyleClass().add("update-bar");
        bar.setPadding(new Insets(6, 14, 6, 14));
        show(bar, false);

        Node top = shellRoot.getTop();
        shellRoot.setTop(top == null ? bar : new VBox(bar, top));

        restart.setOnAction(e -> {
            if (com.medstore.controller.BillingController.billInProgress()) {
                AlertUtil.warn("Bill open", "Save or clear the open bill first. MedStore never restarts in the middle of a bill.");
                return;
            }
            if (AlertUtil.confirm("Restart MedStore", "MedStore will close, install the update and open again. Continue?"))
                restartForUpdate();
        });
        later.setOnAction(e -> show(bar, false));
        restart.setVisible(UpdateHome.startedByLauncher());
        restart.setManaged(UpdateHome.startedByLauncher());

        if (timer != null) timer.stop();
        timer = new Timeline(new KeyFrame(Duration.minutes(1), e -> check(bar, text, branch)),
                             new KeyFrame(Duration.minutes(1).add(CHECK_EVERY), e -> {}));
        timer.setCycleCount(Timeline.INDEFINITE);
        timer.play();
    }

    private static void check(HBox bar, Label text, String branch) {
        new Thread(() -> {
            JsonObject r = Remote.getJson("/api/app/latest?branch=" + enc(branch) + "&version=" + enc(AppVersion.get()));
            if (r == null) return;
            String v = str(r, "version");
            boolean available = r.has("updateAvailable") && r.get("updateAvailable").getAsBoolean();
            boolean down = r.has("downgrade") && r.get("downgrade").getAsBoolean();
            if (v.isBlank() || !available || "dev".equals(AppVersion.get())) return;
            String msg = down
                    ? "This version (" + AppVersion.get() + ") was withdrawn. MedStore " + v + " will be put back when you next open MedStore."
                    : "MedStore " + v + " is ready. It installs when you next open MedStore — finish your work first.";
            Platform.runLater(() -> {
                if (bar.isVisible() && msg.equals(text.getText())) return;
                text.setText(msg);
                show(bar, true);
            });
        }, "update-check").start();
    }

    private static void show(Node n, boolean on) { n.setVisible(on); n.setManaged(on); }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    private static String enc(String s) { return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8); }
}
