package com.medstore.controller;

import com.medstore.dao.ControlledDrugDAO;
import com.medstore.model.ControlledDrugEntry;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import com.medstore.util.Tables;
import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.stage.FileChooser;

import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

/** Controlled-drug register: every sale of a controlled medicine with patient and prescriber. */
public class ControlledRegisterController {

    @FXML private BorderPane root;
    @FXML private TableView<ControlledDrugEntry> table;
    @FXML private DatePicker fromPicker, toPicker;
    @FXML private Label status, subtitle;

    @FXML
    public void initialize() {
        fromPicker.setValue(LocalDate.now().withDayOfMonth(1));
        toPicker.setValue(LocalDate.now());
        subtitle.setText("Sales of medicines marked \"Controlled\" in Inventory — "
                + SessionManager.branchLabel(SessionManager.getViewBranch() != null ? SessionManager.getViewBranch()
                        : com.medstore.config.AppConfig.getActiveBranchCode()));

        Tables.col(table, "Date",         130, ControlledDrugEntry::getEntryDate);
        Tables.col(table, "Branch",        65, ControlledDrugEntry::getBranchCode);
        Tables.col(table, "Invoice",       80, ControlledDrugEntry::getInvoiceNumber);
        Tables.col(table, "Medicine",     190, ControlledDrugEntry::getMedicineName);
        Tables.col(table, "Batch",         90, ControlledDrugEntry::getBatchNumber);
        Tables.col(table, "Qty",           55, ControlledDrugEntry::getQuantity);
        Tables.col(table, "Patient",      150, ControlledDrugEntry::getPatientName);
        Tables.col(table, "Phone",        100, ControlledDrugEntry::getPatientPhone);
        Tables.col(table, "ID card",      110, ControlledDrugEntry::getPatientCnic);
        Tables.col(table, "Doctor",       150, ControlledDrugEntry::getPrescriberName);
        Tables.col(table, "Prescription", 110, ControlledDrugEntry::getPrescriptionRef);
        Tables.col(table, "Sold by",       80, ControlledDrugEntry::getUserId);
        Tables.col(table, "Status",        80, ControlledDrugEntry::getStatus);
        load();
    }

    @FXML
    private void load() {
        LocalDate from = fromPicker.getValue(), to = toPicker.getValue();
        if (from == null || to == null || to.isBefore(from)) {
            AlertUtil.warn("Dates", "Choose a valid date range."); return;
        }
        status.setText("Loading…");
        new Thread(() -> {
            try {
                List<ControlledDrugEntry> rows = new ControlledDrugDAO().findByDateRange(from, to);
                Platform.runLater(() -> { table.getItems().setAll(rows); status.setText(rows.size() + " entries"); });
            } catch (Exception e) {
                Platform.runLater(() -> { status.setText(""); AlertUtil.error("Register", e.getMessage()); });
            }
        }, "controlled-load").start();
    }

    @FXML
    private void exportCsv() {
        if (table.getItems().isEmpty()) { AlertUtil.info("Export", "Nothing to export."); return; }
        FileChooser fc = new FileChooser();
        fc.setInitialFileName("controlled-register-" + fromPicker.getValue() + "-to-" + toPicker.getValue() + ".csv");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv"));
        File f = fc.showSaveDialog(root.getScene().getWindow());
        if (f == null) return;
        try (PrintWriter w = new PrintWriter(f, StandardCharsets.UTF_8)) {
            w.print('﻿'); // Excel: open as UTF-8
            w.println("Date,Branch,Invoice,Medicine,Batch,Qty,Patient,Phone,ID card,Address,Doctor,Prescription,Sold by,Status");
            for (ControlledDrugEntry e : table.getItems()) {
                w.println(String.join(",", csv(e.getEntryDate()), csv(e.getBranchCode()), csv(e.getInvoiceNumber()),
                        csv(e.getMedicineName()), csv(e.getBatchNumber()), csv(e.getQuantity()), csv(e.getPatientName()),
                        csv(e.getPatientPhone()), csv(e.getPatientCnic()), csv(e.getPatientAddress()),
                        csv(e.getPrescriberName()), csv(e.getPrescriptionRef()), csv(e.getUserId()), csv(e.getStatus())));
            }
            status.setText("Exported to " + f.getName());
        } catch (Exception ex) {
            AlertUtil.error("Export", ex.getMessage());
        }
    }

    private static String csv(Object v) {
        String s = Tables.text(v);
        // Quote everything; neutralise spreadsheet formulas
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) s = "'" + s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
