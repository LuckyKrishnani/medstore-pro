package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** One line of the controlled-drug register. */
public class ControlledDrugEntry {
    private long id;
    private String branchCode;
    private LocalDateTime entryDate;
    private String invoiceNumber;
    private long medicineId;
    private String medicineName;
    private String batchNumber;
    private BigDecimal quantity;
    private String patientName;
    private String patientPhone;
    private String patientCnic;
    private String patientAddress;
    private String prescriberName;
    private String prescriptionRef;
    private String userId;
    private String status;

    public long getId() { return id; }
    public void setId(long v) { this.id = v; }
    public String getBranchCode() { return branchCode; }
    public void setBranchCode(String v) { this.branchCode = v; }
    public LocalDateTime getEntryDate() { return entryDate; }
    public void setEntryDate(LocalDateTime v) { this.entryDate = v; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public void setInvoiceNumber(String v) { this.invoiceNumber = v; }
    public long getMedicineId() { return medicineId; }
    public void setMedicineId(long v) { this.medicineId = v; }
    public String getMedicineName() { return medicineName; }
    public void setMedicineName(String v) { this.medicineName = v; }
    public String getBatchNumber() { return batchNumber; }
    public void setBatchNumber(String v) { this.batchNumber = v; }
    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal v) { this.quantity = v; }
    public String getPatientName() { return patientName; }
    public void setPatientName(String v) { this.patientName = v; }
    public String getPatientPhone() { return patientPhone; }
    public void setPatientPhone(String v) { this.patientPhone = v; }
    public String getPatientCnic() { return patientCnic; }
    public void setPatientCnic(String v) { this.patientCnic = v; }
    public String getPatientAddress() { return patientAddress; }
    public void setPatientAddress(String v) { this.patientAddress = v; }
    public String getPrescriberName() { return prescriberName; }
    public void setPrescriberName(String v) { this.prescriberName = v; }
    public String getPrescriptionRef() { return prescriptionRef; }
    public void setPrescriptionRef(String v) { this.prescriptionRef = v; }
    public String getUserId() { return userId; }
    public void setUserId(String v) { this.userId = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
}
