package com.medstore.server;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.config.SchemaInitializer;
import com.medstore.dao.*;
import com.medstore.model.User;
import com.medstore.model.UserRole;
import com.medstore.rpc.Json;
import com.medstore.rpc.RpcProtocol;
import com.medstore.service.AccountService;
import com.medstore.service.AuthService;
import com.medstore.service.BillingService;
import com.medstore.service.SmartOrderService;
import com.medstore.util.SessionManager;
import io.javalin.Javalin;
import io.javalin.http.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MedStore cloud API server.
 *
 * Desktop apps in every branch connect here over HTTPS. This process is the only thing
 * that holds database credentials. Deploy it behind the cloud provider's HTTPS endpoint.
 *
 * Required environment: DB_HOST (or DB_URL), DB_USER, DB_PASSWORD, JWT_SECRET.
 * Optional: PORT (8080), DB_PORT, DB_NAME, DB_SSL_MODE, MAIN_BRANCH (BR001),
 *           ADMIN_INITIAL_PASSWORD (creates the first ADMIN on an empty database).
 */
public final class ServerMain {

    private static final Logger log = LoggerFactory.getLogger(ServerMain.class);
    private static final Gson GSON = Json.gson();

    private final TokenService   tokens;
    private final RpcDispatcher  rpc = new RpcDispatcher();
    private final AuthService    auth = new AuthService();
    private final UserDAO        users = new UserDAO();
    private final BranchDAO      branches = new BranchDAO();
    private final LoginGuard     loginGuard = new LoginGuard();

    /** Short cache so deactivating a user takes effect within a minute without a DB hit per call. */
    private final Map<String, CachedUser> userCache = new ConcurrentHashMap<>();
    private static final long USER_CACHE_MS = 60_000;

    private static final class CachedUser {
        final User user; final long at;
        CachedUser(User user) { this.user = user; this.at = System.currentTimeMillis(); }
    }

    private ServerMain() {
        tokens = new TokenService(AppConfig.getJwtSecret(), AppConfig.getTokenHours());

        rpc.register("BranchDAO",           branches);
        rpc.register("BillDAO",             new BillDAO());
        rpc.register("CashFlowDAO",         new CashFlowDAO());
        rpc.register("CategoryDAO",         new CategoryDAO());
        rpc.register("CompanyDAO",          new CompanyDAO());
        rpc.register("CounterClosingDAO",   new CounterClosingDAO());
        rpc.register("CustomerDAO",         new CustomerDAO());
        rpc.register("ExportDAO",           new ExportDAO());
        rpc.register("HospitalCustomerDAO", new HospitalCustomerDAO());
        rpc.register("QuotationDAO", new com.medstore.dao.QuotationDAO());
        rpc.register("HospitalInvoiceDAO",  new HospitalInvoiceDAO());
        rpc.register("HospitalReportsDAO",  new HospitalReportsDAO());
        rpc.register("HospitalReceiptService", new com.medstore.service.HospitalReceiptService());
        rpc.register("MedicineDAO",         new MedicineDAO());
        rpc.register("MedicineSupplierDAO", new MedicineSupplierDAO());
        rpc.register("PurchaseDAO",         new PurchaseDAO());
        rpc.register("PurchaseOrderDAO",    new PurchaseOrderDAO());
        rpc.register("ReportsDAO",          new ReportsDAO());
        rpc.register("SaleReturnDAO",       new SaleReturnDAO());
        rpc.register("SettingsDAO",         new SettingsDAO());
        rpc.register("SupplierDAO",         new SupplierDAO());
        rpc.register("SupplierReturnDAO",   new SupplierReturnDAO());
        rpc.register("UdharPaymentDAO",     new UdharPaymentDAO());
        rpc.register("BillingService",      new BillingService());
        rpc.register("SmartOrderService",   new SmartOrderService());
        rpc.register("AccountService",      new AccountService());
        rpc.register("TransferService",     new com.medstore.service.TransferService());
        rpc.register("AuditDAO",            new AuditDAO());
        rpc.register("ControlledDrugDAO",   new ControlledDrugDAO());
        rpc.register("AppReleaseDAO",       new AppReleaseDAO());
        rpc.register("PurchaseScanService", new com.medstore.service.PurchaseScanService());
    }

