package com.medstore.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** One line of an invoice's history: a stage change, a follow-up call, a dispute, a write-off or a document. */
public class HospitalInvoiceEvent {
    private long          id;
    private long          invoiceId;
    private String        kind;          // STAGE, FOLLOW_UP, DISPUTE, WRITE_OFF, DOCUMENT
    private String        fromValue;
    private String        toValue;
    private String        contactPerson;
    private LocalDate     promiseDate;
    private String        note;
    private String        userId;
    private LocalDateTime createdAt;

    public long getId() { return id; }
    public void setId(long v) { id = v; }
    public long getInvoiceId() { return invoiceId; }
    public void setInvoiceId(long v) { invoiceId = v; }
    public String getKind() { return kind; }
    public void setKind(String v) { kind = v; }
    public String getFromValue() { return fromValue; }
    public void setFromValue(String v) { fromValue = v; }
    public String getToValue() { return toValue; }
    public void setToValue(String v) { toValue = v; }
    public String getContactPerson() { return contactPerson; }
    public void setContactPerson(String v) { contactPerson = v; }
    public LocalDate getPromiseDate() { return promiseDate; }
    public void setPromiseDate(LocalDate v) { promiseDate = v; }
    public String getNote() { return note; }
    public void setNote(String v) { note = v; }
    public String getUserId() { return userId; }
    public void setUserId(String v) { userId = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime v) { createdAt = v; }
}
