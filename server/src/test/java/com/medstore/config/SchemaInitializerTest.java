package com.medstore.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The migration scripts must run in the database named by DB_NAME, not in "medstore". */
class SchemaInitializerTest {

    @Test
    void databaseSwitchingStatementsAreLeftOut() {
        assertTrue(SchemaInitializer.switchesDatabase("USE medstore"));
        assertTrue(SchemaInitializer.switchesDatabase("use medstore"));
        assertTrue(SchemaInitializer.switchesDatabase(
                "CREATE DATABASE IF NOT EXISTS medstore CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"));
        assertTrue(SchemaInitializer.switchesDatabase("create schema medstore"));
    }

    @Test
    void tableStatementsStay() {
        assertFalse(SchemaInitializer.switchesDatabase("CREATE TABLE IF NOT EXISTS users (id INT)"));
        assertFalse(SchemaInitializer.switchesDatabase("ALTER TABLE users ADD COLUMN used_on DATE"));
        assertFalse(SchemaInitializer.switchesDatabase("UPDATE users SET active = 1"));
        assertFalse(SchemaInitializer.switchesDatabase("INSERT INTO settings VALUES ('use_x', '1')"));
    }
}
