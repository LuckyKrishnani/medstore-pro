package com.medstore.remote;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.medstore.rpc.Json;
import com.medstore.rpc.RpcProtocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * HTTPS client for the MedStore cloud API. Generated DAO/service stubs call
 * {@link #call(String, String, Type, Object...)}; login goes through {@link #login}.
 */
public final class Remote {

    private static final Logger log = LoggerFactory.getLogger(Remote.class);
    private static final Gson GSON = Json.gson();

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .version(HttpClient.Version.HTTP_1_1)
            .build();

    private static final String PC_ID = com.medstore.update.UpdateHome.pcId();
    private static volatile String   baseUrl = "";
    private static volatile String   token;
    private static volatile String   viewBranch;          // null = own branch
    private static volatile Runnable onSessionExpired = () -> {};
    private static volatile java.util.function.Function<String, String> approvalPrompter;
    private static volatile java.util.function.Consumer<String> onUpdateRequired = m -> {};

    private Remote() {}

    // ── configuration ────────────────────────────────────────────────────────

    /** e.g. https://medstore-api.example.com (no trailing slash needed). */
    public static void setBaseUrl(String url) {
        String u = url == null ? "" : url.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        baseUrl = u;
    }

    public static String getBaseUrl() { return baseUrl; }

    /**
     * Main-branch admins only: which branch's records to view — a branch code, or
     * {@link RpcProtocol#ALL_BRANCHES}. null = own branch. The server ignores it for
     * everyone else.
     */
    public static void setViewBranch(String branch) { viewBranch = branch; }
    public static String getViewBranch()           { return viewBranch; }

    /** Called (on a background thread) when the server says the login is no longer valid. */
    public static void setOnSessionExpired(Runnable r) { onSessionExpired = r == null ? () -> {} : r; }

    /**
     * Asks a manager for approval: gets the server's reason, returns "MANAGER_ID:PIN"
     * or null if the user gave up. May be called on any thread.
     */
    public static void setApprovalPrompter(java.util.function.Function<String, String> p) { approvalPrompter = p; }

    /** Called (on a background thread) when the server refuses this app version (HTTP 426). */
    public static void setOnUpdateRequired(java.util.function.Consumer<String> c) { onUpdateRequired = c == null ? m -> {} : c; }

    public static void logout() { token = null; viewBranch = null; }

    // ── calls ────────────────────────────────────────────────────────────────

    /** Checks the server is reachable. */
    public static boolean ping() {
        try {
            HttpResponse<String> r = HTTP.send(identify(HttpRequest.newBuilder(uri("/api/health")))
                    .timeout(Duration.ofSeconds(8)).GET().build(), HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }

    public static RpcProtocol.LoginResponse login(String userId, String password) {
        String body = GSON.toJson(new RpcProtocol.LoginRequest(userId, password));
        JsonObject resp = post("/api/auth/login", body, false, null);
        RpcProtocol.LoginResponse lr = GSON.fromJson(resp, RpcProtocol.LoginResponse.class);
        token = lr.token;
        viewBranch = null;
        return lr;
    }

    /**
     * Runs target.method(args) on the server and decodes the result as {@code type}.
     * Use {@code void.class} for methods without a result.
     */
    @SuppressWarnings("unchecked")
    public static <T> T call(String target, String method, Type type, Object... args) {
        JsonArray arr = new JsonArray();
        if (args != null) for (Object a : args) arr.add(GSON.toJsonTree(a));
        JsonObject body = new JsonObject();
        body.add("args", arr);

        String path = "/api/rpc/" + target + "/" + method, json = GSON.toJson(body);
        JsonObject resp;
        try {
            resp = post(path, json, true, null);
        } catch (RemoteError e) {
            if (!"ApprovalRequired".equals(e.getType()) || approvalPrompter == null) throw e;
            resp = retryWithApproval(path, json, e.getMessage());
        }
        if (type == void.class || type == Void.class) return null;
        JsonElement result = resp.get("result");
        if (result == null || result.isJsonNull()) return null;
        return (T) GSON.fromJson(result, type);
    }

    // ── HTTP ─────────────────────────────────────────────────────────────────

    /** Prompts for a manager's PIN (up to 3 tries) and repeats the call with it. */
    private static JsonObject retryWithApproval(String path, String json, String reason) {
        String prompt = reason;
        for (int attempt = 0; attempt < 3; attempt++) {
            String idPin = approvalPrompter.apply(prompt);
            if (idPin == null) throw new RemoteError("ApprovalRequired", reason + " (not approved)", 403);
            String header = java.util.Base64.getEncoder()
                    .encodeToString(idPin.getBytes(StandardCharsets.UTF_8));
            try {
                return post(path, json, true, header);
            } catch (RemoteError e) {
                if (!"ApprovalFailed".equals(e.getType())) throw e;
                prompt = reason + "\n\n" + e.getMessage();
            }
        }
        throw new RemoteError("ApprovalFailed", "Approval failed three times.", 403);
    }

    private static JsonObject post(String path, String json, boolean authenticated, String approval) {
        if (baseUrl.isBlank()) throw new RemoteError("Config", "Cloud server address is not set (Settings → Cloud Server).", 0);
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        identify(b);
        if (authenticated) {
            String t = token;
            if (t == null) throw new RemoteError("Unauthorized", "Please log in", 401);
            b.header("Authorization", "Bearer " + t);
            String v = viewBranch;
            if (v != null && !v.isBlank()) b.header(RpcProtocol.VIEW_BRANCH_HEADER, v);
            if (approval != null) b.header(RpcProtocol.APPROVAL_HEADER, approval);
        }

        if (!isLocal(baseUrl)) b.header("Accept-Encoding", "gzip");   // lists shrink to a tenth on the way
        HttpResponse<byte[]> r;
        String text;
        try {
            r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
            text = text(r.body(), r.headers().firstValue("Content-Encoding").orElse(""));
        } catch (IOException e) {
            log.warn("Cloud API unreachable ({}): {}", path, e.toString());
            throw new RemoteError("Network",
                "Cannot reach the cloud server. Check the internet / Wi-Fi connection and try again.", 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteError("Network", "Request interrupted", 0);
        }

        JsonObject obj;
        try {
            obj = JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            throw new RemoteError("BadResponse",
                "Unexpected response from the server (HTTP " + r.statusCode() + "). Is the server address correct?",
                r.statusCode());
        }
        if (r.statusCode() == 200) return obj;

        String type = "ServerError", message = "Server error (HTTP " + r.statusCode() + ")";
        if (obj.has("error") && obj.get("error").isJsonObject()) {
            RpcProtocol.ErrorBody err = GSON.fromJson(obj.get("error"), RpcProtocol.ErrorBody.class);
            if (err.type != null) type = err.type;
            if (err.message != null) message = err.message;
        }
        if (r.statusCode() == 426) {
            String msg = message;
            try { onUpdateRequired.accept(msg); } catch (Exception ignored) {}
        }
        if (r.statusCode() == 401 && authenticated) {
            token = null;
            try { onSessionExpired.run(); } catch (Exception ignored) {}
        }
        throw new RemoteError(type, message, r.statusCode());
    }

    /** The server on this same PC: compressing would only cost time. */
    static boolean isLocal(String url) {
        String h = URI.create(url).getHost();
        return "127.0.0.1".equals(h) || "localhost".equalsIgnoreCase(h);
    }

    static String text(byte[] body, String encoding) throws IOException {
        if (!"gzip".equalsIgnoreCase(encoding)) return new String(body, StandardCharsets.UTF_8);
        try (var in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(body))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Adds the app version and PC id to a request (the server records them and checks the minimum). */
    private static HttpRequest.Builder identify(HttpRequest.Builder b) {
        b.header(RpcProtocol.APP_VERSION_HEADER, com.medstore.util.AppVersion.get());
        b.header(RpcProtocol.PC_ID_HEADER, PC_ID);
        String n = com.medstore.update.UpdateHome.pcName().replaceAll("[^A-Za-z0-9 ._-]", "");
        if (!n.isEmpty()) b.header(RpcProtocol.PC_NAME_HEADER, n);
        return b;
    }

    /** GET of a public JSON endpoint such as /api/app/latest; null if unreachable or not 200. */
    public static JsonObject getJson(String pathAndQuery) {
        if (baseUrl.isBlank()) return null;
        try {
            HttpResponse<String> r = HTTP.send(identify(HttpRequest.newBuilder(uri(pathAndQuery)))
                    .timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return r.statusCode() == 200 ? JsonParser.parseString(r.body()).getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static URI uri(String path) {
        return URI.create(baseUrl + path);
    }
}
