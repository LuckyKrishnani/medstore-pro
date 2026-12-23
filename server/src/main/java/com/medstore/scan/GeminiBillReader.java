package com.medstore.scan;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Reads bills with Google Gemini (Gemini API, key from aistudio.google.com — has a free tier).
 * Photos and PDFs are sent as they are; the answer is asked for as JSON in the {@link BillReading} format.
 */
final class GeminiBillReader implements BillReader {

    private static final Logger log = LoggerFactory.getLogger(GeminiBillReader.class);

    /** Google's name for its newest Flash model, so the default keeps working as models are renewed. */
    static final String DEFAULT_MODEL = "gemini-flash-latest";
    static final String BASE = "https://generativelanguage.googleapis.com/v1beta/";
    private static final String SERVICE = "Gemini";

    private final String key;
    private final String model;

    GeminiBillReader(String key, String model) {
        this.key = key;
        String m = model == null || model.isBlank() ? DEFAULT_MODEL : model.trim();
        this.model = m.startsWith("models/") ? m.substring(7) : m;
    }

    @Override
    public Result read(List<Page> pages) throws BillReadException {
        ObjectNode body = BillJson.JSON.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", BillJson.instructions());
        ArrayNode parts = body.putArray("contents").addObject().put("role", "user").putArray("parts");
        for (Page p : pages) {
            parts.addObject().put("text", p.pdf() ? "Bill (PDF):"
                    : "Page " + p.number() + " (" + p.width() + " x " + p.height() + " pixels):");
            parts.addObject().putObject("inlineData")
                    .put("mimeType", p.mediaType())
                    .put("data", Base64.getEncoder().encodeToString(p.data()));
        }
        parts.addObject().put("text", pages.size() > 1 || pages.get(0).pdf()
                ? "These pages are one bill. Read the whole bill." : "Read this bill.");
        ObjectNode gen = body.putObject("generationConfig");
        gen.put("responseMimeType", "application/json");
        gen.put("temperature", 0);
        gen.put("maxOutputTokens", 32768);

        HttpRequest req = BillJson.request(BASE + "models/" + URLEncoder.encode(model, StandardCharsets.UTF_8) + ":generateContent")
                .header("x-goog-api-key", key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        String why = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            JsonNode res = BillJson.send(req, SERVICE);
            String block = res.path("promptFeedback").path("blockReason").asText("");
            if (!block.isEmpty()) throw new BillReadException("Gemini declined these pages (" + block + "). Enter the lines by hand from the photo.");
            JsonNode cand = res.path("candidates").path(0);
            String finish = cand.path("finishReason").asText("");
            if ("SAFETY".equals(finish) || "RECITATION".equals(finish) || "PROHIBITED_CONTENT".equals(finish)) {
                throw new BillReadException("Gemini declined these pages. Enter the lines by hand from the photo.");
            }
            StringBuilder text = new StringBuilder();
            for (JsonNode part : cand.path("content").path("parts")) {
                if (part.path("thought").asBoolean(false)) continue;
                text.append(part.path("text").asText(""));
            }
            JsonNode usage = res.path("usageMetadata");
            log.info("Bill read by {}: {} input / {} output tokens", model,
                    usage.path("promptTokenCount").asLong(), usage.path("candidatesTokenCount").asLong());
            if ("MAX_TOKENS".equals(finish)) { why = "the bill is too long for one read"; continue; }
            try {
                BillReading reading = BillJson.parse(text.toString());
                if (reading.lines() == null || reading.lines().isEmpty()) { why = "no item lines found"; continue; }
                return new Result(reading, BillJson.JSON.writeValueAsString(reading), "gemini:" + model);
            } catch (Exception e) {
                why = "answer was not in the expected format";
                log.warn("Gemini gave a bad answer (try {} of 2): {}", attempt, e.getMessage());
            }
        }
        throw new BillReadException("The bill could not be read reliably (" + why
                + "). Enter the lines by hand from the photo, or scan a clearer photo.");
    }

    /** Models this key can use to read (those that take generateContent). */
    static List<String> models(String key) throws BillReadException {
        JsonNode res = BillJson.send(BillJson.request(BASE + "models?pageSize=1000")
                .header("x-goog-api-key", key).GET().build(), SERVICE);
        List<String> out = new ArrayList<>();
        for (JsonNode m : res.path("models")) {
            boolean generates = false;
            for (JsonNode g : m.path("supportedGenerationMethods")) if ("generateContent".equals(g.asText())) generates = true;
            String name = m.path("name").asText("");
            if (generates && !name.isEmpty()) out.add(name.startsWith("models/") ? name.substring(7) : name);
        }
        return out;
    }
}
