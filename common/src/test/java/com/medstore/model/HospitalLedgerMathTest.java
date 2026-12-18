package com.medstore.model;

import com.medstore.model.HospitalLedgerMath.OpenInvoice;
import com.medstore.model.HospitalReceipt.Status;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Hospital receipts: allocation maths, cheque status changes, ageing buckets (test plan AL, CR, DE, AG). */
class HospitalLedgerMathTest {

    private static BigDecimal rs(String v) { return new BigDecimal(v); }
    private static final BigDecimal LAKH = rs("100000.00");

    /** AL-01: Rs 250,000 oldest first over 100,000 invoices → two paid, third gets 50,000. */
    @Test
    void autoAllocateOldestFirstWithoutTax() {
        List<OpenInvoice> open = List.of(new OpenInvoice(6, LAKH), new OpenInvoice(5, LAKH),
                new OpenInvoice(4, LAKH), new OpenInvoice(3, LAKH));
        List<HospitalAllocation> a = HospitalLedgerMath.autoAllocate(rs("250000"), open, BigDecimal.ZERO);
        assertEquals(3, a.size());
        assertEquals(6, a.get(0).getInvoiceId());
        assertEquals(0, a.get(0).getAmount().compareTo(LAKH));
        assertEquals(0, a.get(1).getAmount().compareTo(LAKH));
        assertEquals(4, a.get(2).getInvoiceId());
        assertEquals(0, a.get(2).getAmount().compareTo(rs("50000")));
        assertEquals(0, a.get(2).getWhtIncome().signum());
    }

    /** DE-01 / DE-02: at 1 %, 99,000 cash + 1,000 tax closes a 100,000 invoice. */
    @Test
    void autoAllocateWithTaxClosesInvoice() {
        List<HospitalAllocation> a = HospitalLedgerMath.autoAllocate(rs("99000"),
                List.of(new OpenInvoice(1, LAKH)), BigDecimal.ONE);
        assertEquals(1, a.size());
        assertEquals(0, a.get(0).getAmount().compareTo(rs("99000")));
        assertEquals(0, a.get(0).getWhtIncome().compareTo(rs("1000")));
        assertEquals(0, a.get(0).settles().compareTo(LAKH));
    }

    @Test
    void partialAllocationTaxIsOnTheGross() {
        // 49,500 cash at 1 % → gross 50,000, tax 500
        List<HospitalAllocation> a = HospitalLedgerMath.autoAllocate(rs("49500"),
                List.of(new OpenInvoice(1, LAKH)), BigDecimal.ONE);
        assertEquals(0, a.get(0).getWhtIncome().compareTo(rs("500")));
        assertEquals(0, HospitalLedgerMath.taxOnGross(LAKH, rs("5.5")).compareTo(rs("5500")));
    }

    @Test
    void autoAllocateSkipsFullyCoveredInvoicesAndStopsWhenCashRunsOut() {
        List<HospitalAllocation> a = HospitalLedgerMath.autoAllocate(rs("20000"),
                List.of(new OpenInvoice(1, BigDecimal.ZERO), new OpenInvoice(2, rs("15000")), new OpenInvoice(3, LAKH)),
                BigDecimal.ZERO);
        assertEquals(2, a.size());
        assertEquals(2, a.get(0).getInvoiceId());
        assertEquals(0, a.get(1).getAmount().compareTo(rs("5000")));
    }

    /** AL-05: more than the cheque, or more than an invoice's balance, is refused. */
    @Test
    void overAllocationIsRefused() {
        Map<Long, BigDecimal> open = Map.of(1L, LAKH, 2L, LAKH);
        List<HospitalAllocation> tooMuchCash = List.of(new HospitalAllocation(1, rs("60000")), new HospitalAllocation(2, rs("50000")));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> HospitalLedgerMath.validate(rs("100000"), tooMuchCash, open, Map.of()));
        assertTrue(e.getMessage().contains("left on this receipt"), e.getMessage());

        HospitalAllocation overInvoice = new HospitalAllocation(1, rs("99500"));
        overInvoice.setWhtIncome(rs("1000"));    // 100,500 > 100,000
        e = assertThrows(IllegalArgumentException.class,
                () -> HospitalLedgerMath.validate(rs("200000"), List.of(overInvoice), open, Map.of(1L, "17")));
        assertTrue(e.getMessage().contains("Invoice 17 has only"), e.getMessage());

