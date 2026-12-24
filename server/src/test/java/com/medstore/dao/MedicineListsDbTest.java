package com.medstore.dao;

import com.medstore.config.DatabaseConfig;
import com.medstore.config.SchemaInitializer;
import com.medstore.model.*;
import com.medstore.server.CatalogSeederAccess;
import com.medstore.util.SessionManager;
import org.junit.jupiter.api.*;

import java.sql.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The Inventory list fetched part by part, and the clean-up of the old online catalogue.
 * Writes data, so it runs only against a throw-away database: DB_HOST set and DB_NAME ending in "_test".
 */
class MedicineListsDbTest {

    /** Branches of its own, so other tests' medicines do not count. */
    private static final String BRANCH = "TLIST", OTHER = "TOTHER";
    private final MedicineDAO dao = new MedicineDAO();

    @BeforeAll static void connect() {
        String name = System.getenv("DB_NAME");
        assumeTrue(System.getenv("DB_HOST") != null && name != null && name.endsWith("_test"), "no test database named");
        DatabaseConfig.init();
        SchemaInitializer.run();
    }

    @BeforeEach void start() throws SQLException {
        clean();
        SessionManager.begin(new SessionManager.RequestScope(new User("tester", "Tester", "", UserRole.BRANCH_HEAD, BRANCH, 1), BRANCH, false));
    }

    @AfterEach void end() throws SQLException { SessionManager.end(); if (System.getenv("DB_HOST") != null) clean(); }

    private static void clean() throws SQLException {
        run("DELETE FROM medicine_suppliers WHERE medicine_id IN (SELECT id FROM medicines WHERE branch_code IN ('TLIST','TOTHER'))");
        run("DELETE FROM purchase_items WHERE batch_number = 'TLISTREF'");
        run("DELETE FROM medicines WHERE branch_code IN ('TLIST','TOTHER')");
        run("DELETE FROM companies WHERE name LIKE 'TLIST %'");
        run("DELETE FROM suppliers WHERE supplier_code = 'TLISTSUP'");
    }

