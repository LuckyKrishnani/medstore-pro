package com.medstore.util;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.GridPane;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Manager approval prompt. When the server says an action needs a manager
 * (cancel/edit a bill, a discount above the limit), this asks for the manager's
 * user ID and approval PIN. Works from the FX thread and from background tasks.
 */
public final class ApprovalDialog {

    private ApprovalDialog() {}

    /** @return "MANAGER_ID:PIN", or null when cancelled. */
    public static String ask(String reason) {
        if (Platform.isFxApplicationThread()) return show(reason);
        CompletableFuture<String> f = new CompletableFuture<>();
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

    private static String show(String reason) {
        Dialog<String> d = new Dialog<>();
        d.setTitle("Manager Approval");
        d.setHeaderText(reason);

        TextField id = new TextField();
        id.setPromptText("Manager user ID");
        PasswordField pin = new PasswordField();
        pin.setPromptText("Approval PIN");

        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(10);
        g.setPadding(new Insets(15));
        g.addRow(0, new Label("Manager ID:"), id);
        g.addRow(1, new Label("PIN:"), pin);
        d.getDialogPane().setContent(g);

        ButtonType approve = new ButtonType("Approve", ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(approve, ButtonType.CANCEL);
        d.getDialogPane().lookupButton(approve).disableProperty().bind(
                id.textProperty().isEmpty().or(pin.textProperty().isEmpty()));
        d.setResultConverter(bt -> bt == approve
                ? id.getText().trim().toUpperCase() + ":" + pin.getText().trim() : null);
        Platform.runLater(id::requestFocus);

        Optional<String> r = d.showAndWait();
        return r.orElse(null);
    }
}
