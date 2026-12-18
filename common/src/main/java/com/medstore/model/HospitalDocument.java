package com.medstore.model;

import java.time.LocalDateTime;

/** A scanned challan, receiving note or letter attached to a hospital invoice. */
public class HospitalDocument {
    private long          id;
    private long          invoiceId;
    private String        fileName;
    private int           sizeBytes;
    private String        contentBase64;   // only filled when one document is fetched
    private String        uploadedBy;
    private LocalDateTime uploadedAt;

    public long getId() { return id; }
    public void setId(long v) { id = v; }
    public long getInvoiceId() { return invoiceId; }
    public void setInvoiceId(long v) { invoiceId = v; }
    public String getFileName() { return fileName; }
    public void setFileName(String v) { fileName = v; }
    public int getSizeBytes() { return sizeBytes; }
    public void setSizeBytes(int v) { sizeBytes = v; }
    public String getContentBase64() { return contentBase64; }
    public void setContentBase64(String v) { contentBase64 = v; }
    public String getUploadedBy() { return uploadedBy; }
    public void setUploadedBy(String v) { uploadedBy = v; }
    public LocalDateTime getUploadedAt() { return uploadedAt; }
    public void setUploadedAt(LocalDateTime v) { uploadedAt = v; }
}
