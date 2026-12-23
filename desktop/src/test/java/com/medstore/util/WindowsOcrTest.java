package com.medstore.util;

import com.medstore.model.OcrPage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WindowsOcrTest {

    @Test void pagesAndWordsFromTheScript() {
        List<OcrPage> pages = WindowsOcr.parse(List.of(
                "\uFEFFP\t1\t270\t1600\t1200",
                "W\t0\t10\t20\t30\t12\tB-PAN PLUS",
                "W\t0\t50\t20\tx\t12\tbroken",
                "P\t2\t0\t800\t600",
                "W\t3\t1\t2\t3\t4\t12/28"));
        assertEquals(2, pages.size());
        assertEquals(270, pages.get(0).turn);
        assertEquals(1, pages.get(0).words.size());
        assertEquals("B-PAN PLUS", pages.get(0).words.get(0).text);
        assertEquals(12, pages.get(0).words.get(0).h);
        assertEquals("12/28", pages.get(1).words.get(0).text);
    }
}
