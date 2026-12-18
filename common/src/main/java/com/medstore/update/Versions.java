package com.medstore.update;

/**
 * Compares app versions such as "2.0.0", "2.1.0", "2.10.3". Missing parts count as 0;
 * anything that is not a number ("dev", null) is treated as the lowest version.
 */
public final class Versions {

    private Versions() {}

    /** @return negative if a &lt; b, 0 if equal, positive if a &gt; b */
    public static int compare(String a, String b) {
        int[] x = parse(a), y = parse(b);
        if (x == null || y == null) return x == null ? (y == null ? 0 : -1) : 1;
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? x[i] : 0, q = i < y.length ? y[i] : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    public static boolean isValid(String v) { return parse(v) != null; }

    /** true when {@code version} is below {@code minimum} (a blank minimum never blocks). */
    public static boolean below(String version, String minimum) {
        if (minimum == null || minimum.isBlank()) return false;
        return compare(version, minimum) < 0;
    }

    private static int[] parse(String v) {
        if (v == null) return null;
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash > 0) s = s.substring(0, dash);
        if (s.isEmpty()) return null;
        String[] parts = s.split("\\.");
        if (parts.length > 4) return null;
        int[] out = new int[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) {
                out[i] = Integer.parseInt(parts[i]);
                if (out[i] < 0) return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }
}
