package com.medstore.server;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The shop's order lists ship inside the server jar and parse cleanly. */
class CatalogSeederTest {

    @Test
    void orderListsLoadWithUniqueNamesAndSaneFields() throws Exception {
        Map<String, List<CatalogSeeder.Item>> batches = CatalogSeeder.load();
        assertEquals(CatalogSeeder.batchNames(), new ArrayList<>(batches.keySet()));
        List<CatalogSeeder.Item> all = batches.get("shop_2026_12");
        assertNotNull(all);
        assertTrue(all.size() > 5_000, "expected the December 2026 lists, got " + all.size());

        Set<String> keys = new HashSet<>();
        Set<String> suppliers = new HashSet<>();
        for (CatalogSeeder.Item e : all) {
            assertFalse(e.name().isBlank());
            assertTrue(e.name().length() <= 255, e.name());
            assertTrue(keys.add(CatalogSeeder.key(e.name())), "duplicate name " + e.name());
            assertTrue(e.packSize() >= 1 && e.packSize() <= 1000, e.name());
            assertFalse(e.suppliers().isEmpty(), "no distributor for " + e.name());
            assertTrue(e.tp() == null || e.tp().signum() >= 0, e.name());
            assertTrue(e.company() == null || !e.company().contains("?"), e.name());
            suppliers.addAll(e.suppliers().keySet());
        }
        assertTrue(suppliers.containsAll(List.of("WELCOME MEDICOS", "PREMIER SALES (PVT.) LTD.", "SHAH SURGICAL",
                "TRADELINK & CO.", "HR PHARMA", "ROYAL MEDICOSE PHARMA")), suppliers.toString());

        // names, companies and TP exactly as the lists print them
        CatalogSeeder.Item calent = find(all, "CALENT 100MG+25+200MG TAB");
        assertEquals("GENIX PHARMA", calent.company());
        assertEquals(new BigDecimal("392.70"), calent.tp());
        assertNull(find(all, "ACELAR 10MG TAB 60s").tp(), "Pharmevo list has no TP");
    }

    @Test
    void mullerOrderFormIsItsOwnBatch() throws Exception {
        List<CatalogSeeder.Item> muller = CatalogSeeder.load().get("muller_2026_12");
        assertNotNull(muller, "Muller & Phipps list is missing from index.txt");
        assertTrue(muller.size() > 1_200, "expected the whole order form, got " + muller.size());
        Set<String> keys = new HashSet<>();
        for (CatalogSeeder.Item e : muller) {
            assertTrue(keys.add(CatalogSeeder.key(e.name())), "duplicate name " + e.name());
            assertEquals(Set.of("MULLER & PHIPPS PAKISTAN (PVT) LTD"), e.suppliers().keySet(), e.name());
            assertNotNull(e.company(), "no company for " + e.name());
        }
        assertEquals("GETZ PHARMA", find(muller, "TREVIA TAB 50 MG").company());          // was "TRVIA" on the form
        assertEquals("NOVO NORDISK", find(muller, "OZEMPIC 1mg").company());
        assertEquals(30, find(muller, "GETRYL 2 MG TAB 30s").packSize());
    }

    @Test
    void mithiAndMirpurkhasDistributorsAreTheirOwnBatch() throws Exception {
        List<CatalogSeeder.Item> mithi = CatalogSeeder.load().get("mithi_2026_12");
        assertNotNull(mithi, "Marvi, Mohan and Memon lists are missing from index.txt");
        assertTrue(mithi.size() > 2_000, "expected all three distributors' forms, got " + mithi.size());
        Set<String> keys = new HashSet<>();
        Set<String> suppliers = new HashSet<>();
        for (CatalogSeeder.Item e : mithi) {
            assertTrue(keys.add(CatalogSeeder.key(e.name())), "duplicate name " + e.name());
            suppliers.addAll(e.suppliers().keySet());
        }
        assertEquals(Set.of("MARVI MEDICOSE MITHI", "MOHAN PHARMA", "MEMON PHARMA MIRPURKHAS"), suppliers);
        assertEquals("ABBOTT LABORATORIES", find(mithi, "BRUFEN 400MG TAB").company());
        assertEquals(25, find(mithi, "BRUFEN 400MG TAB").packSize());
        assertEquals(28, find(mithi, "NORPLAT TAB 75MG").packSize());
        assertEquals(new BigDecimal("1096.50"), find(mithi, "MUSCALM TABLET BOTTLE").tp());
        assertNotNull(find(mithi, "DUPHALAC SYP 120ML"));
        assertNotNull(find(mithi, "DUPHALAC SYP 240ML"));
        assertTrue(mithi.stream().noneMatch(e -> e.name().startsWith("OMEZYN")), "crossed out on the form");
    }

