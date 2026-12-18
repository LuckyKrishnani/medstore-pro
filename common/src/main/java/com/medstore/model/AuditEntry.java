package com.medstore.model;

import java.time.LocalDateTime;

/** One line of the audit log: who did what, when, before and after. */
public class AuditEntry {
    private long          id;
    private LocalDateTime createdAt;
    private String        branchCode;
    private String        userId;
    private String        action;
    private String        entity;
    private String        entityRef;
    private String        oldValue;
    private String        newValue;
    private String        approvedBy;
    private String        details;

    public long          getId()                 { return id; }
    public void          setId(long v)           { this.id = v; }
    public LocalDateTime getCreatedAt()          { return createdAt; }
    public void          setCreatedAt(LocalDateTime v) { this.createdAt = v; }
    public String        getBranchCode()         { return branchCode; }
    public void          setBranchCode(String v) { this.branchCode = v; }
    public String        getUserId()             { return userId; }
    public void          setUserId(String v)     { this.userId = v; }
    public String        getAction()             { return action; }
    public void          setAction(String v)     { this.action = v; }
    public String        getEntity()             { return entity; }
    public void          setEntity(String v)     { this.entity = v; }
    public String        getEntityRef()          { return entityRef; }
    public void          setEntityRef(String v)  { this.entityRef = v; }
    public String        getOldValue()           { return oldValue; }
    public void          setOldValue(String v)   { this.oldValue = v; }
    public String        getNewValue()           { return newValue; }
    public void          setNewValue(String v)   { this.newValue = v; }
    public String        getApprovedBy()         { return approvedBy; }
    public void          setApprovedBy(String v) { this.approvedBy = v; }
    public String        getDetails()            { return details; }
    public void          setDetails(String v)    { this.details = v; }
}
