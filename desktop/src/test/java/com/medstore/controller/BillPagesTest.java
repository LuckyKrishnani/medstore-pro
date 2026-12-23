package com.medstore.controller;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Several photos sent at once: which of them make up one bill. */
class BillPagesTest {

    private final File a = new File("a.jpg"), b = new File("b.jpg"), c = new File("c.jpg"), d = new File("d.jpg");

    private static Map<File, Boolean> starts(Object... kv) {
        Map<File, Boolean> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((File) kv[i], (Boolean) kv[i + 1]);
        return m;
    }

    @Test void onePageAndThreePageBillsTogether() {
        assertEquals(List.of(List.of(a), List.of(b, c, d)),
                BillReviewController.splitBills(List.of(a, b, c, d), starts(a, true, b, true, c, false, d, false)));
    }

    @Test void theFirstPhotoAlwaysStartsABill() {
        assertEquals(List.of(List.of(a, b)), BillReviewController.splitBills(List.of(a, b), starts(a, false, b, false)));
    }

    @Test void changingThePageOrderKeepsTheBillsApart() {
        List<File> order = new ArrayList<>(List.of(a, b, c, d));
        Map<File, Boolean> s = starts(a, true, b, false, c, true, d, false);
        BillReviewController.swapPhotos(order, s, 2, 3);            // pages of the second bill were the wrong way round
        assertEquals(List.of(List.of(a, b), List.of(d, c)), BillReviewController.splitBills(order, s));
    }
}
