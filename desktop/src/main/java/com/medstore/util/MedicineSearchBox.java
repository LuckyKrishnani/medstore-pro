package com.medstore.util;

import com.medstore.model.Medicine;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Popup;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * One search bar for medicines, the same on every screen (as on Quotation): type in the box and the
 * matches drop down right under it, names starting with the typed text first. Down / Up move the
 * highlight (focus stays in the box), Enter or Tab takes it, Esc closes the list, a click takes a line.
 * <p>
 * A box of digits only (a scanned barcode) is not highlighted, so Enter goes to the box's own
 * {@code onAction} (the barcode lookup) instead of taking a search result.
 */
public final class MedicineSearchBox {

    private static final Logger log = LoggerFactory.getLogger(MedicineSearchBox.class);
    private static final int ROW_HEIGHT = 30;
    private static final int VISIBLE_ROWS = 12;

    private final TextField field;
    private final Function<String, List<Medicine>> search;
    private final Consumer<Medicine> onPick;
    private final ListView<Medicine> view = new ListView<>();
    private final Popup popup = new Popup();
    private final javafx.scene.layout.StackPane holder = new javafx.scene.layout.StackPane();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(140));
    private final AtomicLong seq = new AtomicLong();
    private boolean quiet;
    private Function<Medicine, String> text = MedicineSearchBox::defaultText;
    private Consumer<Integer> onResults = n -> {};

    private MedicineSearchBox(TextField field, Function<String, List<Medicine>> search, Consumer<Medicine> onPick) {
        this.field = field;
        this.search = search;
        this.onPick = onPick;

        view.setFocusTraversable(false);
        view.getStyleClass().add("search-list");
        view.setFixedCellSize(ROW_HEIGHT);
        view.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(Medicine m, boolean empty) {
                super.updateItem(m, empty);
                setText(empty || m == null ? null : text.apply(m));
            }
        });
        view.setOnMouseClicked(e -> { if (view.getSelectionModel().getSelectedItem() != null) pick(); });
        holder.getChildren().add(view);
        holder.setStyle("-fx-background-color: transparent;");
        popup.getContent().add(holder);
        popup.setAutoHide(true);
        popup.setHideOnEscape(false);   // Esc handled below

        debounce.setOnFinished(e -> run(field.getText()));
        field.textProperty().addListener((o, a, b) -> {
            if (quiet) return;
            if (b == null || b.isBlank()) { seq.incrementAndGet(); hide(); onResults.accept(-1); return; }
            debounce.playFromStart();
        });
        field.focusedProperty().addListener((o, a, f) -> { if (!f) hide(); });
        field.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            KeyCode k = e.getCode();
            if (!popup.isShowing()) {
                if (k == KeyCode.DOWN && field.getText() != null && !field.getText().isBlank()) {
                    run(field.getText()); e.consume();
                }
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
     * Turns {@code field} into a medicine search bar.
     * @param search runs off the UI thread with the typed text
     * @param onPick runs on the UI thread with the medicine taken
     */
    public static MedicineSearchBox attach(TextField field, Function<String, List<Medicine>> search,
                                           Consumer<Medicine> onPick) {
        return new MedicineSearchBox(field, search, onPick);
    }

    /** How each line reads (default: name, company, stock). */
    public MedicineSearchBox text(Function<Medicine, String> f) { this.text = f; return this; }

    /** Told the number of matches after each search (-1 when the box was emptied). */
    public MedicineSearchBox onResults(Consumer<Integer> c) { this.onResults = c; return this; }

    /** Puts text in the box without searching (e.g. the picked medicine's name). */
    public void setTextQuietly(String s) {
        quiet = true;
        try { field.setText(s); field.positionCaret(s == null ? 0 : s.length()); } finally { quiet = false; }
        seq.incrementAndGet();
        debounce.stop();
        hide();
    }

    /** Empties the box without searching. */
    public void clear() { setTextQuietly(""); }

    /** Runs the search again for the current text (e.g. after stock changed). */
    public void refresh() { if (field.getText() != null && !field.getText().isBlank()) run(field.getText()); }

    /** Searches even with an empty box (e.g. a company filter was just chosen) and shows the list. */
    public void browse() {
        if (!field.isFocused()) field.requestFocus();
        String t = field.getText() == null ? "" : field.getText();
        if (t.isBlank()) runTerm(""); else run(t);
    }

    public void hide() { popup.hide(); }

    private void select(int i) {
        if (i < 0) return;
        view.getSelectionModel().select(i);
        view.scrollTo(Math.max(0, i - VISIBLE_ROWS / 2));
    }

    private void pick() {
        Medicine m = view.getSelectionModel().getSelectedItem();
        hide();
        if (m != null) onPick.accept(m);
    }

    private void run(String typed) {
        if (typed == null || typed.isBlank()) return;
        runTerm(typed.trim());
    }

    private void runTerm(String term) {
        long mine = seq.incrementAndGet();
        Thread t = new Thread(() -> {
            List<Medicine> found;
            try {
                found = search.apply(term);
            } catch (Exception ex) {
                log.warn("Medicine search failed: {}", ex.getMessage());
                return;
            }
            List<Medicine> res = found == null ? List.of() : found;
            Platform.runLater(() -> {
                if (seq.get() != mine || !term.equals(field.getText() == null ? "" : field.getText().trim())) return;
                show(res, term);
            });
        }, "medicine-search");
        t.setDaemon(true);
        t.start();
    }

    private void show(List<Medicine> found, String term) {
        onResults.accept(found.size());
        if (found.isEmpty() || !field.isFocused() || field.getScene() == null) { hide(); return; }
        view.getItems().setAll(found);
        if (term.matches("\\d+")) view.getSelectionModel().clearSelection();   // a barcode: Enter looks it up
        else select(0);
        view.scrollTo(0);
        view.setPrefWidth(Math.max(field.getWidth(), 760));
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

    /** "Panadol (20 x 10's)  ·  GSK  ·  Stock 12". */
    public static String defaultText(Medicine m) {
        StringBuilder sb = new StringBuilder(m.getName());
        if (m.getManufacturer() != null && !m.getManufacturer().isBlank()) sb.append("   ·   ").append(m.getManufacturer());
        if (m.getStockQuantity() != null) sb.append("   ·   Stock ").append(m.stockText());
        return sb.toString();
    }
}
