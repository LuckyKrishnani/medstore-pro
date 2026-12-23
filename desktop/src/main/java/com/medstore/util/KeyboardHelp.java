package com.medstore.util;

import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;

import java.util.ArrayList;
import java.util.List;

/**
 * Ctrl+/ on any screen: one sheet with every keyboard shortcut — the keys that work
 * everywhere, plus the ones for the screen that is open. Esc or a click outside closes it.
 */
public final class KeyboardHelp {

    private record Group(String title, String[][] keys) {}

    private static Stage open;

    private KeyboardHelp() {}

    /** @param fxml the open screen's FXML (null = dashboard), @param adminHome true when the home is the admin dashboard */
    public static void show(Window owner, String fxml, boolean adminHome) {
        if (open != null) { open.requestFocus(); return; }

        List<Group> groups = new ArrayList<>();
        groups.add(new Group("Anywhere", adminHome ? new String[][]{
                {"F1", "POS Billing"}, {"F2", "Inventory"}, {"F3", "Reports"},
                {"Ctrl+K", "Find a screen or medicine"}, {"Ctrl+/", "This list"}}
            : new String[][]{
                {"F1", "POS Billing"}, {"F2", "Inventory"},
                {"Ctrl+K", "Find a screen or medicine"}, {"Ctrl+/", "This list"}}));

        String screen = fxml == null ? "" : fxml;
        switch (screen) {
            case "billing.fxml" -> groups.add(new Group("POS Billing", new String[][]{
                    {"F4", "Choose batch (default: first expiry first)"},
                    {"F5", "Barcode scanner"}, {"F6", "Quantity field"}, {"F7", "Amount paid"},
                    {"F8", "Repeat last bill"}, {"F9", "Edit selected item"}, {"F10", "Save & print"},
                    {"Enter", "Add item (in Qty)"}, {"Delete", "Remove selected item"},
                    {"↓", "Search → results"}, {"Ctrl+1", "Pay cash"}, {"Ctrl+2", "Pay EasyPaisa"},
                    {"Ctrl+3", "Udhar (credit)"}, {"Esc", "Clear bill"}}));
            case "inventory.fxml" -> groups.add(new Group("Inventory", new String[][]{
                    {"Ctrl+S", "Save medicine"}, {"Esc", "Close the side panel"}}));
            case "hospital_billing.fxml" -> groups.add(new Group("Hospital Invoice", new String[][]{
                    {"F10", "Save invoice"}, {"Esc", "Clear"}}));
            case "purchase.fxml" -> groups.add(new Group("Purchase", new String[][]{
                    {"F6", "Scan bill"}, {"↓", "Search → results"}, {"Enter", "Pick medicine / next field; on a line: edit it"},
                    {"Esc", "Leave the line being changed as it was"}}));
            case "" -> groups.add(new Group("Dashboard", adminHome ? new String[][]{
                    {"F5", "Refresh"}, {"F6", "Cash Flow"}, {"F7", "Salesmen"}, {"F8", "Settings"}}
                : new String[][]{{"F5", "Refresh"}}));
            default -> { }
        }
        groups.add(new Group("Tables & forms", new String[][]{
                {"Tab", "Next field"}, {"Shift+Tab", "Previous field"},
                {"Space", "Press focused button / tick box"}, {"Enter", "Default button"},
                {"Esc", "Cancel a dialog"}}));

        Label title = new Label("Keyboard shortcuts");
        title.getStyleClass().addAll("text-lg", "bold");
        Region grow = new Region();
        HBox.setHgrow(grow, Priority.ALWAYS);
        Label esc = new Label("Esc to close");
        esc.getStyleClass().addAll("text-sm", "muted");
        HBox head = new HBox(title, grow, esc);
        head.setAlignment(Pos.CENTER_LEFT);

        FlowPane cols = new FlowPane(28, 18);
        cols.setPrefWrapLength(700);
        for (Group g : groups) cols.getChildren().add(column(g));

        VBox box = new VBox(14, head, cols);
        box.getStyleClass().add("keys-sheet");
        box.setPrefWidth(760);

        Stage stage = new Stage(StageStyle.TRANSPARENT);
        stage.initOwner(owner);
        stage.initModality(Modality.WINDOW_MODAL);
        Scene scene = FxmlLoader.themed(box);
        scene.setFill(Color.TRANSPARENT);
        stage.setScene(scene);
        open = stage;
        stage.setOnHidden(e -> open = null);
        scene.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE || (e.isShortcutDown() && e.getCode() == KeyCode.SLASH)) stage.close();
        });
        stage.focusedProperty().addListener((o, was, now) -> { if (!now && stage.isShowing()) stage.close(); });
        stage.setOnShown(e -> {
            stage.setX(owner.getX() + (owner.getWidth() - stage.getWidth()) / 2);
            stage.setY(owner.getY() + Math.max(60, (owner.getHeight() - stage.getHeight()) / 2));
        });
        stage.show();
    }

    private static VBox column(Group g) {
        Label t = new Label(g.title().toUpperCase());
        t.getStyleClass().addAll("keys-group");
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(6);
        for (int i = 0; i < g.keys().length; i++) {
            HBox caps = new HBox(3);
            caps.setAlignment(Pos.CENTER_LEFT);
            for (String part : g.keys()[i][0].split("\\+")) {
                Label cap = new Label(part);
                cap.getStyleClass().add("keycap");
                caps.getChildren().add(cap);
            }
            caps.setMinWidth(92);
            Label what = new Label(g.keys()[i][1]);
            what.getStyleClass().add("text-sm");
            grid.add(caps, 0, i);
            grid.add(what, 1, i);
        }
        VBox v = new VBox(8, t, grid);
        v.setMinWidth(320);
        return v;
    }
}
