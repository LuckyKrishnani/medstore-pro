package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Patient and prescriber details required when a bill contains a controlled (scheduled) medicine. */
public class ControlledSaleInfo {
    private String patientName;
    private String patientPhone;
    private String patientCnic;
    private String patientAddress;
    private String prescriberName;
    private String prescriptionRef;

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
}
