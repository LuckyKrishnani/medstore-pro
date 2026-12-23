package com.medstore.util;

import javafx.geometry.Bounds;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Popup;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Type-to-find for a box with a long list of names (companies, distributors …), like the medicine
 * search bar: type and the matches drop down under the box: names starting with the text first, then
 * names with a word starting with it ("pharma" finds GETZ PHARMA), then names containing it.
 * Down / Up move the highlight (focus stays in the box), Enter or Tab takes it, Esc closes the list.
 * Typing a name that is not in the list is still allowed: the box keeps the text.
 */
public final class SuggestBox {

    private static final int ROW_HEIGHT = 28;
    private static final int VISIBLE_ROWS = 10;
    private static final int MAX_RESULTS = 200;

    private final TextField field;
    private final Supplier<List<String>> names;
    private final Consumer<String> onPick;
    private final ListView<String> view = new ListView<>();
    private final Popup popup = new Popup();
    private final javafx.scene.layout.StackPane holder = new javafx.scene.layout.StackPane();
    private boolean quiet;

    private SuggestBox(TextField field, Supplier<List<String>> names, Consumer<String> onPick) {
        this.field = field;
        this.names = names;
        this.onPick = onPick;

        view.setFocusTraversable(false);
        view.getStyleClass().add("search-list");
        view.setFixedCellSize(ROW_HEIGHT);
        view.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(String s, boolean empty) {
                super.updateItem(s, empty);
                setText(empty ? null : s);
            }
        });
        view.setOnMouseClicked(e -> { if (view.getSelectionModel().getSelectedItem() != null) pick(); });
        holder.getChildren().add(view);
        holder.setStyle("-fx-background-color: transparent;");
        popup.getContent().add(holder);
        popup.setAutoHide(true);
        popup.setHideOnEscape(false);

        field.textProperty().addListener((o, a, b) -> {
            if (quiet || !field.isFocused()) return;
            if (b == null || b.isBlank()) { hide(); return; }
            show(b);
        });
        field.focusedProperty().addListener((o, a, f) -> { if (!f) hide(); });
        field.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            KeyCode k = e.getCode();
            if (!popup.isShowing()) {
                if (k == KeyCode.DOWN) { show(field.getText() == null ? "" : field.getText()); e.consume(); }
                return;
            }
            int i = view.getSelectionModel().getSelectedIndex();
            int n = view.getItems().size();
            switch (k) {
                case DOWN -> { select(Math.min(i + 1, n - 1)); e.consume(); }
                case UP -> { if (i <= 0) view.getSelectionModel().clearSelection(); else select(i - 1); e.consume(); }
                case PAGE_DOWN -> { select(Math.min(Math.max(i, 0) + VISIBLE_ROWS, n - 1)); e.consume(); }
                case PAGE_UP -> { select(Math.max(i - VISIBLE_ROWS, 0)); e.consume(); }
                case ENTER, TAB -> { if (i >= 0) { pick(); e.consume(); } else hide(); }
                case ESCAPE -> { hide(); e.consume(); }
                default -> {}
            }
        });
    }

    /**
     * Adds type-to-find to {@code field}.
     * @param names  the full list, read each time (so a reloaded list is used)
     * @param onPick runs with the name taken (the box already shows it)
     */
    public static SuggestBox attach(TextField field, Supplier<List<String>> names, Consumer<String> onPick) {
        return new SuggestBox(field, names, onPick);
    }

    public void hide() { popup.hide(); }

    /** Names matching {@code typed}: starting with it, then a word starting with it, then containing it. */
    public static List<String> matches(List<String> all, String typed) {
        String q = typed == null ? "" : typed.trim().toLowerCase(Locale.ROOT);
        List<String> starts = new ArrayList<>(), words = new ArrayList<>(), contains = new ArrayList<>();
        for (String s : all) {
            if (s == null || s.isBlank()) continue;
            String l = s.toLowerCase(Locale.ROOT);
            if (q.isEmpty() || l.startsWith(q)) starts.add(s);
            else if (l.contains(" " + q) || l.contains("-" + q) || l.contains("(" + q) || l.contains("." + q)) words.add(s);
            else if (l.contains(q)) contains.add(s);
        }
        List<String> out = new ArrayList<>(starts);
        out.addAll(words);
        out.addAll(contains);
        return out.size() > MAX_RESULTS ? out.subList(0, MAX_RESULTS) : out;
    }

    private void select(int i) {
        if (i < 0) return;
        view.getSelectionModel().select(i);
        view.scrollTo(Math.max(0, i - VISIBLE_ROWS / 2));
    }

    private void pick() {
        String s = view.getSelectionModel().getSelectedItem();
        hide();
        if (s == null) return;
        quiet = true;
        try { field.setText(s); field.positionCaret(s.length()); } finally { quiet = false; }
        onPick.accept(s);
    }

    private void show(String typed) {
        List<String> all = names.get();
        List<String> found = matches(all == null ? List.of() : all, typed);
        if (found.isEmpty() || !field.isFocused() || field.getScene() == null) { hide(); return; }
        view.getItems().setAll(found);
        select(0);
        view.scrollTo(0);
        view.setPrefWidth(Math.max(field.getWidth(), 280));
        view.setPrefHeight(Math.min(found.size(), VISIBLE_ROWS) * ROW_HEIGHT + 4);
        // The popup is its own window: give it the screen's style sheets and theme (light / dark) colours.
        holder.getStylesheets().setAll(field.getScene().getStylesheets());
        javafx.scene.Parent root = field.getScene().getRoot();
        holder.getStyleClass().setAll("root");
        if (root != null) {
            holder.getStylesheets().addAll(root.getStylesheets());
            for (String c : root.getStyleClass()) if (c.startsWith("theme-")) holder.getStyleClass().add(c);
        }
        Bounds b = field.localToScreen(field.getBoundsInLocal());
        if (b == null) return;
        if (popup.isShowing()) { popup.setX(b.getMinX()); popup.setY(b.getMaxY()); }
        else popup.show(field, b.getMinX(), b.getMaxY());
    }
}
