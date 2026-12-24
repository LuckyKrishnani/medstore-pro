package com.medstore.remote;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class RemoteTextTest {

    @Test void readsPlainAndCompressedAnswers() throws Exception {
        String s = "{\"result\":\"Paracetamol — پیناڈول\"}";
        byte[] plain = s.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        try (GZIPOutputStream g = new GZIPOutputStream(z)) { g.write(plain); }
        assertEquals(s, Remote.text(plain, ""));
        assertEquals(s, Remote.text(z.toByteArray(), "gzip"));
    }

    @Test void onlyAnotherPcsServerCompresses() {
        assertTrue(Remote.isLocal("http://127.0.0.1:8090"));
        assertTrue(Remote.isLocal("http://localhost:8090"));
        assertFalse(Remote.isLocal("http://192.168.1.5:8090"));
        assertFalse(Remote.isLocal("https://example.com"));
    }
}
