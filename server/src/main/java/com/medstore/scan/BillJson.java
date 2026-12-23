package com.medstore.scan;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

/**
 * What the readers that answer in plain JSON (Gemini, OpenAI-compatible services) share: the instructions
 * with the answer format spelled out as a JSON Schema built from {@link BillReading}, the HTTP call, and
 * turning the answer back into a {@link BillReading}.
 */
final class BillJson {

    static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();

    private BillJson() {}

    /** The bill-reading instructions plus the exact answer format. */
    static String instructions() {
        return ClaudeBillReader.SYSTEM + "\n\nAnswer with ONE JSON object only (no other text), following this JSON Schema. "
                + "Every field must be present: use \"\" or 0 when a value is not printed.\n" + schema();
    }

    private static String schemaText;

    static synchronized String schema() {
        if (schemaText == null) schemaText = schemaOf(BillReading.class).toString();
        return schemaText;
    }

    /** JSON Schema of a record: its components by their @JsonProperty names, with their descriptions. */
    static ObjectNode schemaOf(Type t) {
        ObjectNode n = JSON.createObjectNode();
        if (t instanceof ParameterizedType pt && pt.getRawType() == List.class) {
            n.put("type", "array");
            n.set("items", schemaOf(pt.getActualTypeArguments()[0]));
            return n;
        }
        Class<?> c = (Class<?>) t;
        if (c == String.class) n.put("type", "string");
        else if (c == int.class || c == Integer.class || c == long.class) n.put("type", "integer");
        else if (c == double.class || c == Double.class) n.put("type", "number");
        else if (c.isRecord()) {
            n.put("type", "object");
            ObjectNode props = n.putObject("properties");
            ArrayNode required = n.putArray("required");
            for (RecordComponent rc : c.getRecordComponents()) {
                // on a record the Jackson annotations land on the accessor method, not on the component
                JsonProperty p = rc.getAccessor().getAnnotation(JsonProperty.class);
                String name = p != null ? p.value() : rc.getName();
                ObjectNode s = schemaOf(rc.getGenericType());
                JsonPropertyDescription d = rc.getAccessor().getAnnotation(JsonPropertyDescription.class);
                if (d != null) s.put("description", d.value());
                props.set(name, s);
                required.add(name);
            }
        } else n.put("type", "string");
        return n;
    }

    /** The answer text as a reading: code fences and text around the JSON object are ignored. */
    static BillReading parse(String text) throws IOException {
        if (text == null) throw new IOException("no answer");
        int a = text.indexOf('{'), b = text.lastIndexOf('}');
        if (a < 0 || b <= a) throw new IOException("answer was not JSON");
        return JSON.readValue(text.substring(a, b + 1), BillReading.class);
    }

    /** Sends a request; maps network trouble and HTTP errors to messages the person at the counter can act on. */
    static JsonNode send(HttpRequest req, String service) throws BillReader.BillReadException {
        HttpResponse<String> res;
        try {
            res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new BillReader.BillReadException("The server cannot reach " + service + " (internet down?).", e, true);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BillReader.BillReadException(service + " did not answer.", e, true);
        }
        int code = res.statusCode();
        String body = res.body() == null ? "" : res.body();
        if (code == 401 || code == 403) {
            throw new BillReader.BillReadException(service + " refused the key (" + shortError(body)
                    + "). Check the key in Settings → Bill scan.");
        }
        if (code == 429) throw new BillReader.BillReadException(service + " is busy or the free limit for now is used up.", null, true);
        if (code >= 500 || code == 408) throw new BillReader.BillReadException(service + " is not available right now.", null, true);
        if (code >= 400) {
            throw new HttpError(code, service + " could not take this bill (error " + code + ": " + shortError(body) + ").");
        }
        try {
            return JSON.readTree(body);
        } catch (IOException e) {
            throw new BillReader.BillReadException(service + " gave an answer that could not be read.", e, true);
        }
    }

    /** A 4xx other than a refused key: the request itself was not accepted. */
    static final class HttpError extends BillReader.BillReadException {
        final int code;
        HttpError(int code, String message) { super(message); this.code = code; }
    }

    static String shortError(String body) {
        try {
            JsonNode n = JSON.readTree(body);
            JsonNode m = n.path("error").path("message");
            if (m.isTextual()) return truncate(m.asText());
            if (n.path("error").isTextual()) return truncate(n.path("error").asText());
        } catch (Exception ignored) { }
        return truncate(body);
    }

    private static String truncate(String s) {
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    static HttpRequest.Builder request(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5));
    }
}
