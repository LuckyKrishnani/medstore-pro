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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Registers the medicines the shop orders from its distributors (catalog/shop_lists/), in every
 * branch, once per branch and list batch. Each medicine goes into Inventory with its company,
 * pack size and trade price (TP, as purchase price), zero stock and minimum stock 0, and every
 * distributor that offers it is registered and linked to it with its TP. A medicine the branch
 * already has (same name) is left as it is; only the distributor link is added.
 *
 * The old built-in online catalogue (pk_medicines) is retired once per branch: its entries that
 * never had stock are switched off, then deleted together with the companies that came only with them. Set CATALOG_SEED=false to switch all of this off.
 *
 * To add a new list: put its file in a new folder under catalog/shop_lists/ and add its lines to
 * index.txt under a NEW batch name; every branch then gets it on the next server start.
 */
public final class CatalogSeeder {

    private static final Logger log = LoggerFactory.getLogger(CatalogSeeder.class);
    private static final String INDEX = "/catalog/shop_lists/index.txt";
    /** catalog_seed_log source of the one-time removal of the old online catalogue. */
    static final String RETIRE_OLD = "pk_catalogue_retired";
    /** medicines.from_catalog: 1 = old online catalogue, 2 = from the shop's order lists. */
    static final int FROM_SHOP_LIST = 2;

    private CatalogSeeder() {}

    /** One medicine of a list batch, with every distributor that offers it (name → TP or null). */
    record Item(String name, String company, String pack, int packSize, BigDecimal tp,
                String generic, BigDecimal mrp, String form, Map<String, BigDecimal> suppliers) {}

