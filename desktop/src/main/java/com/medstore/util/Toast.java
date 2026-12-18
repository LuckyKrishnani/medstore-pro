package com.medstore.util;

import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.stage.Popup;
import javafx.stage.Window;
import javafx.util.Duration;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * Small non-blocking message in the bottom-right corner of the window ("Bill saved").
 * Hides itself after 4 seconds; a click hides it at once. Use a dialog only for
 * questions and for errors the user must read before going on.
 */
public final class Toast {

    public enum Kind { SUCCESS, ERROR, INFO }

    private Toast() {}

    public static void success(Node anyNode, String text) { show(anyNode, text, Kind.SUCCESS); }
    public static void error(Node anyNode, String text)   { show(anyNode, text, Kind.ERROR); }
    public static void info(Node anyNode, String text)    { show(anyNode, text, Kind.INFO); }

    public static void show(Node anyNode, String text, Kind kind) {
        if (anyNode == null || anyNode.getScene() == null || anyNode.getScene().getWindow() == null) return;
        Window w = anyNode.getScene().getWindow();

        FontIcon icon = new FontIcon(switch (kind) {
            case SUCCESS -> "mdi2c-check-circle-outline";
            case ERROR   -> "mdi2a-alert-circle-outline";
            case INFO    -> "mdi2i-information-outline";
        });
        icon.getStyleClass().add("toast-icon");
        Label msg = new Label(text);
        msg.getStyleClass().add("toast-text");
        msg.setWrapText(true);
        msg.setMaxWidth(360);
        HBox box = new HBox(10, icon, msg);
        box.setAlignment(Pos.CENTER_LEFT);
        // "root" brings the colour tokens (they are defined on .root) into the popup's own scene
        box.getStyleClass().addAll("root", "toast", "toast-" + kind.name().toLowerCase());
        box.getStylesheets().addAll(anyNode.getScene().getStylesheets());
        // the popup is its own scene: copy the theme class so dark mode applies
        if (anyNode.getScene().getRoot() != null) {
            anyNode.getScene().getRoot().getStyleClass().stream()
                   .filter(c -> c.startsWith("theme-")).forEach(box.getStyleClass()::add);
        }

        Popup p = new Popup();
        p.getContent().add(box);
        p.setAutoHide(false);
        box.setOpacity(0);
        box.setOnMouseClicked(e -> p.hide());
        p.show(w);
        // place after the first layout so the size is known
        box.applyCss();
        box.layout();
        double bw = box.prefWidth(-1), bh = box.prefHeight(bw);
        p.setX(w.getX() + w.getWidth() - bw - 28);
        p.setY(w.getY() + w.getHeight() - bh - 40);

        FadeTransition in = new FadeTransition(Duration.millis(160), box);
        in.setToValue(1);
        PauseTransition hold = new PauseTransition(Duration.seconds(kind == Kind.ERROR ? 6 : 4));
        FadeTransition out = new FadeTransition(Duration.millis(300), box);
        out.setToValue(0);
        SequentialTransition seq = new SequentialTransition(in, hold, out);
        seq.setOnFinished(e -> p.hide());
        seq.play();
    }
}
