package com.medstore.local;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Backups of "This PC only" data, without a real database (files stand in for MySQL's). */
class LocalBackupTest {

    @TempDir Path tmp;

    @AfterEach
    void clear() {
        System.clearProperty("medstore.home");
        LocalServer.forgetSettings();
    }

    private Path shop(String name, String dbPort, String password, String table) throws IOException {
        Path home = tmp.resolve(name);
        System.setProperty("medstore.home", home.toString());
        LocalServer.forgetSettings();
        Path local = Files.createDirectories(home.resolve("local"));
        Files.createDirectories(local.resolve("data").resolve("medstore"));
        Files.writeString(local.resolve("data").resolve("medstore").resolve("bills.ibd"), table);
        Files.writeString(local.resolve("data").resolve("PC.pid"), "123");
        Files.createDirectories(local.resolve("bill-scans"));
        Files.writeString(local.resolve("bill-scans").resolve("scan1.jpg"), "photo");
        Properties p = new Properties();
        p.setProperty("db.port", dbPort);
        p.setProperty("api.port", "8090");
        p.setProperty("db.password", password);
        p.setProperty("root.password", password + "-root");
        p.setProperty("branch.name", name);
        p.setProperty("share", "false");
        try (var out = Files.newOutputStream(local.resolve("local-server.properties"))) { p.store(out, null); }
        return local;
    }

    @Test
    void backupThenRestoreOnAnotherPcBringsTheDataAndItsPasswords() throws Exception {
        shop("Old PC", "3317", "oldpass", "old bills");
        Path zip = tmp.resolve("move.zip");
        LocalBackup.create(zip, "by hand");
        Properties info = LocalBackup.describe(zip);
        assertEquals("Old PC", info.getProperty("branch.name"));
        assertEquals("by hand", info.getProperty("reason"));

        Path newPc = shop("New PC", "3399", "newpass", "empty");
        LocalBackup.restore(zip);
        assertEquals("old bills", Files.readString(newPc.resolve("data/medstore/bills.ibd")));
        assertEquals("photo", Files.readString(newPc.resolve("bill-scans/scan1.jpg")));
        assertFalse(Files.exists(newPc.resolve("data/PC.pid")), "pid files are not copied");
        LocalServer.forgetSettings();
        Properties s = LocalServer.settings();
        assertEquals("oldpass", s.getProperty("db.password"), "the passwords that belong to the data");
        assertEquals("Old PC", s.getProperty("branch.name"));
        assertEquals("3399", s.getProperty("db.port"), "this PC keeps its own ports");
        // what was on the new PC is kept as a backup first
        assertEquals(1, Files.list(LocalBackup.backupsDir()).filter(p -> p.getFileName().toString().startsWith("before-restore-")).count());
        assertFalse(Files.exists(newPc.resolve("restore.tmp")));
    }

    @Test
    void restoreOnAFreshPcWithNothingSetUp() throws Exception {
        shop("Old PC", "3317", "oldpass", "old bills");
        Path zip = tmp.resolve("move.zip");
        LocalBackup.create(zip, "by hand");
        System.setProperty("medstore.home", tmp.resolve("fresh").toString());
        LocalServer.forgetSettings();
        assertFalse(LocalServer.isSetUp());
        LocalBackup.restore(zip);
        assertTrue(LocalServer.hasDatabase());
        assertEquals("3317", LocalServer.settings().getProperty("db.port"));
    }

    @Test
    void otherFilesAreNotAcceptedAsBackups() throws Exception {
        Path notZip = Files.writeString(tmp.resolve("x.zip"), "hello");
        assertThrows(IOException.class, () -> LocalBackup.describe(notZip));
        Path otherZip = tmp.resolve("other.zip");
        try (var z = new ZipOutputStream(Files.newOutputStream(otherZip))) {
            z.putNextEntry(new ZipEntry("readme.txt"));
            z.write("hi".getBytes());
            z.closeEntry();
        }
        assertThrows(IOException.class, () -> LocalBackup.describe(otherZip));
    }

    @Test
    void zipWithPathsOutsideTheFolderIsRefused() throws Exception {
        shop("PC", "3317", "pw", "t");
        Path evil = tmp.resolve("evil.zip");
        try (var z = new ZipOutputStream(Files.newOutputStream(evil))) {
            for (String n : new String[] { LocalBackup.MANIFEST, LocalBackup.SETTINGS, "data/x", "../../outside.txt" }) {
                z.putNextEntry(new ZipEntry(n));
                z.write("x".getBytes());
                z.closeEntry();
            }
        }
        assertThrows(IOException.class, () -> LocalBackup.restore(evil));
        assertFalse(Files.exists(tmp.resolve("outside.txt")));
    }

    @Test
    void onlyTheNewestAutomaticCopiesAreKept() throws Exception {
        shop("PC", "3317", "pw", "t");
        Path dir = Files.createDirectories(LocalBackup.backupsDir());
        long now = System.currentTimeMillis();
        for (int i = 0; i < LocalBackup.KEEP_AUTO + 3; i++) {
            Path f = Files.writeString(dir.resolve("auto-daily-" + i + ".zip"), "x");
            Files.setLastModifiedTime(f, FileTime.fromMillis(now - i * 86_400_000L));
        }
        Path mine = Files.writeString(dir.resolve("MedStore-backup-by-hand.zip"), "x");
        LocalBackup.prune();
        assertEquals(LocalBackup.KEEP_AUTO, LocalBackup.autoBackups().size());
        assertTrue(Files.exists(dir.resolve("auto-daily-0.zip")), "newest kept");
        assertFalse(Files.exists(dir.resolve("auto-daily-" + (LocalBackup.KEEP_AUTO + 2) + ".zip")), "oldest removed");
        assertTrue(Files.exists(mine), "backups made by hand are never removed");
    }
}
