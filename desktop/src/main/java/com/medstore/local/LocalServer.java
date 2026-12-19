package com.medstore.local;

import com.medstore.remote.Remote;
import com.medstore.update.UpdateHome;
import com.medstore.util.AppVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;

/**
 * "This PC only" mode: runs MedStore's own server and a private MySQL database on this PC,
 * so no internet, domain or cloud server is needed.
 *
 * MySQL comes with the installed app (<install>/app/mysql). The server jar is built into this
 * app's jar, so an app update always brings the matching server. Data lives in
 * %LOCALAPPDATA%\MedStore\local\data. Both programs start with the app and stop when it closes.
 */
public final class LocalServer {

    private static final Logger log = LoggerFactory.getLogger(LocalServer.class);

    static final String SERVER_RESOURCE = "/local-server/medstore-server.jar";
    static final int DEFAULT_DB_PORT = 3317;
    static final int DEFAULT_API_PORT = 8090;

    private static Process db, api;
    private static Properties props;
    private static boolean hookAdded;

    private LocalServer() {}

    // ── Where things are ─────────────────────────────────────────────────────

    public static Path home() { return UpdateHome.dir().resolve("local"); }
    static Path propsFile()   { return home().resolve("local-server.properties"); }
    static Path dataDir()     { return home().resolve("data"); }
    static Path logsDir()     { return home().resolve("logs"); }

    /** MySQL folder that came with the installed app, or null (for example when run as a plain jar). */
    public static Path mysqlDir() {
        String p = System.getProperty("medstore.mysql.dir");
        if (p != null && !p.isBlank()) return hasMysqld(Paths.get(p)) ? Paths.get(p) : null;
        // Started by the launcher, the app runs on <install>/runtime; MySQL is in <install>/app/mysql.
        Path runtime = Paths.get(System.getProperty("java.home"));
        Path install = runtime.getParent();
        if (install != null && hasMysqld(install.resolve("app").resolve("mysql"))) return install.resolve("app").resolve("mysql");
        return null;
    }

    private static boolean hasMysqld(Path dir) {
        return dir != null && Files.isRegularFile(dir.resolve("bin").resolve(exe("mysqld")));
    }

    /** true if this copy of the app can run "This PC only" mode. */
    public static boolean isAvailable() {
        return mysqlDir() != null && LocalServer.class.getResource(SERVER_RESOURCE) != null;
    }

    /** true if this PC already has a MedStore database (its ADMIN password is already set). */
    public static boolean hasDatabase() { return isSetUp() && Files.isDirectory(dataDir()); }

    /** true once {@link #setup} has run on this PC. */
    public static boolean isSetUp() { return Files.isRegularFile(propsFile()); }

    public static int apiPort() { return intProp("api.port", DEFAULT_API_PORT); }
    public static boolean sharesWithOtherPcs() { return Boolean.parseBoolean(load().getProperty("share", "false")); }
    public static String baseUrl() { return "http://127.0.0.1:" + apiPort(); }

    // ── First-time setup ─────────────────────────────────────────────────────

    /** Saves the settings for a new local server. The database is created at the first {@link #start}. */
    public static void setup(String adminPassword, String branchName, boolean share) throws IOException {
        if (adminPassword == null || adminPassword.length() < 8) throw new IOException("The ADMIN password needs 8 or more characters.");
        Files.createDirectories(home());
        Properties p = new Properties();
        if (isSetUp()) p.putAll(load());
        p.setProperty("db.port", p.getProperty("db.port", String.valueOf(DEFAULT_DB_PORT)));
        p.setProperty("api.port", p.getProperty("api.port", String.valueOf(DEFAULT_API_PORT)));
        p.setProperty("db.password", p.getProperty("db.password", random(32)));
        p.setProperty("root.password", p.getProperty("root.password", random(32)));
        p.setProperty("jwt.secret", p.getProperty("jwt.secret", random(64)));
        p.setProperty("timezone", p.getProperty("timezone", "Asia/Karachi"));
        p.setProperty("branch.name", branchName == null || branchName.isBlank() ? "Head Office" : branchName.trim());
        p.setProperty("share", String.valueOf(share));
        if (!Files.isDirectory(dataDir())) p.setProperty("admin.initial", adminPassword);   // used once, removed after the first start
        save(p);
    }

    /** Lets other PCs in the shop connect (or not). Takes effect at the next start. */
    public static void setShare(boolean share) throws IOException {
        Properties p = load();
        p.setProperty("share", String.valueOf(share));
        save(p);
    }

    // ── Start / stop ─────────────────────────────────────────────────────────

