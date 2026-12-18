package com.medstore.model;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for SaleReturn and SaleReturnItem — the customer return transaction.
 *
 * Also covers SupplierReturn model fields (same structural pattern).
 */
@DisplayName("SaleReturn — customer return transaction")
class SaleReturnTest {

    private SaleReturn saleReturn;

    @BeforeEach
    void setUp() {
        saleReturn = new SaleReturn();
        saleReturn.setReturnNumber("RET-000001");
        saleReturn.setOriginalInvoice("INV-000042");
        saleReturn.setCustomerName("Ahmed Khan");
        saleReturn.setReturnDate(LocalDateTime.of(2026, 3, 22, 10, 0));
        saleReturn.setRefundMethod("CASH");
        saleReturn.setReason("Wrong medicine dispensed");
        saleReturn.setStatus("COMPLETED");
        saleReturn.setBranchCode("DMS01");
        saleReturn.setCreatedBy("pharmacist01");
        saleReturn.setTotalAmount(new BigDecimal("246.15"));
    }

    // ── Items list ────────────────────────────────────────────────────────────

    @Test @DisplayName("items list initialized non-null and empty")
    void items_initiallyEmpty() {
        assertNotNull(saleReturn.getItems(), "items must not be null");
        assertTrue(saleReturn.getItems().isEmpty());
    }

    @Test @DisplayName("SaleReturnItem can be added and retrieved")
    void items_addAndRetrieve() {
        SaleReturnItem item = new SaleReturnItem();
        item.setMedicineName("PANADOL DROPS 30ML");
        item.setQuantity(new BigDecimal("3"));
        item.setSalePrice(new BigDecimal("82.05"));
        item.setTotalAmount(new BigDecimal("246.15"));
        saleReturn.getItems().add(item);

        assertEquals(1, saleReturn.getItems().size());
        assertEquals("PANADOL DROPS 30ML", saleReturn.getItems().get(0).getMedicineName());
    }

    @Test @DisplayName("multiple items can be added")
    void items_multipleItems() {
        for (int i = 1; i <= 3; i++) {
            SaleReturnItem item = new SaleReturnItem();
            item.setMedicineName("MEDICINE " + i);
            item.setQuantity(new BigDecimal(i));
            saleReturn.getItems().add(item);
        }
        assertEquals(3, saleReturn.getItems().size());
    }

    // ── Header fields ─────────────────────────────────────────────────────────

    @Test @DisplayName("return number stored correctly")
    void header_returnNumber() {
        assertEquals("RET-000001", saleReturn.getReturnNumber());
    }

    @Test @DisplayName("original invoice reference stored")
    void header_originalInvoice() {
        assertEquals("INV-000042", saleReturn.getOriginalInvoice());
    }

    @Test @DisplayName("customer name stored")
    void header_customerName() {
        assertEquals("Ahmed Khan", saleReturn.getCustomerName());
    }

    @Test @DisplayName("return date stored correctly")
    void header_returnDate() {
        LocalDateTime expected = LocalDateTime.of(2026, 3, 22, 10, 0);
        assertEquals(expected, saleReturn.getReturnDate());
    }

    @Test @DisplayName("totalAmount stored correctly")
    void header_totalAmount() {
        assertEquals(new BigDecimal("246.15"), saleReturn.getTotalAmount());
    }

    @Test @DisplayName("reason stored correctly")
    void header_reason() {
        assertEquals("Wrong medicine dispensed", saleReturn.getReason());
    }

    // ── Refund methods ────────────────────────────────────────────────────────

    @ParameterizedTest(name = "refundMethod=''{0}'' stored correctly")
    @ValueSource(strings = {"CASH", "CREDIT", "EXCHANGE"})
    @DisplayName("all refund methods stored correctly")
    void refundMethod_allTypes(String method) {
        saleReturn.setRefundMethod(method);
        assertEquals(method, saleReturn.getRefundMethod());
    }

    // ── Status transitions ────────────────────────────────────────────────────

