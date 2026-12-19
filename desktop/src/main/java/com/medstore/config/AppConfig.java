package com.medstore.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.*;
import java.util.Properties;

/**
 * Central configuration backed by app.properties.
 * On first-run the Setup Wizard writes the file; after that
 * every other component reads from here.
 */
public final class AppConfig {

    private static final Logger log = LoggerFactory.getLogger(AppConfig.class);

    // Config file lives in {appDir}/config/app.properties.
    // Resolved relative to the JAR location so it works regardless of working directory.
    private static final Path CONFIG_PATH = resolveConfigPath();

    private static Path resolveConfigPath() {
        // 1. app.dir system property (set by jpackage installer-type packages)
        String appDirProp = System.getProperty("app.dir");
        if (appDirProp != null && !appDirProp.isEmpty()) {
            return Paths.get(appDirProp, "config", "app.properties");
        }
        // 2. Derive from JAR location — JAR is at {appDir}/app/*.jar
        try {
            java.net.URL url = AppConfig.class.getProtectionDomain().getCodeSource().getLocation();
            java.io.File jar = new java.io.File(url.toURI());
            java.io.File appDir = jar.getParentFile().getParentFile(); // app/ -> appDir/
            if (appDir != null && appDir.exists()) {
                return appDir.toPath().resolve(Paths.get("config", "app.properties"));
            }
        } catch (Exception ignored) {}
        // 3. Fall back to working directory (dev mode)
        return Paths.get("config", "app.properties");
    }

    private static final Properties props = new Properties();

    static {
        reload();
    }

    private AppConfig() {}

    // ──────────────────────────────────────────────
    // Lifecycle
    // ──────────────────────────────────────────────

    public static void reload() {
        props.clear();
        // Try external config first (deployed / installer path)
        if (Files.exists(CONFIG_PATH)) {
            try (InputStream in = Files.newInputStream(CONFIG_PATH)) {
                props.load(in);
                log.info("Loaded config from {}", CONFIG_PATH.toAbsolutePath());
                return;
            } catch (IOException e) {
                log.warn("Cannot read external config, falling back to bundled defaults", e);
            }
        }
        // Fall back to bundled resource
        try (InputStream in = AppConfig.class.getResourceAsStream("/config/app.properties")) {
            if (in != null) {
                props.load(in);
                log.info("Loaded bundled default config");
            }
        } catch (IOException e) {
            log.error("Failed to load bundled config", e);
        }
    }

    public static void save() throws IOException {
        Files.createDirectories(CONFIG_PATH.getParent());
        try (OutputStream out = Files.newOutputStream(CONFIG_PATH)) {
            props.store(out, "MedStore Pro — Application Configuration");
        }
        log.info("Config saved to {}", CONFIG_PATH.toAbsolutePath());
    }

    // ──────────────────────────────────────────────
    // Accessors
    // ──────────────────────────────────────────────

    public static String get(String key) {
        return props.getProperty(key, "");
    }

    public static String get(String key, String defaultValue) {
        return props.getProperty(key, defaultValue);
    }

    public static int getInt(String key, int defaultValue) {
        try {
            return Integer.parseInt(props.getProperty(key, String.valueOf(defaultValue)).trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public static boolean getBool(String key, boolean defaultValue) {
        String v = props.getProperty(key);
        if (v == null) return defaultValue;
        return "true".equalsIgnoreCase(v.trim());
    }

    public static void set(String key, String value) {
        props.setProperty(key, value);
    }

    // ──────────────────────────────────────────────
    // Typed shortcuts
    // ──────────────────────────────────────────────

    // ── Cloud server ─────────────────────────────────────────────────────────

    /** Address of the MedStore cloud API, e.g. https://medstore-api.example.com */
    /** The folder holding app.properties (and the store's own logo.png, if any). */
    public static Path configDir() {
        Path parent = CONFIG_PATH.toAbsolutePath().getParent();
        return parent != null ? parent : Paths.get("config").toAbsolutePath();
    }

    public static String getApiUrl() { return get("api.url", "").trim(); }

    public static void setApiUrl(String url) { set("api.url", url == null ? "" : url.trim()); }

    /** How this PC runs MedStore: "local" (its own server on this PC), "cloud" (a server address), or "" (not chosen yet). */
    public static String getMode() {
        String m = get("mode", "").trim();
        if (m.equals("choose")) return "";                              // asked to choose again (Settings)
        if (m.isEmpty() && !getApiUrl().isEmpty()) return "cloud";   // set up before the choice existed
        return m;
    }
    public static void setMode(String mode) { set("mode", mode == null ? "" : mode.trim()); }
    public static boolean isLocalMode() { return "local".equals(getMode()); }

    // ── Branch (comes from the logged-in user, not from this PC) ────────────

    /** Branch of the logged-in user; "" before login. */
    public static String getActiveBranchCode() {
        com.medstore.model.User u = com.medstore.util.SessionManager.getCurrentUser();
        return u == null || u.getBranchCode() == null ? "" : u.getBranchCode().trim();
    }

    /** All branch codes known from the last login (main branch first). */
    public static String[] getBranchCodes() {
        return com.medstore.util.SessionManager.getBranches().stream()
                .map(com.medstore.model.Branch::getCode)
                .toArray(String[]::new);
    }

    public static String getColdArchivePath() { return get("archive.cold.path", "./archive/cold"); }
}
