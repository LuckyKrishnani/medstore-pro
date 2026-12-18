package com.medstore.dao;

import com.google.gson.Gson;
import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.rpc.Json;
import com.medstore.update.AppClient;
import com.medstore.update.AppRelease;
import com.medstore.update.ReleaseFiles;
import com.medstore.update.Versions;
import com.medstore.util.SessionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Desktop releases (app_releases) and the PCs that use them (app_clients).
 *
 * A release is published by copying the signed jar and its manifest (made by
 * tools/release.bat) into RELEASES_DIR on the server; {@link #rescan()} (run at start-up
 * and from the Branches screen) checks size and SHA-256 and records it. The server never
 * holds the signing key: the launcher on each PC checks the signature itself.
 */
public class AppReleaseDAO {

    private static final Logger log = LoggerFactory.getLogger(AppReleaseDAO.class);
    private static final Gson GSON = Json.gson();

    /** Minimum version per branch, cached so the check on every request costs no query. */
    private static final Map<String, CachedMin> MIN_CACHE = new ConcurrentHashMap<>();
    private static final long MIN_CACHE_MS = 60_000;
    private record CachedMin(String min, long at) {}

    public static Path releasesDir() {
        return Paths.get(AppConfig.get("releases.dir", "releases")).toAbsolutePath();
    }

    // ── RPC (Branches screen, head office) ──────────────────────────────────

