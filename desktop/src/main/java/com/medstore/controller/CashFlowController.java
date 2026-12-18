package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.dao.CashFlowDAO;
import com.medstore.model.CashFlowEntry;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class CashFlowController {

    private static final Logger log = LoggerFactory.getLogger(CashFlowController.class);
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    @FXML private DatePicker fromPicker;
    @FXML private DatePicker toPicker;

    @FXML private TableView<CashFlowEntry>            ledgerTable;
    @FXML private TableColumn<CashFlowEntry, String>  colDate;
    @FXML private TableColumn<CashFlowEntry, String>  colType;
    @FXML private TableColumn<CashFlowEntry, String>  colRef;
    @FXML private TableColumn<CashFlowEntry, String>  colDesc;
    @FXML private TableColumn<CashFlowEntry, String>  colCredit;
    @FXML private TableColumn<CashFlowEntry, String>  colDebit;
    @FXML private TableColumn<CashFlowEntry, String>  colBalance;

    // Manual entry form
    @FXML private ComboBox<String> entryTypeCombo;
    @FXML private TextField        refField;
    @FXML private TextField        descField;
    @FXML private TextField        creditField;
    @FXML private TextField        debitField;

    @FXML private Label totalCreditLabel;
    @FXML private Label totalDebitLabel;
    @FXML private Label closingBalLabel;
    @FXML private Label statusLabel;

    private final ObservableList<CashFlowEntry> entries = FXCollections.observableArrayList();
    private final CashFlowDAO cashFlowDAO = new CashFlowDAO();

    @FXML
    public void initialize() {
        setupTable();
        setupEntryTypeCombo();
        fromPicker.setValue(LocalDate.now());
        toPicker.setValue(LocalDate.now());
        loadEntries();
    }

    private void setupTable() {
        colDate.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getEntryDate() != null ? c.getValue().getEntryDate().format(DT_FMT) : ""));
        colType.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getEntryType()));
        colRef.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getReferenceNumber()));
        colDesc.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().getDescription()));
        colCredit.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getCreditAmount() != null ? c.getValue().getCreditAmount().toPlainString() : ""));
        colDebit.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getDebitAmount() != null ? c.getValue().getDebitAmount().toPlainString() : ""));
        colBalance.setCellValueFactory(c -> new SimpleStringProperty(
            c.getValue().getRunningBalance() != null ? c.getValue().getRunningBalance().toPlainString() : ""));

        // Colour credit rows green, debit rows amber
        ledgerTable.setRowFactory(tv -> new TableRow<>() {
            @Override protected void updateItem(CashFlowEntry item, boolean empty) {
                super.updateItem(item, empty);
                if (!empty && item != null) {
                    BigDecimal cr = item.getCreditAmount();
                    BigDecimal dr = item.getDebitAmount();
                    if (cr != null && cr.compareTo(BigDecimal.ZERO) > 0)
                        Styles.set(this, "bg-success-soft");
                    else if (dr != null && dr.compareTo(BigDecimal.ZERO) > 0)
                        Styles.set(this, "bg-warning-soft");
                    else Styles.set(this);
                } else Styles.set(this);
            }
        });
        ledgerTable.setItems(entries);
    }

    private void setupEntryTypeCombo() {
        entryTypeCombo.setItems(FXCollections.observableArrayList(
            "EXPENSE", "PURCHASE", "ADJUSTMENT", "OPENING_BALANCE"));
        entryTypeCombo.setValue("EXPENSE");
    }

    private void loadEntries() {
        LocalDate from = fromPicker.getValue();
        LocalDate to   = toPicker.getValue();
        if (from == null || to == null) return;

        String branch = AppConfig.getActiveBranchCode().trim();
        new Thread(() -> {
            try {
                List<CashFlowEntry> list = cashFlowDAO.findByDateRange(
                    from.atStartOfDay(), to.atTime(LocalTime.MAX), branch);
                BigDecimal[] summary = cashFlowDAO.getDailySummary(from, branch);

                Platform.runLater(() -> {
                    entries.setAll(list);
                    String cur = AppConfig.get("currency_symbol", "Rs.");
                    totalCreditLabel.setText(cur + " " + fmt(summary[0]));
                    totalDebitLabel.setText(cur + " " + fmt(summary[1]));
                    if (!list.isEmpty() && list.get(0).getRunningBalance() != null) {
                        closingBalLabel.setText(cur + " " + fmt(list.get(0).getRunningBalance()));
                    }
                    statusLabel.setText(list.size() + " entries");
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Load Error", e.getMessage()));
                log.error("Cash flow load error", e);
            }
        }, "cashflow-load").start();
    }

    @FXML private void handleFilter()  { loadEntries(); }
    @FXML private void handleRefresh() { loadEntries(); }

    @FXML
    private void handlePrint() {
        if (entries.isEmpty()) { AlertUtil.warn("No Data", "No entries to print."); return; }
        String[] headers = {"Date / Time", "Type", "Reference", "Description", "Credit (Rs.)", "Debit (Rs.)", "Balance"};
        List<String[]> rows = new ArrayList<>();
        for (CashFlowEntry e : entries) {
            rows.add(new String[]{
                e.getEntryDate()      != null ? e.getEntryDate().format(DT_FMT)                   : "",
                e.getEntryType()      != null ? e.getEntryType()                                   : "",
                e.getReferenceNumber()!= null ? e.getReferenceNumber()                             : "",
                e.getDescription()    != null ? e.getDescription()                                 : "",
                e.getCreditAmount()   != null ? e.getCreditAmount().toPlainString()                : "0.00",
                e.getDebitAmount()    != null ? e.getDebitAmount().toPlainString()                 : "0.00",
                e.getRunningBalance() != null ? e.getRunningBalance().toPlainString()              : "0.00"
            });
        }
        String from = fromPicker.getValue() != null ? fromPicker.getValue().toString() : "";
        String to   = toPicker.getValue()   != null ? toPicker.getValue().toString()   : "";
        String range = (from.isBlank() && to.isBlank()) ? "" : from + " → " + to;
        openTablePreview("Cash Flow Ledger", range, headers, rows);
    }

    private void openTablePreview(String title, String dateRange, String[] headers, List<String[]> rows) {
        try {
            FXMLLoader loader = new FXMLLoader(
                getClass().getResource("/fxml/table_print_preview.fxml"));
            Stage stage = new Stage();
            stage.setTitle("Print Preview — " + title);
            stage.initModality(Modality.APPLICATION_MODAL);
            stage.setScene(com.medstore.util.FxmlLoader.themed(loader.load()));
            TablePrintPreviewController ctrl = loader.getController();
            ctrl.loadData(title, dateRange, headers, rows);
            stage.show();
        } catch (Exception ex) {
            log.error("Print preview error", ex);
            AlertUtil.error("Preview Error", ex.getMessage());
        }
    }

    @FXML
    private void handleExportExcel() {
        if (entries.isEmpty()) { AlertUtil.warn("No Data", "No entries to export."); return; }
        javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
        fc.setTitle("Export Cash Flow");
        fc.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("Excel", "*.xlsx"));
        fc.setInitialFileName("cashflow_" + fromPicker.getValue() + ".xlsx");
        java.io.File f = fc.showSaveDialog(ledgerTable.getScene().getWindow());
        if (f == null) return;
        new Thread(() -> {
            try {
                com.medstore.service.ExportService svc = new com.medstore.service.ExportService();
                svc.exportCashFlowExcel(entries, f.toPath());
                Platform.runLater(() -> AlertUtil.info("Exported", "Saved to " + f.getAbsolutePath()));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Export Error", e.getMessage()));
                log.error("Cash flow export error", e);
            }
        }, "cf-export").start();
    }

    @FXML
    private void handleAddEntry() {
        String type = entryTypeCombo.getValue();
        BigDecimal credit = parseAmount(creditField.getText());
        BigDecimal debit  = parseAmount(debitField.getText());

        if (credit.compareTo(BigDecimal.ZERO) == 0 && debit.compareTo(BigDecimal.ZERO) == 0) {
            AlertUtil.warn("Validation", "Enter a credit or debit amount."); return;
        }

        String user = SessionManager.getCurrentUser() != null
            ? SessionManager.getCurrentUser().getUserId() : "ADMIN";

        CashFlowEntry entry = new CashFlowEntry(type, refField.getText().trim(),
            descField.getText().trim(), credit, debit,
            AppConfig.getActiveBranchCode().trim(), user);

        new Thread(() -> {
            try {
                cashFlowDAO.insert(entry);   // runs on the cloud server, in the user's branch
                Platform.runLater(() -> {
                    statusLabel.setText("Entry added.");
                    clearEntryForm();
                    loadEntries();
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Error", e.getMessage()));
                log.error("Cash flow insert error", e);
            }
        }, "cf-insert").start();
    }

    private void clearEntryForm() {
        refField.clear(); descField.clear(); creditField.clear(); debitField.clear();
    }

    private BigDecimal parseAmount(String s) {
        try { return new BigDecimal(s.trim()); } catch (Exception e) { return BigDecimal.ZERO; }
    }

    private String fmt(BigDecimal v) {
        return v == null ? "0.00" : String.format("%,.2f", v);
    }
}
