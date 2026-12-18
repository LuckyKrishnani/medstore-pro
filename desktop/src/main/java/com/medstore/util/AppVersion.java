package com.medstore.util;

/** The app version, taken from the jar manifest (stamped by Maven from the pom). */
public final class AppVersion {

    private AppVersion() {}

    public static String get() {
        String v = AppVersion.class.getPackage().getImplementationVersion();
        return v == null || v.isBlank() ? "dev" : v;
    }

    /** e.g. "v2.0.0". */
    public static String label() { return "v" + get(); }
}
