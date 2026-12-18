package com.medstore.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * HikariCP connection pool to the cloud MySQL database.
 * Only the API server talks to the database; desktop apps never hold DB credentials.
 * Call DatabaseConfig.init() once at startup; then use getConnection().
 */
public final class DatabaseConfig {

    private static final Logger log = LoggerFactory.getLogger(DatabaseConfig.class);
    private static volatile HikariDataSource dataSource;

    private DatabaseConfig() {}

    public static synchronized void init() {
        if (dataSource != null && !dataSource.isClosed()) return;

        String url = AppConfig.getDbUrl();
        if (url.isBlank()) {
            url = String.format(
                "jdbc:mysql://%s:%d/%s?sslMode=%s&allowPublicKeyRetrieval=true"
                + "&connectionTimeZone=" + AppConfig.getStoreTimezone()
                + "&rewriteBatchedStatements=true"
                + "&useUnicode=true&characterEncoding=UTF-8",
                AppConfig.getDbHost(),
                AppConfig.getDbPort(),
                AppConfig.getDbName(),
                AppConfig.getDbSslMode()
            );
        }

        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(url);
        cfg.setUsername(AppConfig.getDbUser());
        cfg.setPassword(AppConfig.getDbPassword());
        cfg.setDriverClassName("com.mysql.cj.jdbc.Driver");

        // Pool sizing — managed cloud MySQL plans limit connections; keep this modest.
        cfg.setMinimumIdle(AppConfig.getInt("db.pool.min", 2));
        cfg.setMaximumPoolSize(AppConfig.getInt("db.pool.max", 10));
        cfg.setConnectionTimeout(AppConfig.getInt("db.pool.timeout", 30_000));
        cfg.setIdleTimeout(AppConfig.getInt("db.pool.idle.timeout", 600_000));
        cfg.setMaxLifetime(AppConfig.getInt("db.pool.max.lifetime", 1_800_000));

        // Health / keep-alive
        cfg.setConnectionTestQuery("SELECT 1");
        cfg.setKeepaliveTime(30_000);

        // NOW() / CURRENT_TIMESTAMP in shop-local time. A numeric offset works even when the
        // MySQL server has no named time-zone tables (common on fresh and managed servers).
        String offset = java.time.ZoneId.of(AppConfig.getStoreTimezone()).getRules()
                .getOffset(java.time.Instant.now()).getId();
        cfg.setConnectionInitSql("SET time_zone = '" + ("Z".equals(offset) ? "+00:00" : offset) + "'");

        cfg.setPoolName("MedStorePool");
        cfg.addDataSourceProperty("cachePrepStmts",          "true");
        cfg.addDataSourceProperty("prepStmtCacheSize",       "250");
        cfg.addDataSourceProperty("prepStmtCacheSqlLimit",   "2048");
        cfg.addDataSourceProperty("useServerPrepStmts",      "true");

        dataSource = new HikariDataSource(cfg);
        // never log the query string (may contain credentials)
        log.info("HikariCP pool initialised → {}", url.replaceAll("\\?.*", ""));
    }

    /**
     * A pooled connection with the caller's branch scope applied as MySQL session
     * variables, refreshed on every checkout so a pooled connection never carries
     * a previous request's branch:
     *   @view_branch  – branch whose rows reads may see (NULL = all branches)
     *   @write_branch – branch new rows belong to (the caller's own branch)
     * Queries use: (@view_branch IS NULL OR x.branch_code = @view_branch)
     */
    public static Connection getConnection() throws SQLException {
        if (dataSource == null || dataSource.isClosed()) {
            throw new IllegalStateException("Database pool not initialised. Call DatabaseConfig.init() first.");
        }
        Connection c = dataSource.getConnection();
        String view = null, write = null;
        if (com.medstore.util.SessionManager.scope() != null) {
            view  = com.medstore.util.SessionManager.viewBranch();
            write = com.medstore.util.SessionManager.writeBranch();
        }
        // Explicit collation = the tables' collation; MySQL 8's default (utf8mb4_0900_ai_ci)
        // would make "branch_code = @view_branch" fail with "Illegal mix of collations".
        try (java.sql.PreparedStatement ps = c.prepareStatement(
                "SET @view_branch  = CONVERT(? USING utf8mb4) COLLATE utf8mb4_unicode_ci, " +
                "    @write_branch = CONVERT(? USING utf8mb4) COLLATE utf8mb4_unicode_ci")) {
            ps.setString(1, view);
            ps.setString(2, write);
            ps.execute();
        } catch (SQLException e) {
            c.close();
            throw e;
        }
        return c;
    }

    public static void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
            log.info("HikariCP pool closed.");
        }
    }
}
