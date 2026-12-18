package com.medstore.util;

import javafx.collections.ObservableList;
import javafx.collections.ObservableMap;
import javafx.scene.Node;
import javafx.scene.control.MenuItem;

import java.util.List;

/**
 * Sets utility style classes (see "Utility classes" at the end of styles.css) instead of
 * inline styles, so every colour comes from the theme and switches with dark mode.
 * Classes set here replace the ones set by the previous call on the same node, which makes
 * it safe inside table cells that are reused for different rows.
 */
public final class Styles {

    private static final String KEY = "medstore.utilityClasses";

    private Styles() {}

    /** Replaces the utility classes previously set on {@code n} with {@code classes} (none = clear). */
    public static void set(Node n, String... classes) { apply(n.getStyleClass(), n.getProperties(), classes); }

    public static void set(MenuItem m, String... classes) { apply(m.getStyleClass(), m.getProperties(), classes); }

    /** For conditional styles: {@code Styles.set(label, ok ? of("fg-success") : of("fg-danger"))}. */
    public static String[] of(String... classes) { return classes; }

    @SuppressWarnings("unchecked")
    private static void apply(ObservableList<String> styleClass, ObservableMap<Object, Object> props, String... classes) {
        Object old = props.get(KEY);
        if (old instanceof List<?> l) styleClass.removeAll((List<String>) l);
        List<String> now = classes == null ? List.of() : List.of(classes);
        styleClass.addAll(now);
        props.put(KEY, now);
    }
}
