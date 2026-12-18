package com.medstore.controller;

import com.medstore.config.AppConfig;
import com.medstore.dao.MedicineDAO;
import com.medstore.model.Branch;
import com.medstore.model.Medicine;
import com.medstore.model.StockTransfer;
import com.medstore.model.StockTransferItem;
import com.medstore.model.TransferLine;
import com.medstore.service.TransferService;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import com.medstore.util.Tables;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Branch-to-branch stock transfers. The sending branch dispatches (stock leaves at once,
 * earliest-expiry batches first); the receiving branch confirms receipt (stock arrives with
 * the same batch numbers and expiry dates). A dispatched transfer can be cancelled by the sender.
 */
public class TransfersController {

    @FXML private BorderPane root;

    private final TransferService service = new TransferService();
    private final MedicineDAO medicineDAO = new MedicineDAO();
    private final String ownBranch = AppConfig.getActiveBranchCode();
    @FXML private Label status, subtitle;
    @FXML private Tab sendTab, incomingTab, historyTab;

    // new transfer
    private final ComboBox<Branch> toCombo = new ComboBox<>();
    private final TextField searchField = new TextField();
    private final ListView<Medicine> results = new ListView<>();
    private final TextField qtyField = new TextField("1");
    private final ComboBox<String> unitBox = new ComboBox<>(javafx.collections.FXCollections.observableArrayList("Packs", "Strips"));
    private final TableView<Line> lines = new TableView<>();
    private final TextField notesField = new TextField();

    // incoming + history
    private final TableView<StockTransfer> incoming = new TableView<>();
    private final TableView<StockTransfer> history  = new TableView<>();
    private final DatePicker fromPicker = new DatePicker(LocalDate.now().minusDays(30));
    private final DatePicker toPicker   = new DatePicker(LocalDate.now());

    /** A line in the new-transfer list. */
    public record Line(Medicine medicine, BigDecimal quantity, String unit) {
        String text() { return com.medstore.model.SaleUnits.quantityText(quantity, unit); }
    }

    @FXML
    public void initialize() {
        sendTab.setContent(buildNewTab());
        incomingTab.setContent(buildIncomingTab());
        historyTab.setContent(buildHistoryTab());

        subtitle.setText("Send stock to another branch and confirm what arrives — this branch: " + SessionManager.branchLabel(ownBranch));
        loadIncoming();
        loadHistory();
    }

    // ── Send ──────────────────────────────────────────────────────────────────

