package com.medstore.model;

public class Company {
    private long   id;
    private String name;
    private String description;

    public long   getId()              { return id; }
    public void   setId(long id)       { this.id = id; }

    public String getName()            { return name; }
    public void   setName(String n)    { this.name = n; }

    public String getDescription()     { return description; }
    public void   setDescription(String d) { this.description = d; }

    @Override public String toString() { return name != null ? name : ""; }
}
