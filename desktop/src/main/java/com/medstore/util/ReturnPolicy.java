package com.medstore.util;

import com.medstore.dao.SettingsDAO;

/** The return policy line printed on every receipt; the days come from the server setting return.days. */
public final class ReturnPolicy {
    private static volatile int days = 7;
    private static volatile long loadedAt;

    private ReturnPolicy() {}

    public static String text() {
        int d = days();
        return "Medicines are returned only with this bill, within " + d + (d == 1 ? " day" : " days")
                + ", in uncut and undamaged strips.";
    }

    /** Cached for 10 minutes; keeps the last known value (default 7) if the server cannot be reached. */
    public static int days() {
        if (System.currentTimeMillis() - loadedAt > 600_000) {
            loadedAt = System.currentTimeMillis();
            try {
                String v = new SettingsDAO().getAll().get("return.days");
                if (v != null && !v.isBlank()) days = Integer.parseInt(v.trim());
            } catch (Exception ignored) { }
        }
        return days;
    }
}
