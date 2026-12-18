package com.medstore.util;

import com.medstore.dao.MedicineDAO;
import com.medstore.model.Medicine;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;
import javafx.util.Duration;
import org.kordamp.ikonli.javafx.FontIcon;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ctrl+K: type to jump to any screen, or to look up a medicine (stock, price, expiry).
 * Enter on a medicine opens Inventory filtered to it.
 */
public final class CommandPalette {

    private static final DateTimeFormatter EXP = DateTimeFormatter.ofPattern("MMM yyyy");
    private static Stage open;   // only one palette at a time

    private CommandPalette() {}

    public static void show(Shell shell, Window owner) {
        if (open != null) { open.requestFocus(); return; }

        TextField input = new TextField();
        input.setPromptText("Go to a screen or find a medicine…");
        input.getStyleClass().add("palette-input");

        ObservableList<Object> items = FXCollections.observableArrayList();
        ListView<Object> list = new ListView<>(items);
        list.getStyleClass().add("palette-list");
        list.setPrefHeight(360);
        list.setCellFactory(lv -> new PaletteCell());

        Label hint = new Label("↑↓ move   Enter open   Esc close");
        hint.getStyleClass().add("palette-hint");

        VBox box = new VBox(8, input, list, hint);
        box.getStyleClass().add("palette");
        box.setPrefWidth(620);

        Stage stage = new Stage(StageStyle.TRANSPARENT);
        stage.initOwner(owner);
        stage.initModality(Modality.WINDOW_MODAL);
        Scene scene = FxmlLoader.themed(box);
        scene.setFill(Color.TRANSPARENT);
        stage.setScene(scene);
        open = stage;
        stage.setOnHidden(e -> open = null);

        // results
        MedicineDAO medicineDAO = new MedicineDAO();
        AtomicInteger generation = new AtomicInteger();
        PauseTransition debounce = new PauseTransition(Duration.millis(200));
        Runnable refresh = () -> {
            String q = input.getText() == null ? "" : input.getText().trim().toLowerCase(Locale.ROOT);
            List<Shell.Destination> screens = shell.destinations().stream()
                    .filter(d -> q.isEmpty() || d.title().toLowerCase(Locale.ROOT).contains(q)
                              || d.section().toLowerCase(Locale.ROOT).contains(q))
                    .toList();
            items.setAll(screens);
            if (!items.isEmpty()) list.getSelectionModel().selectFirst();
            int gen = generation.incrementAndGet();
            if (q.length() >= 2) {
                debounce.setOnFinished(ev -> new Thread(() -> {
                    try {
                        List<Medicine> meds = medicineDAO.search(q);
                        List<Medicine> top = meds.stream()
                                .sorted((a, b) -> Boolean.compare(!inStock(a), !inStock(b)))  // stocked first
                                .limit(30).toList();
                        Platform.runLater(() -> {
                            if (gen != generation.get()) return;     // the user typed more meanwhile
                            items.addAll(top);
                            if (list.getSelectionModel().isEmpty() && !items.isEmpty())
                                list.getSelectionModel().selectFirst();
                        });
                    } catch (Exception ex) {
                        // a lookup failure must not break navigation; the screens stay listed
                    }
                }, "palette-search").start());
                debounce.playFromStart();
            }
        };
        input.textProperty().addListener((o, a, b) -> refresh.run());
        refresh.run();

        Runnable choose = () -> {
            Object sel = list.getSelectionModel().getSelectedItem();
            if (sel == null) return;
            stage.close();
            if (sel instanceof Shell.Destination d) shell.go(d);
            else if (sel instanceof Medicine m) showInInventory(shell, m);
        };
        input.setOnKeyPressed(e -> {
            var sm = list.getSelectionModel();
            if (e.getCode() == KeyCode.DOWN) { sm.selectNext(); list.scrollTo(sm.getSelectedIndex()); e.consume(); }
            else if (e.getCode() == KeyCode.UP) { sm.selectPrevious(); list.scrollTo(sm.getSelectedIndex()); e.consume(); }
            else if (e.getCode() == KeyCode.ENTER) { choose.run(); e.consume(); }
        });
        list.setOnMouseClicked(e -> { if (e.getClickCount() >= 1) choose.run(); });
        scene.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.ESCAPE) stage.close(); });
        stage.focusedProperty().addListener((o, was, now) -> { if (!now && stage.isShowing()) stage.close(); });

        // top-centre of the main window, like a search bar dropping down
        stage.setOnShown(e -> {
            stage.setX(owner.getX() + (owner.getWidth() - stage.getWidth()) / 2);
            stage.setY(owner.getY() + 70);
        });
        stage.show();
        input.requestFocus();
    }

    private static boolean inStock(Medicine m) {
        return m.getStockQuantity() != null && m.getStockQuantity().signum() > 0;
    }

    /** Opens Inventory filtered to the medicine (including the catalogue when it has no stock). */
    private static void showInInventory(Shell shell, Medicine m) {
        String title = shell.destinations().stream()
                .filter(d -> "inventory.fxml".equals(d.fxml())).map(Shell.Destination::title)
                .findFirst().orElse("Inventory");
        Parent root = shell.open("inventory.fxml", title);
        if (root == null) return;
        if (!inStock(m) && root.lookup("#showCatalogCheck") instanceof CheckBox cb && !cb.isSelected()) {
            cb.fire();
        }
        if (root.lookup("#searchField") instanceof TextField tf) tf.setText(m.getName());
    }

    private static final class PaletteCell extends ListCell<Object> {
        private final FontIcon icon = new FontIcon();
        private final Label title = new Label();
        private final Label detail = new Label();
        private final HBox row;

        PaletteCell() {
            title.getStyleClass().add("palette-title");
            detail.getStyleClass().add("palette-detail");
            icon.getStyleClass().add("palette-icon");
            Region gap = new Region();
            HBox.setHgrow(gap, Priority.ALWAYS);
            title.setMinWidth(0);
            HBox.setHgrow(title, Priority.SOMETIMES);
            detail.setMinWidth(Region.USE_PREF_SIZE);
            row = new HBox(10, icon, title, gap, detail);
            row.setAlignment(Pos.CENTER_LEFT);
        }

        @Override protected void updateItem(Object item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            if (empty || item == null) { setGraphic(null); return; }
            if (item instanceof Shell.Destination d) {
                icon.setIconLiteral(d.iconLiteral());
                title.setText(d.title());
                detail.setText(d.section().isEmpty() ? "Screen" : cap(d.section()));
            } else if (item instanceof Medicine m) {
                icon.setIconLiteral("mdi2p-pill");
                title.setText(m.getName());
                detail.setText(medicineDetail(m));
            }
            setGraphic(row);
        }

        private static String medicineDetail(Medicine m) {
            StringBuilder s = new StringBuilder();
            BigDecimal stock = m.getStockQuantity();
            s.append(stock == null || stock.signum() == 0 ? "No stock" : "Stock " + stock.stripTrailingZeros().toPlainString());
            if (m.getSalePrice() != null) s.append("  ·  Rs. ").append(m.getSalePrice().setScale(2, java.math.RoundingMode.HALF_UP));
            if (m.getExpiryDate() != null && stock != null && stock.signum() > 0) s.append("  ·  Exp ").append(m.getExpiryDate().format(EXP));
            return s.toString();
        }

        private static String cap(String s) {
            return s.isEmpty() ? s : s.charAt(0) + s.substring(1).toLowerCase(Locale.ROOT);
        }
    }
}
