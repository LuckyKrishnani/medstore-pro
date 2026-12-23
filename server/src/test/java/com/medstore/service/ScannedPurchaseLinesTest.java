package com.medstore.service;

import com.medstore.model.BillDraft;
import com.medstore.model.Purchase;
import com.medstore.model.PurchaseItem;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** Discount and taxes printed in rupees on a scanned line reach the purchase line, and the purchase adds up. */
class ScannedPurchaseLinesTest {

    private static BigDecimal b(String s) { return new BigDecimal(s); }

    @Test void amountsOnTheBillReachThePurchase() throws Exception {
        BillDraft d = new BillDraft();
        d.invoiceNo = "26725";
        BillDraft.Line a = new BillDraft.Line();
        a.medicineId = 5; a.medicineName = "RISEK INJ"; a.packSize = 1; a.batch = "430PA5"; a.expiry = LocalDate.of(2029, 2, 28);
        a.qty = b("120"); a.tradePrice = b("495.55"); a.mrp = b("583"); a.discountAmt = b("14866.50"); a.advanceTaxAmt = b("223");
        BillDraft.Line p = new BillDraft.Line();
        p.medicineId = 6; p.medicineName = "PANADOL"; p.packSize = 1; p.batch = "B1"; p.expiry = a.expiry;
        p.qty = b("10"); p.tradePrice = b("100"); p.mrp = b("120"); p.discountPct = b("5"); p.taxPct = b("1"); p.furtherTaxAmt = b("38");
        d.lines.add(a);
        d.lines.add(p);
        d.billNet = b("45820.00");                                           // 44,822.50 + 997.50

        Method m = PurchaseScanService.class.getDeclaredMethod("purchase", BillDraft.class, BigDecimal.class, String.class);
        m.setAccessible(true);
        Purchase out = (Purchase) m.invoke(new PurchaseScanService(), d, null, null);

        PurchaseItem x = out.getItems().get(0), y = out.getItems().get(1);
        assertEquals(b("59466.00"), x.getTpAmount());
        assertEquals(b("14866.50"), x.getDiscount());
        assertEquals(b("25.00"), x.getDiscountPercent());
        assertEquals(b("223.00"), x.getAdvanceTax());
        assertEquals(b("44822.50"), x.getNetAmount());
        assertEquals(x.getNetAmount(), x.getTotalAmount());
        assertEquals(b("38.00"), y.getFurtherTax());
        assertEquals(b("997.50"), y.getNetAmount());
        assertEquals(y.getNetAmount(), y.getTotalAmount());
        assertEquals(0, out.getSubtotal().compareTo(b("60466.00")));
        assertEquals(0, out.getDiscountAmount().compareTo(b("14916.50")));
        assertEquals(0, out.getTaxAmount().compareTo(b("270.50")));
        assertEquals(0, out.getTotalAmount().compareTo(b("45820.00")));
    }
}
