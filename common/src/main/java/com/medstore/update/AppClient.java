package com.medstore.update;

/** One PC that has talked to the server: which branch, who last used it, which app version. */
public class AppClient {
    public String pcId;
    public String pcName;
    public String branchCode;
    public String userId;
    public String version;
    public String lastSeen;

    public String getPcId()       { return pcId; }
    public String getPcName()     { return pcName; }
    public String getBranchCode() { return branchCode; }
    public String getUserId()     { return userId; }
    public String getVersion()    { return version; }
    public String getLastSeen()   { return lastSeen; }
}
