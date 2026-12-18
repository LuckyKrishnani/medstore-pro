package com.medstore.util;

import javafx.beans.property.SimpleStringProperty;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Function;

/** Small helpers for read-only text tables built in code. */
public final class Tables {

    public static final DateTimeFormatter DATE      = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    public static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    private Tables() {}

    public static <T> TableColumn<T, String> col(TableView<T> table, String title, double width,
                                                 Function<T, Object> value) {
        TableColumn<T, String> c = new TableColumn<>(title);
        c.setPrefWidth(width);
        c.setCellValueFactory(cd -> new SimpleStringProperty(text(value.apply(cd.getValue()))));
        table.getColumns().add(c);
        return c;
    }

    /** Standard page header (title + one-line description) with an optional toolbar row below it. */
    public static javafx.scene.layout.VBox header(String title, String subtitle, javafx.scene.Node controls) {
        javafx.scene.control.Label t = new javafx.scene.control.Label(title);
        t.getStyleClass().add("page-title");
        javafx.scene.control.Label s = new javafx.scene.control.Label(subtitle == null ? "" : subtitle);
        s.getStyleClass().add("page-sub");
        javafx.scene.layout.VBox bar = new javafx.scene.layout.VBox(2, t, s);
        bar.getStyleClass().add("page-header");
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(bar);
        if (controls != null) {
            controls.getStyleClass().add("page-toolbar");
            box.getChildren().add(controls);
        }
        return box;
    }

    public static String text(Object v) {
        if (v == null) return "";
        if (v instanceof LocalDateTime t) return t.format(DATE_TIME);
        if (v instanceof LocalDate d)     return d.format(DATE);
        if (v instanceof BigDecimal b)    return b.stripTrailingZeros().toPlainString();
        return v.toString();
    }
}
