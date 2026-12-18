package com.medstore.server;

import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * Registers the built-in catalogue of Pakistani medicines (catalog/pk_medicines.tsv.gz,
 * ~13,000 brands with generic name, manufacturer, form, pack and reference price) in every
 * branch, once per branch. Medicines go in with ZERO stock and minimum stock 0 (= not tracked),
 * so they are searchable at the till and on purchase invoices but cannot be sold until stock
 * arrives through Purchase / Stock Transfer. A medicine the branch already has (same name)
 * is left untouched. Set CATALOG_SEED=false to switch this off.
 */
public final class CatalogSeeder {

    private static final Logger log = LoggerFactory.getLogger(CatalogSeeder.class);
    private static final String RESOURCE = "/catalog/pk_medicines.tsv.gz";
    private static final String SOURCE   = "pk_medicines_2025";

    private CatalogSeeder() {}

    record Entry(String name, String generic, String manufacturer, String form, int packSize,
                 BigDecimal salePrice, BigDecimal mrp) {}

    /** Server start: seed every active branch that has not had the catalogue yet. */
    static void run() {
        if (!AppConfig.getBool("catalog.seed", true)) { log.info("Catalogue seeding is switched off"); return; }
        try (Connection c = DatabaseConfig.getConnection()) {
            ensureTables(c);
            List<String> todo = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery(
                     "SELECT b.code FROM branches b WHERE b.is_active = 1 AND NOT EXISTS " +
                     "(SELECT 1 FROM catalog_seed_log l WHERE l.branch_code = b.code AND l.source = '" + SOURCE + "')")) {
                while (rs.next()) todo.add(rs.getString(1));
            }
            if (todo.isEmpty()) return;
            List<Entry> catalog = load();
            for (String branch : todo) seed(c, branch, catalog);
        } catch (Exception e) {
            log.error("Catalogue seeding failed (the server keeps running): {}", e.getMessage(), e);
        }
    }

    /** A branch was just created: give it the catalogue too (runs in the background). */
    public static void seedBranchAsync(String branchCode) {
        if (!AppConfig.getBool("catalog.seed", true)) return;
        Thread t = new Thread(() -> {
            try (Connection c = DatabaseConfig.getConnection()) {
                ensureTables(c);
                seed(c, branchCode, load());
            } catch (Exception e) {
                log.error("Catalogue seeding for {} failed: {}", branchCode, e.getMessage(), e);
            }
        }, "catalog-seed-" + branchCode);
        t.setDaemon(true);
        t.start();
    }

    private static void ensureTables(Connection c) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS catalog_seed_log (" +
                       " branch_code VARCHAR(10) NOT NULL, source VARCHAR(40) NOT NULL," +
                       " rows_added INT NOT NULL, seeded_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                       " PRIMARY KEY (branch_code, source))");
            st.execute("CREATE TABLE IF NOT EXISTS companies (" +
                       " id BIGINT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(200) NOT NULL UNIQUE," +
                       " description VARCHAR(500), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        }
    }

    static List<Entry> load() throws IOException {
        InputStream in = CatalogSeeder.class.getResourceAsStream(RESOURCE);
        if (in == null) throw new IOException("catalogue file " + RESOURCE + " is missing from the server jar");
        List<Entry> out = new ArrayList<>(14_000);
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(in), StandardCharsets.UTF_8))) {
            String line = r.readLine(); // header
            while ((line = r.readLine()) != null) {
                String[] f = line.split("\t", -1);
                if (f.length < 7 || f[0].isBlank()) continue;
                int pack;
                try { pack = Math.max(1, Integer.parseInt(f[4])); } catch (NumberFormatException e) { pack = 1; }
                out.add(new Entry(f[0], blank(f[1]), blank(f[2]), blank(f[3]), pack, money(f[5]), money(f[6])));
            }
        }
        return out;
    }

    private static synchronized void seed(Connection c, String branch, List<Entry> catalog) throws SQLException {
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            // already seeded (e.g. two servers starting together)?
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT 1 FROM catalog_seed_log WHERE branch_code = ? AND source = ? FOR UPDATE")) {
                ps.setString(1, branch); ps.setString(2, SOURCE);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { c.rollback(); return; } }
            }

            Set<String> existing = new HashSet<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT LOWER(name) FROM medicines WHERE branch_code = ?")) {
                ps.setString(1, branch);
                try (ResultSet rs = ps.executeQuery()) { while (rs.next()) existing.add(rs.getString(1)); }
            }
            Map<String, Integer> categories = new HashMap<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, name FROM categories")) {
                while (rs.next()) categories.put(rs.getString(2).toLowerCase(), rs.getInt(1));
            }

            int added = 0;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO medicines (branch_code, name, generic_name, manufacturer, category_id, unit, " +
                    "purchase_price, sale_price, mrp, tax_percent, discount_percent, stock_quantity, minimum_stock, " +
                    "pack_size, loose_sale_price, is_loose, is_active, is_fridge, carton_size, purchase_discount, " +
                    "bonus_threshold, bonus_qty, is_controlled, from_catalog) " +
                    "VALUES (?,?,?,?,?,'PCS',0,?,?,0,0,0,0,?,0,0,1,0,0,0,0,0,0,1)")) {
                for (Entry e : catalog) {
                    if (!existing.add(e.name().toLowerCase())) continue;
                    ps.setString(1, branch);
                    ps.setString(2, e.name());
                    ps.setString(3, e.generic());
                    ps.setString(4, e.manufacturer());
                    Integer cat = e.form() == null ? null : categories.get(e.form().toLowerCase());
                    if (cat == null) ps.setNull(5, Types.INTEGER); else ps.setInt(5, cat);
                    ps.setBigDecimal(6, e.salePrice());
                    ps.setBigDecimal(7, e.mrp());
                    ps.setInt(8, e.packSize());
                    ps.addBatch();
                    if (++added % 1000 == 0) ps.executeBatch();
                }
                ps.executeBatch();
            }

            // manufacturers → company list (filters in Billing / Inventory)
            try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO companies (name) VALUES (?)")) {
                Set<String> done = new HashSet<>();
                for (Entry e : catalog) {
                    String m = e.manufacturer();
                    if (m == null || m.length() > 200 || !done.add(m.toLowerCase())) continue;
                    ps.setString(1, m);
                    ps.addBatch();
                }
                ps.executeBatch();
            }

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO catalog_seed_log (branch_code, source, rows_added) VALUES (?,?,?)")) {
                ps.setString(1, branch); ps.setString(2, SOURCE); ps.setInt(3, added);
                ps.executeUpdate();
            }
            c.commit();
            log.info("Medicine catalogue: registered {} medicines for branch {} (zero stock)", added, branch);
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static BigDecimal money(String s) {
        try { return new BigDecimal(s.trim()).max(BigDecimal.ZERO); } catch (Exception e) { return BigDecimal.ZERO; }
    }
}