        // the same invoice twice in one go counts together
        List<HospitalAllocation> twice = List.of(new HospitalAllocation(1, rs("60000")), new HospitalAllocation(1, rs("60000")));
        assertThrows(IllegalArgumentException.class, () -> HospitalLedgerMath.validate(rs("200000"), twice, open, Map.of()));
    }

    /** AL-07: an invoice that is not one of the hospital's open invoices is refused. */
    @Test
    void otherHospitalsInvoiceIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> HospitalLedgerMath.validate(LAKH,
                List.of(new HospitalAllocation(99, rs("10"))), Map.of(1L, LAKH), Map.of()));
    }

    @Test
    void negativeAmountsAreRefusedAndExactFitIsAccepted() {
        HospitalAllocation neg = new HospitalAllocation(1, rs("10"));
        neg.setPenalty(rs("-5"));
        assertThrows(IllegalArgumentException.class,
                () -> HospitalLedgerMath.validate(LAKH, List.of(neg), Map.of(1L, LAKH), Map.of()));
        HospitalAllocation exact = new HospitalAllocation(1, rs("97000"));
        exact.setWhtIncome(rs("1000"));
        exact.setPenalty(rs("2000"));
        assertDoesNotThrow(() -> HospitalLedgerMath.validate(rs("97000"), List.of(exact), Map.of(1L, LAKH), Map.of()));
    }

    /** DE-06: paid + tax + penalty + written off + outstanding = invoice total. */
    @Test
    void invoiceTotalsAddUp() {
        HospitalInvoice inv = new HospitalInvoice();
        inv.setTotalAmount(LAKH);
        inv.setAmountPaid(rs("90000"));
        inv.setDeducted(rs("3000"));      // 1,000 tax + 2,000 penalty
        inv.setWrittenOff(rs("5000"));
        assertEquals(0, inv.getBalance().compareTo(rs("2000")));
        assertEquals(0, inv.getAmountPaid().add(inv.getDeducted()).add(inv.getWrittenOff()).add(inv.getBalance())
                .compareTo(inv.getTotalAmount()));
        inv.setPendingAllocated(rs("1500"));
        assertEquals(0, inv.getOpenForAllocation().compareTo(rs("500")));
    }

    @Test
    void statusFollowsTheMoney() {
        assertEquals("PAID", HospitalLedgerMath.status("APPROVED", LAKH, LAKH, BigDecimal.ZERO));
        assertEquals("DISPUTED", HospitalLedgerMath.status("APPROVED", LAKH, rs("95000"), rs("5000")));
        assertEquals("PARTIAL", HospitalLedgerMath.status("SUBMITTED", LAKH, rs("1"), BigDecimal.ZERO));
        assertEquals("UNDER_INSPECTION", HospitalLedgerMath.status("UNDER_INSPECTION", LAKH, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    /** CR-02 / CR-04 / CR-07: allowed cheque status changes. */
    @Test
    void chequeStatusChanges() {
        assertTrue(Status.RECEIVED.canMoveTo(Status.DEPOSITED));
        assertTrue(Status.DEPOSITED.canMoveTo(Status.CLEARED));
        assertTrue(Status.CLEARED.canMoveTo(Status.BOUNCED));
        assertTrue(Status.DEPOSITED.canMoveTo(Status.BOUNCED));
        assertTrue(Status.RECEIVED.canMoveTo(Status.CANCELLED));
        assertFalse(Status.RECEIVED.canMoveTo(Status.CLEARED), "must be deposited first");
        assertFalse(Status.CLEARED.canMoveTo(Status.CANCELLED), "cleared money is bounced, not cancelled");
        assertFalse(Status.BOUNCED.canMoveTo(Status.CLEARED));
        assertFalse(Status.CANCELLED.canMoveTo(Status.DEPOSITED));
        assertFalse(Status.BOUNCED.isLive());
        assertTrue(Status.DEPOSITED.isLive());
        assertTrue(HospitalReceipt.clearsOnSave("CASH"));
        assertTrue(HospitalReceipt.clearsOnSave("BANK_TRANSFER"));
        assertFalse(HospitalReceipt.clearsOnSave("CHEQUE"));
        assertFalse(HospitalReceipt.clearsOnSave("PAY_ORDER"));
    }

    @Test
    void postDatedAndOnAccount() {
        HospitalReceipt r = new HospitalReceipt();
        r.setChequeDate(java.time.LocalDate.of(2026, 12, 31));
        assertTrue(r.isPostDated(java.time.LocalDate.of(2026, 12, 16)));
        assertFalse(r.isPostDated(java.time.LocalDate.of(2026, 12, 31)));
        r.setAmount(LAKH);
        r.setAllocated(rs("80000"));
        assertEquals(0, r.getOnAccount().compareTo(rs("20000")));   // AL-03
    }

    /** AG-01: invoices 10, 40, 70, 100, 150, 200 days old fall in 0–30, 31–60, 61–90, 91–180 (×2), 180+. */
    @Test
    void ageingBuckets() {
        assertEquals(0, HospitalLedgerMath.bucket(10));
        assertEquals(1, HospitalLedgerMath.bucket(40));
        assertEquals(2, HospitalLedgerMath.bucket(70));
        assertEquals(3, HospitalLedgerMath.bucket(100));
        assertEquals(3, HospitalLedgerMath.bucket(150));
        assertEquals(4, HospitalLedgerMath.bucket(200));
        assertEquals(0, HospitalLedgerMath.bucket(30));
        assertEquals(1, HospitalLedgerMath.bucket(31));
        assertEquals(3, HospitalLedgerMath.bucket(180));
        assertEquals(4, HospitalLedgerMath.bucket(181));

        HospitalAgeingRow row = new HospitalAgeingRow();
        for (int d : new int[]{10, 40, 70, 100, 150, 200}) row.add(HospitalLedgerMath.bucket(d), LAKH);
        assertEquals(0, row.getBucket(3).compareTo(rs("200000")));
        assertEquals(0, row.getTotal().compareTo(rs("600000")));
    }
}
