package com.medstore.local;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LocalServerTest {

    @TempDir Path tmp;

    @AfterEach
    void clear() { System.clearProperty("medstore.mysql.dir"); }

    @Test
    void randomPasswordsAreLettersAndDigitsOnly() {
        String a = LocalServer.random(32), b = LocalServer.random(32);
        assertEquals(32, a.length());
        assertTrue(a.matches("[A-Za-z0-9]+"), a);   // safe inside SQL and .properties
        assertNotEquals(a, b);
    }

    @Test
    void noMysqlMeansNotAvailable() {
        System.setProperty("medstore.mysql.dir", tmp.toString());
        assertNull(LocalServer.mysqlDir());
        assertFalse(LocalServer.isAvailable());
    }

    @Test
    void findsMysqlFolderWithServerProgram() throws Exception {
        Path bin = Files.createDirectories(tmp.resolve("bin"));
        String exe = System.getProperty("os.name").toLowerCase().contains("win") ? "mysqld.exe" : "mysqld";
        Files.writeString(bin.resolve(exe), "");
        System.setProperty("medstore.mysql.dir", tmp.toString());
        assertEquals(tmp, LocalServer.mysqlDir());
    }

    @Test
    void portCheckSeesAListeningPort() throws Exception {
        try (var s = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            assertTrue(LocalServer.portOpen(s.getLocalPort()));
        }
    }
}
