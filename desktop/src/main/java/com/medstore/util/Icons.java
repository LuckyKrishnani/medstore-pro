package com.medstore.util;

import javafx.scene.control.Labeled;
import org.kordamp.ikonli.javafx.FontIcon;

/** Drawn (Ikonli) icons for messages, instead of emoji that some PCs show as empty boxes. */
public final class Icons {

    private Icons() {}

    /** Sets a warning message with an alert icon; blank text clears both. */
    public static void warn(Labeled l, String text) {
        l.setText(text == null ? "" : text);
        l.setGraphic(text == null || text.isBlank() ? null : new FontIcon("mdi2a-alert-outline"));
    }

    /** Same with an error (x in a circle) icon. */
    public static void error(Labeled l, String text) {
        l.setText(text == null ? "" : text);
        l.setGraphic(text == null || text.isBlank() ? null : new FontIcon("mdi2c-close-circle-outline"));
    }
}