    public List<AppRelease> findAll() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            return all(c);
        }
    }

    public List<AppClient> findClients() throws SQLException {
        List<AppClient> out = new ArrayList<>();
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement(
                 "SELECT * FROM app_clients ORDER BY branch_code, pc_name, pc_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                AppClient a = new AppClient();
                a.pcId = rs.getString("pc_id");
                a.pcName = rs.getString("pc_name");
                a.branchCode = rs.getString("branch_code");
                a.userId = rs.getString("user_id");
                a.version = rs.getString("version");
                Timestamp t = rs.getTimestamp("last_seen");
                a.lastSeen = t == null ? "" : t.toLocalDateTime().toString().replace('T', ' ').substring(0, 16);
                out.add(a);
            }
        }
        return out;
    }

    /** Withdraw (false) or re-offer (true) a release. PCs on a withdrawn version go back at their next start. */
    public void setActive(String version, boolean active) throws SQLException {
        update(version, "active = ?", ps -> ps.setBoolean(1, active),
               active ? "RELEASE_ACTIVATE" : "RELEASE_WITHDRAW", null);
    }

    /** Branch codes, comma separated; blank = every branch. */
    public void setRollout(String version, String rollout) throws SQLException {
        String r = rollout == null ? "" : rollout.trim().toUpperCase().replaceAll("\\s+", "");
        if (!r.isEmpty() && !r.matches("[A-Z0-9_-]+(,[A-Z0-9_-]+)*"))
            throw new IllegalArgumentException("Rollout must be branch codes separated by commas, e.g. BR001,BR002");
        update(version, "rollout = ?", ps -> ps.setString(1, r.isEmpty() ? null : r), "RELEASE_ROLLOUT",
               r.isEmpty() ? "All branches" : r);
    }

    /** PCs below this version are refused (HTTP 426) until they update. Blank removes the minimum. */
    public void setMinVersion(String version, String minVersion) throws SQLException {
        String m = minVersion == null ? "" : minVersion.trim();
        if (!m.isEmpty() && !Versions.isValid(m)) throw new IllegalArgumentException("Minimum version must look like 2.1.0");
        if (!m.isEmpty() && Versions.compare(m, version) > 0)
            throw new IllegalArgumentException("The minimum (" + m + ") cannot be above the release itself (" + version + ")");
        update(version, "min_version = ?", ps -> ps.setString(1, m.isEmpty() ? null : m), "RELEASE_MINIMUM",
               m.isEmpty() ? "none" : m);
    }

    /** Reads every manifest in RELEASES_DIR and records new releases. @return how many were added */
    public int rescan() throws SQLException {
        Path dir = releasesDir();
        if (!Files.isDirectory(dir)) return 0;
        int added = 0;
        try (Connection c = DatabaseConfig.getConnection();
             DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.release.json")) {
            for (Path manifest : ds) {
                try {
                    if (addFromManifest(c, dir, manifest)) added++;
                } catch (IOException | RuntimeException e) {
                    log.warn("Release manifest {} skipped: {}", manifest.getFileName(), e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("Cannot read releases folder {}: {}", dir, e.getMessage());
        }
        MIN_CACHE.clear();
        return added;
    }

    // ── used by the HTTP endpoints ───────────────────────────────────────────

    /** Newest active release offered to the branch, or empty. */
    public static Optional<AppRelease> latestFor(String branch) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            AppRelease best = null;
            for (AppRelease r : all(c)) {
                if (!r.active || !r.offeredTo(branch)) continue;
                if (best == null || Versions.compare(r.version, best.version) > 0) best = r;
            }
            return Optional.ofNullable(best);
        }
    }

    public static Optional<AppRelease> find(String version) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) {
            for (AppRelease r : all(c)) if (r.version.equals(version)) return Optional.of(r);
            return Optional.empty();
        }
    }

    /** The minimum version required in this branch (from its newest active release), or null. */
    public static String minVersionFor(String branch) {
        String key = branch == null ? "" : branch.trim().toUpperCase();
        CachedMin cm = MIN_CACHE.get(key);
        if (cm != null && System.currentTimeMillis() - cm.at < MIN_CACHE_MS) return cm.min;
        String min = null;
        try {
            min = latestFor(key).map(r -> r.minVersion).filter(s -> !s.isBlank()).orElse(null);
        } catch (SQLException e) {
            log.warn("Cannot read minimum version: {}", e.getMessage());
            return cm == null ? null : cm.min;
        }
        MIN_CACHE.put(key, new CachedMin(min, System.currentTimeMillis()));
        return min;
    }

    /**
     * Records which version a PC runs. A change of version is written to the audit log
     * (action APP_UPDATE) with the PC's branch.
     */
    public static void recordClient(String pcId, String pcName, String branch, String userId, String version) {
        if (pcId == null || !pcId.matches("[A-Za-z0-9-]{8,64}")) return;
        String name = pcName == null ? null : pcName.replaceAll("[^\\p{L}\\p{N} ._-]", "");
        if (name != null && name.length() > 100) name = name.substring(0, 100);
        String v = version == null ? null : version.trim();
        if (v != null && v.length() > 20) v = v.substring(0, 20);
        try (Connection c = DatabaseConfig.getConnection()) {
            String old = null, oldBranch = null, oldUser = null;
            try (PreparedStatement ps = c.prepareStatement("SELECT version, branch_code, user_id FROM app_clients WHERE pc_id = ?")) {
                ps.setString(1, pcId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { old = rs.getString(1); oldBranch = rs.getString(2); oldUser = rs.getString(3); }
                }
            }
            String b = branch != null && !branch.isBlank() ? branch.trim() : oldBranch;
            String u = userId != null && !userId.isBlank() ? userId : oldUser;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO app_clients (pc_id, pc_name, branch_code, user_id, version, last_seen) " +
                    "VALUES (?,?,?,?,?,NOW()) ON DUPLICATE KEY UPDATE pc_name = COALESCE(VALUES(pc_name), pc_name), " +
                    "branch_code = VALUES(branch_code), user_id = VALUES(user_id), " +
                    "version = COALESCE(VALUES(version), version), last_seen = NOW()")) {
                ps.setString(1, pcId); ps.setString(2, name); ps.setString(3, b);
                ps.setString(4, u); ps.setString(5, v);
                ps.executeUpdate();
            }
            if (old != null && v != null && !old.equals(v)) {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO audit_log (branch_code, user_id, action, entity, entity_ref, old_value, new_value, details) " +
                        "VALUES (?,?,?,?,?,?,?,?)")) {
                    ps.setString(1, b); ps.setString(2, u == null ? "SYSTEM" : u);
                    ps.setString(3, "APP_UPDATE"); ps.setString(4, "PC");
                    ps.setString(5, pcId.length() > 100 ? pcId.substring(0, 100) : pcId);
                    ps.setString(6, old); ps.setString(7, v);
                    ps.setString(8, (name == null ? "PC" : name) + " changed from " + old + " to " + v);
                    ps.executeUpdate();
                }
            }
        } catch (SQLException e) {
            log.warn("Cannot record PC {}: {}", pcId, e.getMessage());
        }
    }

    // ── internals ────────────────────────────────────────────────────────────

    private interface Binder { void bind(PreparedStatement ps) throws SQLException; }

    private void update(String version, String set, Binder binder, String auditAction, String newValue) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection();
             PreparedStatement ps = c.prepareStatement("UPDATE app_releases SET " + set + " WHERE version = ?")) {
            binder.bind(ps);
            ps.setString(2, version);
            if (ps.executeUpdate() == 0) throw new IllegalArgumentException("Release " + version + " not found");
            AuditDAO.log(c, auditAction, "RELEASE", version, null, newValue, null);
        }
        MIN_CACHE.clear();
    }

    private static List<AppRelease> all(Connection c) throws SQLException {
        List<AppRelease> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM app_releases");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                AppRelease r = new AppRelease();
                r.version = rs.getString("version");
                r.releaseDate = String.valueOf(rs.getDate("release_date"));
                r.minVersion = rs.getString("min_version");
                r.fileName = rs.getString("file_name");
                r.size = rs.getLong("file_size");
                r.sha256 = rs.getString("sha256");
                r.signature = rs.getString("signature");
                r.notesEn = rs.getString("notes_en");
                r.notesUr = rs.getString("notes_ur");
                r.rollout = rs.getString("rollout");
                r.active = rs.getBoolean("active");
                out.add(r);
            }
        }
        out.sort((a, b) -> Versions.compare(b.version, a.version));   // newest first
        return out;
    }

    private static boolean addFromManifest(Connection c, Path dir, Path manifest) throws IOException, SQLException {
        AppRelease r = GSON.fromJson(Files.readString(manifest, StandardCharsets.UTF_8), AppRelease.class);
        if (r == null || !Versions.isValid(r.version)) throw new IOException("no valid version");
        if (r.fileName == null || r.fileName.contains("/") || r.fileName.contains("\\") || r.fileName.contains(".."))
            throw new IOException("bad file name");
        if (r.minVersion != null && !r.minVersion.isBlank() && !Versions.isValid(r.minVersion))
            throw new IOException("bad minimum version");
        if (r.signature == null || r.signature.isBlank()) throw new IOException("release is not signed");
        Path file = dir.resolve(r.fileName);
        if (!Files.isRegularFile(file)) throw new IOException(r.fileName + " is missing");
        if (Files.size(file) != r.size) throw new IOException(r.fileName + " size differs from the manifest");
        if (!ReleaseFiles.sha256(file).equalsIgnoreCase(r.sha256)) throw new IOException(r.fileName + " SHA-256 differs from the manifest");

        try (PreparedStatement ps = c.prepareStatement(
                "INSERT IGNORE INTO app_releases (version, release_date, min_version, file_name, file_size, sha256, " +
                "signature, notes_en, notes_ur, rollout, active) VALUES (?,?,?,?,?,?,?,?,?,?,1)")) {
            ps.setString(1, r.version.trim());
            ps.setDate(2, Date.valueOf(r.releaseDate == null || r.releaseDate.isBlank()
                    ? java.time.LocalDate.now().toString() : r.releaseDate));
            ps.setString(3, r.minVersion == null || r.minVersion.isBlank() ? null : r.minVersion.trim());
            ps.setString(4, r.fileName);
            ps.setLong(5, r.size);
            ps.setString(6, r.sha256.toLowerCase());
            ps.setString(7, r.signature.trim());
            ps.setString(8, r.notesEn);
            ps.setString(9, r.notesUr);
            ps.setString(10, r.rollout == null || r.rollout.isBlank() ? null : r.rollout.trim().toUpperCase());
            boolean added = ps.executeUpdate() > 0;
            if (added) {
                log.info("Release {} added from {}", r.version, manifest.getFileName());
                if (SessionManager.scope() != null)
                    AuditDAO.log(c, "RELEASE_ADD", "RELEASE", r.version, null, r.fileName, null);
            }
            return added;
        }
    }
}
