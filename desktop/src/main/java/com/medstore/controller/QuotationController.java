package com.medstore.controller;

import com.medstore.dao.HospitalCustomerDAO;
import com.medstore.dao.MedicineDAO;
import com.medstore.dao.QuotationDAO;
import com.medstore.dao.SettingsDAO;
import com.medstore.model.HospitalCustomer;
import com.medstore.model.Medicine;
import com.medstore.model.Quotation;
import com.medstore.service.QuotationPrintService;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import com.medstore.util.Toast;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.control.cell.TextFieldTableCell;
import javafx.scene.input.*;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;
import javafx.util.StringConverter;
import org.kordamp.ikonli.javafx.FontIcon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * Quick quotation ("MedStore Pro — quotation and tender module", 18-Dec-2026, "Quotation format").
 *
 * Keyboard first: type a name (catalogue suggestions, Down + Enter picks one, any other name is
 * allowed), Enter, type the price, Enter adds the line and returns to the name box.
 */
public class QuotationController {

    private static final Logger log = LoggerFactory.getLogger(QuotationController.class);
    private static final int MAX_SUGGESTIONS = 8;

    @FXML private BorderPane root;
    @FXML private Label numberLabel;
    @FXML private DatePicker datePicker;
    @FXML private ComboBox<Integer> validCombo;
    @FXML private Label validTillLabel;
    @FXML private TextField toField;
    @FXML private TextField refField;
    @FXML private TextField nameField;
    @FXML private TextField pakField;
    @FXML private TextField priceField;
    @FXML private Label entryMessage;
    @FXML private TableView<Quotation.Item> table;
    @FXML private TableColumn<Quotation.Item, Number> colNo;
    @FXML private TableColumn<Quotation.Item, String> colName;
    @FXML private TableColumn<Quotation.Item, String> colPak;
    @FXML private TableColumn<Quotation.Item, BigDecimal> colPrice;
    @FXML private TableColumn<Quotation.Item, Quotation.Item> colRemove;
    @FXML private Label countLabel;

    private final QuotationDAO quotationDAO = new QuotationDAO();
    private final QuotationPrintService printService = new QuotationPrintService();
    private final ObservableList<Quotation.Item> items = FXCollections.observableArrayList();

    private volatile List<String> catalogue = List.of();
    /** Pak size of a catalogue name that has none in brackets (from its pack size). */
    private volatile Map<String, String> cataloguePak = Map.of();
    private volatile List<String> customers = List.of();
    private volatile Map<String, String> settings = Map.of();

    /** The quotation on screen: id 0 until saved. */
    private long currentId;
    private String currentNo;
    private boolean dirty;
    private Suggest nameSuggest;

    @FXML
    public void initialize() {
        datePicker.setValue(LocalDate.now());
        validCombo.setItems(FXCollections.observableArrayList(7, 15, 30));
        validCombo.setConverter(new StringConverter<>() {
            @Override public String toString(Integer d) { return d == null ? "" : d + " days"; }
            @Override public Integer fromString(String s) { return Integer.valueOf(s.replaceAll("\\D", "")); }
        });
        validCombo.setValue(Quotation.DEFAULT_VALID_DAYS);
        datePicker.valueProperty().addListener((o, a, b) -> { updateValidTill(); dirty = true; refreshNumber(); });
        validCombo.valueProperty().addListener((o, a, b) -> { updateValidTill(); dirty = true; });
        toField.textProperty().addListener((o, a, b) -> dirty = true);
        refField.textProperty().addListener((o, a, b) -> dirty = true);
        updateValidTill();

        setUpEntryLine();
        setUpTable();
        setUpKeys();
        loadLookups();
        refreshNumber();
        Platform.runLater(nameField::requestFocus);
    }

    // ── entry line ──────────────────────────────────────────────────────────

