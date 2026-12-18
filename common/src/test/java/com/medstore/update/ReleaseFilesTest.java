package com.medstore.update;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class ReleaseFilesTest {

    @Test
    void versionsCompareNumerically() {
        assertTrue(Versions.compare("2.10.0", "2.9.9") > 0);
        assertEquals(0, Versions.compare("2.1", "2.1.0"));
        assertTrue(Versions.compare("v2.0.0", "2.0.1") < 0);
        assertTrue(Versions.below("dev", "2.0.0"));
        assertTrue(Versions.below(null, "2.0.0"));
        assertFalse(Versions.below("2.0.0", ""));
        assertFalse(Versions.below("2.1.0", "2.1.0"));
        assertFalse(Versions.isValid("abc"));
    }

    @Test
    void rolloutList() {
        AppRelease r = new AppRelease();
        assertTrue(r.offeredTo("BR002"));
        r.rollout = "BR001, BR003";
        assertTrue(r.offeredTo("br001"));
        assertFalse(r.offeredTo("BR002"));
        assertFalse(r.offeredTo(null));
    }

    /** UP-06: a changed byte or another key's signature is refused. */
    @Test
    void signatureCatchesTamperingAndWrongKey() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("Ed25519");
        KeyPair good = g.generateKeyPair(), other = g.generateKeyPair();
        Path f = Files.createTempFile("rel", ".jar");
        try {
            Files.write(f, "MedStore release body".getBytes());
            String priv = Base64.getEncoder().encodeToString(good.getPrivate().getEncoded());
            String pub  = Base64.getEncoder().encodeToString(good.getPublic().getEncoded());
            String sig = ReleaseFiles.sign(f, ReleaseFiles.privateKey(priv));
            assertTrue(ReleaseFiles.verify(f, sig, ReleaseFiles.publicKey(pub)));
            assertFalse(ReleaseFiles.verify(f, sig, other.getPublic()));
            String hash = ReleaseFiles.sha256(f);
            Files.write(f, "MedStore release bodY".getBytes());
            assertFalse(ReleaseFiles.verify(f, sig, good.getPublic()));
            assertNotEquals(hash, ReleaseFiles.sha256(f));
            assertFalse(ReleaseFiles.verify(f, "not-base64!", good.getPublic()));
        } finally {
            Files.deleteIfExists(f);
        }
    }
}
