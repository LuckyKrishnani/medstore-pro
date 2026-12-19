package com.medstore.config;

import com.medstore.util.SessionManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Server configuration.
 *
 * Every key is looked up in this order:
 *   1. environment variable  (key upper-cased, dots → underscores: db.host → DB_HOST)
 *   2. JVM system property   (-Ddb.host=...)
 *   3. server.properties     (working directory, optional — handy for local development)
 *   4. the default passed by the caller
 *
 * On a cloud host set environment variables only; never ship secrets in a file.
 *
 * Branch identity is NOT configuration on the server: {@link #getActiveBranchCode()}
 * returns the branch of the user making the current request (from their login token).
 */
public final class AppConfig {

    private static final Properties file = new Properties();

    static {
        Path p = Paths.get(System.getProperty("server.config", "server.properties"));
        if (Files.exists(p)) {
            try (InputStream in = Files.newInputStream(p)) { file.load(in); }
            catch (IOException ignored) { /* fall back to env/defaults */ }
        }
    }

    private AppConfig() {}

    public static String get(String key, String defaultValue) {
        String env = System.getenv(key.toUpperCase().replace('.', '_').replace('-', '_'));
        if (env != null && !env.isBlank()) return env.trim();
        String sys = System.getProperty(key);
        if (sys != null && !sys.isBlank()) return sys.trim();
        String f = file.getProperty(key);
        if (f != null && !f.isBlank()) return f.trim();
        return defaultValue;
    }

    public static String get(String key) { return get(key, ""); }

    public static int getInt(String key, int defaultValue) {
        try { return Integer.parseInt(get(key, String.valueOf(defaultValue))); }
        catch (NumberFormatException e) { return defaultValue; }
    }

    public static boolean getBool(String key, boolean defaultValue) {
        return Boolean.parseBoolean(get(key, String.valueOf(defaultValue)));
    }

    // ── Database ─────────────────────────────────────────────────────────────
    /** Full JDBC URL; when set it wins over host/port/name. */
    public static String getDbUrl()      { return get("db.url", ""); }
    public static String getDbHost()     { return get("db.host", "localhost"); }
    public static int    getDbPort()     { return getInt("db.port", 3306); }
    public static String getDbName()     { return get("db.name", "medstore"); }
    public static String getDbUser()     { return get("db.user", "medstore"); }
    public static String getDbPassword() { return get("db.password", ""); }
    /** MySQL Connector/J sslMode: REQUIRED (default, for cloud), VERIFY_CA, VERIFY_IDENTITY, DISABLED (local dev only). */
    public static String getDbSslMode()  { return get("db.ssl.mode", "REQUIRED"); }

    /** Shop-local time zone: used for the JVM clock and every MySQL session, so NOW() and Java agree. */
    public static String getStoreTimezone() { return get("store.timezone", "Asia/Kolkata"); }

    // ── HTTP / auth ──────────────────────────────────────────────────────────
    public static int    getPort()           { return getInt("port", 8080); }
    /** Network address to listen on; blank = every address. "127.0.0.1" keeps the server private to this PC. */
    public static String getBindHost()       { return get("bind.host", ""); }
    public static String getJwtSecret()      { return get("jwt.secret", ""); }
    public static int    getTokenHours()     { return getInt("jwt.hours", 12); }
    /** true only when a reverse proxy (Caddy/nginx/cloud LB) sets X-Forwarded-For. */
    public static boolean trustProxy()       { return getBool("trust.proxy", false); }

    // ── Branches ─────────────────────────────────────────────────────────────
    /** Code of the head-office branch that sees every branch's records. */
    public static String getMainBranchCode() { return get("main.branch", "BR001"); }

    /** Branch the current request writes into (the logged-in user's own branch). */
    public static String getActiveBranchCode() { return SessionManager.writeBranch(); }

    public static String getColdArchivePath() { return get("archive.cold.path", "./archive/cold"); }
}
