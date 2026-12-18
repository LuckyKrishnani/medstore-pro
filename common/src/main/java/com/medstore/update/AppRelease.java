package com.medstore.update;

/**
 * One published desktop release (row of app_releases), and the answer of
 * GET /api/app/latest. The file is signed on the release PC with Ed25519; the
 * launcher checks size, SHA-256 and signature before installing it.
 */
public class AppRelease {
    public String  version;
    public String  releaseDate;      // yyyy-MM-dd
    public String  minVersion;       // PCs below this are refused by the server (HTTP 426)
    public String  fileName;
    public long    size;
    public String  sha256;           // lower-case hex
    public String  signature;        // Base64 Ed25519 signature of the file
    public String  notesEn;
    public String  notesUr;
    public String  rollout;          // comma-separated branch codes; blank = every branch
    public boolean active = true;

    /** Filled in /api/app/latest only: the PC's version differs from this one. */
    public boolean updateAvailable;
    /** Filled in /api/app/latest only: the PC is newer than the newest active release (it was withdrawn). */
    public boolean downgrade;

    public String getVersion()     { return version; }
    public String getReleaseDate() { return releaseDate; }
    public String getMinVersion()  { return minVersion; }
    public long   getSize()        { return size; }
    public String getRollout()     { return rollout == null || rollout.isBlank() ? "All branches" : rollout; }
    public boolean isActive()      { return active; }
    public String getStatus()      { return active ? "Active" : "Withdrawn"; }

    /** true if this release is offered to {@code branch}. */
    public boolean offeredTo(String branch) {
        if (rollout == null || rollout.isBlank()) return true;
        if (branch == null) return false;
        for (String b : rollout.split(",")) if (b.trim().equalsIgnoreCase(branch.trim())) return true;
        return false;
    }
}