    /** Server start: retire the old catalogue and add every list batch a branch has not had yet. */
    static void run() {
        if (!AppConfig.getBool("catalog.seed", true)) { log.info("Catalogue seeding is switched off"); return; }
        try (Connection c = DatabaseConfig.getConnection()) {
            ensureTables(c);
            List<String> branches = new ArrayList<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT code FROM branches WHERE is_active = 1")) {
                while (rs.next()) branches.add(rs.getString(1));
            }
            Map<String, List<Item>> batches = null;
            for (String branch : branches) {
                retireOldCatalogue(c, branch);
                for (String batch : batchNames()) {
                    if (seeded(c, branch, batch)) continue;
                    if (batches == null) batches = load();
                    seed(c, branch, batch, batches.get(batch));
                }
            }
            deleteOldCatalogue(c);
        } catch (Exception e) {
            log.error("Catalogue seeding failed (the server keeps running): {}", e.getMessage(), e);
        }
    }

    /** A branch was just created: give it the order lists too (runs in the background). */
    public static void seedBranchAsync(String branchCode) {
        if (!AppConfig.getBool("catalog.seed", true)) return;
        Thread t = new Thread(() -> {
            try (Connection c = DatabaseConfig.getConnection()) {
                ensureTables(c);
                Map<String, List<Item>> batches = load();
                for (Map.Entry<String, List<Item>> b : batches.entrySet()) seed(c, branchCode, b.getKey(), b.getValue());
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

    private static boolean seeded(Connection c, String branch, String source) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM catalog_seed_log WHERE branch_code = ? AND source = ?")) {
            ps.setString(1, branch); ps.setString(2, source);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    /** Switches off, once, the old online catalogue's medicines that this branch never stocked. */
    private static synchronized void retireOldCatalogue(Connection c, String branch) throws SQLException {
        if (seeded(c, branch, RETIRE_OLD)) return;
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            int off;
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE medicines SET is_active = 0 WHERE branch_code = ? AND from_catalog = 1 " +
                    "AND stock_quantity = 0 AND is_active = 1")) {
                ps.setString(1, branch);
                off = ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT IGNORE INTO catalog_seed_log (branch_code, source, rows_added) VALUES (?,?,?)")) {
                ps.setString(1, branch); ps.setString(2, RETIRE_OLD); ps.setInt(3, off);
                ps.executeUpdate();
            }
            c.commit();
            if (off > 0) log.info("Old medicine catalogue: removed {} never-stocked entries in branch {}", off, branch);
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    /**
     * Deletes the old online catalogue for good: its medicines that were switched off, never stocked and
     * are named on no bill, purchase, order or any other record, and then the companies that came only
     * with them. A company with a medicine left, or with a description someone typed, stays.
     * Runs at every start; once there is nothing left it only costs one quick query.
     *
     * @return {medicines deleted, companies deleted}
     */
    static synchronized int[] deleteOldCatalogue(Connection c) throws SQLException {
        // every table that points at a medicine, whatever a later version adds
        StringBuilder unused = new StringBuilder();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT k.table_name, k.column_name FROM information_schema.columns k " +
                "JOIN information_schema.tables t ON t.table_schema = k.table_schema AND t.table_name = k.table_name " +
                "WHERE k.table_schema = DATABASE() AND t.table_type = 'BASE TABLE' AND k.column_name LIKE '%medicine\\_id'");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                unused.append(" AND NOT EXISTS (SELECT 1 FROM `").append(rs.getString(1)).append("` x WHERE x.`")
                      .append(rs.getString(2)).append("` = m.id)");
            }
        }
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            List<Long> ids = new ArrayList<>();
            Set<String> companies = new HashSet<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                    "SELECT m.id, m.manufacturer FROM medicines m WHERE m.from_catalog = 1 AND m.is_active = 0 " +
                    "AND m.stock_quantity = 0 AND m.expired_quantity = 0" + unused)) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                    if (rs.getString(2) != null) companies.add(rs.getString(2).trim().toLowerCase(Locale.ROOT));
                }
            }
            if (ids.isEmpty()) { c.rollback(); return new int[]{0, 0}; }

            int medicines = deleteByIds(c, "medicines", ids);
            List<Long> gone = new ArrayList<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                    "SELECT c.id, c.name FROM companies c LEFT JOIN (SELECT DISTINCT manufacturer FROM medicines) m " +
                    "ON m.manufacturer = c.name WHERE m.manufacturer IS NULL AND COALESCE(c.description, '') = ''")) {
                while (rs.next()) if (companies.contains(rs.getString(2).trim().toLowerCase(Locale.ROOT))) gone.add(rs.getLong(1));
            }
            int removed = deleteByIds(c, "companies", gone);
            c.commit();
            log.info("Old online catalogue: deleted {} unused medicines and {} unused companies", medicines, removed);
            return new int[]{medicines, removed};
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    private static int deleteByIds(Connection c, String table, List<Long> ids) throws SQLException {
        int n = 0;
        try (Statement st = c.createStatement()) {
            for (int i = 0; i < ids.size(); i += 1000) {
                String in = ids.subList(i, Math.min(i + 1000, ids.size())).toString();   // [1, 2, 3]
                n += st.executeUpdate("DELETE FROM " + table + " WHERE id IN (" + in.substring(1, in.length() - 1) + ")");
            }
        }
        return n;
    }

    // ── loading the lists ─────────────────────────────────────────────────────

    /** Batch names in index order. */
    static List<String> batchNames() throws IOException {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String[] l : indexLines()) out.add(l[0]);
        return new ArrayList<>(out);
    }

    private static List<String[]> indexLines() throws IOException {
        List<String[]> out = new ArrayList<>();
        for (String line : readLines(INDEX)) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] f = line.split("\\s+", 2);
            if (f.length == 2) out.add(f);
        }
        return out;
    }

    private static List<String> readLines(String resource) throws IOException {
        InputStream in = CatalogSeeder.class.getResourceAsStream(resource);
        if (in == null) throw new IOException("list file " + resource + " is missing from the server jar");
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) out.add(line.replace("\uFEFF", ""));
        }
        return out;
    }

    /** Every batch's medicines, with duplicates merged (batch name → items, in index order). */
    static Map<String, List<Item>> load() throws IOException {
        Map<String, List<Raw>> raw = new LinkedHashMap<>();
        for (String[] l : indexLines()) {
            raw.computeIfAbsent(l[0], k -> new ArrayList<>()).addAll(parse("/catalog/shop_lists/" + l[1]));
        }
        Map<String, List<Item>> out = new LinkedHashMap<>();
        raw.forEach((batch, rows) -> out.put(batch, merge(rows)));
        return out;
    }

    /** One line of a list file. */
    record Raw(String supplier, String company, String name, String pack, BigDecimal tp,
               String generic, BigDecimal mrp, String form) {}

    static List<Raw> parse(String resource) throws IOException {
        List<Raw> out = new ArrayList<>();
        String supplier = null, company = null;
        for (String line : readLines(resource)) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("#supplier ")) { supplier = blank(t.substring(10)); company = null; continue; }
            if (t.startsWith("#")) continue;
            if (t.startsWith("@")) { company = blank(t.substring(1)); continue; }
            String[] f = t.split("\\|", -1);
            String name = blank(f[0]);
            if (name == null || name.length() > 255) continue;
            out.add(new Raw(supplier, company, name.replaceAll("\\s+", " "),
                    f.length > 1 ? blank(f[1]) : null, f.length > 2 ? money(f[2]) : null,
                    f.length > 3 ? blank(f[3]) : null, f.length > 4 ? money(f[4]) : null,
                    f.length > 5 ? blank(f[5]) : null));
        }
        return out;
    }

    /** The key two list lines share when they are the same medicine. */
    static String key(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[\\s:.]+$", "").replaceAll("\\s+", " ").trim();
    }

    private static String packKey(String pack) {
        return pack == null ? "" : pack.toLowerCase(Locale.ROOT).replaceAll("[\\s'’,.]", "");
    }

    /**
     * Merges lines of the same medicine. When one name is listed with different packs (say a
     * syrup in 60ml and 120ml), the pack is added to the name so each pack gets its own entry.
     */
    static List<Item> merge(List<Raw> rows) {
        Map<String, Set<String>> packs = new HashMap<>();
        for (Raw r : rows) packs.computeIfAbsent(key(r.name()), k -> new HashSet<>()).add(packKey(r.pack()));

        Map<String, Item> byKey = new LinkedHashMap<>();
        for (Raw r : rows) {
            String name = r.name();
            if (packs.get(key(name)).size() > 1 && r.pack() != null
                    && !name.toLowerCase(Locale.ROOT).replace(" ", "").contains(packKey(r.pack()))) {
                name = name + " " + r.pack();
            }
            Item it = byKey.get(key(name));
            if (it == null) {
                it = new Item(name, r.company(), r.pack(), packSize(r.pack(), name), r.tp(),
                              r.generic(), r.mrp(), r.form(), new LinkedHashMap<>());
                byKey.put(key(name), it);
            } else if (it.tp() == null && r.tp() != null) {
                it = new Item(it.name(), it.company() != null ? it.company() : r.company(), it.pack(), it.packSize(),
                              r.tp(), it.generic(), it.mrp(), it.form(), it.suppliers());
                byKey.put(key(name), it);
            }
            if (r.supplier() != null) {
                BigDecimal had = it.suppliers().get(r.supplier());
                if (had == null) it.suppliers().put(r.supplier(), r.tp());
            }
        }
        return new ArrayList<>(byKey.values());
    }

    private static final Pattern COUNT   = Pattern.compile("^(\\d{1,4})\\s*(?:['’,]?\\s*S)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PRODUCT = Pattern.compile("^(\\d{1,3})\\s*[X*×]\\s*(\\d{1,4})\\s*(?:['’]?\\s*S)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_PRODUCT = Pattern.compile("(?:^|\\s)(\\d{1,3})\\s*[X*]\\s*(\\d{1,4})\\s*['’,]?\\s*S\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME_COUNT   = Pattern.compile("(?:^|[\\s.:A-Z])(\\d{1,4})\\s*['’,]?\\s*S\\s*$", Pattern.CASE_INSENSITIVE);

    /** Units in one pack: "30's" → 30, "2X10" → 20, "120ml" → 1; from the name ("… TAB 2*7S") when no pack is given. */
    static int packSize(String pack, String name) {
        int n = 0;
        if (pack != null) {
            String p = pack.trim();
            Matcher m;
            if ((m = PRODUCT.matcher(p)).matches()) n = Integer.parseInt(m.group(1)) * Integer.parseInt(m.group(2));
            else if ((m = COUNT.matcher(p)).matches()) n = Integer.parseInt(m.group(1));
        } else if (name != null) {
            Matcher m;
            if ((m = NAME_PRODUCT.matcher(name)).find()) n = Integer.parseInt(m.group(1)) * Integer.parseInt(m.group(2));
            else if ((m = NAME_COUNT.matcher(name)).find()) n = Integer.parseInt(m.group(1));
        }
        return n >= 1 && n <= 1000 ? n : 1;
    }

    // ── writing to the database ───────────────────────────────────────────────

    private static synchronized void seed(Connection c, String branch, String batch, List<Item> items) throws SQLException {
        if (items == null) return;
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try {
            // already done (e.g. two servers starting together)?
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT 1 FROM catalog_seed_log WHERE branch_code = ? AND source = ? FOR UPDATE")) {
                ps.setString(1, branch); ps.setString(2, batch);
                try (ResultSet rs = ps.executeQuery()) { if (rs.next()) { c.rollback(); return; } }
            }

            Map<String, Long> suppliers = registerSuppliers(c, items);
            registerCompanies(c, items);

            Map<String, Integer> categories = new HashMap<>();
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, name FROM categories")) {
                while (rs.next()) categories.put(rs.getString(2).toLowerCase(Locale.ROOT), rs.getInt(1));
            }

            // what the branch already has: key → {id, is_active, from_catalog}
            Map<String, long[]> existing = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, name, is_active, from_catalog FROM medicines WHERE branch_code = ? ORDER BY is_active DESC, id")) {
                ps.setString(1, branch);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) existing.putIfAbsent(key(rs.getString(2)),
                            new long[]{rs.getLong(1), rs.getInt(3), rs.getInt(4)});
                }
            }

            int added = 0, revived = 0;
            List<Item> fresh = new ArrayList<>();
            try (PreparedStatement up = c.prepareStatement(
                    "UPDATE medicines SET is_active = 1, from_catalog = " + FROM_SHOP_LIST + ", name = ?, manufacturer = ?, " +
                    "generic_name = COALESCE(?, generic_name), category_id = COALESCE(?, category_id), purchase_price = ?, " +
                    "sale_price = ?, mrp = ?, pack_size = ?, strips_per_pack = 1, sell_by_strip = 0, supplier_id = ? WHERE id = ?")) {
                for (Item it : items) {
                    long[] ex = existing.get(key(it.name()));
                    if (ex == null) { fresh.add(it); continue; }
                    if (ex[1] == 0 && ex[2] == 1) {           // retired old-catalogue entry: reuse it
                        up.setString(1, it.name());
                        up.setString(2, it.company());
                        up.setString(3, it.generic());
                        Integer cat = category(categories, it.form());
                        if (cat == null) up.setNull(4, Types.INTEGER); else up.setInt(4, cat);
                        up.setBigDecimal(5, nz(it.tp()));
                        up.setBigDecimal(6, nz(it.mrp()));
                        up.setBigDecimal(7, nz(it.mrp()));
                        up.setInt(8, it.packSize());
                        Long sup = firstSupplier(it, suppliers);
                        if (sup == null) up.setNull(9, Types.BIGINT); else up.setLong(9, sup);
                        up.setLong(10, ex[0]);
                        up.addBatch();
                        revived++;
                    }
                }
                up.executeBatch();
            }

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO medicines (branch_code, name, generic_name, manufacturer, category_id, unit, " +
                    "purchase_price, sale_price, mrp, tax_percent, discount_percent, stock_quantity, minimum_stock, " +
                    "pack_size, strips_per_pack, sell_by_strip, loose_sale_price, is_loose, is_active, is_fridge, carton_size, " +
                    "purchase_discount, bonus_threshold, bonus_qty, is_controlled, supplier_id, from_catalog) " +
                    "VALUES (?,?,?,?,?,'PCS',?,?,?,0,0,0,0,?,1,0,0,0,1,0,0,0,0,0,0,?," + FROM_SHOP_LIST + ")")) {
                for (Item it : fresh) {
                    ps.setString(1, branch);
                    ps.setString(2, it.name());
                    ps.setString(3, it.generic());
                    ps.setString(4, it.company());
                    Integer cat = category(categories, it.form());
                    if (cat == null) ps.setNull(5, Types.INTEGER); else ps.setInt(5, cat);
                    ps.setBigDecimal(6, nz(it.tp()));
                    ps.setBigDecimal(7, nz(it.mrp()));
                    ps.setBigDecimal(8, nz(it.mrp()));
                    ps.setInt(9, it.packSize());
                    Long sup = firstSupplier(it, suppliers);
                    if (sup == null) ps.setNull(10, Types.BIGINT); else ps.setLong(10, sup);
                    ps.addBatch();
                    if (++added % 1000 == 0) ps.executeBatch();
                }
                ps.executeBatch();
            }

            // ids of everything now in the branch, to link the distributors
            Map<String, Long> ids = new HashMap<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, name FROM medicines WHERE branch_code = ? ORDER BY is_active DESC, id")) {
                ps.setString(1, branch);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) ids.putIfAbsent(key(rs.getString(2)), rs.getLong(1));
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT IGNORE INTO medicine_suppliers (medicine_id, supplier_id, purchase_price, purchase_discount, is_preferred) " +
                    "VALUES (?,?,?,0,?)")) {
                int n = 0;
                for (Item it : items) {
                    Long id = ids.get(key(it.name()));
                    if (id == null) continue;
                    boolean first = true;
                    for (Map.Entry<String, BigDecimal> s : it.suppliers().entrySet()) {
                        Long sup = suppliers.get(s.getKey().toLowerCase(Locale.ROOT));
                        if (sup == null) continue;
                        ps.setLong(1, id);
                        ps.setLong(2, sup);
                        ps.setBigDecimal(3, nz(s.getValue()));
                        ps.setBoolean(4, first);
                        first = false;
                        ps.addBatch();
                        if (++n % 1000 == 0) ps.executeBatch();
                    }
                }
                ps.executeBatch();
            }

            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO catalog_seed_log (branch_code, source, rows_added) VALUES (?,?,?)")) {
                ps.setString(1, branch); ps.setString(2, batch); ps.setInt(3, added + revived);
                ps.executeUpdate();
            }
            c.commit();
            log.info("Order lists ({}): registered {} medicines for branch {} (zero stock)", batch, added + revived, branch);
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    /** Finds each distributor by name, adding the ones that are not registered yet. name (lower case) → id. */
    private static Map<String, Long> registerSuppliers(Connection c, List<Item> items) throws SQLException {
        Map<String, Long> ids = new HashMap<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT id, name FROM suppliers ORDER BY is_active DESC, id")) {
            while (rs.next()) ids.putIfAbsent(rs.getString(2).trim().toLowerCase(Locale.ROOT), rs.getLong(1));
        }
        LinkedHashSet<String> wanted = new LinkedHashSet<>();
        for (Item it : items) wanted.addAll(it.suppliers().keySet());
        int next = -1;
        for (String name : wanted) {
            String k = name.toLowerCase(Locale.ROOT);
            if (ids.containsKey(k)) continue;
            if (next < 0) {
                try (Statement st = c.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(CAST(SUBSTRING(supplier_code,4) AS UNSIGNED)),0)+1 " +
                                                    "FROM suppliers WHERE supplier_code LIKE 'SUP%'")) {
                    rs.next();
                    next = rs.getInt(1);
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO suppliers (supplier_code, name, credit_days, credit_limit, current_balance, notes) " +
                    "VALUES (?, ?, 0, 0, 0, 'Added from the order lists')", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, String.format("SUP%04d", next++));
                ps.setString(2, name);
                ps.executeUpdate();
                try (ResultSet gk = ps.getGeneratedKeys()) { gk.next(); ids.put(k, gk.getLong(1)); }
            }
        }
        return ids;
    }

    private static void registerCompanies(Connection c, List<Item> items) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT IGNORE INTO companies (name) VALUES (?)")) {
            Set<String> done = new HashSet<>();
            for (Item it : items) {
                String m = it.company();
                if (m == null || m.length() > 200 || !done.add(m.toLowerCase(Locale.ROOT))) continue;
                ps.setString(1, m);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static Long firstSupplier(Item it, Map<String, Long> suppliers) {
        for (String s : it.suppliers().keySet()) {
            Long id = suppliers.get(s.toLowerCase(Locale.ROOT));
            if (id != null) return id;
        }
        return null;
    }

    private static Integer category(Map<String, Integer> categories, String form) {
        return form == null ? null : categories.get(form.toLowerCase(Locale.ROOT));
    }

    private static String blank(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static BigDecimal nz(BigDecimal b) { return b == null ? BigDecimal.ZERO : b; }

    /** A price, or null when the list leaves it empty. */
    private static BigDecimal money(String s) {
        if (s == null || s.isBlank()) return null;
        try { return new BigDecimal(s.trim().replace(",", "")).max(BigDecimal.ZERO); } catch (Exception e) { return null; }
    }
}