    /**
     * Starts MySQL and the MedStore server (creating the database the first time) and waits until
     * the server answers. Call off the FX thread. {@code status} receives short progress messages.
     */
    public static synchronized void start(Consumer<String> status) throws IOException, InterruptedException {
        Path mysql = mysqlDir();
        if (mysql == null) throw new IOException("This copy of MedStore has no built-in database. Install it with the MedStore setup program.");
        Properties p = load();
        Files.createDirectories(logsDir());
        stopLeftovers();
        addShutdownHook();

        int dbPort = intProp("db.port", DEFAULT_DB_PORT), port = apiPort();
        if (!Files.isDirectory(dataDir())) {
            status.accept("Creating the database (first start, about a minute) …");
            initialize(mysql, p);
        } else {
            LocalBackup.autoBackupIfDue(status);   // safety copy before an update, and once a day
        }

        if (portOpen(dbPort)) throw new IOException("Port " + dbPort + " is used by another program. Close it, or restart the PC.");
        status.accept("Starting the database …");
        db = new ProcessBuilder(exePath(mysql, "mysqld"), "--no-defaults",
                "--basedir=" + mysql, "--datadir=" + dataDir(), "--port=" + dbPort,
                "--bind-address=127.0.0.1", "--mysqlx=OFF",
                "--character-set-server=utf8mb4", "--collation-server=utf8mb4_unicode_ci", "--console")
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(logsDir().resolve("mysql.log").toFile()))
                .start();
        savePids();
        waitFor(() -> portOpen(dbPort), db, 90, "The database did not start. See " + logsDir().resolve("mysql.log"));

