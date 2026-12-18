package com.medstore.server;

import com.medstore.config.DatabaseConfig;
import com.medstore.stock.StockLedger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Moves stock in batches that have passed their expiry out of the usable figure
 * (medicines.stock_quantity) into medicines.expired_quantity. Runs at start-up and
 * every night just after midnight (store time zone), so low-stock lists, Smart Orders
 * and the POS never count expired stock as stock.
 */
final class ExpirySweep {

    private static final Logger log = LoggerFactory.getLogger(ExpirySweep.class);

    private ExpirySweep() {}

    static void runNow() {
        try (Connection c = DatabaseConfig.getConnection()) {
            int n = StockLedger.syncAll(c);
            log.info("Expiry sweep: usable/expired stock re-split for {} medicines", n);
        } catch (Exception e) {
            log.error("Expiry sweep failed: {}", e.getMessage(), e);
        }
    }

    /** Runs now, then daily at 00:05. */
    static void start() {
        runNow();
        ScheduledExecutorService ex = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "expiry-sweep");
            t.setDaemon(true);
            return t;
        });
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime next = LocalDate.now().plusDays(1).atTime(0, 5);
        long delay = Duration.between(now, next).toMinutes();
        ex.scheduleAtFixedRate(ExpirySweep::runNow, Math.max(delay, 1), TimeUnit.DAYS.toMinutes(1), TimeUnit.MINUTES);
    }
}
