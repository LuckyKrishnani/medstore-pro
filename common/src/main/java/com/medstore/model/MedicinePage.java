package com.medstore.model;

import java.util.ArrayList;
import java.util.List;

/** One part of the Inventory list, and how many medicines match in all. */
public class MedicinePage {
    public List<Medicine> rows = new ArrayList<>();
    public int total;
    /** Chip counts for the whole branch; null unless asked for. */
    public Counts counts;

    public static class Counts {
        public int all, low, expiring, expired;
    }
}
