package com.medstore.launcher;

import com.google.gson.Gson;
import com.medstore.rpc.RpcProtocol;
import com.medstore.update.AppRelease;
import com.medstore.update.UpdateHome;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.LongConsumer;

/** Talks to GET /api/app/latest and /api/app/download/{version}. */
final class UpdateClient {

    private static final Gson GSON = new Gson();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final String baseUrl;

    UpdateClient(String baseUrl) {
        String u = baseUrl.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        this.baseUrl = u;
    }

    AppRelease latest(String branch, String version) throws IOException, InterruptedException {
        String q = "/api/app/latest?branch=" + enc(branch) + "&version=" + enc(version);
        HttpResponse<String> r = http.send(base(q).timeout(Duration.ofSeconds(10)).GET()
                .header(RpcProtocol.APP_VERSION_HEADER, version).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r.statusCode() != 200) throw new IOException("server answered HTTP " + r.statusCode());
        return GSON.fromJson(r.body(), AppRelease.class);
    }

    void download(AppRelease rel, OutputStream out, LongConsumer progress) throws IOException {
        try {
            HttpResponse<InputStream> r = http.send(base("/api/app/download/" + enc(rel.version))
                    .timeout(Duration.ofMinutes(30)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            if (r.statusCode() != 200) throw new IOException("download answered HTTP " + r.statusCode());
            long done = 0;
            byte[] buf = new byte[1 << 16];
            try (InputStream in = r.body()) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    done += n;
                    if (done > rel.size + 1) throw new IOException("download is larger than the release");
                    progress.accept(done);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("download interrupted");
        }
    }

    private HttpRequest.Builder base(String path) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header(RpcProtocol.PC_ID_HEADER, UpdateHome.pcId());
        String n = UpdateHome.pcName().replaceAll("[^A-Za-z0-9 ._-]", "");
        if (!n.isEmpty()) b.header(RpcProtocol.PC_NAME_HEADER, n);
        return b;
    }

    private static String enc(String s) { return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8); }
}
