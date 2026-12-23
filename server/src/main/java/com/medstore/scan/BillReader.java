package com.medstore.scan;

import com.medstore.dao.SettingsDAO;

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
    class BillReadException extends Exception {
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

    /** Reading services that can be chosen in Settings → Bill scan. */
    String CLAUDE = "claude", GEMINI = "gemini", OPENAI = "openai";

    /**
     * The reader configured on this server: Claude when BILL_SCAN_API_KEY (or ANTHROPIC_API_KEY) is in the
     * server's environment; otherwise the service chosen in Settings → Bill scan (Claude, Gemini or any
     * OpenAI-compatible service). BILL_READER=fake:&lt;file.json&gt; returns a fixed reading (tests only).
     */
    static BillReader configured() {
        String fake = env("BILL_READER");
        if (fake != null && fake.startsWith("fake:")) return new FakeBillReader(java.nio.file.Path.of(fake.substring(5)));
        String key = env("BILL_SCAN_API_KEY");
        if (key == null) key = env("ANTHROPIC_API_KEY");
        if (key != null) return new ClaudeBillReader(key, env("BILL_SCAN_MODEL"), env("BILL_SCAN_EFFORT"), env("BILL_SCAN_BACKUP_MODEL"));
        key = SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_KEY);
        if (key == null) return null;
        return create(provider(), key, SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_MODEL),
                SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_BASE_URL));
    }

    static BillReader create(String provider, String key, String model, String baseUrl) {
        return switch (provider) {
            case GEMINI -> new GeminiBillReader(key, model);
            case OPENAI -> new OpenAiBillReader(key, model, baseUrl);
            default -> new ClaudeBillReader(key, model, null, null);
        };
    }

    /** The service chosen in Settings (Claude when none was chosen). */
    static String provider() {
        String p = SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_PROVIDER);
        return GEMINI.equals(p) || OPENAI.equals(p) ? p : CLAUDE;
    }

    /** Where this server gets its key: "server" (its environment), "settings" (saved in Settings) or "off". */
    static String keySource() {
        if (env("BILL_READER") != null || env("BILL_SCAN_API_KEY") != null || env("ANTHROPIC_API_KEY") != null) return "server";
        return SettingsDAO.storedBillScan(SettingsDAO.BILL_SCAN_KEY) != null ? "settings" : "off";
    }

    /** The models a key can use with a service, for the list in Settings. */
    static java.util.List<String> models(String provider, String key, String baseUrl) throws BillReadException {
        java.util.List<String> out = switch (provider) {
            case GEMINI -> GeminiBillReader.models(key);
            case OPENAI -> OpenAiBillReader.models(key, baseUrl);
            default -> {
                var res = BillJson.send(BillJson.request("https://api.anthropic.com/v1/models?limit=1000")
                        .header("x-api-key", key).header("anthropic-version", "2023-06-01").GET().build(), "Claude");
                java.util.List<String> ids = new java.util.ArrayList<>();
                for (var m : res.path("data")) if (m.hasNonNull("id")) ids.add(m.get("id").asText());
                yield ids;
            }
        };
        out = new java.util.ArrayList<>(out);
        java.util.Collections.sort(out);
        return out;
    }

    private static String env(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) v = System.getProperty(name);
        return v == null || v.isBlank() ? null : v.trim();
    }
}
