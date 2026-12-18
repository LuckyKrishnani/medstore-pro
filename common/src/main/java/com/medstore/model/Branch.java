package com.medstore.model;

/** One shop location. Exactly one branch is the main branch (head office). */
public class Branch {
    private String  code;        // e.g. "BR001"
    private String  name;        // e.g. "Darshan Medical — Main Road"
    private String  address;
    private String  phone;
    private String  gstin;
    private boolean main;
    private boolean active = true;

    public Branch() {}

    public Branch(String code, String name, boolean main) {
        this.code = code;
        this.name = name;
        this.main = main;
    }

    public String  getCode()              { return code; }
    public void    setCode(String v)      { this.code = v; }
    public String  getName()              { return name; }
    public void    setName(String v)      { this.name = v; }
    public String  getAddress()           { return address; }
    public void    setAddress(String v)   { this.address = v; }
    public String  getPhone()             { return phone; }
    public void    setPhone(String v)     { this.phone = v; }
    public String  getGstin()             { return gstin; }
    public void    setGstin(String v)     { this.gstin = v; }
    public boolean isMain()               { return main; }
    public void    setMain(boolean v)     { this.main = v; }
    public boolean isActive()             { return active; }
    public void    setActive(boolean v)   { this.active = v; }

    /** Shown in branch pickers. */
    @Override public String toString() {
        return code + (name == null || name.isBlank() ? "" : " — " + name) + (main ? " (Main)" : "");
    }
}
