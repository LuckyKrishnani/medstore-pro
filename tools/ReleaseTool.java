import com.medstore.update.ReleaseFiles;
import com.medstore.update.Versions;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.LocalDate;
import java.util.Base64;
import java.util.jar.JarFile;

/**
 * Release signing for MedStore desktop updates. Run from the project folder with the
 * common jar on the class path (tools\release.bat does this).
 *
 *   genkey
 *       Makes the release key pair once. The PRIVATE key goes to
 *       %USERPROFILE%\.medstore-release\release-private.key and must never leave this PC
 *       (keep a copy on a USB stick in a safe place). The public key is written to
 *       launcher\src\main\resources\release-public.key and built into every launcher.
 *
 *   make <app jar> <version> <min version or -> <notes-en.txt> <notes-ur.txt or -> <rollout or -> <out dir>
 *       Copies the jar as medstore-desktop-<version>.jar, signs it and writes
 *       <version>.release.json next to it. Copy both files to the server's releases folder.
 */
public class ReleaseTool {

    static final Path KEY_DIR = Paths.get(System.getProperty("user.home"), ".medstore-release");
    static final Path PRIVATE = KEY_DIR.resolve("release-private.key");
    static final Path PUBLIC  = Paths.get("launcher", "src", "main", "resources", "release-public.key");

    public static void main(String[] a) throws Exception {
        if (a.length == 0) { usage(); return; }
        switch (a[0]) {
            case "genkey" -> genkey();
            case "make"   -> { if (a.length != 8) { usage(); System.exit(2); } make(a); }
            default       -> { usage(); System.exit(2); }
        }
    }

    static void genkey() throws Exception {
        Path priv = System.getenv("MEDSTORE_RELEASE_KEY") != null ? Paths.get(System.getenv("MEDSTORE_RELEASE_KEY")) : PRIVATE;
        if (Files.exists(priv)) {
            System.err.println("A release key already exists at " + priv + " — not replaced.");
            System.err.println("(A new key would stop every installed launcher from accepting updates.)");
            System.exit(1);
        }
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Files.createDirectories(priv.getParent());
        Files.writeString(priv, Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()), StandardCharsets.US_ASCII);
        Files.createDirectories(PUBLIC.getParent());
        Files.writeString(PUBLIC, Base64.getEncoder().encodeToString(kp.getPublic().getEncoded()), StandardCharsets.US_ASCII);
        System.out.println("Private key: " + priv.toAbsolutePath() + "   (keep it secret; back it up)");
        System.out.println("Public key : " + PUBLIC.toAbsolutePath() + "   (built into the launcher)");
    }

    static void make(String[] a) throws Exception {
        Path jar = Paths.get(a[1]);
        String version = a[2].trim(), min = dash(a[3]), rollout = dash(a[6]);
        Path out = Paths.get(a[7]);
        if (!Versions.isValid(version)) fail("Version must look like 2.1.0");
        if (min != null && (!Versions.isValid(min) || Versions.compare(min, version) > 0))
            fail("Minimum version must look like 2.1.0 and not be above " + version);
        String inJar;
        try (JarFile jf = new JarFile(jar.toFile())) {
            inJar = jf.getManifest().getMainAttributes().getValue("Implementation-Version");
        }
        if (!version.equals(inJar)) fail("The jar says version " + inJar + ", not " + version + ". Build it with that version first.");

        Path priv = System.getenv("MEDSTORE_RELEASE_KEY") != null ? Paths.get(System.getenv("MEDSTORE_RELEASE_KEY")) : PRIVATE;
        if (!Files.isRegularFile(priv)) fail("No private release key at " + priv + ". Run: release.bat genkey");
        var key = ReleaseFiles.privateKey(Files.readString(priv, StandardCharsets.US_ASCII));

        Files.createDirectories(out);
        String fileName = "medstore-desktop-" + version + ".jar";
        Path target = out.resolve(fileName);
        Files.copy(jar, target, StandardCopyOption.REPLACE_EXISTING);
        String sig = ReleaseFiles.sign(target, key);
        if (Files.isRegularFile(PUBLIC) && !ReleaseFiles.verify(target, sig,
                ReleaseFiles.publicKey(Files.readString(PUBLIC, StandardCharsets.US_ASCII))))
            fail("The private key does not match launcher\\src\\main\\resources\\release-public.key");

        String en = Files.readString(Paths.get(a[4]), StandardCharsets.UTF_8).trim();
        String ur = dash(a[5]) == null ? "" : Files.readString(Paths.get(a[5]), StandardCharsets.UTF_8).trim();
        String json = "{\n"
                + "  \"version\": " + q(version) + ",\n"
                + "  \"releaseDate\": " + q(LocalDate.now().toString()) + ",\n"
                + "  \"minVersion\": " + q(min == null ? "" : min) + ",\n"
                + "  \"fileName\": " + q(fileName) + ",\n"
                + "  \"size\": " + Files.size(target) + ",\n"
                + "  \"sha256\": " + q(ReleaseFiles.sha256(target)) + ",\n"
                + "  \"signature\": " + q(sig) + ",\n"
                + "  \"notesEn\": " + q(en) + ",\n"
                + "  \"notesUr\": " + q(ur) + ",\n"
                + "  \"rollout\": " + q(rollout == null ? "" : rollout.toUpperCase()) + "\n"
                + "}\n";
        Path manifest = out.resolve(version + ".release.json");
        Files.writeString(manifest, json, StandardCharsets.UTF_8);
        System.out.println("Release ready:\n  " + target.toAbsolutePath() + "\n  " + manifest.toAbsolutePath());
        System.out.println("Copy both files to the server's releases folder, then press");
        System.out.println("Branches > App versions > Look for new releases.");
    }

    static String dash(String s) { return s == null || s.isBlank() || s.equals("-") ? null : s.trim(); }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"'  -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> { }
                case '\t' -> b.append("\\t");
                default   -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.append('"').toString();
    }

    static void fail(String msg) { System.err.println("ERROR: " + msg); System.exit(1); }

    static void usage() {
        System.err.println("ReleaseTool genkey");
        System.err.println("ReleaseTool make <app jar> <version> <min|-> <notes-en.txt> <notes-ur.txt|-> <rollout|-> <out dir>");
    }
}
