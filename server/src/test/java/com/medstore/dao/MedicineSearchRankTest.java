package com.medstore.dao;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MedicineSearchRankTest {

    @Test
    void typedWildcardsAreSearchedForAsText() {
        assertEquals("50\\%", MedicineDAO.likeEscape("50%"));
        assertEquals("a\\_b", MedicineDAO.likeEscape("a_b"));
        assertEquals("pan", MedicineDAO.likeEscape("pan"));
    }

    @Test
    void namesStartingWithTheTextComeFirst() {
        assertEquals(List.of("pan%", "% pan%", "pan%"), MedicineDAO.rankParams("pan"));
        assertTrue(MedicineDAO.SQL_RANK.startsWith("CASE WHEN m.name LIKE ? THEN 0"));
        assertEquals(3, MedicineDAO.SQL_RANK.chars().filter(c -> c == '?').count());
    }
}