    @Test @DisplayName("status COMPLETED stored")
    void status_completed() {
        assertEquals("COMPLETED", saleReturn.getStatus());
    }

    @Test @DisplayName("status can be set to CANCELLED")
    void status_cancelled() {
        saleReturn.setStatus("CANCELLED");
        assertEquals("CANCELLED", saleReturn.getStatus());
    }

    // ── SaleReturnItem calculated total ──────────────────────────────────────

    @Nested @DisplayName("SaleReturnItem — amount fields")
    class SaleReturnItemTests {

        private SaleReturnItem item;

        @BeforeEach
        void setUp() {
            item = new SaleReturnItem();
            item.setMedicineName("CYROCIN TABLETS 500MG");
            item.setMedicineId(101L);
        }

        @Test @DisplayName("quantity stored correctly")
        void qty_stored() {
            item.setQuantity(new BigDecimal("10"));
            assertEquals(new BigDecimal("10"), item.getQuantity());
        }

        @Test @DisplayName("salePrice stored correctly")
        void price_stored() {
            item.setSalePrice(new BigDecimal("323.00"));
            assertEquals(new BigDecimal("323.00"), item.getSalePrice());
        }

        @Test @DisplayName("totalAmount = qty × salePrice (set externally)")
        void totalAmount_qtyTimesPrice() {
            item.setQuantity(new BigDecimal("10"));
            item.setSalePrice(new BigDecimal("323.00"));
            BigDecimal total = item.getQuantity().multiply(item.getSalePrice());
            item.setTotalAmount(total);
            assertEquals(new BigDecimal("3230.00"), item.getTotalAmount());
        }

        @Test @DisplayName("totalAmount for PANADOL DROPS 3 × 82.05 = 246.15")
        void totalAmount_panadolDrops() {
            item.setMedicineName("PANADOL DROPS 30ML");
            item.setQuantity(new BigDecimal("3"));
            item.setSalePrice(new BigDecimal("82.05"));
            item.setTotalAmount(item.getQuantity().multiply(item.getSalePrice()));
            assertEquals(new BigDecimal("246.15"), item.getTotalAmount());
        }

        @Test @DisplayName("medicineId stored")
        void medicineId_stored() {
            assertEquals(101L, item.getMedicineId());
        }

