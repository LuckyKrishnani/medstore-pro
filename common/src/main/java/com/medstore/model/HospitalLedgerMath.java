package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The arithmetic of hospital receipts, kept free of the database so it can be unit-tested. */
public final class HospitalLedgerMath {

    private HospitalLedgerMath() {}

    /** An invoice that can still take money: {@code open} = total − everything already allocated to it. */
    public record OpenInvoice(long invoiceId, BigDecimal open) {}

    /** Ageing bucket labels, in order. */
    public static final String[] BUCKETS = {"0–30", "31–60", "61–90", "91–180", "180+"};

    /** Index into {@link #BUCKETS} for an amount that is {@code days} old. */
    public static int bucket(long days) {
        if (days <= 30)  return 0;
        if (days <= 60)  return 1;
        if (days <= 90)  return 2;
        if (days <= 180) return 3;
        return 4;
    }

    /**
     * Splits {@code cash} over the invoices in the given order (oldest first).
     * With {@code taxRatePercent} > 0 each invoice is closed by cash + tax, where
     * tax = rate % of the gross settled (so 99,000 cash + 1,000 tax closes 100,000 at 1 %).
     *
     * @return one allocation per invoice that receives something, in order
     */
    public static List<HospitalAllocation> autoAllocate(BigDecimal cash, List<OpenInvoice> oldestFirst,
                                                        BigDecimal taxRatePercent) {
        BigDecimal rate = taxRatePercent == null ? BigDecimal.ZERO : taxRatePercent;
        List<HospitalAllocation> out = new ArrayList<>();
        BigDecimal left = cash == null ? BigDecimal.ZERO : cash;
        for (OpenInvoice inv : oldestFirst) {
            if (left.signum() <= 0) break;
            if (inv.open().signum() <= 0) continue;
            BigDecimal taxFull = taxOnGross(inv.open(), rate);
            BigDecimal cashFull = inv.open().subtract(taxFull);
            HospitalAllocation a = new HospitalAllocation(inv.invoiceId(), BigDecimal.ZERO);
            if (left.compareTo(cashFull) >= 0) {
                a.setAmount(cashFull);
                a.setWhtIncome(taxFull);
            } else {
                a.setAmount(left);
                a.setWhtIncome(taxForCash(left, rate));
            }
            left = left.subtract(a.getAmount());
            out.add(a);
        }
        return out;
    }

    /** rate % of a gross amount, to the paisa. */
    public static BigDecimal taxOnGross(BigDecimal gross, BigDecimal ratePercent) {
        if (ratePercent == null || ratePercent.signum() <= 0) return BigDecimal.ZERO.setScale(2);
        return gross.multiply(ratePercent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
    }

    /** Tax that goes with {@code cash} when cash is the gross minus rate %: cash × rate / (100 − rate). */
    public static BigDecimal taxForCash(BigDecimal cash, BigDecimal ratePercent) {
        if (ratePercent == null || ratePercent.signum() <= 0) return BigDecimal.ZERO.setScale(2);
        return cash.multiply(ratePercent)
                   .divide(BigDecimal.valueOf(100).subtract(ratePercent), 2, RoundingMode.HALF_UP);
    }

    /**
     * Checks new allocations against the receipt and the invoices. Throws with a message for the user.
     *
     * @param receiptLeft  part of the receipt not yet allocated (null for write-offs without a receipt)
     * @param openByInvoice what each invoice can still take
     */
    public static void validate(BigDecimal receiptLeft, List<HospitalAllocation> allocs,
                                Map<Long, BigDecimal> openByInvoice, Map<Long, String> invoiceNumbers) {
        if (allocs == null || allocs.isEmpty()) return;
        BigDecimal cash = BigDecimal.ZERO;
        Map<Long, BigDecimal> perInvoice = new LinkedHashMap<>();
        for (HospitalAllocation a : allocs) {
            for (BigDecimal part : new BigDecimal[]{a.getAmount(), a.getWhtIncome(), a.getWhtSales(),
                                                   a.getPenalty(), a.getWrittenOff()}) {
                if (part.signum() < 0) throw new IllegalArgumentException("Amounts cannot be negative.");
            }
            if (a.settles().signum() == 0) continue;
            if (!openByInvoice.containsKey(a.getInvoiceId()))
                throw new IllegalArgumentException("Invoice " + a.getInvoiceId()
                        + " is not an open invoice of this hospital in your branch.");
            cash = cash.add(a.getAmount());
            perInvoice.merge(a.getInvoiceId(), a.settles(), BigDecimal::add);
        }
        if (receiptLeft != null && cash.compareTo(receiptLeft) > 0)
            throw new IllegalArgumentException("Allocated Rs " + plain(cash) + " is more than the Rs "
                    + plain(receiptLeft) + " left on this receipt.");
        for (Map.Entry<Long, BigDecimal> e : perInvoice.entrySet()) {
            BigDecimal open = openByInvoice.get(e.getKey());
            if (e.getValue().compareTo(open) > 0) {
                String no = invoiceNumbers == null ? null : invoiceNumbers.get(e.getKey());
                throw new IllegalArgumentException("Invoice " + (no != null ? no : e.getKey()) + " has only Rs "
                        + plain(open) + " open; Rs " + plain(e.getValue()) + " was allocated to it.");
            }
        }
    }

    /**
     * Invoice status from its money: PAID when nothing is outstanding, DISPUTED while a disputed
     * amount is open, PARTIAL when something has been settled, otherwise its stage.
     */
    public static String status(String stage, BigDecimal total, BigDecimal settled, BigDecimal disputed) {
        BigDecimal outstanding = total.subtract(settled);
        if (outstanding.signum() <= 0) return "PAID";
        if (disputed != null && disputed.signum() > 0) return "DISPUTED";
        if (settled.signum() > 0) return "PARTIAL";
        return stage == null ? "DELIVERED" : stage;
    }

    private static String plain(BigDecimal v) { return String.format("%,.2f", v); }
}
