package com.medstore.util;

import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Modality;
import javafx.stage.Stage;

import java.io.IOException;
import java.net.URL;

/**
 * Centralised FXML loading with scene / stage helpers.
 * In dev mode (src/main/resources present) loads from the source tree so
 * Ctrl+R hot-reload picks up edits without a Maven restart.
 */
public final class FxmlLoader {

    private FxmlLoader() {}

    public static FXMLLoader load(String fxmlPath) throws IOException {
        URL url = HotReloadService.getFxmlUrl(fxmlPath);
        return new FXMLLoader(url);
    }

    public static Parent loadRoot(String fxmlPath) throws IOException {
        return load(fxmlPath).load();
    }

    /** A scene with the app theme (styles.css) applied and registered for CSS hot-reload. */
    public static Scene themed(Parent root) {
        return theme(new Scene(root));
    }

    public static Scene themed(Parent root, double width, double height) {
        return theme(new Scene(root, width, height));
    }

    private static Scene theme(Scene scene) {
        String css = HotReloadService.getCssUrl();
        if (!css.isEmpty()) scene.getStylesheets().add(css);
        HotReloadService.register(scene);
        UiEnhancer.install(scene.getRoot());
        return scene;
    }

    /** Opens a new window from an FXML, returns its stage. */
    public static Stage openWindow(String fxmlPath, String title, Stage owner) throws IOException {
        FXMLLoader loader = load(fxmlPath);
        Parent root = loader.load();
        Stage stage = new Stage();
        stage.setTitle(title);
        stage.setScene(themed(root));
        if (owner != null) {
            stage.initOwner(owner);
            stage.initModality(Modality.WINDOW_MODAL);
        }
        stage.show();
        return stage;
    }

    /** Opens a modal dialog and blocks until closed. Returns the loader for controller access. */
    public static <T> T openModal(String fxmlPath, String title, Stage owner) throws IOException {
        FXMLLoader loader = load(fxmlPath);
        Parent root = loader.load();
        Stage stage = new Stage();
        stage.setTitle(title);
        stage.setScene(themed(root));
        stage.initOwner(owner);
        stage.initModality(Modality.APPLICATION_MODAL);
        stage.showAndWait();
        return loader.getController();
    }
}
