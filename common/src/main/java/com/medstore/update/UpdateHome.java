package com.medstore.update;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

/**
 * The per-PC folder shared by the launcher and the app: %LOCALAPPDATA%\MedStore
 * (or ~/.medstore). Holds the installed app versions, the launcher state, the PC id
 * and the branch of the last login.
 */
public final class UpdateHome {

    /** Exit code the app uses to ask the launcher to restart it (and install a waiting update). */
    public static final int EXIT_RESTART_FOR_UPDATE = 3;
    /** System property the launcher sets when it starts the app. */
    public static final String LAUNCHER_PROPERTY = "medstore.launcher";

    private UpdateHome() {}

    public static Path dir() {
        String override = System.getProperty("medstore.home");
        if (override != null && !override.isBlank()) return Paths.get(override);
        String local = System.getenv("LOCALAPPDATA");
        return local != null && !local.isBlank()
                ? Paths.get(local, "MedStore")
                : Paths.get(System.getProperty("user.home"), ".medstore");
    }

    public static boolean startedByLauncher() {
        return Boolean.getBoolean(LAUNCHER_PROPERTY);
    }

    /** Random id for this PC, created once. Contains no personal or hardware data. */
    public static String pcId() {
        Path f = dir().resolve("pc-id");
        try {
            if (Files.isRegularFile(f)) {
                String id = Files.readString(f, StandardCharsets.UTF_8).trim();
                if (id.matches("[A-Za-z0-9-]{8,64}")) return id;
            }
            String id = UUID.randomUUID().toString();
            Files.createDirectories(f.getParent());
            Files.writeString(f, id, StandardCharsets.UTF_8);
            return id;
        } catch (IOException e) {
            return "unknown-pc-0000";
        }
    }

    public static String pcName() {
        String n = System.getenv("COMPUTERNAME");
        return n == null ? "" : n;
    }

    public static String lastBranch() {
        try {
            Path f = dir().resolve("last-branch");
            return Files.isRegularFile(f) ? Files.readString(f, StandardCharsets.UTF_8).trim() : "";
        } catch (IOException e) {
            return "";
        }
    }

    public static void saveLastBranch(String branch) {
        if (branch == null || branch.isBlank()) return;
        try {
            Files.createDirectories(dir());
            Files.writeString(dir().resolve("last-branch"), branch.trim(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // only used to pick the rollout at the next start
        }
    }
}
