package com.medstore.controller;

import com.medstore.dao.SaleReturnDAO;
import com.medstore.model.BatchRules;
import com.medstore.model.MedicineBatch;
import com.medstore.model.ReturnableBill;
import com.medstore.model.SaleReturn;
import com.medstore.model.SaleReturnItem;
import com.medstore.model.SaleUnits;
import com.medstore.util.AlertUtil;
import com.medstore.util.ReturnPolicy;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Sale return under the return policy: the screen starts from the bill (scan or type its
 * number); there is no other way in. Each line is returned in whole strips or packs, never
 * more than sold minus already returned, and only after the condition check. The refund is
 * worked out by the server from what was paid on the bill. The server checks everything again.
 */
public class SaleReturnController {

    private static final Logger log = LoggerFactory.getLogger(SaleReturnController.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd-MMM-yyyy");

    /** The condition check: every box must be ticked for a line to come back. */
    private static final String[] CONDITIONS = {
        "Strip / pack is not cut",
        "Not opened (seal intact)",
        "Not damaged, wet or crushed",
        "Batch number and expiry are readable",
        "Not expired"
    };

    // ── History ────────────────────────────────────────────────────────────────
    @FXML private TextField historySearchField;
    @FXML private TableView<SaleReturn> historyTable;
    @FXML private TableColumn<SaleReturn, String> hColNumber;
    @FXML private TableColumn<SaleReturn, String> hColDate;
    @FXML private TableColumn<SaleReturn, String> hColInvoice;
    @FXML private TableColumn<SaleReturn, String> hColTotal;
    @FXML private TableColumn<SaleReturn, String> hColRefund;

    // ── New return ─────────────────────────────────────────────────────────────
    @FXML private Label     policyLabel;
    @FXML private TextField billField;
    @FXML private Label     billInfoLabel;
    @FXML private TableView<ReturnableBill.Line> linesTable;
    @FXML private TableColumn<ReturnableBill.Line, String> lColName;
    @FXML private TableColumn<ReturnableBill.Line, String> lColSold;
    @FXML private TableColumn<ReturnableBill.Line, String> lColReturned;
    @FXML private TableColumn<ReturnableBill.Line, String> lColLeft;
    @FXML private TableColumn<ReturnableBill.Line, String> lColPaid;
    @FXML private Button    returnLineButton;

    @FXML private TableView<SaleReturnItem> itemsTable;
    @FXML private TableColumn<SaleReturnItem, String> iColName;
    @FXML private TableColumn<SaleReturnItem, String> iColQty;
    @FXML private TableColumn<SaleReturnItem, String> iColBatch;
    @FXML private TableColumn<SaleReturnItem, String> iColTotal;
    @FXML private TextField reasonField;
    @FXML private ComboBox<String> refundMethodCombo;
    @FXML private Label     totalLabel;
    @FXML private Label     statusLabel;
    @FXML private Button    saveButton;

    private final ObservableList<SaleReturn>     history = FXCollections.observableArrayList();
    private final ObservableList<SaleReturnItem> items   = FXCollections.observableArrayList();
    private final SaleReturnDAO saleReturnDAO = new SaleReturnDAO();

    /** The loaded bill (null until a bill passes the checks). */
    private ReturnableBill bill;

    @FXML
    public void initialize() {
        setupHistoryTable();
        setupLinesTable();
        setupItemsTable();
        loadHistory();
        refundMethodCombo.setItems(FXCollections.observableArrayList("CASH", "CREDIT"));
        refundMethodCombo.setValue("CASH");
        historySearchField.textProperty().addListener((obs, old, val) -> filterHistory(val));
        new Thread(() -> {
            String p = ReturnPolicy.text();
            Platform.runLater(() -> policyLabel.setText(p));
        }, "return-policy").start();
        Platform.runLater(() -> billField.requestFocus());
    }

    // ── Tables ─────────────────────────────────────────────────────────────────

    private void setupHistoryTable() {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("dd-MM-yyyy");
        hColNumber.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getReturnNumber()));
        hColDate.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getReturnDate() != null ? c.getValue().getReturnDate().format(fmt) : ""));
        hColInvoice.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getOriginalInvoice()));
        hColTotal.setCellValueFactory(c -> new SimpleStringProperty(money(c.getValue().getTotalAmount())));
        hColRefund.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getRefundMethod()));
        historyTable.setItems(history);
    }

    private void setupLinesTable() {
        lColName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getMedicineName()
            + (c.getValue().getBatchNumber() != null && !c.getValue().getBatchNumber().isBlank()
               ? "  [" + c.getValue().getBatchNumber() + "]" : "")));
        lColSold.setCellValueFactory(c -> new SimpleStringProperty(
            SaleUnits.quantityText(c.getValue().getSoldQty(), c.getValue().getSaleUnit())));
        lColReturned.setCellValueFactory(c -> new SimpleStringProperty(
            plain(c.getValue().getReturnedQty().add(inThisReturn(c.getValue())))));
        lColLeft.setCellValueFactory(c -> new SimpleStringProperty(
            SaleUnits.quantityText(left(c.getValue()), c.getValue().getSaleUnit())));
        lColPaid.setCellValueFactory(c -> new SimpleStringProperty(money(c.getValue().getPaidPerUnit())));
        linesTable.getSelectionModel().selectedItemProperty().addListener((obs, o, n) ->
            returnLineButton.setDisable(n == null || left(n).signum() <= 0));
        linesTable.setOnMouseClicked(e -> { if (e.getClickCount() == 2) handleReturnLine(); });
    }

    private void setupItemsTable() {
        iColName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getMedicineName()));
        iColQty.setCellValueFactory(c -> new SimpleStringProperty(
            SaleUnits.quantityText(c.getValue().getQuantity(), c.getValue().getSaleUnit())));
        iColBatch.setCellValueFactory(c -> new SimpleStringProperty(batchText(c.getValue())));
        iColTotal.setCellValueFactory(c -> new SimpleStringProperty(money(c.getValue().getTotalAmount())));
        itemsTable.setItems(items);
    }

    // ── Step 1: the bill ───────────────────────────────────────────────────────

    @FXML
    private void handleLoadBill() {
        String no = billField.getText() == null ? "" : billField.getText().trim();
        if (no.isEmpty()) {
            billInfoLabel.setText("Scan or type the bill number. Medicines are returned only with their bill.");
            billField.requestFocus();
            return;
        }
        if (!items.isEmpty() && !AlertUtil.confirm("Load another bill", "Drop the lines added from bill "
                + bill.getInvoiceNumber() + " and load bill " + no + "?")) return;
        resetBill();
        billInfoLabel.setText("Checking bill " + no + "…");
        new Thread(() -> {
            try {
                ReturnableBill rb = saleReturnDAO.billForReturn(no);
                Platform.runLater(() -> showBill(rb));
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                Platform.runLater(() -> {
                    billInfoLabel.setText(msg);
                    billField.selectAll();
                    billField.requestFocus();
                });
            }
        }, "load-bill-for-return").start();
    }

    private void showBill(ReturnableBill rb) {
        bill = rb;
        long lastDay = rb.getReturnDays() - rb.getDaysOld();
        billInfoLabel.setText("Bill " + rb.getInvoiceNumber() + "  ·  " + rb.getBillDate().toLocalDate().format(DAY)
            + "  ·  " + (rb.getCustomerName() == null || rb.getCustomerName().isBlank() ? "Walk-in" : rb.getCustomerName())
            + "  ·  paid by " + rb.getPaymentMethod()
            + "\nDay " + rb.getDaysOld() + " of " + rb.getReturnDays()
            + (lastDay == 0 ? " — today is the last day for returns." : " — returns accepted for " + lastDay + " more day(s)."));
        linesTable.setItems(FXCollections.observableArrayList(rb.getLines()));
        linesTable.getSelectionModel().selectFirst();
        linesTable.requestFocus();
        if ("UDHAR".equalsIgnoreCase(rb.getPaymentMethod()) || "CREDIT".equalsIgnoreCase(rb.getPaymentMethod())) {
            refundMethodCombo.setValue("CREDIT");
        }
    }

    // ── Step 2: one line, with the condition check ─────────────────────────────

    @FXML
    private void handleReturnLine() {
        ReturnableBill.Line line = linesTable.getSelectionModel().getSelectedItem();
        if (bill == null || line == null) return;
        BigDecimal can = left(line);
        if (can.signum() <= 0) {
            AlertUtil.warn("Nothing left", line.getMedicineName() + ": everything sold on this bill has already come back.");
            return;
        }
        String unit = SaleUnits.STRIP.equals(line.getSaleUnit()) ? "strips" : "packs";

        Dialog<ButtonType> dlg = new Dialog<>();
        dlg.setTitle("Return " + line.getMedicineName());
        dlg.setHeaderText(line.getMedicineName() + " — sold " + SaleUnits.quantityText(line.getSoldQty(), line.getSaleUnit())
            + ", up to " + SaleUnits.quantityText(can, line.getSaleUnit()) + " can come back.");
        ButtonType ok = new ButtonType("Add to return", ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        if (linesTable.getScene() != null) dlg.initOwner(linesTable.getScene().getWindow());

        GridPane g = new GridPane();
        g.setHgap(10); g.setVgap(8); g.setPadding(new Insets(10, 0, 0, 0));
        TextField qty = new TextField(can.compareTo(BigDecimal.ONE) >= 0 ? "1" : "");
        qty.setPromptText("whole " + unit);
        g.addRow(0, new Label("Quantity (" + unit + ")"), qty);

        ComboBox<MedicineBatch> batch = new ComboBox<>();
        if (line.getBatches().size() > 1) {
            batch.setItems(FXCollections.observableArrayList(line.getBatches()));
            batch.setPromptText("batch printed on the pack");
            batch.setConverter(new javafx.util.StringConverter<>() {
                @Override public String toString(MedicineBatch b) {
                    return b == null ? "" : b.getBatchNumber() + "  ·  exp " + BatchRules.formatMonthYear(b.getExpiryDate());
                }
                @Override public MedicineBatch fromString(String s) { return null; }
            });
            g.addRow(1, new Label("Batch on the pack"), batch);
        }

        TextField expiry = new TextField();
        if (line.getBatches().isEmpty()) {   // bills from before batch tracking
            expiry.setPromptText("MM/YY");
            g.addRow(2, new Label("Expiry on the pack"), expiry);
        }

        VBox checks = new VBox();
        checks.getStyleClass().add("condition-box");
        checks.getChildren().add(new Label("Condition check — tick each one after looking at the pack:"));
        List<CheckBox> boxes = new ArrayList<>();
        for (String c : CONDITIONS) {
            CheckBox cb = new CheckBox(c);
            boxes.add(cb);
            checks.getChildren().add(cb);
        }
        Label refused = new Label("If any box cannot be ticked, this line cannot be returned.");
        refused.getStyleClass().add("muted");
        checks.getChildren().add(refused);

        VBox content = new VBox(8, g, checks);
        dlg.getDialogPane().setContent(content);

        Button okButton = (Button) dlg.getDialogPane().lookupButton(ok);
        Runnable validate = () -> {
            boolean allTicked = boxes.stream().allMatch(CheckBox::isSelected);
            BigDecimal q = parseWhole(qty.getText());
            boolean qtyOk = q != null && q.compareTo(can) <= 0;
            boolean batchOk = line.getBatches().size() <= 1 || batch.getValue() != null;
            boolean expOk = !line.getBatches().isEmpty() || BatchRules.parseMonthYear(expiry.getText()) != null;
            okButton.setDisable(!(allTicked && qtyOk && batchOk && expOk));
        };
        boxes.forEach(b -> b.selectedProperty().addListener((o, a, n) -> validate.run()));
        qty.textProperty().addListener((o, a, n) -> validate.run());
        batch.valueProperty().addListener((o, a, n) -> validate.run());
        expiry.textProperty().addListener((o, a, n) -> validate.run());
        validate.run();
        Platform.runLater(qty::requestFocus);

        Optional<ButtonType> r = dlg.showAndWait();
        if (r.isEmpty() || r.get() != ok) return;

        BigDecimal q = parseWhole(qty.getText());
        SaleReturnItem item = new SaleReturnItem();
        item.setBillItemId(line.getBillItemId());
        item.setMedicineId(line.getMedicineId());
        item.setMedicineName(line.getMedicineName());
        item.setSaleUnit(line.getSaleUnit());
        item.setQuantity(q);
        item.setConditionOk(true);
        item.setConditionNotes(String.join("; ", CONDITIONS));
        if (line.getBatches().size() == 1) item.setBatchId(line.getBatches().get(0).getId());
        else if (batch.getValue() != null) item.setBatchId(batch.getValue().getId());
        if (line.getBatches().isEmpty()) item.setExpiryDate(BatchRules.parseMonthYear(expiry.getText()));
        // Shown as a guide; the server works the exact refund out from the bill
        item.setTotalAmount(line.getPaidTotal().multiply(q).divide(line.getSoldQty(), 2, RoundingMode.HALF_UP));
        items.add(item);
        linesTable.refresh();
        recalcTotal();
    }

    @FXML
    private void handleRemoveItem() {
        SaleReturnItem sel = itemsTable.getSelectionModel().getSelectedItem();
        if (sel != null) { items.remove(sel); linesTable.refresh(); recalcTotal(); }
    }

    // ── Save ───────────────────────────────────────────────────────────────────

    @FXML
    private void handleSaveReturn() {
        if (bill == null) { AlertUtil.warn("No bill", "Scan or enter the bill number first."); return; }
        if (items.isEmpty()) { AlertUtil.warn("Empty", "Add at least one line to return."); return; }
        SaleReturn ret = new SaleReturn();
        ret.setOriginalInvoice(bill.getInvoiceNumber());
        ret.setRefundMethod(refundMethodCombo.getValue());
        ret.setReason(reasonField.getText() == null ? "" : reasonField.getText().trim());
        ret.setStatus("COMPLETED");
        ret.setItems(new ArrayList<>(items));
        saveButton.setDisable(true);
        new Thread(() -> {
            try {
                long id = saleReturnDAO.save(ret);
                // The server sets the number and the refund: read them back
                SaleReturn saved = saleReturnDAO.findById(id).orElse(ret);
                Platform.runLater(() -> {
                    statusLabel.setText("Return saved: " + saved.getReturnNumber() + "  |  Refund: " + money(saved.getTotalAmount()));
                    AlertUtil.info("Return saved", saved.getReturnNumber() + " — refund " + money(saved.getTotalAmount())
                        + " (" + saved.getRefundMethod() + "). Pay the customer this amount.");
                    loadHistory();
                    clearAll();
                });
            } catch (Exception e) {
                log.error("Save return failed", e);
                Platform.runLater(() -> {
                    AlertUtil.error("Return not saved", e.getMessage() == null ? e.toString() : e.getMessage());
                    saveButton.setDisable(items.isEmpty());
                });
            }
        }, "save-return").start();
    }

    @FXML private void handleNewReturn() { clearAll(); }

    // ── Helpers ────────────────────────────────────────────────────────────────

    private void loadHistory() {
        new Thread(() -> {
            try {
                List<SaleReturn> list = saleReturnDAO.findAll();
                Platform.runLater(() -> history.setAll(list));
            } catch (Exception e) {
                log.error("Load returns failed", e);
            }
        }, "load-returns").start();
    }

    private void filterHistory(String text) {
        if (text == null || text.isBlank()) { historyTable.setItems(history); return; }
        String lower = text.toLowerCase();
        historyTable.setItems(history.filtered(r ->
            (r.getReturnNumber()    != null && r.getReturnNumber().toLowerCase().contains(lower)) ||
            (r.getOriginalInvoice() != null && r.getOriginalInvoice().toLowerCase().contains(lower)) ||
            (r.getCustomerName()    != null && r.getCustomerName().toLowerCase().contains(lower))
        ));
    }

    /** Units of this line already added to the return being made. */
    private BigDecimal inThisReturn(ReturnableBill.Line l) {
        BigDecimal n = BigDecimal.ZERO;
        for (SaleReturnItem i : items) {
            if (i.getBillItemId() != null && i.getBillItemId() == l.getBillItemId()) n = n.add(i.getQuantity());
        }
        return n;
    }

    private BigDecimal left(ReturnableBill.Line l) {
        return l.getReturnable().subtract(inThisReturn(l)).max(BigDecimal.ZERO);
    }

    private String batchText(SaleReturnItem i) {
        if (bill != null && i.getBatchId() != null) {
            for (ReturnableBill.Line l : bill.getLines()) {
                for (MedicineBatch b : l.getBatches()) if (b.getId() == i.getBatchId()) return b.getBatchNumber();
            }
        }
        return i.getExpiryDate() != null ? "exp " + BatchRules.formatMonthYear(i.getExpiryDate()) : "-";
    }

    private void recalcTotal() {
        BigDecimal total = items.stream()
            .map(i -> i.getTotalAmount() != null ? i.getTotalAmount() : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        totalLabel.setText(money(total));
        saveButton.setDisable(items.isEmpty());
    }

    private void resetBill() {
        bill = null;
        items.clear();
        linesTable.setItems(FXCollections.observableArrayList());
        recalcTotal();
    }

    private void clearAll() {
        resetBill();
        billField.clear();
        billInfoLabel.setText("");
        reasonField.clear();
        refundMethodCombo.setValue("CASH");
        billField.requestFocus();
    }

    /** A whole number above zero, else null. */
    private static BigDecimal parseWhole(String s) {
        try {
            BigDecimal q = new BigDecimal(s == null ? "" : s.trim());
            return SaleUnits.isWholePositive(q) ? q.setScale(0, RoundingMode.UNNECESSARY) : null;
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    private static String money(BigDecimal v) {
        return "Rs. " + (v == null ? "0.00" : v.setScale(2, RoundingMode.HALF_UP).toPlainString());
    }

    private static String plain(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }
}
