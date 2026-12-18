package com.medstore.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;

/**
 * SHA-256 and Ed25519 helpers for release files. The private key exists only on the
 * PC that builds releases; the launcher carries the public key.
 */
public final class ReleaseFiles {

    private ReleaseFiles() {}

    public static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    public static String sign(Path file, PrivateKey key) throws IOException, GeneralSecurityException {
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(key);
        feed(s, file);
        return Base64.getEncoder().encodeToString(s.sign());
    }

    /** true only if {@code signatureB64} is a valid Ed25519 signature of the file by {@code key}. */
    public static boolean verify(Path file, String signatureB64, PublicKey key) {
        if (signatureB64 == null || key == null) return false;
        try {
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(key);
            feed(s, file);
            return s.verify(Base64.getDecoder().decode(signatureB64.trim()));
        } catch (Exception e) {
            return false;
        }
    }

    public static PublicKey publicKey(String base64) throws GeneralSecurityException {
        return KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64.trim())));
    }

    public static PrivateKey privateKey(String base64) throws GeneralSecurityException {
        return KeyFactory.getInstance("Ed25519")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64.trim())));
    }

    private static void feed(Signature s, Path file) throws IOException, GeneralSecurityException {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) s.update(buf, 0, n);
        }
    }
}
