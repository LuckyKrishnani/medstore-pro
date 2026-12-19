package com.medstore.local;

import com.medstore.util.AppVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Backups of a "This PC only" shop: one .zip with the whole database folder, the bill photos and the
 * private settings (the database passwords that belong to that data). Made while the database is
 * stopped, so the copy is always complete.
 * <ul>
 *   <li>Automatic: before a new version first starts (an update) and once a day; the newest
 *       {@link #KEEP_AUTO} are kept in {@code %LOCALAPPDATA%\MedStore\local\backups}.</li>
 *   <li>By hand: Settings → Back up now / Restore, e.g. to move the shop to another PC.</li>
 * </ul>
 */
public final class LocalBackup {

    private static final Logger log = LoggerFactory.getLogger(LocalBackup.class);
    static final String MANIFEST = "medstore-backup.properties";
    static final String SETTINGS = "local-server.properties";
    public static final int KEEP_AUTO = 7;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm");

    private LocalBackup() {}

    public static Path backupsDir() { return LocalServer.home().resolve("backups"); }

    /** A file name such as MedStore-backup-2026-12-19_1830.zip. */
    public static String suggestedName() { return "MedStore-backup-" + LocalDateTime.now().format(STAMP) + ".zip"; }

    /**
     * Writes a backup of this PC's data to {@code target}. The database must be stopped
     * ({@link LocalServer#stop}); {@link LocalServer#backupNow} does that for a running app.
     */
    public static void create(Path target, String reason) throws IOException {
        Path home = LocalServer.home();
        if (!Files.isDirectory(LocalServer.dataDir())) throw new IOException("There is no data on this PC to back up yet.");
        if (LocalServer.isRunning()) throw new IOException("Stop the database before making a backup.");
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".part");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(tmp))) {
            Properties m = new Properties();
            m.setProperty("app.version", AppVersion.get());
            m.setProperty("created", LocalDateTime.now().toString());
            m.setProperty("reason", reason == null ? "" : reason);
            m.setProperty("branch.name", LocalServer.branchName());
            zip.putNextEntry(new ZipEntry(MANIFEST));
            m.store(zip, "MedStore backup");
            zip.closeEntry();
            addFile(zip, home.resolve(SETTINGS), SETTINGS);
            addTree(zip, LocalServer.dataDir(), "data/");
            addTree(zip, home.resolve("bill-scans"), "bill-scans/");
        } catch (IOException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        log.info("Backup written: {} ({} bytes, {})", target, Files.size(target), reason);
    }

    /** What a backup file holds (or an error if it is not a MedStore backup). */
    public static Properties describe(Path zipFile) throws IOException {
        Properties m = null;
        boolean settings = false, data = false;
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zipFile))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                String n = e.getName();
                if (n.equals(MANIFEST)) { m = new Properties(); m.load(in); }
                else if (n.equals(SETTINGS)) settings = true;
                else if (n.startsWith("data/")) data = true;
            }
        } catch (IOException e) {
            throw new IOException("This file is not a MedStore backup (it cannot be read as one).");
        }
        if (m == null || !settings || !data) throw new IOException("This file is not a MedStore backup.");
        return m;
    }

    /**
     * Replaces this PC's data with the backup. The database must be stopped. The data that was here
     * is first saved to the backups folder (so a wrong restore can be undone). This PC keeps its own
     * ports and its "share with other PCs" choice.
     */
    public static void restore(Path zipFile) throws IOException {
        describe(zipFile);
        if (LocalServer.isRunning()) throw new IOException("Stop the database before restoring.");
        Path home = LocalServer.home();
        Files.createDirectories(home);
        if (Files.isDirectory(LocalServer.dataDir())) {
            Files.createDirectories(backupsDir());
            create(backupsDir().resolve("before-restore-" + LocalDateTime.now().format(STAMP) + ".zip"), "before restore");
        }
        Path work = home.resolve("restore.tmp");
        deleteTree(work);
        Files.createDirectories(work);
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zipFile))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                Path out = work.resolve(e.getName()).normalize();
                if (!out.startsWith(work)) throw new IOException("The backup has a bad file name: " + e.getName());
                if (e.isDirectory()) { Files.createDirectories(out); continue; }
                Files.createDirectories(out.getParent());
                Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            }
        }

        // Settings: the database passwords and the shop's name come from the backup; ports and sharing stay this PC's
        Properties fromBackup = new Properties();
        try (InputStream in = Files.newInputStream(work.resolve(SETTINGS))) { fromBackup.load(in); }
        Properties merged = new Properties();
        merged.putAll(fromBackup);
        merged.remove("admin.initial");
        Properties mine = LocalServer.settings();
        for (String keep : new String[] { "db.port", "api.port", "share" }) {
            if (mine.getProperty(keep) != null) merged.setProperty(keep, mine.getProperty(keep));
        }

        deleteTree(LocalServer.dataDir());
        deleteTree(home.resolve("bill-scans"));
        Files.move(work.resolve("data"), LocalServer.dataDir());
        if (Files.isDirectory(work.resolve("bill-scans"))) Files.move(work.resolve("bill-scans"), home.resolve("bill-scans"));
        LocalServer.saveSettings(merged);
        deleteTree(work);
        log.info("Restored backup {}", zipFile);
    }

    /**
     * Before the database starts: a safety copy when this is a new app version (an update) or the last
     * automatic copy is a day old. Never stops the app from starting.
     */
    static void autoBackupIfDue(java.util.function.Consumer<String> status) {
        try {
            if (!Files.isDirectory(LocalServer.dataDir())) return;
            String last = LocalServer.settings().getProperty("last.version", "");
            boolean update = !last.isEmpty() && !last.equals(AppVersion.get());
            Path newest = newestAuto();
            boolean daily = newest == null
                    || Files.getLastModifiedTime(newest).toMillis() < System.currentTimeMillis() - 24L * 3600 * 1000;
            if (!update && !daily) return;
            status.accept(update ? "Saving a safety copy of your data before the update …" : "Saving today's safety copy of your data …");
            Files.createDirectories(backupsDir());
            String tag = update ? "auto-before-" + AppVersion.get() + "-" : "auto-daily-";
            create(backupsDir().resolve(tag + LocalDateTime.now().format(STAMP) + ".zip"),
                    update ? "before update " + last + " → " + AppVersion.get() : "daily");
            prune();
        } catch (Exception e) {
            log.warn("Automatic backup skipped: {}", e.getMessage());
        }
    }

    /** Automatic copies, newest first. */
    public static List<Path> autoBackups() throws IOException {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(backupsDir())) return out;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(backupsDir(), "auto-*.zip")) {
            for (Path p : ds) out.add(p);
        }
        out.sort(Comparator.comparing((Path p) -> {
            try { return Files.getLastModifiedTime(p).toMillis(); } catch (IOException e) { return 0L; }
        }).reversed());
        return out;
    }

    private static Path newestAuto() throws IOException {
        List<Path> all = autoBackups();
        return all.isEmpty() ? null : all.get(0);
    }

    static void prune() throws IOException {
        List<Path> all = autoBackups();
        for (int i = KEEP_AUTO; i < all.size(); i++) Files.deleteIfExists(all.get(i));
    }

    // ── zip helpers ──────────────────────────────────────────────────────────

    private static void addFile(ZipOutputStream zip, Path file, String name) throws IOException {
        if (!Files.isRegularFile(file)) return;
        zip.putNextEntry(new ZipEntry(name));
        Files.copy(file, zip);
        zip.closeEntry();
    }

    private static void addTree(ZipOutputStream zip, Path dir, String prefix) throws IOException {
        if (!Files.isDirectory(dir)) return;
        List<Path> files;
        try (var s = Files.walk(dir)) { files = s.filter(Files::isRegularFile).sorted().toList(); }
        for (Path f : files) {
            String rel = dir.relativize(f).toString().replace('\\', '/');
            if (rel.endsWith(".pid")) continue;           // left by a running server
            addFile(zip, f, prefix + rel);
        }
    }

    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (var s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
    }
}