    private static long run(String sql, Object... args) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) { return k.next() ? k.getLong(1) : 0; }
        }
    }

    private static int count(String sql) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static long medicine(String branch, String name, String company, double stock, double min, int catalog, boolean active, String expiry) throws SQLException {
        return run("INSERT INTO medicines (branch_code,name,manufacturer,stock_quantity,minimum_stock,from_catalog,is_active,expiry_date,purchase_price,sale_price) " +
                   "VALUES (?,?,?,?,?,?,?,?,0,0)", branch, name, company, stock, min, catalog, active, expiry);
    }

    private static MedicineQuery q() { MedicineQuery q = new MedicineQuery(); q.limit = 10; return q; }

    private static List<String> names(MedicinePage p) { return p.rows.stream().map(Medicine::getName).toList(); }

    @Test void partsAddUpToTheWholeListOnceEach() throws Exception {
        for (int i = 0; i < 35; i++) medicine(BRANCH, "SAME NAME " + (i % 3), "TLIST A", 0, 0, 2, true, null);
        medicine(OTHER, "SAME NAME 0", "TLIST A", 0, 0, 2, true, null);
        medicine(BRANCH, "SAME NAME 0", "TLIST A", 0, 0, 1, true, null);      // old catalogue: never listed
        for (String sort : new String[]{null, "stock", "company", "expiry", "price", "distributor", "nonsense; DROP TABLE medicines"}) {
            Set<Long> seen = new HashSet<>();
            MedicineQuery q = q();
            q.sort = sort;
            MedicinePage p;
            do {
                q.offset = seen.size();
                p = dao.findPage(q);
                assertEquals(35, p.total);
                for (Medicine m : p.rows) assertTrue(seen.add(m.getId()), "row shown twice, sorted by " + sort);
            } while (!p.rows.isEmpty());
            assertEquals(35, seen.size(), "sorted by " + sort);
        }
    }

    @Test void filtersOrderAndCounts() throws Exception {
        String soon = java.time.LocalDate.now().plusDays(20).toString(), past = java.time.LocalDate.now().minusDays(5).toString();
        medicine(BRANCH, "XPAN TAB", "TLIST A", 50, 5, 0, true, null);
        medicine(BRANCH, "PANADOL TAB", "TLIST B", 2, 5, 0, true, soon);
        medicine(BRANCH, "100% PURE", "TLIST B", 9, 5, 0, true, past);
        medicine(BRANCH, "LISTED ONLY", "TLIST B", 0, 0, 2, true, null);
        long gone = medicine(BRANCH, "ALL EXPIRED", "TLIST B", 0, 0, 2, true, past);
        run("UPDATE medicines SET expired_quantity = 4 WHERE id = ?", gone);
        medicine(BRANCH, "SWITCHED OFF PAN", "TLIST B", 0, 0, 0, false, null);

        MedicineQuery q = q();
        q.withCounts = true;
        q.text = "pan";
        MedicinePage p = dao.findPage(q);
        assertEquals(List.of("PANADOL TAB", "XPAN TAB"), names(p));            // starts-with first
        assertEquals(5, p.counts.all);                                         // counts ignore the search text
        assertEquals(1, p.counts.low, "a medicine only on an order list is not low stock");
        assertEquals(1, p.counts.expiring);
        assertEquals(2, p.counts.expired);

        q = q(); q.text = "%";
        assertEquals(List.of("100% PURE"), names(dao.findPage(q)));
        q = q(); q.status = MedicineQuery.EXPIRED;
        assertEquals(List.of("100% PURE", "ALL EXPIRED"), names(dao.findPage(q)));
        q = q(); q.status = MedicineQuery.EXPIRING; q.company = "TLIST B";
        assertEquals(List.of("PANADOL TAB"), names(dao.findPage(q)));
        q = q(); q.sort = "stock"; q.descending = true;
        assertEquals("XPAN TAB", names(dao.findPage(q)).get(0));
        assertNull(dao.findPage(q).counts);
        q = q(); q.limit = 1_000_000;
        assertEquals(5, dao.findPage(q).rows.size());
        assertEquals(5, dao.findNames().size());
    }

    @Test void distributorLinksAreSearchedInTheBranch() throws Exception {
        long sup = run("INSERT INTO suppliers (supplier_code, name) VALUES ('TLISTSUP', 'TLIST TRADERS')");
        for (int i = 0; i < 5; i++)
            run("INSERT INTO medicine_suppliers (medicine_id, supplier_id, purchase_price) VALUES (?,?,1)",
                medicine(BRANCH, "LINKED " + i, "TLIST A", 0, 0, 2, true, null), sup);
        run("INSERT INTO medicine_suppliers (medicine_id, supplier_id, purchase_price) VALUES (?,?,1)",
            medicine(OTHER, "LINKED X", "TLIST A", 0, 0, 2, true, null), sup);
        MedicineSupplierDAO links = new MedicineSupplierDAO();
        assertEquals(5, links.search("tlist trad", 100).size());
        assertEquals("LINKED 3", links.search("linked 3", 100).get(0).getMedicineName());
        assertEquals(2, links.search("", 2).size());
    }

    @Test void oldCatalogueIsDeletedAndNothingElse() throws Exception {
        for (String n : new String[]{"WEB", "SHARED", "USED", "TYPED", "MINE"}) run("INSERT INTO companies (name) VALUES (?)", "TLIST " + n);
        run("UPDATE companies SET description = 'our note' WHERE name = 'TLIST TYPED'");
        medicine(BRANCH, "WEB 1", "TLIST WEB", 0, 0, 1, false, null);
        medicine(OTHER,  "WEB 2", "TLIST WEB", 0, 0, 1, false, null);
        medicine(BRANCH, "WEB 3", "TLIST SHARED", 0, 0, 1, false, null);
        medicine(BRANCH, "WEB 4", "TLIST TYPED", 0, 0, 1, false, null);
        long used = medicine(BRANCH, "WEB USED", "TLIST USED", 0, 0, 1, false, null);
        long purchase = count("SELECT COALESCE(MAX(id),0) FROM purchases");
        try (Connection c = DatabaseConfig.getConnection(); Statement st = c.createStatement()) {
            st.execute("SET FOREIGN_KEY_CHECKS = 0");
            st.executeUpdate("INSERT INTO purchase_items (purchase_id, medicine_id, medicine_name, batch_number, quantity, purchase_price, total_amount) "
                    + "VALUES (" + purchase + "," + used + ",'WEB USED','TLISTREF',1,1,1)");
            st.execute("SET FOREIGN_KEY_CHECKS = 1");
        }
        medicine(BRANCH, "WEB ON", "TLIST SHARED", 0, 0, 1, true, null);       // someone switched it on again
        medicine(BRANCH, "ORDER LIST", "TLIST SHARED", 0, 0, 2, true, null);
        medicine(BRANCH, "OWN SWITCHED OFF", "TLIST SHARED", 0, 0, 0, false, null);

        int[] n = CatalogSeederAccess.deleteOldCatalogue();
        assertTrue(n[0] >= 4 && n[1] >= 1);
        assertEquals(4, count("SELECT COUNT(*) FROM medicines WHERE branch_code IN ('TLIST','TOTHER')"));
        assertEquals(1, count("SELECT COUNT(*) FROM medicines WHERE id = " + used), "a medicine on a purchase must stay");
        assertEquals(0, count("SELECT COUNT(*) FROM companies WHERE name = 'TLIST WEB'"));
        assertEquals(4, count("SELECT COUNT(*) FROM companies WHERE name IN ('TLIST SHARED','TLIST USED','TLIST TYPED','TLIST MINE')"));
        assertEquals(0, CatalogSeederAccess.deleteOldCatalogue()[0], "a second run finds nothing");
    }
}