    @Test
    void soniMedicosUmerkotIsItsOwnBatch() throws Exception {
        List<CatalogSeeder.Item> soni = CatalogSeeder.load().get("soni_2026_12");
        assertNotNull(soni, "Soni Medicos lists are missing from index.txt");
        assertEquals(1_023, soni.size(), "every line of the four forms is its own medicine");
        Set<String> keys = new HashSet<>();
        for (CatalogSeeder.Item e : soni) {
            assertTrue(keys.add(CatalogSeeder.key(e.name())), "duplicate name " + e.name());
            assertEquals(Set.of("SONI MEDICOS & DISTRIBUTORS UMERKOT"), e.suppliers().keySet(), e.name());
            assertNotNull(e.company(), e.name());
        }
        assertEquals("ATCO LABORATORIES LTD", find(soni, "ASCARD 75MG TAB").company());
        assertEquals(30, find(soni, "ASCARD 75MG TAB").packSize());
        assertEquals(28, find(soni, "DIOPLUS 5/160MG").packSize());
        assertEquals(20, find(soni, "CORBIS 5MG TAB 20S").packSize());
        assertEquals(30, find(soni, "CORBIS 5MG TAB 30S").packSize());
        assertEquals("MEIJI", find(soni, "MEIJI FU 400GM").company());
    }

    @Test
    void sameNameWithDifferentPacksGetsThePackInItsName() {
        List<CatalogSeeder.Raw> rows = List.of(
                new CatalogSeeder.Raw("A", "X", "Inventive Syp:", "120ml", new BigDecimal("591.60"), null, null, null),
                new CatalogSeeder.Raw("A", "X", "Inventive Syp:", "60ml", new BigDecimal("310.25"), null, null, null),
                new CatalogSeeder.Raw("A", "X", "Eco Vier Cap:", "30s", new BigDecimal("391"), null, null, null),
                new CatalogSeeder.Raw("B", "X", "Eco Vier Cap", "30s", null, null, null, null));
        List<CatalogSeeder.Item> items = CatalogSeeder.merge(rows);
        assertEquals(List.of("Inventive Syp: 120ml", "Inventive Syp: 60ml", "Eco Vier Cap:"),
                items.stream().map(CatalogSeeder.Item::name).toList());
        CatalogSeeder.Item eco = items.get(2);
        assertEquals(30, eco.packSize());
        assertEquals(new BigDecimal("391"), eco.tp());
        assertEquals(Set.of("A", "B"), eco.suppliers().keySet(), "both distributors are linked");
    }

    @Test
    void packSizeFromPackOrName() {
        assertEquals(30, CatalogSeeder.packSize("30's", "x"));
        assertEquals(10, CatalogSeeder.packSize("10s", "x"));
        assertEquals(14, CatalogSeeder.packSize("14,S", "x"));
        assertEquals(20, CatalogSeeder.packSize("2 X 10", "x"));
        assertEquals(100, CatalogSeeder.packSize("10x10", "x"));
        assertEquals(1, CatalogSeeder.packSize("120ml", "x"));
        assertEquals(1, CatalogSeeder.packSize("10 Vail", "x"));
        assertEquals(14, CatalogSeeder.packSize(null, "MONTI 10MG TAB 2*7S"));
        assertEquals(30, CatalogSeeder.packSize(null, "ZESTIFOL TABLET 30S"));
        assertEquals(6, CatalogSeeder.packSize(null, "ARCEVA 80/480 MG.TABLETS6S"));
        assertEquals(1, CatalogSeeder.packSize(null, "CEREMIN INJ"));
        assertEquals(1, CatalogSeeder.packSize(null, "Sterol-D Softgel (10000 Iu)"));
    }

    private static CatalogSeeder.Item find(List<CatalogSeeder.Item> all, String name) {
        return all.stream().filter(i -> i.name().equals(name)).findFirst()
                  .orElseThrow(() -> new AssertionError("missing " + name));
    }
}
