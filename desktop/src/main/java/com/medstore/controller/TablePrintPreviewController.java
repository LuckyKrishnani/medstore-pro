package com.medstore.controller;

import com.medstore.config.AppConfig;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.print.PageLayout;
import javafx.print.PageOrientation;
import javafx.print.Paper;
import javafx.print.Printer;
import javafx.print.PrinterJob;
import javafx.scene.control.*;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Generic table print-preview controller.
 *
 * Callers build a String header array and a List&lt;String[]&gt; of rows,
 * then call {@link #loadData(String, String, String[], List)}.
 *
 * Used by: InventoryController, CashFlowController, ReportsController.
 */
public class TablePrintPreviewController {

    private static final Logger log = LoggerFactory.getLogger(TablePrintPreviewController.class);
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd-MMM-yyyy  HH:mm");

    @FXML private VBox   previewPane;
    @FXML private Label  storeNameLabel;
    @FXML private Label  storeAddressLabel;
    @FXML private Label  storePhoneLabel;
    @FXML private Label  titleLabel;
    @FXML private Label  dateRangeLabel;
    @FXML private Label  generatedLabel;
    @FXML private Label  summaryLabel;
    @FXML private Button printButton;

    @FXML private TableView<String[]> previewTable;

    // ── Public API ───────────────────────────────────────────────────────────────

    /**
     * Populate the preview.
     *
     * @param title     Report / screen title shown in the preview header.
     * @param dateRange Optional period string, e.g. "01-Jan-2026 → 21-Mar-2026". Pass "" to hide.
     * @param headers   Column header labels.
     * @param rows      Data rows — each String[] must match headers in length.
     */
    public void loadData(String title, String dateRange, String[] headers, List<String[]> rows) {
        // Store info
        String store = AppConfig.get("store_name",    "Darshan Medical Store");
        String addr  = AppConfig.get("store_address", "");
        String phone = AppConfig.get("store_phone",   "");

        storeNameLabel.setText(store);
        storeAddressLabel.setText(addr);
        storeAddressLabel.setManaged(!addr.isBlank());
        storeAddressLabel.setVisible(!addr.isBlank());
        storePhoneLabel.setText(phone.isBlank() ? "" : "Ph: " + phone);
        storePhoneLabel.setManaged(!phone.isBlank());
        storePhoneLabel.setVisible(!phone.isBlank());

        // Report meta
        titleLabel.setText(title);
        dateRangeLabel.setText(dateRange.isBlank() ? "" : "Period: " + dateRange);
        dateRangeLabel.setManaged(!dateRange.isBlank());
        dateRangeLabel.setVisible(!dateRange.isBlank());
        generatedLabel.setText("Generated: " + LocalDateTime.now().format(DT));

        // Build columns dynamically
        previewTable.getColumns().clear();
        for (int i = 0; i < headers.length; i++) {
            final int col = i;
            TableColumn<String[], String> tc = new TableColumn<>(headers[col]);
            tc.setCellValueFactory(cd -> {
                String[] row = cd.getValue();
                return new SimpleStringProperty(col < row.length ? (row[col] != null ? row[col] : "") : "");
            });
            tc.setPrefWidth(130);
            previewTable.getColumns().add(tc);
        }

        previewTable.setItems(FXCollections.observableArrayList(rows));
        summaryLabel.setText(rows.size() + " record(s)");
    }

    // ── Actions ──────────────────────────────────────────────────────────────────

    @FXML
    private void handlePrint() {
        if (!AppConfig.getBool("print_enabled", true)) {
            log.info("Printing disabled in settings.");
            closeWindow();
            return;
        }

        printButton.setDisable(true);
        printButton.setText("Printing…");

        // Resolve pre-configured printer (fallback to default)
        String configuredName = AppConfig.get("thermal_printer_name", "");
        Printer target = null;
        if (!configuredName.isBlank()) {
            for (Printer p : Printer.getAllPrinters()) {
                if (p.getName().equalsIgnoreCase(configuredName)) { target = p; break; }
            }
        }
        if (target == null) target = Printer.getDefaultPrinter();

        PrinterJob job = (target != null)
            ? PrinterJob.createPrinterJob(target)
            : PrinterJob.createPrinterJob();

        if (job == null) {
            printButton.setDisable(false);
            printButton.setText("Print");
            return;
        }

        // Show OS print dialog so user can pick any printer / paper / copies
        boolean proceed = job.showPrintDialog(printButton.getScene().getWindow());
        if (!proceed) {
            printButton.setDisable(false);
            printButton.setText("Confirm & Print");
            return;
        }

        Printer chosen   = job.getPrinter();
        PageLayout layout = chosen.createPageLayout(
            Paper.A4, PageOrientation.PORTRAIT, Printer.MarginType.DEFAULT);
        boolean ok = job.printPage(layout, previewPane);
        if (ok) job.endJob();

        closeWindow();
    }

    @FXML
    private void handleCancel() { closeWindow(); }

    private void closeWindow() {
        ((Stage) printButton.getScene().getWindow()).close();
    }
}
