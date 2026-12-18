package com.medstore.launcher;

import com.medstore.update.AppRelease;
import com.medstore.update.ReleaseFiles;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

class InstallerTest {

    @TempDir Path tmp;
    KeyPair key, otherKey;
    Path home, store;
    LauncherLog log;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("Ed25519");
        key = g.generateKeyPair();
        otherKey = g.generateKeyPair();
        home = tmp.resolve("home");
        store = tmp.resolve("server");
        Files.createDirectories(store);
        log = new LauncherLog(home);
    }

    private Path appJar(String version) throws IOException {
        Path j = store.resolve("app-" + version + ".jar");
        Manifest m = new Manifest();
        m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        m.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, version);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(j), m)) { out.flush(); }
        return j;
    }

    private AppRelease release(String version, KeyPair signer) throws Exception {
        Path j = appJar(version);
        AppRelease r = new AppRelease();
        r.version = version;
        r.size = Files.size(j);
        r.sha256 = ReleaseFiles.sha256(j);
        r.signature = ReleaseFiles.sign(j, signer.getPrivate());
        return r;
    }

    private Installer.Fetcher from(String version) {
        return (r, out) -> Files.copy(store.resolve("app-" + version + ".jar"), out);
    }

    private Installer installer() throws IOException { return new Installer(home, key.getPublic(), log); }

    @Test
    void seedsBundledVersion() throws Exception {
        Installer i = installer();
        assertTrue(i.seed(appJar("2.0.0")));
        assertEquals("2.0.0", i.current());
        assertTrue(Files.isRegularFile(i.jarOf("2.0.0")));
        assertEquals("2.0.0", installer().current());
    }

    /** A newer setup installed over an older version starts the newer one. */
    @Test
    void newerSetupReplacesOlderVersion() throws Exception {
        installer().seed(appJar("2.0.0"));
        Installer i = installer();
        assertTrue(i.seed(appJar("2.1.0")));
        assertEquals("2.1.0", i.current());
        assertEquals("2.0.0", i.previous());
        assertTrue(Files.isRegularFile(i.jarOf("2.1.0")));
    }

    /** An older setup never replaces a newer version that arrived as an update. */
    @Test
    void olderSetupKeepsNewerVersion() throws Exception {
        installer().seed(appJar("2.2.0"));
        Installer i = installer();
        assertTrue(i.seed(appJar("2.1.0")));
        assertEquals("2.2.0", i.current());
        assertFalse(Files.exists(i.jarOf("2.1.0")));
    }

    /** UP-02: a newer signed release is installed and the old one kept as previous. */
    @Test
    void installsSignedUpdate() throws Exception {
        Installer i = installer();
        i.seed(appJar("2.0.0"));
        AppRelease r = release("2.1.0", key);
        assertTrue(i.wants(r));
        i.install(r, from("2.1.0"));
        assertEquals("2.1.0", i.current());
        assertEquals("2.0.0", i.previous());
        assertEquals("2.1.0", i.pending());
        assertFalse(i.wants(r));
        assertFalse(i.afterRun(0, 5_000));          // closed normally: confirmed
        assertEquals("", i.pending());
    }

    /** UP-06: corrupt download, wrong signature or wrong size change nothing. */
    @Test
    void refusesCorruptOrWronglySigned() throws Exception {
        Installer i = installer();
        i.seed(appJar("2.0.0"));
        AppRelease wrongKey = release("2.1.0", otherKey);
        IOException e = assertThrows(IOException.class, () -> i.install(wrongKey, from("2.1.0")));
        assertTrue(e.getMessage().contains("signature"), e.getMessage());

        AppRelease good = release("2.1.0", key);
        Installer.Fetcher corrupt = (r, out) -> { byte[] b = Files.readAllBytes(store.resolve("app-2.1.0.jar")); b[b.length / 2] ^= 1; out.write(b); };
        e = assertThrows(IOException.class, () -> i.install(good, corrupt));
        assertTrue(e.getMessage().contains("SHA-256"), e.getMessage());

        Installer.Fetcher shortFile = (r, out) -> out.write(new byte[3]);
        assertThrows(IOException.class, () -> i.install(good, shortFile));

        assertEquals("2.0.0", i.current());
        assertFalse(Files.exists(i.jarOf("2.1.0")));
        assertFalse(Files.exists(home.resolve("versions").resolve("2.1.0.part")));
        assertTrue(Files.readString(log.file()).contains("refused"));
    }

    /** UP-07: two failed starts of a new version put the previous one back, and it is not offered again. */
    @Test
    void rollsBackAfterTwoCrashes() throws Exception {
        Installer i = installer();
        i.seed(appJar("2.0.0"));
        AppRelease r = release("2.1.0", key);
        i.install(r, from("2.1.0"));
        assertFalse(i.afterRun(1, 3_000));
        assertEquals(1, i.crashes());
        assertTrue(i.afterRun(1, 3_000));
        assertEquals("2.0.0", i.current());
        assertTrue(i.bad().contains("2.1.0"));
        assertFalse(i.wants(r));
        assertFalse(installer().wants(r));            // remembered across starts
    }

    /** A version that ran past the confirmation time is not rolled back by a later crash. */
    @Test
    void confirmedVersionStays() throws Exception {
        Installer i = installer();
        i.seed(appJar("2.0.0"));
        i.install(release("2.1.0", key), from("2.1.0"));
        assertFalse(i.afterRun(1, Installer.CONFIRM_MS + 1));
        assertFalse(i.afterRun(1, 1_000));
        assertFalse(i.afterRun(1, 1_000));
        assertEquals("2.1.0", i.current());
    }

    /** UP-09: when the server offers an older version (newer one withdrawn) the kept copy is reused. */
    @Test
    void goesBackWhenReleaseWithdrawn() throws Exception {
        Installer i = installer();
        i.seed(appJar("2.0.0"));
        AppRelease oldRel = release("2.0.0", key);       // the server's copy of 2.0.0 (same bytes as bundled)
        i.install(release("2.1.0", key), from("2.1.0"));
        i.afterRun(0, 100_000);
        oldRel.downgrade = true;
        assertTrue(i.wants(oldRel));
        Installer.Fetcher none = (r, out) -> fail("should reuse the kept copy");
        i.install(oldRel, none);
        assertEquals("2.0.0", i.current());
        assertEquals("2.1.0", i.previous());
    }

    @Test
    void restartCodeIsNotACrash() throws Exception {
        Installer i = installer();
        i.seed(appJar("2.0.0"));
        i.install(release("2.1.0", key), from("2.1.0"));
        assertFalse(i.afterRun(com.medstore.update.UpdateHome.EXIT_RESTART_FOR_UPDATE, 1_000));
        assertEquals(0, i.crashes());
        assertEquals("2.1.0", i.current());
    }
}
