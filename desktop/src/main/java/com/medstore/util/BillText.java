package com.medstore.util;

import com.medstore.model.OcrPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * Reads the words of a bill photo or PDF on this PC — free, offline, no key. Photos go to the reader that
 * comes with the app ({@link PaddleOcr}); PDFs, and photos it cannot take, to the one built into Windows
 * ({@link WindowsOcr}). An empty answer means the bill is read online (if set up) or entered by hand.
 */
public final class BillText {

    private static final Logger log = LoggerFactory.getLogger(BillText.class);
    /** Fewer words than this is not a read bill page: the other reader gets a try. */
    private static final int FEW_WORDS = 15;

    private BillText() {}

    public static List<OcrPage> read(File file) {
        List<OcrPage> own = List.of();
        if (!file.getName().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            own = photo(file);
            if (!own.isEmpty() && own.get(0).words.size() >= FEW_WORDS) return own;
        }
        List<OcrPage> windows = WindowsOcr.read(file);
        return words(windows) > words(own) ? windows : own;
    }

    private static int words(List<OcrPage> pages) {
        return pages.stream().mapToInt(p -> p.words.size()).sum();
    }

    private static List<OcrPage> photo(File file) {
        try {
            BufferedImage img = ImageIO.read(file);
            if (img == null) return List.of();               // a kind of picture Java does not open
            long t = System.nanoTime();
            OcrPage p = PaddleOcr.read(img);
            log.info("Read {} on this PC: {} words in {} s", file.getName(), p.words.size(), (System.nanoTime() - t) / 1_000_000_000L);
            return p.words.isEmpty() ? List.of() : List.of(p);
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            // e.g. the reader's library does not load on this PC: Windows' own reader still can
            log.warn("The app's own text reader could not read {}: {}", file.getName(), e.toString());
            return List.of();
        }
    }
}
