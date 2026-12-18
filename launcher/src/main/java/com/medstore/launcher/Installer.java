package com.medstore.launcher;

import com.medstore.update.AppRelease;
import com.medstore.update.ReleaseFiles;
import com.medstore.update.Versions;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.PublicKey;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Keeps the installed app versions in {@code <home>/versions/<version>/medstore-desktop.jar}
 * and the launcher state in {@code <home>/launcher.properties}:
 *   current   the version that starts
 *   previous  the version before it (kept for rollback)
 *   pending   a just-installed version that has not yet run for {@link #CONFIRM_MS}
 *   crashes   failed starts of the pending version
 *   bad       versions rolled back after crashing; never installed again
 */
public final class Installer {

    public static final String JAR = "medstore-desktop.jar";
    /** A start that lasts this long (or ends normally) proves a new version works. */
    public static final long CONFIRM_MS = 90_000;
    /** Rolled back after this many failed starts. */
    public static final int MAX_CRASHES = 2;

    /** Downloads one release file. */
    public interface Fetcher {
        void fetch(AppRelease r, OutputStream out) throws IOException;
    }

    private final Path home, versions, stateFile;
    private final PublicKey releaseKey;
    private final Properties state = new Properties();
    private final LauncherLog log;

    public Installer(Path home, PublicKey releaseKey, LauncherLog log) throws IOException {
        this.home = home;
        this.versions = home.resolve("versions");
        this.stateFile = home.resolve("launcher.properties");
        this.releaseKey = releaseKey;
        this.log = log;
        Files.createDirectories(versions);
        if (Files.isRegularFile(stateFile)) try (InputStream in = Files.newInputStream(stateFile)) { state.load(in); }
    }

    public String current()  { return state.getProperty("current", ""); }
    public String previous() { return state.getProperty("previous", ""); }
    public String pending()  { return state.getProperty("pending", ""); }
    public int crashes()     { return Integer.parseInt(state.getProperty("crashes", "0")); }
    public Set<String> bad() {
        Set<String> s = new LinkedHashSet<>();
        for (String v : state.getProperty("bad", "").split(",")) if (!v.isBlank()) s.add(v.trim());
        return s;
    }

    public Path jarOf(String version) { return versions.resolve(version).resolve(JAR); }

    public boolean hasCurrent() { return !current().isEmpty() && Files.isRegularFile(jarOf(current())); }

    /**
     * First start (or a damaged install): copies the app jar that came with the installer.
     * @return true if a version is ready to start
     */
    public boolean seed(Path bundledJar) throws IOException {
        if (hasCurrent()) {
            upgradeFromSetup(bundledJar);
            return true;
        }
        if (bundledJar == null || !Files.isRegularFile(bundledJar)) {
            if (!previous().isEmpty() && Files.isRegularFile(jarOf(previous()))) {
                log.info("Current version missing; using previous " + previous());
                set("current", previous()); set("previous", ""); save();
                return true;
            }
            return false;
        }
        String v = versionOf(bundledJar);
        Path target = jarOf(v);
        Files.createDirectories(target.getParent());
        Files.copy(bundledJar, target, StandardCopyOption.REPLACE_EXISTING);
        set("current", v); set("pending", ""); set("crashes", "0");
        save();
        log.info("Installed bundled version " + v);
        return true;
    }

    /**
     * A newer setup was installed over an older version: start the version that came with it.
     * An older setup never replaces a newer version (it may have arrived as an update).
     */
    private void upgradeFromSetup(Path bundledJar) {
        if (bundledJar == null || !Files.isRegularFile(bundledJar)) return;
        try {
            String v = versionOf(bundledJar);
            if (Versions.compare(v, current()) <= 0) return;
            Path target = jarOf(v);
            Files.createDirectories(target.getParent());
            Files.copy(bundledJar, target, StandardCopyOption.REPLACE_EXISTING);
            set("previous", current()); set("current", v); set("pending", ""); set("crashes", "0");
            save();
            log.info("Installed version " + v + " from the setup program");
        } catch (IOException e) {
            log.error("Cannot use the version that came with the setup: " + e.getMessage());
        }
    }

    /** Should the launcher act on this answer of /api/app/latest? */
    public boolean wants(AppRelease r) {
        if (r == null || r.version == null || r.version.isBlank() || !Versions.isValid(r.version)) return false;
        if (r.version.equals(current())) return false;
        if (bad().contains(r.version)) {
            log.info("Skipping " + r.version + ": it was rolled back after crashing");
            return false;
        }
        return true;
    }

    /**
     * Installs {@code r} (downloading it unless that exact file is already here) and makes it
     * current. The file must match the size, SHA-256 and Ed25519 signature, or nothing changes.
     *
     * @throws IOException with the reason when the update is refused
     */
    public void install(AppRelease r, Fetcher fetcher) throws IOException {
        Path target = jarOf(r.version);
        boolean have = Files.isRegularFile(target) && verified(target, r) == null;
        if (!have) {
            Path part = versions.resolve(r.version + ".part");
            try {
                try (OutputStream out = Files.newOutputStream(part)) { fetcher.fetch(r, out); }
                String problem = verified(part, r);
                if (problem != null) {
                    String msg = "Update " + r.version + " refused: " + problem;
                    log.error(msg);
                    throw new IOException(msg);
                }
                Files.createDirectories(target.getParent());
                Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(part);
            }
        }
        String old = current();
        set("previous", old);
        set("current", r.version);
        set("pending", r.version);
        set("crashes", "0");
        save();
        log.info((r.downgrade ? "Went back from " : "Updated from ") + old + " to " + r.version);
        prune();
    }

    /** null when the file is genuine, else what is wrong. */
    String verified(Path file, AppRelease r) throws IOException {
        if (Files.size(file) != r.size) return "size " + Files.size(file) + " instead of " + r.size;
        if (r.sha256 == null || !ReleaseFiles.sha256(file).equalsIgnoreCase(r.sha256)) return "SHA-256 does not match";
        if (!ReleaseFiles.verify(file, r.signature, releaseKey)) return "signature is not valid";
        return null;
    }

    /**
     * Called after each run of the app.
     * @return true if the launcher rolled back and should start the (now current) previous version
     */
    public boolean afterRun(int exitCode, long elapsedMs) throws IOException {
        String p = pending();
        if (p.isEmpty() || !p.equals(current())) return false;
        boolean failed = exitCode != 0 && exitCode != com.medstore.update.UpdateHome.EXIT_RESTART_FOR_UPDATE
                && elapsedMs < CONFIRM_MS;
        if (!failed) {
            set("pending", ""); set("crashes", "0"); save();
            return false;
        }
        int n = crashes() + 1;
        set("crashes", String.valueOf(n));
        log.error("Version " + p + " failed to start (exit code " + exitCode + ", try " + n + " of " + MAX_CRASHES + ")");
        if (n >= MAX_CRASHES && !previous().isEmpty() && Files.isRegularFile(jarOf(previous()))) {
            Set<String> bad = bad();
            bad.add(p);
            set("bad", String.join(",", bad));
            set("current", previous());
            set("previous", "");
            set("pending", "");
            set("crashes", "0");
            save();
            log.error("Rolled back from " + p + " to " + current());
            return true;
        }
        save();
        return false;
    }

    /** Keeps only the current and previous versions. */
    private void prune() {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(versions)) {
            for (Path d : ds) {
                String name = d.getFileName().toString();
                if (!Files.isDirectory(d) || name.equals(current()) || name.equals(previous())) continue;
                try (Stream<Path> walk = Files.walk(d)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(x -> x.toFile().delete());
                }
            }
        } catch (IOException e) {
            log.info("Could not remove old versions: " + e.getMessage());
        }
    }

    static String versionOf(Path jar) throws IOException {
        try (JarFile jf = new JarFile(jar.toFile())) {
            String v = jf.getManifest() == null ? null
                    : jf.getManifest().getMainAttributes().getValue("Implementation-Version");
            if (v == null || !Versions.isValid(v)) throw new IOException(jar.getFileName() + " has no version in its manifest");
            return v.trim();
        }
    }

    private void set(String k, String v) { state.setProperty(k, v == null ? "" : v); }

    private void save() throws IOException {
        Path tmp = home.resolve("launcher.properties.tmp");
        try (OutputStream out = Files.newOutputStream(tmp)) { state.store(out, "MedStore launcher state"); }
        Files.move(tmp, stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
