package com.medstore.controller;

import com.medstore.dao.ReportsDAO;
import com.medstore.service.ExportService;
import com.medstore.util.AlertUtil;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ReportsController {

    private static final Logger log = LoggerFactory.getLogger(ReportsController.class);

    @FXML private DatePicker fromDatePicker;
    @FXML private DatePicker toDatePicker;
    @FXML private ComboBox<String> reportTypeCombo;

    @FXML private TableView<Map<String, Object>>            reportTable;
    @FXML private TableColumn<Map<String,Object>, String>   col1, col2, col3, col4, col5;

    @FXML private Label statusLabel;

    private final ReportsDAO  reportsDAO  = new ReportsDAO();
    private final ExportService exportService = new ExportService();

    private List<Map<String, Object>> currentData;

    @FXML
    public void initialize() {
        reportTypeCombo.setItems(FXCollections.observableArrayList(
            "Daily Sales Summary",
            "Profit / Loss",
            "Top Selling Medicines",
            "Salesman Performance",
            "Inventory Valuation",
            "Low Stock Report",
            "Expiry Report (60 days)",
            "Expired Stock (by batch)",
            "Return to Distributor (90 days)",
            "Batch Recall…",
            "Dead Stock (90 days)"
        ));
        reportTypeCombo.setValue("Daily Sales Summary");
        fromDatePicker.setValue(LocalDate.now().withDayOfMonth(1));
        toDatePicker.setValue(LocalDate.now());
    }

    @FXML
    private void handleRunReport() {
        LocalDate from = fromDatePicker.getValue();
        LocalDate to   = toDatePicker.getValue();
        if (from == null || to == null) {
            AlertUtil.warn("Date Required", "Please select from and to dates.");
            return;
        }
        if (from.isAfter(to)) {
            AlertUtil.warn("Date Error", "From date must be before To date.");
            return;
        }

        String type = reportTypeCombo.getValue();
        // Batch recall: which bills, customers and hospitals received a batch
        final String recallBatch;
        if ("Batch Recall…".equals(type)) {
            TextInputDialog td = new TextInputDialog();
            td.setTitle("Batch recall");
            td.setHeaderText("Every bill, customer and hospital that received this batch.");
            td.setContentText("Batch number:");
            java.util.Optional<String> r = td.showAndWait();
            if (r.isEmpty() || r.get().isBlank()) return;
            recallBatch = r.get().trim();
        } else {
            recallBatch = null;
        }
        LocalDateTime fromDt = from.atStartOfDay();
        LocalDateTime toDt   = to.atTime(LocalTime.MAX);

        statusLabel.setText("Running report...");
        new Thread(() -> {
            try {
                List<Map<String, Object>> data;
                if ("Daily Sales Summary".equals(type)) {
                    data = reportsDAO.getSalesSummaryByDay(fromDt, toDt);
                } else if ("Profit / Loss".equals(type)) {
                    data = reportsDAO.getProfitLoss(fromDt, toDt);
                } else if ("Top Selling Medicines".equals(type)) {
                    data = reportsDAO.getTopSellingMedicines(fromDt, toDt, 50);
                } else if ("Salesman Performance".equals(type)) {
                    data = reportsDAO.getSalesmanPerformance(fromDt, toDt);
                } else if ("Inventory Valuation".equals(type)) {
                    data = reportsDAO.getInventoryValuation();
                } else if ("Low Stock Report".equals(type)) {
                    data = reportsDAO.getLowStockReport();
                } else if ("Expiry Report (60 days)".equals(type)) {
                    data = reportsDAO.getExpiryReport(60);
                } else if ("Expired Stock (by batch)".equals(type)) {
                    data = reportsDAO.getExpiryReport(-1);
                } else if ("Return to Distributor (90 days)".equals(type)) {
                    data = reportsDAO.getReturnToDistributor(90);
                } else if ("Batch Recall…".equals(type)) {
                    data = reportsDAO.getBatchRecall(recallBatch, 0);
                } else {
                    data = reportsDAO.getDeadStock(90);
                }
                List<Map<String, Object>> finalData = data;
                Platform.runLater(() -> {
                    currentData = finalData;
                    displayData(finalData);
                    statusLabel.setText(finalData.size() + " rows");
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    statusLabel.setText("Error: " + e.getMessage());
                    AlertUtil.error("Report Error", e.getMessage());
                });
                log.error("Report generation failed", e);
            }
        }, "report-thread").start();
    }

    private void displayData(List<Map<String, Object>> data) {
        reportTable.getColumns().clear();
        reportTable.getItems().clear();
        if (data.isEmpty()) return;
        // Columns change with each report. Give each an equal share of the table's width
        // (at least 120 px; wider reports scroll), so one column does not take the whole
        // table while the amounts are cut to "94…".
        reportTable.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
        int columns = Math.max(1, data.get(0).size());
        double share = Math.max(120, ((reportTable.getWidth() > 0 ? reportTable.getWidth() : 1000) - 18) / columns);

        // Build columns dynamically from the first row's keys
        Map<String, Object> first = data.get(0);
        for (String key : first.keySet()) {
            TableColumn<Map<String, Object>, String> col = new TableColumn<>(formatHeader(key));
            col.setPrefWidth(share);   // still resizable by dragging
            col.setCellValueFactory(cell -> {
                Object val = cell.getValue().get(key);
                return new SimpleStringProperty(val != null ? String.valueOf(val) : "");
            });
            reportTable.getColumns().add(col);
        }

        ObservableList<Map<String, Object>> obs = FXCollections.observableArrayList(data);
        reportTable.setItems(obs);
    }

    @FXML
    private void handlePrint() {
        if (currentData == null || currentData.isEmpty()) {
            AlertUtil.warn("No Data", "Run a report first."); return;
        }
        // Build headers from first row keys
        String[] headers = currentData.get(0).keySet().stream()
            .map(this::formatHeader).toArray(String[]::new);
        String[] rawKeys = currentData.get(0).keySet().toArray(new String[0]);
        List<String[]> rows = new ArrayList<>();
        for (Map<String, Object> row : currentData) {
            String[] r = new String[rawKeys.length];
            for (int i = 0; i < rawKeys.length; i++) {
                Object v = row.get(rawKeys[i]);
                r[i] = v != null ? String.valueOf(v) : "";
            }
            rows.add(r);
        }
        String from  = fromDatePicker.getValue() != null ? fromDatePicker.getValue().toString() : "";
        String to    = toDatePicker.getValue()   != null ? toDatePicker.getValue().toString()   : "";
        String range = from.isBlank() ? "" : from + " → " + to;
        String title = reportTypeCombo.getValue() != null ? reportTypeCombo.getValue() : "Report";
        openTablePreview(title, range, headers, rows);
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
        } catch (Exception e) {
            log.error("Print preview error", e);
            AlertUtil.error("Preview Error", e.getMessage());
        }
    }

    @FXML
    private void handleExportExcel() {
        if (currentData == null || currentData.isEmpty()) {
            AlertUtil.warn("No Data", "Run a report first."); return;
        }
        LocalDate from = fromDatePicker.getValue();
        LocalDate to   = toDatePicker.getValue();

        FileChooser fc = new FileChooser();
        fc.setTitle("Export Sales Report");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Excel", "*.xlsx"));
        fc.setInitialFileName("sales_report.xlsx");
        java.io.File f = fc.showSaveDialog(reportTable.getScene().getWindow());
        if (f == null) return;

        new Thread(() -> {
            try {
                exportService.exportSalesReportExcel(
                    from.atStartOfDay(), to.atTime(LocalTime.MAX), f.toPath());
                Platform.runLater(() -> AlertUtil.info("Exported", "Report saved to " + f.getAbsolutePath()));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Export Error", e.getMessage()));
            }
        }, "export-thread").start();
    }

    private String formatHeader(String key) {
        return key.replace("_", " ").substring(0, 1).toUpperCase()
             + key.replace("_", " ").substring(1);
    }
}
