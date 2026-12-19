package com.medstore.util;

import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyEvent;

/**
 * Quotation-style keys for a search box with a results list: you keep typing in the box while
 * Down / Up move the highlight in the list, and Enter takes the highlighted result (the first one
 * when nothing is highlighted). With an empty list the keys go to the box's own handlers.
 */
public final class SearchKeys {

    private SearchKeys() {}

    public static void attach(TextField field, ListView<?> list, Runnable pick) {
        field.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            int n = list.getItems().size();
            if (n == 0 || field.getText() == null || field.getText().isBlank()) return;
            var sel = list.getSelectionModel();
            int i = sel.getSelectedIndex();
            switch (e.getCode()) {
                case DOWN -> { sel.select(Math.min(i + 1, n - 1)); list.scrollTo(Math.max(0, sel.getSelectedIndex() - 2)); e.consume(); }
                case UP -> {
                    if (i <= 0) sel.clearSelection(); else { sel.select(i - 1); list.scrollTo(Math.max(0, i - 3)); }
                    e.consume();
                }
                case ENTER -> { if (i < 0) sel.select(0); pick.run(); e.consume(); }
                default -> { }
            }
        });
    }
}
