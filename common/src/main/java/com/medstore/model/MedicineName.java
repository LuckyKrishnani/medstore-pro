package com.medstore.model;

/** Just a medicine's name and pack size, for name suggestions. */
public class MedicineName {
    public String name;
    public int    packSize;

    public MedicineName() {}
    public MedicineName(String name, int packSize) { this.name = name; this.packSize = packSize; }
}
