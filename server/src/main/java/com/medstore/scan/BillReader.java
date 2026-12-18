package com.medstore.scan;

import java.util.List;

/**
 * Reads a distributor bill (photos or a PDF) into {@link BillReading}. One class per service, so the
 * reading service can be swapped later without touching the screens or the matching.
 */
public interface BillReader {

    /** A page as sent to the reader: a JPEG at the size the reader works with, or a whole PDF. */
    record Page(int number, String mediaType, byte[] data, int width, int height) {
        public boolean pdf() { return "application/pdf".equals(mediaType); }
    }

    record Result(BillReading reading, String rawJson, String readerName) {}

    Result read(List<Page> pages) throws BillReadException;

    /** A message the person at the counter can act on ("AI service not reachable, enter the bill by hand"). */
    final class BillReadException extends Exception {
        /** True when trying again later can work (no internet, service busy or down). */
        private final boolean temporary;
        public BillReadException(String message) { this(message, null, false); }
        public BillReadException(String message, Throwable cause) { this(message, cause, false); }
        public BillReadException(String message, Throwable cause, boolean temporary) {
            super(message, cause);
            this.temporary = temporary;
        }
        public boolean temporary() { return temporary; }
    }

    /**
     * The reader configured on this server: Claude when BILL_SCAN_API_KEY (or ANTHROPIC_API_KEY) is set;
     * BILL_READER=fake:&lt;file.json&gt; returns a fixed reading (tests only); otherwise none.
     */
    static BillReader configured() {
        String fake = env("BILL_READER");
        if (fake != null && fake.startsWith("fake:")) return new FakeBillReader(java.nio.file.Path.of(fake.substring(5)));
        String key = env("BILL_SCAN_API_KEY");
        if (key == null) key = env("ANTHROPIC_API_KEY");
        if (key == null) return null;
        return new ClaudeBillReader(key, env("BILL_SCAN_MODEL"), env("BILL_SCAN_EFFORT"), env("BILL_SCAN_BACKUP_MODEL"));
    }

    private static String env(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) v = System.getProperty(name);
        return v == null || v.isBlank() ? null : v.trim();
    }
}
