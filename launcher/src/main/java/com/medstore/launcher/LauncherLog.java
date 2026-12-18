package com.medstore.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Appends to {@code <home>/logs/launcher.log}; keeps the file under about 1 MB. */
public final class LauncherLog {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final Path file;

    public LauncherLog(Path home) {
        this.file = home.resolve("logs").resolve("launcher.log");
    }

    public Path file() { return file; }

    public void info(String msg)  { write("INFO ", msg); }
    public void error(String msg) { write("ERROR", msg); }

    private synchronized void write(String level, String msg) {
        String line = LocalDateTime.now().format(TS) + " " + level + " " + msg + System.lineSeparator();
        System.err.print(line);
        try {
            Files.createDirectories(file.getParent());
            if (Files.isRegularFile(file) && Files.size(file) > 1_000_000) {
                Files.move(file, file.resolveSibling("launcher.old.log"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(file, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // logging must never stop the app from starting
        }
    }
}
