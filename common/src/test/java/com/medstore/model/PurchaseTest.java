package com.medstore.model;

import org.junit.jupiter.api.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the Purchase model — balance, item list, and header fields.
 */
@DisplayName("Purchase — model integrity")
class PurchaseTest {

    private Purchase purchase;

    @BeforeEach
    void setUp() {
        purchase = new Purchase();
        purchase.setPurchaseNumber("PUR-000001");
        purchase.setPurchaseDate(LocalDateTime.of(2026, 3, 18, 16, 0));
        purchase.setSupplierName("Premier Sales PVT. LTD");
        purchase.setPaymentMethod("CREDIT");
        purchase.setStatus("RECEIVED");
    }

    // ── getBalance ────────────────────────────────────────────────────────────

    @Test @DisplayName("balance = totalAmount − amountPaid")
    void balance_totalMinusPaid() {
        purchase.setTotalAmount(new BigDecimal("5000.00"));
        purchase.setAmountPaid(new BigDecimal("2000.00"));
        assertEquals(new BigDecimal("3000.00"), purchase.getBalance());
    }

    @Test @DisplayName("balance — fully paid returns zero")
    void balance_fullyPaidIsZero() {
        purchase.setTotalAmount(new BigDecimal("1500.00"));
        purchase.setAmountPaid(new BigDecimal("1500.00"));
        assertEquals(0, BigDecimal.ZERO.compareTo(purchase.getBalance()),
                "Fully paid balance should be numerically zero");
    }

    @Test @DisplayName("balance — null amountPaid treated as zero")
    void balance_nullPaidTreatedAsZero() {
        purchase.setTotalAmount(new BigDecimal("3000.00"));
        purchase.setAmountPaid(null);
        assertEquals(new BigDecimal("3000.00"), purchase.getBalance());
    }

    @Test @DisplayName("balance — null totalAmount treated as zero")
    void balance_nullTotalTreatedAsZero() {
        purchase.setTotalAmount(null);
        purchase.setAmountPaid(new BigDecimal("500.00"));
        assertEquals(new BigDecimal("-500.00"), purchase.getBalance());
    }

    @Test @DisplayName("balance — both null returns zero")
    void balance_bothNullReturnsZero() {
        purchase.setTotalAmount(null);
        purchase.setAmountPaid(null);
        assertEquals(BigDecimal.ZERO, purchase.getBalance());
    }

    // ── Items list ────────────────────────────────────────────────────────────

    @Test @DisplayName("items list is initialized empty (never null)")
    void items_initiallyEmpty() {
        assertNotNull(purchase.getItems());
        assertTrue(purchase.getItems().isEmpty());
    }

    @Test @DisplayName("items can be added and retrieved")
    void items_addAndRetrieve() {
        PurchaseItem pi = new PurchaseItem();
        pi.setMedicineName("PANADOL 500MG");
        pi.setQuantity(new BigDecimal("30"));
        pi.setPurchasePrice(new BigDecimal("82.05"));
        purchase.getItems().add(pi);

        assertEquals(1, purchase.getItems().size());
        assertEquals("PANADOL 500MG", purchase.getItems().get(0).getMedicineName());
    }

    @Test @DisplayName("multiple items in purchase")
    void items_multipleItems() {
        for (int i = 1; i <= 16; i++) {
            PurchaseItem pi = new PurchaseItem();
            pi.setMedicineName("MEDICINE " + i);
            pi.setQuantity(BigDecimal.TEN);
            purchase.getItems().add(pi);
        }
        assertEquals(16, purchase.getItems().size());
    }

    // ── Header fields ─────────────────────────────────────────────────────────

    @Test @DisplayName("purchase number stores and retrieves correctly")
    void header_purchaseNumber() {
        assertEquals("PUR-000001", purchase.getPurchaseNumber());
    }

    @Test @DisplayName("payment method stores correctly")
    void header_paymentMethod() {
        assertEquals("CREDIT", purchase.getPaymentMethod());
        purchase.setPaymentMethod("CASH");
        assertEquals("CASH", purchase.getPaymentMethod());
    }

    @Test @DisplayName("status transitions are stored")
    void header_statusTransitions() {
        assertEquals("RECEIVED", purchase.getStatus());
        purchase.setStatus("PARTIAL");
        assertEquals("PARTIAL", purchase.getStatus());
        purchase.setStatus("CANCELLED");
        assertEquals("CANCELLED", purchase.getStatus());
    }

    @Test @DisplayName("invoice ref and notes are stored")
    void header_invoiceRefAndNotes() {
        purchase.setInvoiceRef("35368");
        purchase.setNotes("Advance tax applicable");
        assertEquals("35368", purchase.getInvoiceRef());
        assertEquals("Advance tax applicable", purchase.getNotes());
    }

    @Test @DisplayName("purchase date is stored correctly")
    void header_purchaseDate() {
        LocalDateTime expected = LocalDateTime.of(2026, 3, 18, 16, 0);
        assertEquals(expected, purchase.getPurchaseDate());
    }
}
