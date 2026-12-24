package com.medstore.server;

import com.medstore.config.DatabaseConfig;

import java.sql.Connection;
import java.sql.SQLException;

/** Lets tests in other packages run the catalogue clean-up. */
public final class CatalogSeederAccess {
    private CatalogSeederAccess() {}

    public static int[] deleteOldCatalogue() throws SQLException {
        try (Connection c = DatabaseConfig.getConnection()) { return CatalogSeeder.deleteOldCatalogue(c); }
    }
}
