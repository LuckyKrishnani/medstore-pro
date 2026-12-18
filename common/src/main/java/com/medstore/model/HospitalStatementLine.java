package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/** One line of a hospital's statement of account. Debit = billed, credit = received or deducted. */
public class HospitalStatementLine {
    private LocalDate  date;
    private String     type;          // OPENING, INVOICE, RECEIPT, TAX, PENALTY, WRITE_OFF, BOUNCE, CLOSING
    private String     reference;
    private String     description;
    private BigDecimal debit = BigDecimal.ZERO;
    private BigDecimal credit = BigDecimal.ZERO;
    private BigDecimal balance = BigDecimal.ZERO;

    public HospitalStatementLine() {}

    public HospitalStatementLine(LocalDate date, String type, String reference, String description,
                                 BigDecimal debit, BigDecimal credit) {
        this.date = date; this.type = type; this.reference = reference; this.description = description;
        this.debit = debit == null ? BigDecimal.ZERO : debit;
        this.credit = credit == null ? BigDecimal.ZERO : credit;
    }

    public LocalDate getDate() { return date; }
    public void setDate(LocalDate v) { date = v; }
    public String getType() { return type; }
    public void setType(String v) { type = v; }
    public String getReference() { return reference; }
    public void setReference(String v) { reference = v; }
    public String getDescription() { return description; }
    public void setDescription(String v) { description = v; }
    public BigDecimal getDebit() { return debit; }
    public void setDebit(BigDecimal v) { debit = v; }
    public BigDecimal getCredit() { return credit; }
    public void setCredit(BigDecimal v) { credit = v; }
    public BigDecimal getBalance() { return balance; }
    public void setBalance(BigDecimal v) { balance = v; }
}
