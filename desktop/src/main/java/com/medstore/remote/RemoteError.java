package com.medstore.remote;

import java.sql.SQLException;

/** A failed call to the cloud API (server-side error, permission denied, or no connection). */
public class RemoteError extends RuntimeException {

    private final String type;
    private final int    status;

    public RemoteError(String type, String message, int status) {
        super(message);
        this.type = type;
        this.status = status;
    }

    /** Server-side error type, e.g. "SQLException", "Forbidden", "Network". */
    public String getType()  { return type; }

    /** HTTP status, or 0 when the server could not be reached. */
    public int    getStatus() { return status; }

    public boolean isNetwork() { return status == 0; }

    /** For DAO methods declared "throws SQLException": existing catch blocks keep working. */
    public SQLException asSqlException() {
        SQLException e = new SQLException(getMessage());
        e.initCause(this);
        return e;
    }
}
