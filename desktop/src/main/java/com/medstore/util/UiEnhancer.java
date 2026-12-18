package com.medstore.util;

import javafx.collections.ListChangeListener;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Labeled;
import javafx.scene.paint.Color;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * Scene-wide UI fixes, installed once per scene by {@link FxmlLoader#themed} (also covers nodes added later):
 *  - buttons and check boxes keep their natural width instead of shrinking to "L…";
 *  - icon graphics follow their control's text colour and size (below).
 *
 * Makes a {@link FontIcon} used as a button/label graphic follow that control's text colour
 * and font size (including hover/pressed states and theme changes), so icons never need their
 * own colours: they look right on white cards, blue buttons and the dark sidebar alike.
 * Installed once per scene by {@link FxmlLoader#themed}; also covers nodes added later.
 */
public final class UiEnhancer {

    private static final String KEY = "medstore.iconTint";

    private UiEnhancer() {}

    public static void install(Node root) {
        if (root != null) visit(root);
    }

    private static void visit(Node n) {
        if (n instanceof Labeled l) hook(l);
        if (n instanceof javafx.scene.control.TableView<?> t) table(t);
        if (n instanceof javafx.scene.control.ListView<?> lv && lv.getPlaceholder() == null && !lv.placeholderProperty().isBound()) lv.setPlaceholder(emptyState());
        if (n instanceof javafx.scene.control.ButtonBase b && b.getMinWidth() == javafx.scene.layout.Region.USE_COMPUTED_SIZE) {
            b.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        }
        if (n instanceof Parent p && p.getProperties().putIfAbsent(KEY, Boolean.TRUE) == null) {
            for (Node c : p.getChildrenUnmodifiable()) visit(c);
            p.getChildrenUnmodifiable().addListener((ListChangeListener<Node>) ch -> {
                while (ch.next()) for (Node added : ch.getAddedSubList()) visit(added);
            });
        }
    }


    /** Column headers whose cells are money or counts: right-aligned so digits line up. */
    private static final java.util.regex.Pattern AMOUNT = java.util.regex.Pattern.compile(
            "(?i).*\\b(amount|total|price|rate|mrp|paid|due|balance|sales|value|discount|refund|cost|cash|net|profit|"
            + "tax|outstanding|receivable|purchases|returns|credit|debit|rs\\.?|qty|quantity|stock|bills|items)\\b.*");

    /**
     * Tables: columns fill the width (last column takes the slack) instead of a horizontal
     * scroll bar; money and quantity columns are right-aligned. Columns added later count too.
     */
    private static void table(javafx.scene.control.TableView<?> t) {
        if (t.getPlaceholder() == null && !t.placeholderProperty().isBound()) t.setPlaceholder(emptyState());
        if (t.getProperties().putIfAbsent(KEY + ".table", Boolean.TRUE) != null) return;
        if (t.getColumnResizePolicy() == javafx.scene.control.TableView.UNCONSTRAINED_RESIZE_POLICY && !t.columnResizePolicyProperty().isBound())
            t.setColumnResizePolicy(javafx.scene.control.TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        t.getColumns().forEach(UiEnhancer::alignColumn);
        t.getColumns().addListener((ListChangeListener<javafx.scene.control.TableColumn<?, ?>>) ch -> {
            while (ch.next()) ch.getAddedSubList().forEach(UiEnhancer::alignColumn);
        });
    }

    private static void alignColumn(javafx.scene.control.TableColumn<?, ?> c) {
        c.getColumns().forEach(UiEnhancer::alignColumn);
        String text = c.getText();
        if (text != null && AMOUNT.matcher(text).matches() && !text.toLowerCase().contains("date") && !c.getStyleClass().contains("col-amount")
                && (c.getStyle() == null || !c.getStyle().contains("-fx-alignment")))
            c.getStyleClass().add("col-amount");
    }

    /** Default "empty" look for tables and lists that don't set their own placeholder. */
    private static Node emptyState() {
        FontIcon icon = new FontIcon("mdi2t-tray");   // a direct child, not a Labeled graphic: always draws
        icon.getStyleClass().add("empty-icon");
        javafx.scene.control.Label text = new javafx.scene.control.Label("Nothing to show yet");
        text.getStyleClass().add("empty-text");
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(6, icon, text);
        box.setAlignment(javafx.geometry.Pos.CENTER);
        box.getStyleClass().add("empty-state");
        return box;
    }
    private static void hook(Labeled l) {
        if (l.getProperties().containsKey(KEY + ".labeled")) return;
        l.getProperties().put(KEY + ".labeled", Boolean.TRUE);
        // Inline style: the base theme's stylesheet also styles icons, and CSS beats values set in code.
        // Only once the window is showing: styling an icon before its first CSS pass makes Ikonli
        // fall back to the text font (the icon then draws as an empty box).
        javafx.beans.value.ObservableValue<Boolean> showing = l.sceneProperty()
                .flatMap(javafx.scene.Scene::windowProperty)
                .flatMap(javafx.stage.Window::showingProperty)
                .orElse(false);
        Runnable apply = () -> {
            if (showing.getValue() && l.getGraphic() instanceof FontIcon icon) {
                StringBuilder css = new StringBuilder();
                // re-stating the icon code makes Ikonli re-select its icon font after a size change
                if (icon.getIconCode() != null) css.append("-fx-icon-code: ").append(icon.getIconCode().getDescription()).append(";");
                if (l.getTextFill() instanceof Color c) {
                    css.append(String.format(java.util.Locale.ROOT, "-fx-icon-color: rgba(%d,%d,%d,%.3f);",
                            Math.round(c.getRed() * 255), Math.round(c.getGreen() * 255),
                            Math.round(c.getBlue() * 255), c.getOpacity()));
                }
                if (l.getFont() != null) {
                    css.append("-fx-icon-size: ").append(Math.round(l.getFont().getSize() * 1.15)).append("px;");
                }
                if (!css.toString().equals(icon.getStyle())) icon.setStyle(css.toString());
            }
        };
        // Style only after a pulse (CSS + layout) has run with the icon in the scene: the same font
        // fallback happens whenever an icon is re-attached (a screen shown again, a button switched
        // to icon-only), so the style is also dropped while the icon is out of the scene.
        Runnable sync = () -> afterPulse(l.getScene(), apply);
        l.getProperties().put(KEY + ".showing", showing);   // keep the binding chain alive
        l.getProperties().put(KEY + ".sync", sync);
        showing.addListener((o, was, now) -> { if (now) sync.run(); });
        l.textFillProperty().addListener(o -> sync.run());
        l.fontProperty().addListener(o -> sync.run());
        l.graphicProperty().addListener(o -> { watchIcon(l.getGraphic(), sync); sync.run(); });
        watchIcon(l.getGraphic(), sync);
        sync.run();
    }

    /**
     * Re-styles every icon under {@code root}. Call after a CSS change that re-styles a whole
     * subtree (e.g. a pseudo-class on a container), which can also trigger the font fallback.
     */
    public static void refresh(Node root) {
        if (root instanceof Labeled l && l.getProperties().get(KEY + ".sync") instanceof Runnable sync
                && l.getGraphic() instanceof FontIcon icon) {
            icon.setStyle("");
            sync.run();
        }
        if (root instanceof javafx.scene.control.ScrollPane sp && sp.getContent() != null) refresh(sp.getContent());
        else if (root instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) refresh(c);
    }

    private static void watchIcon(Node graphic, Runnable sync) {
        if (!(graphic instanceof FontIcon icon) || icon.getProperties().putIfAbsent(KEY + ".watch", Boolean.TRUE) != null) return;
        icon.sceneProperty().addListener((o, was, now) -> {
            if (now == null) icon.setStyle("");
            else sync.run();
        });
    }

    /** Runs {@code r} once the next pulse (CSS pass and layout) of {@code scene} has finished. */
    private static void afterPulse(javafx.scene.Scene scene, Runnable r) {
        if (scene == null) return;
        Runnable[] once = new Runnable[1];
        once[0] = () -> {
            javafx.application.Platform.runLater(() -> scene.removePostLayoutPulseListener(once[0]));
            javafx.application.Platform.runLater(r);
        };
        scene.addPostLayoutPulseListener(once[0]);
        javafx.application.Platform.requestNextPulse();
    }
}
