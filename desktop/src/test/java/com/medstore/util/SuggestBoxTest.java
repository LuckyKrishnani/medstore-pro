package com.medstore.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Company type-to-find: "ge" or "getz pharma" must bring up GETZ PHARMA without scrolling. */
class SuggestBoxTest {

    private static final List<String> COMPANIES = List.of(
            "ABBOTT LABORATORIES", "AGP LIMITED", "GETZ PHARMA", "GENIX PHARMA", "HILTON PHARMA",
            "SEARLE PAKISTAN", "MERGE PHARMA", "PHARMEVO");

    @Test void startsWithComesFirstThenWordStartThenAnywhere() {
        assertEquals(List.of("GETZ PHARMA", "GENIX PHARMA", "MERGE PHARMA"), SuggestBox.matches(COMPANIES, "ge"));
        assertEquals(List.of("GETZ PHARMA"), SuggestBox.matches(COMPANIES, "Getz Pharma"));
        List<String> pharma = SuggestBox.matches(COMPANIES, "pharm");
        assertEquals("PHARMEVO", pharma.get(0), "a name starting with it comes before one with it as a later word");
        assertTrue(pharma.contains("GETZ PHARMA"));
    }

    @Test void blankShowsEverythingAndNoMatchShowsNothing() {
        assertEquals(COMPANIES.size(), SuggestBox.matches(COMPANIES, "").size());
        assertTrue(SuggestBox.matches(COMPANIES, "zzz").isEmpty());
    }
}