        @Test @DisplayName("returnId can be set")
        void returnId_stored() {
            item.setReturnId(55L);
            assertEquals(55L, item.getReturnId());
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // SupplierReturn — same structural pattern, similar field contracts
    // ════════════════════════════════════════════════════════════════════════

    @Nested @DisplayName("SupplierReturn — supplier return transaction")
    class SupplierReturnTests {

        private SupplierReturn supplierReturn;

        @BeforeEach
        void setUp() {
            supplierReturn = new SupplierReturn();
            supplierReturn.setReturnNumber("SRET-000001");
            supplierReturn.setSupplierId(7L);
            supplierReturn.setSupplierName("Premier Sales PVT. LTD");
            supplierReturn.setPurchaseRef("PUR-000012");
            supplierReturn.setTotalAmount(new BigDecimal("3230.00"));
            supplierReturn.setRefundMethod("CREDIT");
            supplierReturn.setReason("Damaged batch");
            supplierReturn.setStatus("COMPLETED");
            supplierReturn.setBranchCode("DMS01");
            supplierReturn.setCreatedBy("admin");
            supplierReturn.setReturnDate(LocalDateTime.of(2026, 3, 22, 11, 0));
        }

        @Test @DisplayName("return number stored")
        void header_returnNumber() {
            assertEquals("SRET-000001", supplierReturn.getReturnNumber());
        }

        @Test @DisplayName("supplier name and ID stored")
        void header_supplierFields() {
            assertEquals("Premier Sales PVT. LTD", supplierReturn.getSupplierName());
            assertEquals(7L, supplierReturn.getSupplierId());
        }

        @Test @DisplayName("purchase reference stored")
        void header_purchaseRef() {
            assertEquals("PUR-000012", supplierReturn.getPurchaseRef());
        }

        @Test @DisplayName("totalAmount stored")
        void header_totalAmount() {
            assertEquals(new BigDecimal("3230.00"), supplierReturn.getTotalAmount());
        }

        @ParameterizedTest(name = "refundMethod=''{0}''")
        @ValueSource(strings = {"CASH", "CREDIT", "ADJUSTMENT"})
        @DisplayName("all supplier refund methods stored correctly")
        void refundMethod_allTypes(String method) {
            supplierReturn.setRefundMethod(method);
            assertEquals(method, supplierReturn.getRefundMethod());
        }

        @Test @DisplayName("items list initialized non-null and empty")
        void items_initiallyEmpty() {
            assertNotNull(supplierReturn.getItems());
            assertTrue(supplierReturn.getItems().isEmpty());
        }

        @Test @DisplayName("SupplierReturnItem can be added and retrieved")
        void items_addAndRetrieve() {
            SupplierReturnItem item = new SupplierReturnItem();
            item.setMedicineName("CYROCIN TABLETS 500MG");
            item.setQuantity(new BigDecimal("10"));
            supplierReturn.getItems().add(item);
            assertEquals(1, supplierReturn.getItems().size());
            assertEquals("CYROCIN TABLETS 500MG",
                         supplierReturn.getItems().get(0).getMedicineName());
        }

        @Test @DisplayName("status COMPLETED and CANCELLED transitions")
        void status_transitions() {
            assertEquals("COMPLETED", supplierReturn.getStatus());
            supplierReturn.setStatus("CANCELLED");
            assertEquals("CANCELLED", supplierReturn.getStatus());
        }
    }

    // ════════════════════════════════════════════════════════════════════════
    // SupplierReturnItem.recalculate() — totalAmount = qty × purchasePrice
    // ════════════════════════════════════════════════════════════════════════

    @Nested @DisplayName("SupplierReturnItem — recalculate()")
    class SupplierReturnItemRecalcTests {

        private SupplierReturnItem item;

        @BeforeEach
        void setUp() {
            item = new SupplierReturnItem();
            item.setMedicineName("CYROCIN TABLETS 500MG");
            item.setBatchNumber("25999");
        }

        @Test @DisplayName("totalAmount = qty × purchasePrice")
        void recalculate_qtyTimesPrice() {
            item.setQuantity(new BigDecimal("10"));
            item.setPurchasePrice(new BigDecimal("323.00"));
            item.recalculate();
            assertEquals(new BigDecimal("3230.00"), item.getTotalAmount());
        }

        @Test @DisplayName("result is rounded to 2 decimal places (scale=2)")
        void recalculate_scaledToTwo() {
            item.setQuantity(new BigDecimal("3"));
            item.setPurchasePrice(new BigDecimal("318.87"));
            item.recalculate();
            assertEquals(new BigDecimal("956.61"), item.getTotalAmount());
            assertEquals(2, item.getTotalAmount().scale());
        }

        @Test @DisplayName("null quantity → no-op, totalAmount stays null")
        void recalculate_nullQtyNoOp() {
            item.setQuantity(null);
            item.setPurchasePrice(new BigDecimal("100.00"));
            item.recalculate();
            assertNull(item.getTotalAmount());
        }

        @Test @DisplayName("null purchasePrice → no-op, totalAmount stays null")
        void recalculate_nullPriceNoOp() {
            item.setQuantity(new BigDecimal("5"));
            item.setPurchasePrice(null);
            item.recalculate();
            assertNull(item.getTotalAmount());
        }

        @Test @DisplayName("recalculate updates totalAmount on second call")
        void recalculate_updatesOnChange() {
            item.setQuantity(new BigDecimal("2"));
            item.setPurchasePrice(new BigDecimal("200.00"));
            item.recalculate();
            assertEquals(new BigDecimal("400.00"), item.getTotalAmount());

            item.setQuantity(new BigDecimal("5"));
            item.recalculate();
            assertEquals(new BigDecimal("1000.00"), item.getTotalAmount());
        }
    }
}
