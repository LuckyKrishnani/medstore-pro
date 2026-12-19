package com.medstore.launcher;

import com.medstore.update.AppRelease;
import com.medstore.update.ReleaseFiles;
import com.medstore.update.UpdateHome;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * What the MedStore desktop shortcut starts. It
 *  1. asks the server for the newest release for this PC's branch (5–10 s at most;
 *     offline it simply starts the version it has),
 *  2. downloads it with a progress bar and installs it only if size, SHA-256 and the
 *     Ed25519 signature are right,
 *  3. starts the app and waits; a new version that fails to start twice is rolled back,
 *  4. starts the app again when it exits with code 3 ("restart and update").
 */
public final class Launcher {

    private Launcher() {}

    public static void main(String[] args) throws Exception {
        boolean noUpdate = List.of(args).contains("--no-update");
        Path home = UpdateHome.dir();
        Files.createDirectories(home);
        LauncherLog log = new LauncherLog(home);
        PublicKey key = releaseKey(log);
        Installer inst = new Installer(home, key, log);

        if (!inst.seed(bundledJar())) {
            log.error("No MedStore version is installed and none came with the launcher");
            ProgressWindow.message("MedStore", "MedStore is not installed correctly. Please run the setup again.");
            System.exit(1);
        }

        boolean checkUpdates = !noUpdate && key != null;
        while (true) {
            if (checkUpdates) update(inst, home, log);
            checkUpdates = !noUpdate && key != null;

            String version = inst.current();
            long start = System.currentTimeMillis();
            int code = runApp(inst.jarOf(version), home, log);
            long elapsed = System.currentTimeMillis() - start;
            log.info("MedStore " + version + " exited with code " + code + " after " + elapsed / 1000 + " s");

            if (inst.afterRun(code, elapsed)) {
                ProgressWindow.message("MedStore",
                        "MedStore " + version + " could not start, so the previous version (" + inst.current()
                        + ") has been put back.");
                checkUpdates = false;
                continue;
            }
            if (code == UpdateHome.EXIT_RESTART_FOR_UPDATE) continue;            // restart and update
            if (version.equals(inst.pending()) && inst.crashes() == 1) { checkUpdates = false; continue; } // try once more
            System.exit(code);
        }
    }

    /** Checks the server and installs a different release if one is offered. Never throws. */
    static void update(Installer inst, Path home, LauncherLog log) {
        if ("local".equals(config(home, "mode"))) { updateFromGitHub(inst, log); return; }
        String url = serverUrl(home);
        if (url.isEmpty()) { log.info("No server address yet; starting without update check"); return; }
        AppRelease r;
        try {
            r = new UpdateClient(url).latest(UpdateHome.lastBranch(), inst.current());
        } catch (Exception e) {
            log.info("Update check skipped (offline?): " + e.getMessage());
            return;
        }
        if (!inst.wants(r)) return;
        ProgressWindow win = new ProgressWindow();
        String what = r.downgrade ? "Going back to MedStore " + r.version : "Downloading MedStore " + r.version;
        win.show(what + " …");
        try {
            UpdateClient client = new UpdateClient(url);
            inst.install(r, (rel, out) -> client.download(rel, out, done -> win.progress(done, rel.size, what + " …")));
        } catch (IOException e) {
            if (e.getMessage() == null || !e.getMessage().contains("refused")) log.error("Update failed: " + e.getMessage());
        } finally {
            win.close();
        }
    }

    private static int runApp(Path jar, Path home, LauncherLog log) throws InterruptedException {
        String javaHome = System.getProperty("java.home");
        String exe = new File(javaHome, "bin" + File.separator + (isWindows() ? "javaw.exe" : "java")).getPath();
        List<String> cmd = new ArrayList<>(List.of(exe,
                "-Dapp.dir=" + home,
                "-Dmedstore.home=" + home,
                "-D" + UpdateHome.LAUNCHER_PROPERTY + "=true",
                "-jar", jar.toString()));
        try {
            Path out = home.resolve("logs").resolve("app-console.log");
            Files.createDirectories(out.getParent());
            Process p = new ProcessBuilder(cmd).directory(home.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.to(out.toFile()))
                    .start();
            return p.waitFor();
        } catch (IOException e) {
            log.error("Cannot start " + jar + ": " + e.getMessage());
            return 1;
        }
    }

    /** api.url from the app's own settings file in the MedStore folder. */
    static String serverUrl(Path home) {
        return config(home, "api.url");
    }

    /** A value from the app settings file (blank if missing). */
    static String config(Path home, String key) {
        Path f = home.resolve("config").resolve("app.properties");
        if (!Files.isRegularFile(f)) return "";
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(f)) { p.load(in); } catch (IOException e) { return ""; }
        return p.getProperty(key, "").trim();
    }

    /** "This PC only" installs: installs a newer signed release from GitHub. Never throws. */
    static void updateFromGitHub(Installer inst, LauncherLog log) {
        AppRelease r;
        GitHubUpdates gh = new GitHubUpdates();
        try {
            r = gh.latest();
        } catch (Exception e) {
            log.info("Update check skipped (offline?): " + e.getMessage());
            return;
        }
        if (r == null || !inst.wants(r) || com.medstore.update.Versions.compare(r.version, inst.current()) <= 0) return;
        ProgressWindow win = new ProgressWindow();
        String what = "Downloading MedStore " + r.version;
        win.show(what + " …");
        try {
            inst.install(r, (rel, out) -> gh.download(rel, out, done -> win.progress(done, rel.size, what + " …")));
        } catch (IOException e) {
            if (e.getMessage() == null || !e.getMessage().contains("refused")) log.error("Update failed: " + e.getMessage());
        } finally {
            win.close();
        }
    }

    /** The app jar that came with the installer, next to this launcher's jar. */
    private static Path bundledJar() {
        try {
            Path me = Paths.get(Launcher.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path dir = Files.isDirectory(me) ? me : me.getParent();
            Path jar = dir.resolve(Installer.JAR);
            return Files.isRegularFile(jar) ? jar : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Public half of the release key, built into the launcher. Without it updates are off. */
    static PublicKey releaseKey(LauncherLog log) {
        try (InputStream in = Launcher.class.getResourceAsStream("/release-public.key")) {
            if (in == null) { log.error("No release key in the launcher: automatic updates are off"); return null; }
            return ReleaseFiles.publicKey(new String(in.readAllBytes(), StandardCharsets.US_ASCII));
        } catch (Exception e) {
            log.error("Release key unreadable: " + e.getMessage());
            return null;
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().startsWith("win");
    }
}
