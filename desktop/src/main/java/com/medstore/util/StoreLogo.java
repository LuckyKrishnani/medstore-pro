package com.medstore.util;

import com.medstore.config.AppConfig;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;

/**
 * The store's logo, for printouts and the app's screens.
 *
 * A store can use its own logo by putting {@code logo.png} in the app's config folder
 * (next to {@code app.properties}). Without one, the logo built into the app is used.
 * Printouts embed it as a data URI, so the browser shows it whatever folder the
 * temporary HTML file is written to.
 */
public final class StoreLogo {

    static final String BUILT_IN = "/images/store-logo.png";

    private StoreLogo() {}

    /** The store's own logo file, if there is one. */
    static Path customFile() {
        for (Path dir : new Path[] { AppConfig.configDir(), Paths.get("config") }) {
            try {
                Path p = dir.resolve("logo.png").toAbsolutePath().normalize();
                if (Files.isRegularFile(p) && Files.size(p) > 0) return p;
            } catch (Exception ignored) { }
        }
        return null;
    }

    /** PNG bytes of the logo, or null when there is none at all. */
    public static byte[] bytes() {
        try {
            Path custom = customFile();
            if (custom != null) return Files.readAllBytes(custom);
            try (InputStream in = StoreLogo.class.getResourceAsStream(BUILT_IN)) {
                return in == null ? null : in.readAllBytes();
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** {@code data:image/png;base64,…} for an HTML {@code <img>}, or "" when there is no logo. */
    public static String dataUri() {
        byte[] b = bytes();
        return b == null || b.length == 0 ? "" : "data:image/png;base64," + Base64.getEncoder().encodeToString(b);
    }

    /** Puts the logo into an ImageView on screen; leaves it as it is when there is none. */
    public static void apply(javafx.scene.image.ImageView view) {
        if (view == null) return;
        byte[] b = bytes();
        if (b != null && b.length > 0) view.setImage(new javafx.scene.image.Image(new java.io.ByteArrayInputStream(b)));
    }
}
