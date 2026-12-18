package com.medstore.server;

import com.google.gson.Gson;
import com.medstore.dao.AppReleaseDAO;
import com.medstore.rpc.Json;
import com.medstore.rpc.RpcProtocol;
import com.medstore.update.AppRelease;
import com.medstore.update.Versions;
import io.javalin.Javalin;
import io.javalin.http.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

/**
 * Update endpoints used by the launcher before login (no token needed: releases hold no
 * secrets, and every file is signed):
 *   GET /api/app/latest?branch=BR001&version=2.0.0  newest release offered to the branch
 *   GET /api/app/download/{version}                 the signed jar
 *   GET /api/app/release/{version}                  notes, for "What's new"
 */
final class UpdateRoutes {

    private static final Logger log = LoggerFactory.getLogger(UpdateRoutes.class);
    private static final Gson GSON = Json.gson();

    private UpdateRoutes() {}

    static void install(Javalin app) {
        app.get("/api/app/latest", UpdateRoutes::latest);
        app.get("/api/app/download/{version}", UpdateRoutes::download);
        app.get("/api/app/release/{version}", UpdateRoutes::release);
    }

    private static void latest(Context ctx) throws Exception {
        String branch = trim(ctx.queryParam("branch"));
        String version = trim(ctx.queryParam("version"));
        if (version == null) version = trim(ctx.header(RpcProtocol.APP_VERSION_HEADER));
        AppReleaseDAO.recordClient(ctx.header(RpcProtocol.PC_ID_HEADER), ctx.header(RpcProtocol.PC_NAME_HEADER),
                                   branch, null, version);
        Optional<AppRelease> best = AppReleaseDAO.latestFor(branch);
        if (best.isEmpty()) { json(ctx, 200, Map.of("version", "")); return; }
        AppRelease r = best.get();
        r.updateAvailable = version == null || Versions.compare(version, r.version) != 0;
        r.downgrade = version != null && Versions.compare(version, r.version) > 0;
        json(ctx, 200, r);
    }

    private static void download(Context ctx) throws Exception {
        String version = ctx.pathParam("version");
        Optional<AppRelease> r = AppReleaseDAO.find(version);
        if (r.isEmpty() || !r.get().active) { error(ctx, 404, "Release " + version + " is not available"); return; }
        Path file = AppReleaseDAO.releasesDir().resolve(r.get().fileName).normalize();
        if (!file.startsWith(AppReleaseDAO.releasesDir()) || !Files.isRegularFile(file)) {
            log.warn("Release file for {} missing: {}", version, file);
            error(ctx, 404, "Release file missing on the server"); return;
        }
        ctx.status(200).contentType("application/java-archive");
        ctx.header("Content-Length", String.valueOf(Files.size(file)));
        ctx.header("Content-Disposition", "attachment; filename=\"" + r.get().fileName + "\"");
        try (InputStream in = Files.newInputStream(file)) {
            in.transferTo(ctx.outputStream());
        }
    }

    private static void release(Context ctx) throws Exception {
        Optional<AppRelease> r = AppReleaseDAO.find(ctx.pathParam("version"));
        if (r.isEmpty()) { error(ctx, 404, "No such release"); return; }
        AppRelease out = new AppRelease();
        out.version = r.get().version;
        out.releaseDate = r.get().releaseDate;
        out.notesEn = r.get().notesEn;
        out.notesUr = r.get().notesUr;
        out.active = r.get().active;
        json(ctx, 200, out);
    }

    /**
     * @return a "please update" message if the PC's version is below the minimum for the
     *         branch, else null. A PC that sends no version (older than 2.1) counts as below.
     */
    static String versionRefusal(Context ctx, String branch) {
        String min = AppReleaseDAO.minVersionFor(branch);
        if (min == null) return null;
        String v = trim(ctx.header(RpcProtocol.APP_VERSION_HEADER));
        if (!Versions.below(v, min)) return null;
        return "Please update MedStore. This PC has version " + (v == null ? "older than 2.1" : v)
                + "; version " + min + " or newer is required. Close MedStore and open it again to update.";
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static void json(Context ctx, int status, Object body) {
        ctx.status(status).contentType("application/json").result(GSON.toJson(body));
    }

    private static void error(Context ctx, int status, String message) {
        json(ctx, status, Map.of("error", new RpcProtocol.ErrorBody("NotFound", message)));
    }
}
