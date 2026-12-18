package com.medstore.model;

import java.math.BigDecimal;

/** Dashboard card: what hospitals owe and what is waiting to clear. */
public class HospitalDuesSummary {
    private BigDecimal totalDues = BigDecimal.ZERO;
    private BigDecimal over90 = BigDecimal.ZERO;
    private BigDecimal disputed = BigDecimal.ZERO;
    private int        chequesToClear;
    private BigDecimal chequesToClearAmount = BigDecimal.ZERO;
    private int        chequesDueToday;     // received, cheque date today or earlier, not yet deposited

    public BigDecimal getTotalDues() { return totalDues; }
    public void setTotalDues(BigDecimal v) { totalDues = v; }
    public BigDecimal getOver90() { return over90; }
    public void setOver90(BigDecimal v) { over90 = v; }
    public BigDecimal getDisputed() { return disputed; }
    public void setDisputed(BigDecimal v) { disputed = v; }
    public int getChequesToClear() { return chequesToClear; }
    public void setChequesToClear(int v) { chequesToClear = v; }
    public BigDecimal getChequesToClearAmount() { return chequesToClearAmount; }
    public void setChequesToClearAmount(BigDecimal v) { chequesToClearAmount = v; }
    public int getChequesDueToday() { return chequesDueToday; }
    public void setChequesDueToday(int v) { chequesDueToday = v; }
}
