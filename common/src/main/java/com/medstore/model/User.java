package com.medstore.model;

import java.time.LocalDateTime;

public class User {
    private long          id;
    private String        userId;          // "ADMIN" or "SM-001"
    private String        fullName;
    private String        passwordHash;
    private UserRole      role;
    private String        branchCode;
    private int           counterNumber;
    private boolean       active;
    private LocalDateTime lastLogin;
    private LocalDateTime createdAt;

    // ── constructors ──────────────────────────────────────────────────────────

    public User() {}

    public User(String userId, String fullName, String passwordHash,
                UserRole role, String branchCode, int counterNumber) {
        this.userId        = userId;
        this.fullName      = fullName;
        this.passwordHash  = passwordHash;
        this.role          = role;
        this.branchCode    = branchCode;
        this.counterNumber = counterNumber;
        this.active        = true;
    }

    // ── getters / setters ─────────────────────────────────────────────────────

    public long          getId()            { return id; }
    public void          setId(long id)     { this.id = id; }

    public String        getUserId()        { return userId; }
    public void          setUserId(String u){ this.userId = u; }

    public String        getFullName()      { return fullName; }
    public void          setFullName(String n){ this.fullName = n; }

    public String        getPasswordHash()  { return passwordHash; }
    public void          setPasswordHash(String h){ this.passwordHash = h; }

    public UserRole      getRole()          { return role; }
    public void          setRole(UserRole r){ this.role = r; }

    public String        getBranchCode()    { return branchCode; }
    public void          setBranchCode(String b){ this.branchCode = b; }

    public int           getCounterNumber() { return counterNumber; }
    public void          setCounterNumber(int c){ this.counterNumber = c; }

    public boolean       isActive()         { return active; }
    public void          setActive(boolean a){ this.active = a; }

    public LocalDateTime getLastLogin()     { return lastLogin; }
    public void          setLastLogin(LocalDateTime l){ this.lastLogin = l; }

    public LocalDateTime getCreatedAt()     { return createdAt; }
    public void          setCreatedAt(LocalDateTime c){ this.createdAt = c; }

    @Override
    public String toString() {
        return "[" + userId + "] " + fullName + " (" + role + ")";
    }
}