    private Region buildNewTab() {
        for (Branch b : SessionManager.getBranches()) {
            if (b.isActive() && !b.getCode().equalsIgnoreCase(ownBranch)) toCombo.getItems().add(b);
        }
        toCombo.setPromptText("Send to branch");
        toCombo.setPrefWidth(260);

        searchField.setPromptText("Search medicine (name / barcode)");
        searchField.textProperty().addListener((o, a, v) -> search(v));
        results.setPrefHeight(160);
        results.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(Medicine m, boolean empty) {
                super.updateItem(m, empty);
                setText(empty || m == null ? null : m.getName() + "   |  sellable: "
                        + Tables.text(m.getSellableQuantity() != null ? m.getSellableQuantity() : m.getStockQuantity()));
            }
        });
        qtyField.setPrefWidth(70);
        Button add = new Button("Add");
        add.setOnAction(e -> addLine());
        results.setOnMouseClicked(e -> { if (e.getClickCount() == 2) addLine(); });

        Tables.col(lines, "Medicine", 320, l -> l.medicine().getName());
        Tables.col(lines, "Quantity", 120, Line::text);
        lines.setPlaceholder(new Label("Add medicines to send."));
        Button remove = new Button("Remove selected");
        remove.setOnAction(e -> lines.getItems().remove(lines.getSelectionModel().getSelectedItem()));

        notesField.setPromptText("Notes (optional)");
        Button dispatch = new Button("Dispatch");
        dispatch.getStyleClass().add("btn-primary");
        dispatch.setOnAction(e -> dispatch());

        unitBox.setValue("Packs");
        HBox pick = new HBox(8, new Label("Qty:"), qtyField, unitBox, add);
        pick.setAlignment(Pos.CENTER_LEFT);
        VBox left = new VBox(8, toCombo, searchField, results, pick);
        left.setPrefWidth(380);
        VBox right = new VBox(8, lines, new HBox(8, remove), notesField, dispatch);
        VBox.setVgrow(lines, Priority.ALWAYS);
        HBox.setHgrow(right, Priority.ALWAYS);
        HBox box = new HBox(16, left, right);
        box.setPadding(new Insets(14));
        return box;
    }

    private void search(String term) {
        if (term == null || term.trim().length() < 2) { results.getItems().clear(); return; }
        new Thread(() -> {
            try {
                List<Medicine> found = medicineDAO.search(term.trim());
                Platform.runLater(() -> {
                    if (term.equals(searchField.getText())) results.getItems().setAll(found);
                });
            } catch (Exception ignored) { }
        }, "transfer-search").start();
    }

    private void addLine() {
        Medicine m = results.getSelectionModel().getSelectedItem();
        if (m == null) { AlertUtil.warn("Medicine", "Select a medicine from the list."); return; }
        BigDecimal q;
        try { q = new BigDecimal(qtyField.getText().trim()); }
        catch (NumberFormatException e) { AlertUtil.warn("Quantity", "Enter a number."); return; }
        boolean strip = "Strips".equals(unitBox.getValue());
        if (!com.medstore.model.SaleUnits.isWholePositive(q)) { AlertUtil.warn("Quantity", "Send whole " + (strip ? "strips" : "packs") + " only."); return; }
        if (strip && m.perPack() <= 1) { AlertUtil.warn("Quantity", m.getName() + " is moved by the pack only."); return; }
        lines.getItems().add(new Line(m, q, strip ? com.medstore.model.SaleUnits.STRIP : com.medstore.model.SaleUnits.PACK));
        searchField.clear();
        qtyField.setText("1");
        searchField.requestFocus();
    }

    private void dispatch() {
        Branch to = toCombo.getValue();
        if (to == null) { AlertUtil.warn("Branch", "Choose the branch to send to."); return; }
        if (lines.getItems().isEmpty()) { AlertUtil.warn("Medicines", "Add at least one medicine."); return; }
        if (!AlertUtil.confirm("Dispatch", "Send " + lines.getItems().size() + " medicine(s) to "
                + to.getName() + "?\nThe stock leaves this branch now.")) return;

        List<TransferLine> payload = new ArrayList<>();
        for (Line l : lines.getItems()) {
            TransferLine tl = new TransferLine();
            tl.setMedicineId(l.medicine().getId());
            tl.setQuantity(l.quantity());
            tl.setSaleUnit(l.unit());
            payload.add(tl);
        }
        String notes = notesField.getText().isBlank() ? null : notesField.getText().trim();
        status.setText("Dispatching…");
        new Thread(() -> {
            try {
                StockTransfer t = service.dispatch(to.getCode(), payload, notes);
                Platform.runLater(() -> {
                    lines.getItems().clear();
                    notesField.clear();
                    status.setText("" + t.getTransferNo() + " dispatched to " + t.getToBranch());
                    AlertUtil.info("Dispatched", t.getTransferNo() + " is on its way to " + to.getName()
                            + ".\nThe receiving branch must confirm it under Stock Transfers → Incoming.");
                    loadHistory();
                });
            } catch (Exception e) {
                Platform.runLater(() -> { status.setText(""); AlertUtil.error("Dispatch failed", e.getMessage()); });
            }
        }, "transfer-dispatch").start();
    }

    // ── Incoming ──────────────────────────────────────────────────────────────

    private Region buildIncomingTab() {
        transferColumns(incoming);
        incoming.setPlaceholder(new Label("Nothing on its way to this branch."));
        TableView<StockTransferItem> inDetails = detailsTable();
        incoming.getSelectionModel().selectedItemProperty().addListener((o, a, t) -> showDetails(t, inDetails));
        Button receive = new Button("Confirm received");
        receive.getStyleClass().add("btn-success");
        receive.setOnAction(e -> receive());
        Button refresh = new Button("Refresh");
        refresh.setOnAction(e -> loadIncoming());
        VBox box = new VBox(8, incoming, new HBox(8, receive, refresh));
        VBox.setVgrow(incoming, Priority.ALWAYS);
        box.setPadding(new Insets(14));
        return withDetails(box, inDetails);
    }

    private void loadIncoming() {
        new Thread(() -> {
            try {
                List<StockTransfer> rows = service.findIncoming();
                Platform.runLater(() -> incoming.getItems().setAll(rows));
            } catch (Exception e) {
                Platform.runLater(() -> status.setText("Could not load incoming: " + e.getMessage()));
            }
        }, "transfer-incoming").start();
    }

    private void receive() {
        StockTransfer t = incoming.getSelectionModel().getSelectedItem();
        if (t == null) { AlertUtil.warn("Receive", "Select a transfer."); return; }
        if (!AlertUtil.confirm("Receive", "Confirm that " + t.getTransferNo() + " from " + t.getFromBranch()
                + " has arrived?\nThe stock will be added to this branch.")) return;
        new Thread(() -> {
            try {
                service.receive(t.getId());
                Platform.runLater(() -> {
                    status.setText("" + t.getTransferNo() + " received");
                    loadIncoming();
                    loadHistory();
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Receive failed", e.getMessage()));
            }
        }, "transfer-receive").start();
    }

    // ── History ───────────────────────────────────────────────────────────────

    private Region buildHistoryTab() {
        transferColumns(history);
        Tables.col(history, "Received by", 100, StockTransfer::getReceivedBy);
        Tables.col(history, "Received at", 130, StockTransfer::getReceivedAt);
        history.setPlaceholder(new Label("No transfers in this period."));
        TableView<StockTransferItem> histDetails = detailsTable();
        history.getSelectionModel().selectedItemProperty().addListener((o, a, t) -> showDetails(t, histDetails));

        Button show = new Button("Show");
        show.setOnAction(e -> loadHistory());
        Button cancel = new Button("Cancel transfer");
        cancel.setOnAction(e -> cancel());
        HBox filters = new HBox(8, new Label("From"), fromPicker, new Label("To"), toPicker, show, cancel);
        filters.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(8, filters, history);
        VBox.setVgrow(history, Priority.ALWAYS);
        box.setPadding(new Insets(14));
        return withDetails(box, histDetails);
    }

    private void loadHistory() {
        LocalDate from = fromPicker.getValue(), to = toPicker.getValue();
        if (from == null || to == null) return;
        new Thread(() -> {
            try {
                List<StockTransfer> rows = service.findByDateRange(from, to);
                Platform.runLater(() -> history.getItems().setAll(rows));
            } catch (Exception e) {
                Platform.runLater(() -> status.setText("Could not load history: " + e.getMessage()));
            }
        }, "transfer-history").start();
    }

    private void cancel() {
        StockTransfer t = history.getSelectionModel().getSelectedItem();
        if (t == null) { AlertUtil.warn("Cancel", "Select a transfer."); return; }
        if (!"DISPATCHED".equals(t.getStatus()) || !ownBranch.equalsIgnoreCase(t.getFromBranch())) {
            AlertUtil.warn("Cancel", "Only a transfer this branch sent, and that has not been received yet, can be cancelled.");
            return;
        }
        if (!AlertUtil.confirm("Cancel transfer", "Cancel " + t.getTransferNo()
                + "?\nThe stock returns to this branch's original batches.")) return;
        new Thread(() -> {
            try {
                service.cancel(t.getId());
                Platform.runLater(() -> { status.setText("" + t.getTransferNo() + " cancelled"); loadHistory(); });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Cancel failed", e.getMessage()));
            }
        }, "transfer-cancel").start();
    }

    // ── shared ────────────────────────────────────────────────────────────────

    private static void transferColumns(TableView<StockTransfer> t) {
        Tables.col(t, "No.",        100, StockTransfer::getTransferNo);
        Tables.col(t, "Date",       130, StockTransfer::getCreatedAt);
        Tables.col(t, "From",        70, StockTransfer::getFromBranch);
        Tables.col(t, "To",          70, StockTransfer::getToBranch);
        Tables.col(t, "Status",      90, StockTransfer::getStatus);
        Tables.col(t, "Sent by",     90, StockTransfer::getCreatedBy);
        Tables.col(t, "Notes",      200, StockTransfer::getNotes);
    }

    private static TableView<StockTransferItem> detailsTable() {
        TableView<StockTransferItem> d = new TableView<>();
        Tables.col(d, "Medicine", 260, StockTransferItem::getMedicineName);
        Tables.col(d, "Batch",    110, StockTransferItem::getBatchNumber);
        Tables.col(d, "Expiry",    90, StockTransferItem::getExpiryDate);
        Tables.col(d, "Qty (packs)", 80, StockTransferItem::getQuantity);
        Tables.col(d, "MRP",       70, StockTransferItem::getMrp);
        d.setPlaceholder(new Label("Select a transfer to see its medicines."));
        d.setPrefHeight(200);
        return d;
    }

    private static Region withDetails(Region top, TableView<StockTransferItem> details) {
        VBox box = new VBox(8, top, details);
        VBox.setVgrow(top, Priority.ALWAYS);
        return box;
    }

    private void showDetails(StockTransfer t, TableView<StockTransferItem> details) {
        if (t == null) { details.getItems().clear(); return; }
        if (t.getItems() != null && !t.getItems().isEmpty()) { details.getItems().setAll(t.getItems()); return; }
        new Thread(() -> {
            try {
                StockTransfer full = service.findById(t.getId());
                Platform.runLater(() -> details.getItems().setAll(full == null ? List.of() : full.getItems()));
            } catch (Exception e) {
                Platform.runLater(() -> status.setText(e.getMessage()));
            }
        }, "transfer-details").start();
    }
}
