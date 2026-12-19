package com.medstore.launcher;

import com.google.gson.Gson;
import com.medstore.update.AppRelease;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.LongConsumer;

/**
 * Updates for "This PC only" installs, which have no MedStore server to ask: the newest signed
 * release on GitHub. Every file is checked against the release key before it is used
 * (see {@link Installer#install}), so a changed download is refused.
 */
final class GitHubUpdates {

    static final String RELEASES = "https://github.com/LuckyKrishnani/medstore-pro/releases";
    private static final Gson GSON = new Gson();

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** The newest signed release, or null if the newest GitHub release has no update file yet. */
    AppRelease latest() throws IOException, InterruptedException {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(RELEASES + "/latest/download/latest.release.json"))
                .timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (r.statusCode() == 404) return null;
        if (r.statusCode() != 200) throw new IOException("GitHub answered HTTP " + r.statusCode());
        AppRelease rel = GSON.fromJson(r.body(), AppRelease.class);
        if (rel == null || rel.fileName == null || !rel.fileName.matches("[A-Za-z0-9._-]+\\.jar")) return null;
        return rel;
    }

    void download(AppRelease rel, OutputStream out, LongConsumer progress) throws IOException {
        URI uri = URI.create(RELEASES + "/download/v" + rel.version + "/" + rel.fileName);
        try {
            HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(30)).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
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
}