    private void setUpEntryLine() {
        priceField.setAlignment(Pos.CENTER_RIGHT);
        priceField.setTextFormatter(new TextFormatter<String>(QuotationController::priceFilter));

        nameSuggest = new Suggest(nameField, () -> catalogue, picked -> {
            String[] np = Quotation.splitPack(picked);
            String pak = np[1] != null ? np[1] : cataloguePak.get(picked);
            nameField.setText(Quotation.titleCase(np[0]));
            nameField.positionCaret(nameField.getLength());
            pakField.setText(pak == null ? "" : pak);
            priceField.requestFocus();
        });
        nameSuggest.onEscape = this::clearEntryLine;
        new Suggest(toField, () -> customers, picked -> {
            toField.setText(picked);
            refField.requestFocus();
        });

        nameField.textProperty().addListener((o, a, b) -> clearInvalid(nameField));
        priceField.textProperty().addListener((o, a, b) -> clearInvalid(priceField));

        nameField.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !e.isConsumed()) {
                e.consume();
                if (nameField.getText().isBlank()) { invalid(nameField, "Type a medicine name first."); return; }
                nameField.setText(Quotation.titleCase(nameField.getText()));
                pakField.requestFocus();
                pakField.selectAll();
            }
        });
        pakField.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) { e.consume(); priceField.requestFocus(); priceField.selectAll(); }
        });
        priceField.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER) { e.consume(); handleAdd(); }
        });
        for (TextField f : List.of(nameField, pakField, priceField)) {
            // a filter: the text box's own key handling consumes Esc before ordinary handlers run
            f.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
                if (e.getCode() == KeyCode.ESCAPE && !e.isConsumed()) { e.consume(); clearEntryLine(); }
            });
        }
    }

    /** Digits, one decimal point, two decimals; thousands separators put in as the person types. */
    static TextFormatter.Change priceFilter(TextFormatter.Change c) {
        if (!c.isContentChange()) return c;
        String proposed = c.getControlNewText();
        String raw = proposed.replace(",", "");
        if (!Quotation.acceptsPriceTyping(raw)) return null;
        String grouped = Quotation.groupTyping(raw);
        if (grouped.equals(proposed)) return c;
        // Keep the caret after the same number of digits / point.
        int caret = c.getCaretPosition();
        int kept = 0;
        for (int i = 0; i < Math.min(caret, proposed.length()); i++) if (proposed.charAt(i) != ',') kept++;
        int pos = 0, seen = 0;
        while (pos < grouped.length() && seen < kept) { if (grouped.charAt(pos) != ',') seen++; pos++; }
        c.setRange(0, c.getControlText().length());
        c.setText(grouped);
        c.selectRange(pos, pos);
        return c;
    }

    @FXML
    private void handleAdd() {
        String name = nameField.getText() == null ? "" : Quotation.titleCase(nameField.getText());
        String pak = pakField.getText() == null || pakField.getText().isBlank() ? null : pakField.getText().trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) { invalid(nameField, "Type a medicine name — an empty line is not added."); nameField.requestFocus(); return; }
        BigDecimal price = Quotation.parsePrice(priceField.getText());
        if (price == null) { invalid(priceField, "Type a price above 0 — an empty line is not added."); priceField.requestFocus(); return; }

        int line = toQuotation().lineWith(name, pak);
        if (line > 0 && !AlertUtil.confirm("Already quoted", name + (pak == null ? "" : " (" + pak + ")") + " is already on line " + line + ". Add again?")) {
            nameField.requestFocus();
            nameField.selectAll();
            return;
        }
        items.add(new Quotation.Item(name, pak, price));
        dirty = true;
        table.scrollTo(items.size() - 1);
        clearEntryLine();
    }

    private void clearEntryLine() {
        nameSuggest.hide();
        nameField.clear();
        pakField.clear();
        priceField.clear();
        hideMessage();
        clearInvalid(nameField);
        clearInvalid(priceField);
        nameField.requestFocus();
    }

    private void invalid(TextField f, String message) {
        if (!f.getStyleClass().contains("field-invalid")) f.getStyleClass().add("field-invalid");
        entryMessage.setText(message);
        entryMessage.setVisible(true);
        entryMessage.setManaged(true);
    }

    private void clearInvalid(TextField f) {
        if (f.getStyleClass().remove("field-invalid")
                && !nameField.getStyleClass().contains("field-invalid")
                && !priceField.getStyleClass().contains("field-invalid")) hideMessage();
    }

    private void hideMessage() {
        entryMessage.setVisible(false);
        entryMessage.setManaged(false);
    }

    // ── table ───────────────────────────────────────────────────────────────

    private void setUpTable() {
        table.setItems(items);
        items.addListener((javafx.collections.ListChangeListener<Quotation.Item>) ch -> {
            countLabel.setText("Items quoted: " + items.size());
            table.refresh();   // S# follows the row position
        });

        colNo.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(items.indexOf(cd.getValue()) + 1));
        colNo.setCellFactory(c -> new TableCell<>() {
            @Override protected void updateItem(Number n, boolean empty) {
                super.updateItem(n, empty);
                setText(empty ? null : String.valueOf(getIndex() + 1));
                setAlignment(Pos.CENTER);
            }
        });

        colName.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().medicineName));
        colName.setCellFactory(TextFieldTableCell.forTableColumn());
        colName.setOnEditCommit(e -> {
            String v = e.getNewValue() == null ? "" : Quotation.titleCase(e.getNewValue());
            if (v.isEmpty()) { Toast.error(table, "A medicine name cannot be empty."); table.refresh(); return; }
            e.getRowValue().medicineName = v;
            dirty = true;
            table.refresh();
        });

        colPak.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().pakSize == null ? "" : cd.getValue().pakSize));
        colPak.setCellFactory(c -> { TextFieldTableCell<Quotation.Item, String> cell = new TextFieldTableCell<>(new javafx.util.converter.DefaultStringConverter()); cell.setAlignment(Pos.CENTER); return cell; });
        colPak.setOnEditCommit(e -> {
            String v = e.getNewValue() == null ? "" : e.getNewValue().trim().replaceAll("\\s+", " ");
            e.getRowValue().pakSize = v.isEmpty() ? null : v;
            dirty = true;
            table.refresh();
        });

        colPrice.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue().price));
        colPrice.setCellFactory(c -> {
            TextFieldTableCell<Quotation.Item, BigDecimal> cell = new TextFieldTableCell<>(new StringConverter<>() {
                @Override public String toString(BigDecimal v) { return Quotation.formatPrice(v); }
                @Override public BigDecimal fromString(String s) { return Quotation.parsePrice(s); }
            });
            cell.setAlignment(Pos.CENTER_RIGHT);
            cell.setStyle("-fx-font-weight: bold;");
            return cell;
        });
        colPrice.setOnEditCommit(e -> {
            if (e.getNewValue() == null) { Toast.error(table, "Type a price above 0."); table.refresh(); return; }
            e.getRowValue().price = e.getNewValue();
            dirty = true;
            table.refresh();
        });

        colRemove.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        colRemove.setCellFactory(c -> new TableCell<>() {
            private final Button b = new Button();
            {
                b.setGraphic(new FontIcon("mdi2c-close"));
                b.getStyleClass().add("btn-link");
                b.setTooltip(new Tooltip("Remove this line"));
                b.setOnAction(e -> {
                    Quotation.Item it = getItem();
                    if (it != null) { items.remove(it); dirty = true; }
                });
            }
            @Override protected void updateItem(Quotation.Item it, boolean empty) {
                super.updateItem(it, empty);
                setGraphic(empty ? null : b);
                setAlignment(Pos.CENTER);
            }
        });

        // Delete key removes the selected line.
        table.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DELETE && table.getEditingCell() == null) {
                Quotation.Item it = table.getSelectionModel().getSelectedItem();
                if (it != null) { items.remove(it); dirty = true; }
            }
        });
    }

    // ── keys ────────────────────────────────────────────────────────────────

    private void setUpKeys() {
        root.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.F10) { e.consume(); handleSavePrint(); }
            else if (e.isShortcutDown() && e.getCode() == KeyCode.S) { e.consume(); handleSave(); }
            else if (e.isShortcutDown() && e.getCode() == KeyCode.N) { e.consume(); handleNew(); }
        });
    }

    // ── loading ─────────────────────────────────────────────────────────────

    private void loadLookups() {
        background("quotation-lookups", () -> {
            Map<String, String> s = new SettingsDAO().getAll();
            Platform.runLater(() -> {
                settings = s == null ? Map.of() : s;
                if (currentId == 0 && items.isEmpty()) {
                    validCombo.setValue(defaultValidDays());
                    dirty = false;
                }
            });
            return null;
        });
        background("quotation-catalogue", () -> {
            TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            Map<String, String> paks = new HashMap<>();
            for (Medicine m : new MedicineDAO().findAll()) {
                if (m.getName() == null || m.getName().isBlank()) continue;
                String n = m.getName().trim();
                names.add(n);
                if (m.getPackSize() > 1) paks.putIfAbsent(n, "1x" + m.getPackSize());
            }
            cataloguePak = paks;
            catalogue = List.copyOf(names);
            return null;
        });
        background("quotation-customers", () -> {
            TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (HospitalCustomer h : new HospitalCustomerDAO().findAll())
                if (h.getName() != null && !h.getName().isBlank()) names.add(h.getName().trim());
            try { names.addAll(quotationDAO.recentCustomers()); } catch (Exception ignored) {}
            customers = List.copyOf(names);
            return null;
        });
    }

    private int defaultValidDays() {
        try {
            int d = Integer.parseInt(settings.getOrDefault(QuotationPrintService.KEY_VALID_DAYS, "15").trim());
            return d >= 1 && d <= 365 ? d : Quotation.DEFAULT_VALID_DAYS;
        } catch (NumberFormatException e) {
            return Quotation.DEFAULT_VALID_DAYS;
        }
    }

    private void refreshNumber() {
        if (currentId > 0) { numberLabel.setText(currentNo); return; }
        LocalDate d = datePicker.getValue();
        background("quotation-number", () -> {
            String next = quotationDAO.nextNumber(d);
            Platform.runLater(() -> { if (currentId == 0) numberLabel.setText(next + "  (new)"); });
            return null;
        });
    }

    private void updateValidTill() {
        Quotation q = new Quotation();
        q.quotationDate = datePicker.getValue();
        q.validDays = validCombo.getValue() == null ? Quotation.DEFAULT_VALID_DAYS : validCombo.getValue();
        validTillLabel.setText(q.quotationDate == null ? "—" : Quotation.date(q.validTill()));
    }

    // ── actions ─────────────────────────────────────────────────────────────

    private Quotation toQuotation() {
        Quotation q = new Quotation();
        q.id = currentId;
        q.quotationNo = currentNo;
        q.quotationDate = datePicker.getValue() != null ? datePicker.getValue() : LocalDate.now();
        q.validDays = validCombo.getValue() == null ? Quotation.DEFAULT_VALID_DAYS : validCombo.getValue();
        q.customerName = blankToNull(toField.getText());
        q.reference = blankToNull(refField.getText());
        q.items = new ArrayList<>(items);
        q.renumber();
        return q;
    }

    @FXML private void handleSave()      { save(false); }
    @FXML private void handleSavePrint() { save(true); }

    private void save(boolean print) {
        if (table.getEditingCell() != null) table.edit(-1, null);
        if (items.isEmpty()) {
            invalid(nameField, "Add at least one medicine before saving.");
            nameField.requestFocus();
            return;
        }
        Quotation q = toQuotation();
        background("quotation-save", () -> {
            Quotation saved = quotationDAO.save(q);
            Platform.runLater(() -> {
                show(saved, false);
                Toast.success(root, "Saved " + saved.quotationNo);
                if (print) print(saved);
            });
            return null;
        });
    }

    private void print(Quotation q) {
        try {
            printService.print(q, settings);
        } catch (Exception e) {
            AlertUtil.error("Print", e.getMessage());
        }
    }

    @FXML
    private void handleNew() {
        if (!confirmDiscard()) return;
        currentId = 0;
        currentNo = null;
        items.clear();
        toField.clear();
        refField.clear();
        datePicker.setValue(LocalDate.now());
        validCombo.setValue(defaultValidDays());
        clearEntryLine();
        dirty = false;
        refreshNumber();
    }

    @FXML
    private void handleClear() {
        if (!items.isEmpty() && !AlertUtil.confirm("Clear", "Remove all " + items.size() + " lines from the table?")) return;
        items.clear();
        dirty = currentId > 0;
        clearEntryLine();
    }

    @FXML
    private void handleWhatsApp() {
        if (items.isEmpty()) { Toast.error(root, "Add medicines first."); return; }
        ClipboardContent cc = new ClipboardContent();
        cc.putString(toQuotation().whatsAppText(storeName()));
        Clipboard.getSystemClipboard().setContent(cc);
        Toast.success(root, "Copied — paste it in WhatsApp.");
    }

    /** Puts a quotation on the screen; {@code asNew} keeps the lines but makes it a new quotation dated today. */
    private void show(Quotation q, boolean asNew) {
        currentId = asNew ? 0 : q.id;
        currentNo = asNew ? null : q.quotationNo;
        datePicker.setValue(asNew || q.quotationDate == null ? LocalDate.now() : q.quotationDate);
        validCombo.setValue(q.validDays > 0 ? q.validDays : defaultValidDays());
        if (!validCombo.getItems().contains(validCombo.getValue())) validCombo.getItems().add(validCombo.getValue());
        toField.setText(q.customerName == null ? "" : q.customerName);
        refField.setText(q.reference == null ? "" : q.reference);
        List<Quotation.Item> copy = new ArrayList<>();
        for (Quotation.Item it : q.items) copy.add(new Quotation.Item(it.medicineName, it.pakSize, it.price));
        items.setAll(copy);
        clearEntryLine();
        dirty = asNew;
        refreshNumber();
    }

    private boolean confirmDiscard() {
        if (!dirty || items.isEmpty()) return true;
        return AlertUtil.confirm("Unsaved changes", "This quotation has changes that are not saved. Leave it anyway?");
    }

    // ── saved quotations ────────────────────────────────────────────────────

    @FXML
    private void handleSaved() {
        Dialog<Void> dlg = new Dialog<>();
        dlg.setTitle("Saved quotations");
        dlg.initOwner(root.getScene().getWindow());
        dlg.setResizable(true);

        TextField search = new TextField();
        search.setPromptText("Search by number, hospital or reference…");
        TableView<Quotation> list = new TableView<>();
        list.setPrefSize(820, 440);
        list.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        list.getColumns().add(col("Number", 150, q -> q.quotationNo));
        list.getColumns().add(col("Date", 100, q -> Quotation.date(q.quotationDate)));
        list.getColumns().add(col("Valid till", 100, q -> Quotation.date(q.validTill())));
        list.getColumns().add(col("To", 220, q -> q.customerName == null ? "" : q.customerName));
        list.getColumns().add(col("Reference", 130, q -> q.reference == null ? "" : q.reference));
        list.getColumns().add(col("Items", 60, q -> String.valueOf(q.itemCount)));
        list.setPlaceholder(new Label("No saved quotations."));

        Runnable reload = () -> {
            String term = search.getText();
            background("quotation-search", () -> {
                List<Quotation> found = quotationDAO.search(term);
                Platform.runLater(() -> list.getItems().setAll(found));
                return null;
            });
        };
        search.textProperty().addListener((o, a, b) -> reload.run());

        Button open = new Button("Open");
        open.getStyleClass().add("btn-primary");
        Button again = new Button("Print again");
        Button copy = new Button("Copy as new");
        Button invoice = new Button("Make invoice");
        invoice.setTooltip(new Tooltip("Start a hospital invoice with this quotation's customer and rates"));
        Button delete = new Button("Delete");
        delete.getStyleClass().add("btn-danger");
        for (Button b : List.of(again, copy, invoice)) b.getStyleClass().add("btn-secondary");
        for (Button b : List.of(open, again, copy, invoice, delete))
            b.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());

        Consumer<Consumer<Quotation>> withFull = action -> {
            Quotation sel = list.getSelectionModel().getSelectedItem();
            if (sel == null) return;
            background("quotation-open", () -> {
                Quotation full = quotationDAO.findById(sel.id);
                Platform.runLater(() -> {
                    if (full == null) { Toast.error(list, "That quotation no longer exists."); reload.run(); }
                    else action.accept(full);
                });
                return null;
            });
        };
        open.setOnAction(e -> {
            if (!confirmDiscard()) return;
            withFull.accept(q -> { show(q, false); dlg.close(); });
        });
        list.setOnMouseClicked(e -> { if (e.getClickCount() == 2) open.fire(); });
        again.setOnAction(e -> withFull.accept(this::print));
        invoice.setOnAction(e -> withFull.accept(q -> {
            var shell = com.medstore.util.Shell.of(root);
            if (shell == null) { AlertUtil.warn("Make invoice", "Open Hospital Supply → Create Invoice from the main window."); return; }
            dlg.close();
            com.medstore.controller.HospitalBillingController.startFrom(q);
            shell.open("hospital_billing.fxml", "Hospital Supply Invoice");
        }));
        copy.setOnAction(e -> {
            if (!confirmDiscard()) return;
            withFull.accept(q -> { show(q, true); dlg.close(); Toast.info(root, "Copied as a new quotation dated today — press Save to give it a number."); });
        });
        delete.setOnAction(e -> {
            Quotation sel = list.getSelectionModel().getSelectedItem();
            if (sel == null || !AlertUtil.confirm("Delete quotation",
                    "Delete " + sel.quotationNo + "? Its number will not be used again.")) return;
            background("quotation-delete", () -> {
                quotationDAO.delete(sel.id);
                Platform.runLater(() -> {
                    if (sel.id == currentId) { currentId = 0; currentNo = null; dirty = !items.isEmpty(); refreshNumber(); }
                    Toast.success(list, "Deleted " + sel.quotationNo);
                    reload.run();
                });
                return null;
            });
        });

        HBox buttons = new HBox(8, open, again, copy, invoice, new javafx.scene.layout.Region(), delete);
        HBox.setHgrow(buttons.getChildren().get(4), Priority.ALWAYS);
        VBox box = new VBox(10, search, list, buttons);
        box.setPadding(new Insets(12));
        VBox.setVgrow(list, Priority.ALWAYS);
        dlg.getDialogPane().setContent(box);
        dlg.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dlg.setOnShown(e -> search.requestFocus());
        reload.run();
        dlg.showAndWait();
    }

    private static TableColumn<Quotation, String> col(String title, double width, java.util.function.Function<Quotation, String> f) {
        TableColumn<Quotation, String> c = new TableColumn<>(title);
        c.setPrefWidth(width);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(f.apply(cd.getValue())));
        return c;
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private void background(String name, Callable<Void> work) {
        Thread t = new Thread(() -> {
            try {
                work.call();
            } catch (Exception e) {
                log.warn("{} failed: {}", name, e.getMessage());
                String msg = e.getMessage() != null ? e.getMessage() : e.toString();
                Platform.runLater(() -> {
                    if (name.equals("quotation-catalogue") || name.equals("quotation-customers")
                            || name.equals("quotation-lookups") || name.equals("quotation-number")) {
                        if (name.equals("quotation-number")) numberLabel.setText("(new)");
                    } else {
                        AlertUtil.error("Quotation", msg);
                    }
                });
            }
        }, name);
        t.setDaemon(true);
        t.start();
    }

    private String storeName() {
        String s = settings.get("store_name");
        return s != null && !s.isBlank() ? s : com.medstore.config.AppConfig.get("store_name", "Darshan Drug Agency");
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static String nz(String s) { return s == null ? "" : s; }

    /**
     * Up to eight suggestions under a text box. Down / Up move through them (focus stays in the
     * box), Enter takes the highlighted one; with nothing highlighted Enter goes to the box's own handler.
     */
    static final class Suggest {
        private final TextField field;
        private final java.util.function.Supplier<List<String>> source;
        private final Consumer<String> onPick;
        private final ListView<String> view = new ListView<>();
        private final Popup popup = new Popup();
        private boolean picking;
        /** What Esc does besides closing the list (the name box: clear the entry line). */
        Runnable onEscape = () -> {};

        Suggest(TextField field, java.util.function.Supplier<List<String>> source, Consumer<String> onPick) {
            this.field = field;
            this.source = source;
            this.onPick = onPick;
            view.setFocusTraversable(false);
            view.setPrefHeight(8 * 26 + 4);
            view.setOnMouseClicked(e -> { if (view.getSelectionModel().getSelectedItem() != null) pick(); });
            popup.getContent().add(view);
            popup.setAutoHide(true);
            popup.setHideOnEscape(false);   // Esc is handled below

            field.textProperty().addListener((o, a, b) -> { if (!picking) update(b); });
            field.focusedProperty().addListener((o, a, f) -> { if (!f) hide(); });
            field.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
                if (!popup.isShowing()) return;
                int i = view.getSelectionModel().getSelectedIndex();
                switch (e.getCode()) {
                    case DOWN -> { view.getSelectionModel().select(Math.min(i + 1, view.getItems().size() - 1)); e.consume(); }
                    case UP   -> { if (i <= 0) view.getSelectionModel().clearSelection(); else view.getSelectionModel().select(i - 1); e.consume(); }
                    case ENTER, TAB -> { if (i >= 0) { pick(); e.consume(); } else hide(); }
                    case ESCAPE -> { hide(); e.consume(); onEscape.run(); }
                    default -> {}
                }
            });
        }

        void hide() { popup.hide(); }

        private void pick() {
            String s = view.getSelectionModel().getSelectedItem();
            hide();
            if (s == null) return;
            picking = true;
            try { onPick.accept(s); } finally { picking = false; }
        }

        private void update(String text) {
            List<String> matches = match(source.get(), text, MAX_SUGGESTIONS);
            if (matches.isEmpty() || !field.isFocused()) { hide(); return; }
            view.getItems().setAll(matches);
            view.getSelectionModel().clearSelection();
            view.setPrefWidth(Math.max(field.getWidth(), 320));
            view.setPrefHeight(Math.min(matches.size(), 8) * 26 + 4);
            if (!popup.isShowing() && field.getScene() != null) {
                Bounds b = field.localToScreen(field.getBoundsInLocal());
                if (b != null) popup.show(field, b.getMinX(), b.getMaxY());
            }
        }
    }

    /** Names that start with the typed text first, then names containing every typed word. */
    static List<String> match(List<String> names, String text, int max) {
        if (text == null) return List.of();
        String t = text.trim().toUpperCase(Locale.ROOT);
        if (t.length() < 2 || names == null) return List.of();
        String[] words = t.split("\\s+");
        List<String> starts = new ArrayList<>(), contains = new ArrayList<>();
        for (String n : names) {
            String u = n.toUpperCase(Locale.ROOT);
            if (u.equals(t)) continue;
            if (u.startsWith(t)) { if (starts.size() < max) starts.add(n); }
            else if (contains.size() < max) {
                boolean all = true;
                for (String w : words) if (!u.contains(w)) { all = false; break; }
                if (all) contains.add(n);
            }
            if (starts.size() >= max) break;
        }
        List<String> out = new ArrayList<>(starts);
        for (String n : contains) { if (out.size() >= max) break; out.add(n); }
        return out;
    }
}
