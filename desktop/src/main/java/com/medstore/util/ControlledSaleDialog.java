package com.medstore.util;

import com.medstore.model.ControlledSaleInfo;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;

import java.util.concurrent.CompletableFuture;

/**
 * Collects the patient and prescribing doctor for a sale of controlled medicines
 * (written to the controlled-drug register). Works from the FX thread and background tasks.
 */
public final class ControlledSaleDialog {

    private ControlledSaleDialog() {}

    /** @return the details, or null when cancelled. */
    public static ControlledSaleInfo ask(String reason) {
        if (Platform.isFxApplicationThread()) return show(reason);
        CompletableFuture<ControlledSaleInfo> f = new CompletableFuture<>();
        Platform.runLater(() -> {
            try { f.complete(show(reason)); }
            catch (Throwable t) { f.complete(null); }
        });
        try {
            return f.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static ControlledSaleInfo show(String reason) {
        Dialog<ControlledSaleInfo> d = new Dialog<>();
        d.setTitle("Controlled Medicine — Prescription Details");
        d.setHeaderText(reason);

        TextField patient = new TextField();
        TextField phone   = new TextField();
        TextField cnic    = new TextField();
        TextField address = new TextField();
        TextField doctor  = new TextField();
        TextField rx      = new TextField();
        patient.setPromptText("required");
        doctor.setPromptText("required");
        rx.setPromptText("prescription no. / date");

        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        g.setPadding(new Insets(15));
        g.addRow(0, new Label("Patient name *:"), patient);
        g.addRow(1, new Label("Phone:"), phone);
        g.addRow(2, new Label("ID card no.:"), cnic);
        g.addRow(3, new Label("Address:"), address);
        g.addRow(4, new Label("Prescribing doctor *:"), doctor);
        g.addRow(5, new Label("Prescription ref:"), rx);
        d.getDialogPane().setContent(g);

        ButtonType ok = new ButtonType("Save", ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        d.getDialogPane().lookupButton(ok).disableProperty().bind(
                patient.textProperty().isEmpty().or(doctor.textProperty().isEmpty()));
        d.setResultConverter(bt -> {
            if (bt != ok) return null;
            ControlledSaleInfo i = new ControlledSaleInfo();
            i.setPatientName(patient.getText().trim());
            i.setPatientPhone(blankToNull(phone.getText()));
            i.setPatientCnic(blankToNull(cnic.getText()));
            i.setPatientAddress(blankToNull(address.getText()));
            i.setPrescriberName(doctor.getText().trim());
            i.setPrescriptionRef(blankToNull(rx.getText()));
            return i;
        });
        Platform.runLater(patient::requestFocus);
        return d.showAndWait().orElse(null);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