    public static void main(String[] args) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(java.time.ZoneId.of(AppConfig.getStoreTimezone())));
        DatabaseConfig.init();
        SchemaInitializer.run();
        BranchBootstrap.run();
        StockBootstrap.run();
        ExpirySweep.start();
        CatalogSeeder.run();
        try { new AppReleaseDAO().rescan(); } catch (Exception e) { log.warn("Release scan failed: {}", e.getMessage()); }

        ServerMain server = new ServerMain();
        Javalin app = server.routes();
        String bindHost = AppConfig.getBindHost();
        if (bindHost.isEmpty()) app.start(AppConfig.getPort());
        else app.start(bindHost, AppConfig.getPort());
        log.info("MedStore cloud API listening on port {} (main branch {})",
                 AppConfig.getPort(), AppConfig.getMainBranchCode());

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            app.stop();
            DatabaseConfig.close();
        }, "shutdown"));
    }

    Javalin routes() {
        Javalin app = Javalin.create(cfg -> {
            cfg.showJavalinBanner = false;
            cfg.http.maxRequestSize = 30_000_000L;   // bill photos (20 MB, Base64), bulk imports
        });

        app.get("/api/health", ctx -> json(ctx, 200, Map.of("status", "ok")));
        app.post("/api/auth/login", this::login);
        app.post("/api/rpc/{target}/{method}", this::rpcCall);
        UpdateRoutes.install(app);

        app.exception(Exception.class, (e, ctx) -> {
            log.error("Unhandled error on {}", ctx.path(), e);
            error(ctx, 500, "ServerError", "Internal server error");
        });
        return app;
    }

    // ── Login ────────────────────────────────────────────────────────────────

    private void login(Context ctx) {
        RpcProtocol.LoginRequest req;
        try { req = GSON.fromJson(ctx.body(), RpcProtocol.LoginRequest.class); }
        catch (Exception e) { error(ctx, 400, "BadRequest", "Invalid request"); return; }
        if (req == null || req.userId == null || req.password == null) {
            error(ctx, 400, "BadRequest", "User ID and password are required"); return;
        }
        String userId = req.userId.trim().toUpperCase();
        String guardKey = clientIp(ctx) + "|" + userId;
        if (loginGuard.isLocked(guardKey)) {
            error(ctx, 429, "TooManyAttempts", "Too many failed logins. Try again in a few minutes."); return;
        }

        Optional<User> result = auth.login(userId, req.password);
        if (result.isEmpty()) {
            loginGuard.failed(guardKey);
            error(ctx, 401, "LoginFailed", "Invalid User ID or Password"); return;
        }
        loginGuard.succeeded(guardKey);

        User user = result.get();
        String refusal = UpdateRoutes.versionRefusal(ctx, user.getBranchCode());
        if (refusal != null) { error(ctx, 426, "UpdateRequired", refusal); return; }
        if (!branchActive(user)) {
            error(ctx, 403, "BranchInactive", "Your branch (" + user.getBranchCode() + ") is not active. Contact head office.");
            return;
        }
        TokenService.Issued issued = tokens.issue(user);
        AppReleaseDAO.recordClient(ctx.header(RpcProtocol.PC_ID_HEADER), ctx.header(RpcProtocol.PC_NAME_HEADER),
                user.getBranchCode(), user.getUserId(), ctx.header(RpcProtocol.APP_VERSION_HEADER));
        userCache.put(user.getUserId(), new CachedUser(user));

        RpcProtocol.LoginResponse resp = new RpcProtocol.LoginResponse();
        resp.token = issued.token;
        resp.expiresAtEpochSec = issued.expiresAtEpochSec;
        resp.mainBranchCode = AppConfig.getMainBranchCode();
        boolean atMain = com.medstore.util.SessionManager.atMainBranch(user);
        resp.canViewAllBranches = user.getRole().canViewAllBranches(atMain);
        resp.permissions = user.getRole().accessMap(atMain);
        try { resp.branches = branches.findAll(); } catch (SQLException e) { resp.branches = java.util.List.of(); }
        User safe = copyWithoutHash(user);
        resp.user = safe;
        json(ctx, 200, resp);
    }

    // ── RPC ──────────────────────────────────────────────────────────────────

    private void rpcCall(Context ctx) throws Exception {
        User user = authenticate(ctx);
        if (user == null) return;   // response already written
        String refusal = UpdateRoutes.versionRefusal(ctx, user.getBranchCode());
        if (refusal != null) { error(ctx, 426, "UpdateRequired", refusal); return; }

        boolean atMain = com.medstore.util.SessionManager.atMainBranch(user);
        boolean mainAdmin = user.getRole().canViewAllBranches(atMain);   // may pick a branch / all branches
        String viewBranch = user.getBranchCode().trim();
        String requested = ctx.header(RpcProtocol.VIEW_BRANCH_HEADER);
        if (mainAdmin && requested != null && !requested.isBlank()) {
            viewBranch = RpcProtocol.ALL_BRANCHES.equalsIgnoreCase(requested.trim())
                    ? null : requested.trim().toUpperCase();
        }

        JsonArray args;
        try {
            String body = ctx.body();
            JsonObject obj = body == null || body.isBlank() ? new JsonObject() : JsonParser.parseString(body).getAsJsonObject();
            args = obj.has("args") && obj.get("args").isJsonArray() ? obj.getAsJsonArray("args") : new JsonArray();
        } catch (Exception e) {
            error(ctx, 400, "BadRequest", "Malformed request body"); return;
        }

        String target = ctx.pathParam("target");
        String method = ctx.pathParam("method");
        String approvedBy = null;
        String approval = ctx.header(RpcProtocol.APPROVAL_HEADER);
        if (approval != null && !approval.isBlank()) {
            approvedBy = verifyApproval(ctx, user, approval);
            if (approvedBy == null) return;   // response already written
        }
        SessionManager.begin(new SessionManager.RequestScope(user, viewBranch, mainAdmin, approvedBy));
        try {
            JsonElement result = rpc.invoke(target, method, args, user.getRole(), atMain, approvedBy != null);
            if (approvedBy != null) auditApproval(target, method, approvedBy);
            JsonObject out = new JsonObject();
            out.add("result", result);
            ctx.status(200).contentType("application/json").result(GSON.toJson(out));
        } catch (RpcDispatcher.RpcException e) {
            error(ctx, e.status, e.type, e.getMessage());
        } catch (com.medstore.util.Approvals.ApprovalRequiredException e) {
            error(ctx, 403, "ApprovalRequired", e.getMessage());
        } catch (BillingService.BillingException e) {
            error(ctx, 422, "BillingException", e.getMessage());
        } catch (com.medstore.stock.StockLedger.StockException e) {
            error(ctx, 422, "StockException", e.getMessage());
        } catch (SQLException e) {
            log.warn("SQL error in {}.{} for {}: {}", target, method, user.getUserId(), e.getMessage());
            error(ctx, 500, "SQLException", e.getMessage());
        } catch (IllegalArgumentException | IllegalStateException | SecurityException e) {
            error(ctx, 422, e.getClass().getSimpleName(), e.getMessage());
        } catch (com.google.gson.JsonParseException e) {
            error(ctx, 400, "BadRequest", "Bad arguments: " + e.getMessage());
        } finally {
            SessionManager.end();
        }
    }

    /**
     * Checks a manager-approval header ("MANAGER_ID:PIN", Base64). The manager must be an
     * active ADMIN of the caller's branch (or of the main branch) with a PIN set.
     * Wrong PINs count toward a lockout per manager, so a 4-digit PIN can't be guessed.
     *
     * @return the approving manager's user id, or null after writing an error response
     */
    private String verifyApproval(Context ctx, User caller, String header) {
        String decoded;
        try {
            decoded = new String(java.util.Base64.getDecoder().decode(header.trim()),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            error(ctx, 400, "BadRequest", "Malformed approval"); return null;
        }
        int i = decoded.indexOf(':');
        if (i <= 0) { error(ctx, 400, "BadRequest", "Malformed approval"); return null; }
        String managerId = decoded.substring(0, i).trim().toUpperCase();
        String pin = decoded.substring(i + 1);

        String guardKey = "pin|" + managerId;
        if (loginGuard.isLocked(guardKey)) {
            error(ctx, 429, "TooManyAttempts",
                  "Too many wrong PINs for " + managerId + ". Try again in a few minutes.");
            return null;
        }
        boolean ok = false;
        try {
            User m = users.findByUserId(managerId).orElse(null);
            String hash = m == null ? null : users.getApprovalPinHash(managerId);
            ok = m != null && m.isActive() && m.getRole() != null && m.getRole().canApprove() && hash != null
                    && org.mindrot.jbcrypt.BCrypt.checkpw(pin, hash)
                    && (isMainBranchAdmin(m) || (m.getBranchCode() != null
                        && m.getBranchCode().trim().equalsIgnoreCase(caller.getBranchCode().trim())));
        } catch (SQLException e) {
            error(ctx, 503, "Unavailable", "Database unavailable"); return null;
        } catch (IllegalArgumentException e) {
            ok = false;   // malformed stored hash
        }
        if (!ok) {
            loginGuard.failed(guardKey);
            log.warn("Approval refused: manager {} for request by {}", managerId, caller.getUserId());
            error(ctx, 403, "ApprovalFailed",
                  "Wrong manager ID or PIN (or this manager has not set an approval PIN).");
            return null;
        }
        loginGuard.succeeded(guardKey);
        return managerId;
    }

    /** @return the caller, or null after writing a 401 response. */
    private User authenticate(Context ctx) {
        String h = ctx.header("Authorization");
        if (h == null || !h.startsWith("Bearer ")) { error(ctx, 401, "Unauthorized", "Please log in"); return null; }
        String userId;
        try { userId = tokens.verify(h.substring(7).trim()); }
        catch (Exception e) { error(ctx, 401, "Unauthorized", "Session expired — please log in again"); return null; }

        CachedUser c = userCache.get(userId);
        User user = c != null && System.currentTimeMillis() - c.at < USER_CACHE_MS ? c.user : null;
        if (user == null) {
            try { user = users.findByUserId(userId).orElse(null); }
            catch (SQLException e) { error(ctx, 503, "Unavailable", "Database unavailable"); return null; }
            if (user != null) userCache.put(userId, new CachedUser(user));
        }
        if (user == null || !user.isActive()) {
            userCache.remove(userId);
            error(ctx, 401, "Unauthorized", "Account disabled — contact your admin"); return null;
        }
        return user;
    }

    /** The main branch's Branch Head: their PIN approves in every branch. */
    private static boolean isMainBranchAdmin(User u) {
        return u.getRole() == UserRole.BRANCH_HEAD && com.medstore.util.SessionManager.atMainBranch(u);
    }

    /** Login and every request are refused while the user's branch is switched off. */
    private boolean branchActive(User u) {
        try {
            for (com.medstore.model.Branch b : branches.findAll()) {
                if (b.getCode().equalsIgnoreCase(u.getBranchCode() == null ? "" : u.getBranchCode().trim())) return b.isActive();
            }
            return false;
        } catch (SQLException e) {
            return true;   // the request itself will report the database problem
        }
    }

    /** Every Branch Head PIN approval is written to the audit log. */
    private static void auditApproval(String target, String method, String approvedBy) {
        try {
            com.medstore.dao.AuditDAO.log("APPROVAL", target, method, null, null, "Approved by " + approvedBy);
        } catch (Exception e) {
            log.warn("Could not audit approval: {}", e.getMessage());
        }
    }

    private static User copyWithoutHash(User u) {
        User c = GSON.fromJson(GSON.toJson(u), User.class);
        c.setPasswordHash(null);
        return c;
    }

    /** Real client address; behind a trusted proxy the last X-Forwarded-For hop is the one the proxy saw. */
    private static String clientIp(Context ctx) {
        if (AppConfig.trustProxy()) {
            String xff = ctx.header("X-Forwarded-For");
            if (xff != null && !xff.isBlank()) {
                String[] hops = xff.split(",");
                return hops[hops.length - 1].trim();
            }
        }
        return ctx.ip();
    }

    private static void json(Context ctx, int status, Object body) {
        ctx.status(status).contentType("application/json").result(GSON.toJson(body));
    }

    private static void error(Context ctx, int status, String type, String message) {
        JsonObject err = new JsonObject();
        err.add("error", GSON.toJsonTree(new RpcProtocol.ErrorBody(type, message)));
        ctx.status(status).contentType("application/json").result(GSON.toJson(err));
    }
}
