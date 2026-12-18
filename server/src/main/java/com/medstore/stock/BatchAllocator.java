package com.medstore.stock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Decides which batches a quantity is taken from. Pure logic, no database.
 *
 * <ul>
 *   <li>{@link Mode#SALE} — first-expiry-first-out over batches that are not expired.</li>
 *   <li>{@link Mode#REMOVE_ANY} — earliest expiry first, expired batches included
 *       (supplier returns, stock write-downs): the oldest stock leaves first.</li>
 * </ul>
 * Batches without an expiry date are used last. Ties are broken by batch id
 * (older stock first).
 */
public final class BatchAllocator {

    public enum Mode { SALE, REMOVE_ANY }

    /** A batch as seen by the allocator. */
    public record Batch(long id, String batchNumber, LocalDate expiry, BigDecimal quantity) {
        public boolean isExpired(LocalDate today) { return expiry != null && expiry.isBefore(today); }
    }

    /** Take {@code quantity} from batch {@code batchId}. */
    public record Allocation(long batchId, String batchNumber, LocalDate expiry, BigDecimal quantity) {}

    /** Not enough usable stock. */
    public static final class InsufficientStockException extends Exception {
        public final BigDecimal usable;
        public final BigDecimal expired;
        public final BigDecimal requested;

        InsufficientStockException(BigDecimal usable, BigDecimal expired, BigDecimal requested) {
            super("insufficient stock: usable " + usable + ", expired " + expired + ", requested " + requested);
            this.usable = usable;
            this.expired = expired;
            this.requested = requested;
        }
    }

    private BatchAllocator() {}

    public static final Comparator<Batch> FEFO = Comparator
            .comparing((Batch b) -> b.expiry() == null ? LocalDate.MAX : b.expiry())
            .thenComparingLong(Batch::id);

    /**
     * Allocates whole sale units (strips or packs) over the batches, first expiry first.
     * Stock is stored in packs; a strip is 1/perPack of a pack.
     * <ul>
     *   <li>{@code stripsPerUnit} = 1 for a strip, perPack for a pack. A pack comes from a
     *       batch that still holds a whole pack (a box is never made of two batches).</li>
     *   <li>A batch on the strip grid stays on it: what is left is exactly (strips left) / perPack.</li>
     *   <li>A part strip left over from old loose sales is never sold (it is on the recount list).</li>
     * </ul>
     * Allocation quantities are in packs. Changes nothing; the caller applies the result.
     */
    public static List<Allocation> allocateUnits(List<Batch> batches, long units, int perPack, int stripsPerUnit,
                                                 LocalDate today, Mode mode) throws InsufficientStockException {
        if (units <= 0) throw new IllegalArgumentException("Quantity must be positive");
        int f = Math.max(1, perPack), u = Math.max(1, stripsPerUnit);
        List<Batch> sorted = new ArrayList<>(batches);
        sorted.sort(FEFO);

        long usable = 0;
        BigDecimal expired = BigDecimal.ZERO;
        for (Batch b : sorted) {
            if (b.quantity() == null || b.quantity().signum() <= 0) continue;
            if (mode == Mode.SALE && b.isExpired(today)) expired = expired.add(b.quantity());
            else usable += com.medstore.model.SaleUnits.wholeStrips(b.quantity(), f) / u;
        }
        if (usable < units) {
            throw new InsufficientStockException(
                    com.medstore.model.SaleUnits.packs(usable * u, f), expired,
                    com.medstore.model.SaleUnits.packs(units * u, f));
        }

        List<Allocation> out = new ArrayList<>();
        long left = units;
        for (Batch b : sorted) {
            if (left <= 0) break;
            if (b.quantity() == null || b.quantity().signum() <= 0) continue;
            if (mode == Mode.SALE && b.isExpired(today)) continue;
            long strips = com.medstore.model.SaleUnits.wholeStrips(b.quantity(), f);
            long take = Math.min(strips / u, left);
            if (take <= 0) continue;
            out.add(new Allocation(b.id(), b.batchNumber(), b.expiry(), packsTaken(b.quantity(), strips, take * u, f)));
            left -= take;
        }
        return out;
    }

    /**
     * Packs to remove when {@code takeStrips} strips leave a batch holding {@code quantity} packs
     * ({@code strips} whole strips): a batch on the grid keeps exactly the strips left, so
     * 4-decimal rounding never builds up; off the grid, the strips are taken and the part strip stays.
     */
    public static BigDecimal packsTaken(BigDecimal quantity, long strips, long takeStrips, int perPack) {
        if (com.medstore.model.SaleUnits.onGrid(quantity, perPack)) {
            return quantity.subtract(com.medstore.model.SaleUnits.packs(strips - takeStrips, perPack));
        }
        return com.medstore.model.SaleUnits.packs(takeStrips, perPack);
    }

    /**
     * Allocates {@code requested} over {@code batches}. Changes nothing; the caller
     * applies the result.
     */
    public static List<Allocation> allocate(List<Batch> batches, BigDecimal requested,
                                            LocalDate today, Mode mode) throws InsufficientStockException {
        if (requested == null || requested.signum() <= 0) {
            throw new IllegalArgumentException("Quantity must be positive");
        }
        List<Batch> sorted = new ArrayList<>(batches);
        sorted.sort(FEFO);

        BigDecimal usable = BigDecimal.ZERO;
        BigDecimal expired = BigDecimal.ZERO;
        for (Batch b : sorted) {
            if (b.quantity() == null || b.quantity().signum() <= 0) continue;
            if (mode == Mode.SALE && b.isExpired(today)) expired = expired.add(b.quantity());
            else usable = usable.add(b.quantity());
        }
        if (usable.compareTo(requested) < 0) {
            throw new InsufficientStockException(usable, expired, requested);
        }

        List<Allocation> out = new ArrayList<>();
        BigDecimal left = requested;
        for (Batch b : sorted) {
            if (left.signum() <= 0) break;
            if (b.quantity() == null || b.quantity().signum() <= 0) continue;
            if (mode == Mode.SALE && b.isExpired(today)) continue;
            BigDecimal take = b.quantity().min(left);
            out.add(new Allocation(b.id(), b.batchNumber(), b.expiry(), take));
            left = left.subtract(take);
        }
        return out;
    }
}
