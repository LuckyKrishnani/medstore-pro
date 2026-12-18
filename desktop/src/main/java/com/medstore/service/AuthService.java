package com.medstore.service;

import com.medstore.model.User;
import com.medstore.remote.Remote;
import com.medstore.remote.RemoteError;
import com.medstore.rpc.RpcProtocol;
import com.medstore.util.SessionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;

/**
 * Desktop side of authentication. Passwords are checked and hashed only on the cloud
 * server; this class never sees a password hash.
 */
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final AccountService accounts = new AccountService();

    /**
     * Logs in against the cloud server and starts the session.
     * @return the user
     * @throws RemoteError with a user-readable message (wrong password, locked out,
     *                     no internet, server address wrong, …)
     */
    public User login(String userId, String rawPass) {
        RpcProtocol.LoginResponse resp = Remote.login(userId.trim().toUpperCase(), rawPass);
        SessionManager.login(resp);
        log.info("Logged in as {} (branch {})", resp.user.getUserId(), resp.user.getBranchCode());
        return resp.user;
    }

    /** Changes the logged-in user's own password (server verifies the current one). */
    public void changeOwnPassword(String currentRawPass, String newRawPass) throws SQLException {
        accounts.changeOwnPassword(currentRawPass, newRawPass);
    }

    /** Creates a salesman in the admin's own branch. */
    public User createSalesman(String fullName, String rawPass, int counterNumber) throws SQLException {
        return accounts.createSalesman(fullName, rawPass, counterNumber);
    }
}
