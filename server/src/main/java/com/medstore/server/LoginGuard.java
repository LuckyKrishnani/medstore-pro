package com.medstore.server;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Locks a (client IP, user id) pair for a while after repeated failed logins. */
final class LoginGuard {

    private static final int  MAX_FAILURES = 5;
    private static final long LOCK_MS      = 5 * 60_000;

    private static final class Entry { int failures; long lockedUntil; }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    boolean isLocked(String key) {
        Entry e = entries.get(key);
        return e != null && e.lockedUntil > System.currentTimeMillis();
    }

    synchronized void failed(String key) {
        Entry e = entries.computeIfAbsent(key, k -> new Entry());
        if (e.lockedUntil != 0 && e.lockedUntil <= System.currentTimeMillis()) { e.failures = 0; e.lockedUntil = 0; }
        if (++e.failures >= MAX_FAILURES) e.lockedUntil = System.currentTimeMillis() + LOCK_MS;
        if (entries.size() > 10_000) entries.clear();   // bound memory under attack
    }

    void succeeded(String key) { entries.remove(key); }
}
