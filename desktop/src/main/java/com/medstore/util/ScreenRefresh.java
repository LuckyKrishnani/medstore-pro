package com.medstore.util;

import javafx.scene.Node;
import javafx.scene.control.ComboBox;

/**
 * Billing, purchase and hospital invoice stay alive when you switch to another screen (so a
 * half-made bill is not lost). Their lookup lists (suppliers, hospitals …) must still show what was
 * added meanwhile, for example a supplier added on the Suppliers screen. These helpers reload them.
 */
public final class ScreenRefresh {

    private ScreenRefresh() {}

    /** Runs {@code reload} each time the screen holding {@code node} is shown again (not the first time). */
    public static void whenShownAgain(Node node, Runnable reload) {
        boolean[] shownBefore = {node.getScene() != null};
        node.sceneProperty().addListener((o, was, now) -> {
            if (now == null) return;
            if (shownBefore[0]) reload.run();
            shownBefore[0] = true;
        });
    }

    /** Also reloads a drop-down's list each time it is opened, so entries added on another PC appear too. */
    public static void onOpen(ComboBox<?> combo, Runnable reload) {
        combo.setOnShowing(e -> reload.run());
    }
}
