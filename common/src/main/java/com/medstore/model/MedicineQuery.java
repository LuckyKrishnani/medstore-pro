package com.medstore.model;

/** What the Inventory list asks the server for: filters, order, and which part of the result. */
public class MedicineQuery {

    /** Filter chips. */
    public static final String ALL = "ALL", LOW = "LOW", EXPIRING = "EXPIRING", EXPIRED = "EXPIRED";
    /** The most rows one request may return. */
    public static final int MAX_LIMIT = 1000;

    public String  text;              // name, generic, company, barcode or distributor contains this
    public String  company;           // exact company, null = all
    public long    supplierId;        // 0 = all
    public String  status = ALL;
    public int     expiringDays = 60;
    public String  sort;              // see MedicineDAO.SORTS; null = best match, then name
    public boolean descending;
    public int     offset;
    public int     limit = 100;
    public boolean withCounts;        // also count the chips (only needed when the list is reloaded)
}
