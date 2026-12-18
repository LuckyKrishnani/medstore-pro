package com.medstore.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The built-in medicine catalogue ships inside the server jar and parses cleanly. */
class CatalogSeederTest {

    @Test
    void catalogueLoadsWithUniqueNamesAndSaneFields() throws Exception {
        List<CatalogSeeder.Entry> all = CatalogSeeder.load();
        assertTrue(all.size() > 13_000, "expected the full catalogue, got " + all.size());

        Set<String> names = new HashSet<>();
        for (CatalogSeeder.Entry e : all) {
            assertFalse(e.name().isBlank());
            assertTrue(e.name().length() <= 255, e.name());
            assertTrue(names.add(e.name().toLowerCase()), "duplicate name " + e.name());
            assertTrue(e.packSize() >= 1);
            assertTrue(e.salePrice().signum() >= 0 && e.mrp().signum() >= 0);
            assertFalse(e.name().contains("\t"));
        }
        assertTrue(all.stream().anyMatch(e -> "Paracetamol".equalsIgnoreCase(e.generic())));
    }
}
