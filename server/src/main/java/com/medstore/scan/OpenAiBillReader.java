package com.medstore.scan;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Reads bills with any service that offers the OpenAI "chat completions" API and takes images:
 * OpenAI, OpenRouter, Groq, Together, a local Ollama, Gemini's OpenAI endpoint… The model must read images.
 * Photos only: these services do not take a PDF, so a PDF bill gets a clear message instead.
 */
final class OpenAiBillReader implements BillReader {

    private static final Logger log = LoggerFactory.getLogger(OpenAiBillReader.class);
    static final String DEFAULT_BASE = "https://api.openai.com/v1";

    private final String key;
    private final String model;
    private final String base;

    OpenAiBillReader(String key, String model, String baseUrl) {
        this.key = key;
        this.model = model == null ? "" : model.trim();
        this.base = base(baseUrl);
    }

    static String base(String baseUrl) {
        String b = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE : baseUrl.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (b.endsWith("/chat/completions")) b = b.substring(0, b.length() - "/chat/completions".length());
        return b;
    }

    private String service() {
        try { return java.net.URI.create(base).getHost(); } catch (Exception e) { return "The reading service"; }
    }

    @Override
    public Result read(List<Page> pages) throws BillReadException {
        if (model.isEmpty()) throw new BillReadException("No model is chosen for bill reading (Settings → Bill scan).");
        for (Page p : pages) {
            if (p.pdf()) throw new BillReadException("This reading service takes photos only, not a PDF. Send the bill as "
                    + "photos (one per page), or choose Gemini or Claude in Settings → Bill scan to read PDFs.");
        }
        ObjectNode body = BillJson.JSON.createObjectNode();
        body.put("model", model);
        body.put("temperature", 0);
        ArrayNode msgs = body.putArray("messages");
        msgs.addObject().put("role", "system").put("content", BillJson.instructions());
        ArrayNode content = msgs.addObject().put("role", "user").putArray("content");
        for (Page p : pages) {
            content.addObject().put("type", "text").put("text", "Page " + p.number() + " (" + p.width() + " x " + p.height() + " pixels):");
            content.addObject().put("type", "image_url").putObject("image_url")
                    .put("url", "data:" + p.mediaType() + ";base64," + Base64.getEncoder().encodeToString(p.data()));
        }
        content.addObject().put("type", "text").put("text", pages.size() > 1 ? "These pages are one bill. Read the whole bill." : "Read this bill.");
        body.putObject("response_format").put("type", "json_object");

        String why = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            JsonNode res;
            try {
                res = BillJson.send(post(body), service());
            } catch (BillJson.HttpError e) {
                // some services do not know JSON mode: ask once more without it (the instructions still ask for JSON)
                if (e.code == 400 && body.has("response_format")) {
                    body.remove("response_format");
                    res = BillJson.send(post(body), service());
                } else throw e;
            }
            JsonNode choice = res.path("choices").path(0);
            String finish = choice.path("finish_reason").asText("");
            JsonNode usage = res.path("usage");
            log.info("Bill read by {} at {}: {} input / {} output tokens", model, base,
                    usage.path("prompt_tokens").asLong(), usage.path("completion_tokens").asLong());
            if ("content_filter".equals(finish)) throw new BillReadException("The reading service declined these pages. Enter the lines by hand.");
            if ("length".equals(finish)) { why = "the bill is too long for one read"; continue; }
            try {
                BillReading reading = BillJson.parse(choice.path("message").path("content").asText(null));
                if (reading.lines() == null || reading.lines().isEmpty()) { why = "no item lines found"; continue; }
                return new Result(reading, BillJson.JSON.writeValueAsString(reading), "openai:" + model);
            } catch (Exception e) {
                why = "answer was not in the expected format";
                log.warn("{} gave a bad answer (try {} of 2): {}", model, attempt, e.getMessage());
            }
        }
        throw new BillReadException("The bill could not be read reliably (" + why
                + "). Enter the lines by hand from the photo, or try another model in Settings → Bill scan.");
    }

    private HttpRequest post(ObjectNode body) {
        return BillJson.request(base + "/chat/completions")
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
    }

    /** Models the service lists for this key. */
    static List<String> models(String key, String baseUrl) throws BillReadException {
        String b = base(baseUrl);
        JsonNode res = BillJson.send(BillJson.request(b + "/models").header("Authorization", "Bearer " + key).GET().build(), b);
        List<String> out = new ArrayList<>();
        for (JsonNode m : res.path("data")) if (m.hasNonNull("id")) out.add(m.get("id").asText());
        return out;
    }
}
