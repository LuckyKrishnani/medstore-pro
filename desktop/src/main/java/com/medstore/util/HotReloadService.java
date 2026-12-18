package com.medstore.util;

import javafx.application.Platform;
import javafx.scene.Scene;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URL;
import java.nio.file.*;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dev-mode hot reload for FXML and CSS.
 *
 * Activated automatically when src/main/resources/ exists next to the working
 * directory (i.e. when running via mvn javafx:run from the project root).
 *
 * CSS  — watched with WatchService; all registered scenes reload on save.
 * FXML — loaded from the source tree so Ctrl+R in any module window
 *         instantly picks up edits without a Maven restart.
 */
public final class HotReloadService {

    private static final Logger log = LoggerFactory.getLogger(HotReloadService.class);

    private static final Set<Scene> scenes = ConcurrentHashMap.newKeySet();
    private static volatile boolean devMode = false;
    private static Path srcResources;

    private HotReloadService() {}

    // ── Lifecycle ──────────────────────────────────────────────────────────────

    public static void init() {
        Path src = Paths.get("src/main/resources");
        if (Files.exists(src)) {
            devMode      = true;
            srcResources = src.toAbsolutePath();
            log.info("[HotReload] Dev mode ON — resources: {}", srcResources);
            startCssWatcher();
        }
    }

    public static boolean isDevMode() { return devMode; }

    // ── Scene registry ─────────────────────────────────────────────────────────

    /** Register a scene so its CSS is refreshed on file save. */
    public static void register(Scene scene) {
        if (devMode) scenes.add(scene);
    }

    // ── URL helpers ────────────────────────────────────────────────────────────

    /**
     * Returns the CSS URL. In dev mode this is a file:// path so changes are
     * read from disk immediately. In production falls back to classpath.
     */
    public static String getCssUrl() {
        if (devMode) {
            Path p = srcResources.resolve("css/styles.css");
            if (Files.exists(p)) return p.toUri().toString();
        }
        URL url = HotReloadService.class.getResource("/css/styles.css");
        return url != null ? url.toExternalForm() : "";
    }

    /**
     * Returns a URL for an FXML file. In dev mode points to the source tree so
     * edits are reflected the next time the screen is opened (Ctrl+R).
     */
    public static URL getFxmlUrl(String fxmlName) throws IOException {
        if (devMode) {
            Path p = srcResources.resolve("fxml/" + fxmlName);
            if (Files.exists(p)) return p.toUri().toURL();
        }
        URL url = HotReloadService.class.getResource("/fxml/" + fxmlName);
        if (url == null) throw new IOException("FXML not found: /fxml/" + fxmlName);
        return url;
    }

    // ── CSS watcher ────────────────────────────────────────────────────────────

    private static void startCssWatcher() {
        Thread t = new Thread(() -> {
            try (WatchService ws = FileSystems.getDefault().newWatchService()) {
                Path cssDir = srcResources.resolve("css");
                if (!Files.exists(cssDir)) return;
                cssDir.register(ws, StandardWatchEventKinds.ENTRY_MODIFY);
                log.info("[HotReload] Watching {} for CSS changes …", cssDir);

                while (!Thread.currentThread().isInterrupted()) {
                    WatchKey key = ws.take();
                    boolean cssChanged = key.pollEvents().stream()
                        .anyMatch(e -> e.context().toString().endsWith(".css"));
                    key.reset();

                    if (cssChanged) {
                        Thread.sleep(80); // debounce rapid saves
                        Platform.runLater(HotReloadService::reloadCssOnAllScenes);
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.warn("[HotReload] CSS watcher stopped: {}", e.getMessage());
            }
        }, "hot-reload-css");
        t.setDaemon(true);
        t.start();
    }

    /** Removes and re-adds the stylesheet on every registered (visible) scene. */
    private static void reloadCssOnAllScenes() {
        scenes.removeIf(s -> s.getWindow() == null || !s.getWindow().isShowing());
        if (scenes.isEmpty()) return;

        String url = getCssUrl();
        for (Scene scene : scenes) {
            scene.getStylesheets().remove(url);
            scene.getStylesheets().add(url);
        }
        log.info("[HotReload] CSS reloaded on {} scene(s)", scenes.size());
    }
}
