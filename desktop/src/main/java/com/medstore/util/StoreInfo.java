package com.medstore.util;

import com.medstore.config.AppConfig;
import com.medstore.dao.SettingsDAO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * Store details (name, address, phone, NTN, receipt footer) are kept on the server and
 * edited in Settings. Receipts and invoices read this PC's copy in app.properties, which
 * used to be written only on the PC where Settings was saved; every other counter printed
 * without an address. After sign-in this copies the server's values down.
 */
public final class StoreInfo {

    private static final Logger log = LoggerFactory.getLogger(StoreInfo.class);

    /** server key → this PC's key */
    private static final String[][] KEYS = {
        {"store_name", "store_name"}, {"store_address", "store_address"}, {"store_phone", "store_phone"},
        {"gstin", "gstin"}, {"gstin", "store_ntn"}, {"currency_symbol", "currency_symbol"},
        {"receipt_footer", "receipt_footer"},
    };

    private StoreInfo() {}

    /** Runs in the background; a failure only means the PC keeps its previous copy. */
    public static void syncInBackground() {
        Thread t = new Thread(() -> {
            try {
                if (apply(new SettingsDAO().getAll())) AppConfig.save();
            } catch (Exception e) {
                log.debug("Store details not refreshed: {}", e.getMessage());
            }
        }, "store-info-sync");
        t.setDaemon(true);
        t.start();
    }

    /** Copies non-blank server values into AppConfig; true when anything changed. */
    static boolean apply(Map<String, String> server) {
        if (server == null) return false;
        boolean changed = false;
        for (String[] k : KEYS) {
            String v = server.get(k[0]);
            if (v == null || v.isBlank()) continue;
            if (!v.trim().equals(AppConfig.get(k[1], null))) { AppConfig.set(k[1], v.trim()); changed = true; }
        }
        return changed;
    }
}
