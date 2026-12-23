package com.medstore.service;

import com.medstore.config.AppConfig;
import com.medstore.config.DatabaseConfig;
import com.medstore.config.SchemaInitializer;
import com.medstore.dao.HospitalInvoiceDAO;
import com.medstore.model.*;
import com.medstore.scan.BillMatcher;
import com.medstore.util.SessionManager;
import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.sql.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Adding a medicine to the inventory from the scan review, and the NTN numbers kept on a hospital invoice.
 * Writes data, so it runs only against a throw-away database: DB_HOST set and DB_NAME ending in "_test".
 */
class ReviewMedicineAndNtnDbTest {

    private static final String BRANCH = AppConfig.getMainBranchCode();

    @BeforeAll static void connect() {
        String name = System.getenv("DB_NAME");
        assumeTrue(System.getenv("DB_HOST") != null && name != null && name.endsWith("_test"), "no test database named");
        DatabaseConfig.init();
        SchemaInitializer.run();
    }

    @BeforeEach void signIn() { as(UserRole.BRANCH_HEAD); }
    @AfterEach void signOut() { SessionManager.end(); }

    private static void as(UserRole role) {
        SessionManager.begin(new SessionManager.RequestScope(new User("tester", "Tester", "", role, BRANCH, 1), BRANCH, false));
    }

    private static long insert(String sql, Object... args) throws SQLException {
        try (Connection c = DatabaseConfig.getConnection(); PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
            try (ResultSet k = ps.getGeneratedKeys()) { return k.next() ? k.getLong(1) : 0; }
        }
    }

    private static long scan() throws SQLException {
        return insert("INSERT INTO bill_scans (branch_code, status, draft) VALUES (?, 'DRAFT', ?)", BRANCH, "{}");
    }

    /** A line as the form sends it: the scan misread the name, the person typed the right one. */
    private static BillDraft.Line line(String onBill, String name) {
        BillDraft.Line l = new BillDraft.Line();
        l.no = 1;
        l.nameOnBill = onBill;
        l.newName = name;
        l.newCompany = "Test Pharma";
        l.newPackSize = 20;
        l.newStripsPerPack = 2;
        l.tradePrice = new BigDecimal("85");
        l.mrp = new BigDecimal("100");
        l.match = BillDraft.NEW;
        l.confirm(BillDraft.Field.NEW_MEDICINE);
        return l;
    }

    private static BillDraft.Line readAgain(String onBill, long supplier) throws SQLException {
        BillDraft d = new BillDraft();
        d.supplierId = supplier;
        BillDraft.Line l = new BillDraft.Line();
        l.nameOnBill = onBill;
        d.lines.add(l);
        try (Connection c = DatabaseConfig.getConnection()) { new BillMatcher(c, BRANCH).matchLines(d); }
        return l;
    }

    @Test void addedMedicineIsFoundOnTheNextBill() throws Exception {
        String tag = Long.toString(System.nanoTime(), 36).toUpperCase();
        String misread = "QZX" + tag + " 5OMG", name = "Kelvadon " + tag;
        long supplier = 900001;
        BillDraft.Line added = new PurchaseScanService().addMedicine(scan(), 0, line(misread, name));
        assertTrue(added.medicineId > 0);
        assertEquals(BillDraft.MATCHED, added.match);
        assertEquals(name.toUpperCase(), added.medicineName);
        assertTrue(added.isConfirmed(BillDraft.Field.MEDICINE));

        for (long s : new long[]{0, supplier}) {          // distributor unknown, or chosen by then
            BillDraft.Line again = readAgain(misread, s);
            assertEquals(added.medicineId, again.medicineId, "supplier " + s);
            assertEquals("ALIAS", again.matchedBy);
        }
        Exception twice = assertThrows(IllegalStateException.class,
                () -> new PurchaseScanService().addMedicine(scan(), 0, line(misread, name)));
        assertTrue(twice.getMessage().contains("already exists"));
    }

    @Test void aRoleThatMayNotEditTheInventoryCannotAdd() {
        as(UserRole.HOSPITAL_OPERATOR);
        assertThrows(SecurityException.class, () -> new PurchaseScanService().addMedicine(scan(), 0, line("ABC", "ABC " + System.nanoTime())));
    }

    @Test void invoiceKeepsItsNtnNumbers() throws Exception {
        long cust = insert("INSERT INTO hospital_customers (name, ntn, branch_code) VALUES ('Test Hospital', '1111111-1', ?)", BRANCH);
        HospitalInvoiceDAO dao = new HospitalInvoiceDAO();

        HospitalInvoice inv = invoice(cust);
        inv.setStoreNtn("7654321-0");
        inv.setCustomerNtn("2222222-2");
        long id = dao.save(inv);
        HospitalInvoice saved = dao.findById(id).orElseThrow();
        assertEquals("7654321-0", saved.getStoreNtn());
        assertEquals("2222222-2", saved.getCustomerNtn());

        saved.setCustomerNtn("");                          // left off this bill on purpose
        saved.setStoreNtn("7654321-9");
        dao.revise(saved);
        saved = dao.findById(id).orElseThrow();
        assertEquals("", saved.getCustomerNtn());
        assertEquals("7654321-9", saved.getStoreNtn());

        HospitalInvoice old = dao.findById(dao.save(invoice(cust))).orElseThrow();   // as saved by an older version
        assertNull(old.getStoreNtn());
        assertEquals("1111111-1", old.getCustomerNtn(), "from Hospital Customers");
    }

    private static HospitalInvoice invoice(long customer) {
        HospitalInvoice inv = new HospitalInvoice();
        inv.setCustomerId(customer);
        inv.setCustomerName("Test Hospital");
        HospitalInvoiceItem it = new HospitalInvoiceItem();
        it.setDescription("Service");
        it.setQty(BigDecimal.ONE);
        it.setRate(BigDecimal.TEN);
        inv.getItems().add(it);
        return inv;
    }
}
