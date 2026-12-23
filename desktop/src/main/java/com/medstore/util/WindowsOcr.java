package com.medstore.util;

import com.medstore.model.OcrPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Reads the text of a bill photo or PDF with the text reader built into Windows 10/11 — free, offline,
 * nothing to install or pay for. The words and where they sit go to the server with the upload, which
 * turns them into bill lines. On any other system, or when Windows cannot read, the answer is empty and
 * the bill is read online (if set up) or entered by hand.
 */
public final class WindowsOcr {

    private static final Logger log = LoggerFactory.getLogger(WindowsOcr.class);
    private static final long TIMEOUT_SECONDS = 90;
    private static volatile Path script;
    private static volatile boolean unavailable;

    private WindowsOcr() {}

    public static boolean available() {
        return !unavailable && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    /** The pages of this file as read, or an empty list when they could not be read here. */
    public static List<OcrPage> read(File file) {
        if (!available()) return List.of();
        Path out = null;
        try {
            Path ps = script();
            out = Files.createTempFile("medstore-ocr", ".tsv");
            String exe = System.getenv().getOrDefault("SystemRoot", "C:\\Windows") + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
            if (!new File(exe).isFile()) exe = "powershell.exe";
            Process p = new ProcessBuilder(exe, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
                    "-File", ps.toString(), "-Path", file.getAbsolutePath())
                    .redirectOutput(out.toFile())
                    .redirectError(ProcessBuilder.Redirect.PIPE)
                    .start();
            p.getOutputStream().close();
            if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                log.warn("Text reader took too long on {}", file.getName());
                return List.of();
            }
            String err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (p.exitValue() == 3) {
                unavailable = true;          // no text-recognition language on this PC: do not try again this session
                log.warn("Windows text reader has no language installed; bills will not be read on this PC");
                return List.of();
            }
            if (p.exitValue() != 0) {
                log.warn("Text reader failed on {} (exit {}): {}", file.getName(), p.exitValue(),
                        err.length() > 300 ? err.substring(0, 300) : err);
                return List.of();
            }
            return parse(Files.readAllLines(out, StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.warn("Text reader not usable: {}", e.getMessage());
            return List.of();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } finally {
            if (out != null) try { Files.deleteIfExists(out); } catch (IOException ignored) { }
        }
    }

    /** The script's lines: "P page turn width height" starts a page, "W line x y w h text" is a word. */
    static List<OcrPage> parse(List<String> lines) {
        List<OcrPage> pages = new ArrayList<>();
        OcrPage cur = null;
        for (String s : lines) {
            if (!s.isEmpty() && s.charAt(0) == '\uFEFF') s = s.substring(1);
            String[] f = s.split("\t", 7);
            try {
                if (f[0].equals("P") && f.length >= 5) {
                    cur = new OcrPage();
                    cur.page = Integer.parseInt(f[1].trim());
                    cur.turn = Integer.parseInt(f[2].trim());
                    cur.width = Double.parseDouble(f[3].trim());
                    cur.height = Double.parseDouble(f[4].trim());
                    pages.add(cur);
                } else if (f[0].equals("W") && f.length == 7 && cur != null && !f[6].isBlank()) {
                    cur.words.add(new OcrPage.Word(f[6].trim(), Double.parseDouble(f[2]), Double.parseDouble(f[3]),
                            Double.parseDouble(f[4]), Double.parseDouble(f[5]), Integer.parseInt(f[1])));
                }
            } catch (NumberFormatException ignored) { /* a damaged line: skip it */ }
        }
        pages.removeIf(p -> p.words.isEmpty());
        return pages;
    }

    private static Path script() throws IOException {
        Path s = script;
        if (s != null && Files.isRegularFile(s)) return s;
        synchronized (WindowsOcr.class) {
            if (script != null && Files.isRegularFile(script)) return script;
            try (InputStream in = WindowsOcr.class.getResourceAsStream("/ocr/winocr.ps1")) {
                if (in == null) throw new IOException("text reader script missing from the app");
                Path tmp = Files.createTempFile("medstore-winocr", ".ps1");
                Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                tmp.toFile().deleteOnExit();
                script = tmp;
                return tmp;
            }
        }
    }
}