        if (portOpen(port)) throw new IOException("Port " + port + " is used by another program. Close it, or restart the PC.");
        status.accept("Starting MedStore …");
        Path jar = serverJar();
        Path java = Paths.get(System.getProperty("java.home"), "bin", exe("java"));
        ProcessBuilder pb = new ProcessBuilder(java.toString(), "-Xmx512m",
                "-Dserver.config=" + home().resolve("none.properties"), "-jar", jar.toString())
                .directory(home().toFile())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(logsDir().resolve("server.log").toFile()));
        Map<String, String> env = pb.environment();
        env.keySet().removeIf(k -> k.startsWith("DB_") || k.startsWith("JWT_") || k.equals("PORT") || k.equals("BIND_HOST")
                || k.startsWith("MAIN_BRANCH") || k.startsWith("ADMIN_") || k.startsWith("RELEASES_") || k.startsWith("BILL_SCANS"));
        env.put("DB_HOST", "127.0.0.1");
        env.put("DB_PORT", String.valueOf(dbPort));
        env.put("DB_NAME", "medstore");
        env.put("DB_USER", "medstore");
        env.put("DB_PASSWORD", p.getProperty("db.password"));
        env.put("DB_SSL_MODE", "DISABLED");
        env.put("JWT_SECRET", p.getProperty("jwt.secret"));
        env.put("PORT", String.valueOf(port));
        if (!sharesWithOtherPcs()) env.put("BIND_HOST", "127.0.0.1");
        env.put("MAIN_BRANCH", "BR001");
        env.put("MAIN_BRANCH_NAME", p.getProperty("branch.name", "Head Office"));
        env.put("STORE_TIMEZONE", p.getProperty("timezone", "Asia/Karachi"));
        env.put("RELEASES_DIR", home().resolve("releases").toString());
        env.put("BILL_SCANS_DIR", home().resolve("bill-scans").toString());
        String initial = p.getProperty("admin.initial", "");
        if (!initial.isEmpty()) env.put("ADMIN_INITIAL_PASSWORD", initial);
        Files.createDirectories(home().resolve("releases"));
        Files.createDirectories(home().resolve("bill-scans"));
        api = pb.start();
        savePids();

        Remote.setBaseUrl(baseUrl());
        waitFor(Remote::ping, api, 300, "MedStore did not start. See " + logsDir().resolve("server.log"));
        if (!initial.isEmpty()) p.remove("admin.initial");   // ADMIN now exists; never keep the first password on disk
        p.setProperty("last.version", AppVersion.get());     // the next start with another version is an update
        save(p);
        log.info("Local server running at {} (shared with other PCs: {})", baseUrl(), sharesWithOtherPcs());
    }

    /** Stops the server and the database. Safe to call more than once. */
    public static synchronized void stop() {
        if (api != null && api.isAlive()) {
            api.destroy();
            try { api.waitFor(10, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            if (api.isAlive()) api.destroyForcibly();
        }
        api = null;
        if (db != null && db.isAlive()) {
            Path mysql = mysqlDir();
            try {
                if (mysql != null) {
                    Process s = new ProcessBuilder(exePath(mysql, "mysqladmin"), "--no-defaults", "-uroot",
                            "-p" + load().getProperty("root.password", ""), "-h127.0.0.1",
                            "-P" + intProp("db.port", DEFAULT_DB_PORT), "shutdown")
                            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                    s.waitFor(20, java.util.concurrent.TimeUnit.SECONDS);
                }
                if (!db.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) db.destroyForcibly();
            } catch (Exception e) {
                log.warn("Database shutdown: {}", e.getMessage());
                db.destroyForcibly();
            }
        }
        db = null;
        try { Files.deleteIfExists(home().resolve("pids")); } catch (IOException ignored) { }
    }

    /** true while this app's database or server is running. */
    public static synchronized boolean isRunning() {
        return (db != null && db.isAlive()) || (api != null && api.isAlive());
    }

    /**
     * Settings → Back up now: pauses MedStore for a few seconds (the database must be stopped for a
     * complete copy), writes the backup, and starts again. Call off the FX thread.
     */
    public static synchronized void backupNow(Path target, Consumer<String> status) throws IOException, InterruptedException {
        status.accept("Pausing MedStore …");
        stop();
        try {
            status.accept("Saving the backup …");
            LocalBackup.create(target, "by hand");
        } finally {
            start(status);
        }
    }

    /** Settings → Restore: stops MedStore and replaces this PC's data. The app must be opened again after. */
    public static synchronized void restoreAndStop(Path backup, Consumer<String> status) throws IOException {
        LocalBackup.describe(backup);
        status.accept("Stopping MedStore …");
        stop();
        status.accept("Restoring the backup …");
        LocalBackup.restore(backup);
    }

    static String branchName() { return load().getProperty("branch.name", "Head Office"); }

    /** A copy of the private settings. */
    static Properties settings() { Properties c = new Properties(); c.putAll(load()); return c; }

    static void saveSettings(Properties p) throws IOException { save(p); }

    /** Reads the settings file again next time (tests switch between homes). */
    static synchronized void forgetSettings() { props = null; }

    /** This PC's addresses on the shop network, for the other PCs to type (e.g. http://192.168.1.5:8090). */
    public static List<String> networkAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress())
                        out.add("http://" + a.getHostAddress() + ":" + apiPort());
                }
            }
        } catch (Exception e) {
            log.debug("Cannot list network addresses: {}", e.getMessage());
        }
        return out;
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    /** Creates the MySQL data folder, the medstore database and its user (first start only). */
    private static void initialize(Path mysql, Properties p) throws IOException, InterruptedException {
        Path init = home().resolve("init.sql");
        String dbPw = p.getProperty("db.password"), rootPw = p.getProperty("root.password");
        Files.writeString(init, String.join("\n",
                "ALTER USER 'root'@'localhost' IDENTIFIED BY '" + rootPw + "';",
                "CREATE USER 'root'@'127.0.0.1' IDENTIFIED BY '" + rootPw + "';",
                "GRANT ALL PRIVILEGES ON *.* TO 'root'@'127.0.0.1' WITH GRANT OPTION;",
                "CREATE DATABASE medstore CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;",
                "CREATE USER 'medstore'@'localhost' IDENTIFIED BY '" + dbPw + "';",
                "CREATE USER 'medstore'@'127.0.0.1' IDENTIFIED BY '" + dbPw + "';",
                "GRANT ALL PRIVILEGES ON medstore.* TO 'medstore'@'localhost';",
                "GRANT ALL PRIVILEGES ON medstore.* TO 'medstore'@'127.0.0.1';",
                "FLUSH PRIVILEGES;", ""), StandardCharsets.US_ASCII);
        try {
            Process ini = new ProcessBuilder(exePath(mysql, "mysqld"), "--no-defaults", "--initialize-insecure",
                    "--basedir=" + mysql, "--datadir=" + dataDir(), "--init-file=" + init, "--console")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(logsDir().resolve("mysql-init.log").toFile()))
                    .start();
            if (!ini.waitFor(5, java.util.concurrent.TimeUnit.MINUTES)) { ini.destroyForcibly(); throw new IOException("Creating the database took too long."); }
            if (ini.exitValue() != 0) {
                deleteTree(dataDir());
                throw new IOException("Creating the database failed. See " + logsDir().resolve("mysql-init.log"));
            }
        } finally {
            Files.deleteIfExists(init);       // holds passwords
        }
    }

    /** The server jar built into this app, copied out once per app version. */
    static Path serverJar() throws IOException {
        Path dir = home().resolve("server");
        Files.createDirectories(dir);
        Path jar = dir.resolve("medstore-server-" + AppVersion.get() + ".jar");
        java.net.URL res = LocalServer.class.getResource(SERVER_RESOURCE);
        long want = -1;
        if (res != null) { try { want = res.openConnection().getContentLengthLong(); } catch (IOException ignored) { } }
        // Copied out again when missing, or when a rebuilt app with the same version number carries another server
        if (!Files.isRegularFile(jar) || (want > 0 && Files.size(jar) != want)) {
            try (InputStream in = LocalServer.class.getResourceAsStream(SERVER_RESOURCE)) {
                if (in == null) throw new IOException("This copy of MedStore has no built-in server.");
                Path tmp = dir.resolve("server.tmp");
                Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp, jar, StandardCopyOption.REPLACE_EXISTING);
            }
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "medstore-server-*.jar")) {
                for (Path old : ds) if (!old.equals(jar)) Files.deleteIfExists(old);
            }
        }
        return jar;
    }

    interface Check { boolean ok() throws Exception; }

    private static void waitFor(Check check, Process proc, int seconds, String failure) throws IOException, InterruptedException {
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < end) {
            try { if (check.ok()) return; } catch (Exception ignored) { }
            if (!proc.isAlive()) throw new IOException(failure);
            Thread.sleep(500);
        }
        throw new IOException(failure);
    }

    static boolean portOpen(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** After a crash: stops the database and server this app started last time. */
    private static void stopLeftovers() {
        Path f = home().resolve("pids");
        if (!Files.isRegularFile(f)) return;
        try {
            for (String line : Files.readAllLines(f)) {
                if (line.isBlank()) continue;
                ProcessHandle.of(Long.parseLong(line.trim())).ifPresent(h -> {
                    String cmd = h.info().command().orElse("").toLowerCase();
                    if (cmd.endsWith("mysqld.exe") || cmd.endsWith("mysqld") || cmd.endsWith("java.exe") || cmd.endsWith("java")) {
                        log.info("Stopping a MedStore process left from last time: {}", cmd);
                        h.destroyForcibly();
                        try { h.onExit().get(20, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) { }
                    }
                });
            }
            Files.deleteIfExists(f);
        } catch (Exception e) {
            log.warn("Cannot check old processes: {}", e.getMessage());
        }
    }

    private static void savePids() throws IOException {
        StringBuilder b = new StringBuilder();
        if (db != null) b.append(db.pid()).append('\n');
        if (api != null) b.append(api.pid()).append('\n');
        Files.writeString(home().resolve("pids"), b.toString());
    }

    private static void addShutdownHook() {
        if (hookAdded) return;
        hookAdded = true;
        Runtime.getRuntime().addShutdownHook(new Thread(LocalServer::stop, "local-server-stop"));
    }

    private static synchronized Properties load() {
        if (props != null) return props;
        Properties p = new Properties();
        if (Files.isRegularFile(propsFile())) {
            try (InputStream in = Files.newInputStream(propsFile())) { p.load(in); }
            catch (IOException e) { log.warn("Cannot read {}: {}", propsFile(), e.getMessage()); }
        }
        props = p;
        return p;
    }

    private static synchronized void save(Properties p) throws IOException {
        Files.createDirectories(home());
        Path tmp = home().resolve("local-server.properties.tmp");
        try (OutputStream out = Files.newOutputStream(tmp)) { p.store(out, "MedStore local server (private: holds passwords)"); }
        Files.move(tmp, propsFile(), StandardCopyOption.REPLACE_EXISTING);
        props = p;
    }

    private static int intProp(String key, int def) {
        try { return Integer.parseInt(load().getProperty(key, String.valueOf(def)).trim()); }
        catch (NumberFormatException e) { return def; }
    }

    static String random(int n) {
        String chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) b.append(chars.charAt(r.nextInt(chars.length())));
        return b.toString();
    }

    private static boolean windows() { return System.getProperty("os.name", "").toLowerCase().contains("win"); }
    private static String exe(String name) { return windows() ? name + ".exe" : name; }
    private static String exePath(Path mysql, String name) { return mysql.resolve("bin").resolve(exe(name)).toString(); }

    private static void deleteTree(Path dir) {
        if (!Files.exists(dir)) return;
        try (var s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(x -> { try { Files.delete(x); } catch (IOException ignored) { } });
        } catch (IOException ignored) { }
    }
}
