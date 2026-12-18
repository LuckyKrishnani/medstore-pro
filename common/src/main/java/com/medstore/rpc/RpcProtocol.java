package com.medstore.rpc;

/**
 * Wire contract between the desktop app and the cloud API.
 *
 *   POST /api/auth/login        {"userId":"ADMIN","password":"..."}  -> LoginResponse
 *   GET  /api/health            -> {"status":"ok"}
 *   POST /api/rpc/{target}/{method}
 *        headers: Authorization: Bearer &lt;token&gt;
 *                 X-View-Branch: BR002 | ALL   (main-branch admins only; ignored for others)
 *        body:    {"args":[ ...arguments in declared order... ]}
 *        200 ->   {"result": ...}
 *        4xx/5xx  {"error":{"type":"SQLException","message":"..."}}
 */
public final class RpcProtocol {
    private RpcProtocol() {}

    public static final String VIEW_BRANCH_HEADER = "X-View-Branch";
    public static final String ALL_BRANCHES = "ALL";

    /**
     * Manager approval for one request: Base64 of "MANAGER_ID:PIN". The server checks
     * the PIN and records the manager in the audit log as the approver.
     */
    public static final String APPROVAL_HEADER = "X-Manager-Approval";

    /** Desktop app version on every request; below the release minimum the server answers 426. */
    public static final String APP_VERSION_HEADER = "X-App-Version";
    /** Random id of this PC (kept in %LOCALAPPDATA%\MedStore\pc-id) and its Windows name. */
    public static final String PC_ID_HEADER   = "X-PC-Id";
    public static final String PC_NAME_HEADER = "X-PC-Name";

    public static final class LoginRequest {
        public String userId;
        public String password;
        public LoginRequest() {}
        public LoginRequest(String userId, String password) { this.userId = userId; this.password = password; }
    }

    public static final class LoginResponse {
        public String token;
        public long   expiresAtEpochSec;
        public com.medstore.model.User user;     // passwordHash always blanked
        public String mainBranchCode;            // the head-office branch
        public boolean canViewAllBranches;       // main-branch Branch Head or Order Registerer
        /** What this user may do (see Permission / UserRole); the desktop hides the rest. */
        public java.util.Map<com.medstore.model.Permission, com.medstore.model.Permission.Access> permissions;
        public java.util.List<com.medstore.model.Branch> branches;
    }

    public static final class ErrorBody {
        public String type;
        public String message;
        public ErrorBody() {}
        public ErrorBody(String type, String message) { this.type = type; this.message = message; }
    }
}
