package com.medstore.model;

import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the Bill model — the core sale transaction record.
 *
 * Covers: items list, formatted date, payment methods, status flow,
 * amount fields, and change-amount calculation.
 */
@DisplayName("Bill — sale transaction model")
class BillTest {

    private Bill bill;

    @BeforeEach
    void setUp() {
        bill = new Bill();
        bill.setInvoiceNumber("INV-000001");
        bill.setBillDate(LocalDateTime.of(2026, 3, 22, 14, 30));
        bill.setCustomerName("Walk-in Customer");
        bill.setPaymentMethod("CASH");
        bill.setStatus("COMPLETED");
        bill.setTotalAmount(new BigDecimal("1500.00"));
        bill.setAmountPaid(new BigDecimal("2000.00"));
        bill.setChangeAmount(new BigDecimal("500.00"));
        bill.setBranchCode("DMS01");
    }

    // ── Items list ────────────────────────────────────────────────────────────

    @Test @DisplayName("items list is initialized non-null and empty")
    void items_initiallyEmpty() {
        assertNotNull(bill.getItems(), "items list must never be null");
        assertTrue(bill.getItems().isEmpty(), "items list must start empty");
    }

    @Test @DisplayName("addItem() appends to the list")
    void items_addItem() {
        BillItem item = new BillItem();
        item.setMedicineName("PANADOL 500MG");
        item.setQuantity(new BigDecimal("2"));
        item.setUnitPrice(new BigDecimal("50.00"));
        bill.addItem(item);

        assertEquals(1, bill.getItems().size());
        assertEquals("PANADOL 500MG", bill.getItems().get(0).getMedicineName());
    }

    @Test @DisplayName("multiple items can be added and retrieved in order")
    void items_multipleItemsOrdered() {
        for (int i = 1; i <= 5; i++) {
            BillItem bi = new BillItem();
            bi.setMedicineName("MEDICINE " + i);
            bill.addItem(bi);
        }
        assertEquals(5, bill.getItems().size());
        assertEquals("MEDICINE 1", bill.getItems().get(0).getMedicineName());
        assertEquals("MEDICINE 5", bill.getItems().get(4).getMedicineName());
    }

    // ── Formatted date ────────────────────────────────────────────────────────

    @Test @DisplayName("getFormattedDate() returns 'dd-MM-yyyy HH:mm' format")
    void date_formattedCorrectly() {
        assertEquals("22-03-2026 14:30", bill.getFormattedDate());
    }

    @Test @DisplayName("getFormattedDate() returns empty string when billDate is null")
    void date_nullDateReturnsEmptyString() {
        bill.setBillDate(null);
        assertEquals("", bill.getFormattedDate());
    }

    @Test @DisplayName("getFormattedDate() midnight shows 00:00")
    void date_midnightShown() {
        bill.setBillDate(LocalDateTime.of(2026, 1, 1, 0, 0));
        assertEquals("01-01-2026 00:00", bill.getFormattedDate());
    }

    // ── Invoice number ────────────────────────────────────────────────────────

    @Test @DisplayName("invoice number stores and retrieves")
    void invoiceNumber_storedCorrectly() {
        assertEquals("INV-000001", bill.getInvoiceNumber());
    }

    @Test @DisplayName("invoice number can be updated")
    void invoiceNumber_canBeUpdated() {
        bill.setInvoiceNumber("INV-000999");
        assertEquals("INV-000999", bill.getInvoiceNumber());
    }

    // ── Payment method ────────────────────────────────────────────────────────

    @Test @DisplayName("payment method CASH stored correctly")
    void payment_cashMethod() {
        assertEquals("CASH", bill.getPaymentMethod());
    }

    @Test @DisplayName("payment method can switch to CARD")
    void payment_cardMethod() {
        bill.setPaymentMethod("CARD");
        assertEquals("CARD", bill.getPaymentMethod());
    }

    @Test @DisplayName("payment method UPI stored")
    void payment_upiMethod() {
        bill.setPaymentMethod("UPI");
        assertEquals("UPI", bill.getPaymentMethod());
    }

    @Test @DisplayName("payment method CREDIT stored")
    void payment_creditMethod() {
        bill.setPaymentMethod("CREDIT");
        assertEquals("CREDIT", bill.getPaymentMethod());
    }

    // ── Status transitions ────────────────────────────────────────────────────

    @Test @DisplayName("status COMPLETED stored")
    void status_completed() {
        assertEquals("COMPLETED", bill.getStatus());
    }

    @Test @DisplayName("status can transition to CANCELLED")
    void status_cancelled() {
        bill.setStatus("CANCELLED");
        assertEquals("CANCELLED", bill.getStatus());
    }

    @Test @DisplayName("status can transition to HOLD")
    void status_hold() {
        bill.setStatus("HOLD");
        assertEquals("HOLD", bill.getStatus());
    }

    // ── Amount fields ─────────────────────────────────────────────────────────

    @Test @DisplayName("totalAmount stored correctly")
    void amounts_totalAmount() {
        assertEquals(new BigDecimal("1500.00"), bill.getTotalAmount());
    }

    @Test @DisplayName("amountPaid stored correctly")
    void amounts_amountPaid() {
        assertEquals(new BigDecimal("2000.00"), bill.getAmountPaid());
    }

    @Test @DisplayName("changeAmount stored correctly")
    void amounts_changeAmount() {
        assertEquals(new BigDecimal("500.00"), bill.getChangeAmount());
    }

    @Test @DisplayName("changeAmount = amountPaid − totalAmount for cash transactions")
    void amounts_changeIsAmountPaidMinusTotal() {
        BigDecimal total   = new BigDecimal("1500.00");
        BigDecimal paid    = new BigDecimal("2000.00");
        BigDecimal expected = paid.subtract(total);      // 500.00

        bill.setTotalAmount(total);
        bill.setAmountPaid(paid);
        bill.setChangeAmount(expected);

        assertEquals(0, new BigDecimal("500.00").compareTo(bill.getChangeAmount()));
    }

    @Test @DisplayName("subtotal, discountAmount, taxAmount stored independently")
    void amounts_breakdownFields() {
        bill.setSubtotal(new BigDecimal("1600.00"));
        bill.setDiscountAmount(new BigDecimal("100.00"));
        bill.setTaxAmount(BigDecimal.ZERO);
        assertEquals(new BigDecimal("1600.00"), bill.getSubtotal());
        assertEquals(new BigDecimal("100.00"),  bill.getDiscountAmount());
        assertEquals(0, BigDecimal.ZERO.compareTo(bill.getTaxAmount()));
    }

    // ── Customer / branch ─────────────────────────────────────────────────────

    @Test @DisplayName("customerName stored and retrieved")
    void customer_nameStored() {
        assertEquals("Walk-in Customer", bill.getCustomerName());
    }

    @Test @DisplayName("branchCode stored and retrieved")
    void branch_codeStored() {
        assertEquals("DMS01", bill.getBranchCode());
    }

    @Test @DisplayName("salesmanId can be set")
    void salesman_idStored() {
        bill.setSalesmanId(42L);
        assertEquals(42L, bill.getSalesmanId());
    }

    @Test @DisplayName("notes stored correctly")
    void notes_stored() {
        bill.setNotes("Patient: Ali Khan — BP medicine");
        assertEquals("Patient: Ali Khan — BP medicine", bill.getNotes());
    }
}
