package com.medstore.server;

import com.medstore.model.Permission;
import com.medstore.model.UserRole;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static com.medstore.server.AccessPolicy.Decision.*;
import static org.junit.jupiter.api.Assertions.*;

class AccessPolicyTest {

    /** Remote targets as registered in ServerMain (class names; loaded without running static blocks). */
    private static final Map<String, String> TARGETS = Map.ofEntries(
        Map.entry("BranchDAO", "com.medstore.dao.BranchDAO"),
        Map.entry("BillDAO", "com.medstore.dao.BillDAO"),
        Map.entry("CashFlowDAO", "com.medstore.dao.CashFlowDAO"),
        Map.entry("CategoryDAO", "com.medstore.dao.CategoryDAO"),
        Map.entry("CompanyDAO", "com.medstore.dao.CompanyDAO"),
        Map.entry("CounterClosingDAO", "com.medstore.dao.CounterClosingDAO"),
        Map.entry("CustomerDAO", "com.medstore.dao.CustomerDAO"),
        Map.entry("ExportDAO", "com.medstore.dao.ExportDAO"),
        Map.entry("HospitalCustomerDAO", "com.medstore.dao.HospitalCustomerDAO"),
        Map.entry("QuotationDAO", "com.medstore.dao.QuotationDAO"),
        Map.entry("HospitalInvoiceDAO", "com.medstore.dao.HospitalInvoiceDAO"),
        Map.entry("HospitalReportsDAO", "com.medstore.dao.HospitalReportsDAO"),
        Map.entry("HospitalReceiptService", "com.medstore.service.HospitalReceiptService"),
        Map.entry("MedicineDAO", "com.medstore.dao.MedicineDAO"),
        Map.entry("MedicineSupplierDAO", "com.medstore.dao.MedicineSupplierDAO"),
        Map.entry("PurchaseDAO", "com.medstore.dao.PurchaseDAO"),
        Map.entry("PurchaseOrderDAO", "com.medstore.dao.PurchaseOrderDAO"),
        Map.entry("ReportsDAO", "com.medstore.dao.ReportsDAO"),
        Map.entry("SaleReturnDAO", "com.medstore.dao.SaleReturnDAO"),
        Map.entry("SettingsDAO", "com.medstore.dao.SettingsDAO"),
        Map.entry("SupplierDAO", "com.medstore.dao.SupplierDAO"),
        Map.entry("SupplierReturnDAO", "com.medstore.dao.SupplierReturnDAO"),
        Map.entry("UdharPaymentDAO", "com.medstore.dao.UdharPaymentDAO"),
        Map.entry("BillingService", "com.medstore.service.BillingService"),
        Map.entry("SmartOrderService", "com.medstore.service.SmartOrderService"),
        Map.entry("AccountService", "com.medstore.service.AccountService"),
        Map.entry("TransferService", "com.medstore.service.TransferService"),
        Map.entry("AuditDAO", "com.medstore.dao.AuditDAO"),
        Map.entry("ControlledDrugDAO", "com.medstore.dao.ControlledDrugDAO"),
        Map.entry("AppReleaseDAO", "com.medstore.dao.AppReleaseDAO"),
        Map.entry("PurchaseScanService", "com.medstore.service.PurchaseScanService"));

    private static List<String> remoteOperations() throws Exception {
        List<String> ops = new ArrayList<>();
        for (var e : TARGETS.entrySet()) {
            Class<?> c = Class.forName(e.getValue(), false, AccessPolicyTest.class.getClassLoader());
            for (Method m : c.getMethods()) {
                if (m.getDeclaringClass() == Object.class || Modifier.isStatic(m.getModifiers())) continue;
                boolean conn = false;
                for (Class<?> p : m.getParameterTypes()) if (Connection.class.isAssignableFrom(p)) conn = true;
                if (!conn) ops.add(e.getKey() + "." + m.getName());
            }
        }
        return ops;
    }

    @Test void everyRemoteOperationHasARule() throws Exception {
        TreeSet<String> missing = new TreeSet<>();
        for (String op : remoteOperations()) {
            String[] p = op.split("\\.");
            if (AccessPolicy.rule(p[0], p[1]) == null) missing.add(op);
        }
        assertTrue(missing.isEmpty(), "Operations without a permission rule (refused for everyone): " + missing);
    }

    @Test void everyRuleNamesARealOperation() throws Exception {
        TreeSet<String> real = new TreeSet<>(remoteOperations());
        TreeSet<String> stale = new TreeSet<>(AccessPolicy.mappedOperations());
        stale.removeAll(real);
        assertTrue(stale.isEmpty(), "Rules for operations that do not exist: " + stale);
    }

    private static AccessPolicy.Decision d(String op, UserRole r, boolean main) {
        String[] p = op.split("\\.");
        return AccessPolicy.decide(p[0], p[1], r, main, false);
    }

    @Test void salesmanCannotChangeMedicinesOrSeeMoney() {
        assertEquals(DENY, d("MedicineDAO.insert", UserRole.SALESMAN, false));
        assertEquals(DENY, d("MedicineDAO.update", UserRole.SALESMAN, false));
        assertEquals(DENY, d("CashFlowDAO.findByDateRange", UserRole.SALESMAN, false));
        assertEquals(DENY, d("ReportsDAO.getProfitLoss", UserRole.SALESMAN, false));
        assertEquals(DENY, d("PurchaseDAO.getSummary", UserRole.SALESMAN, false));
        assertEquals(DENY, d("SupplierDAO.insert", UserRole.SALESMAN, false));
        assertEquals(ALLOW, d("BillingService.createBill", UserRole.SALESMAN, false));
        assertEquals(ALLOW, d("MedicineDAO.searchFiltered", UserRole.SALESMAN, false));
        assertEquals(ALLOW, d("SupplierDAO.findAll", UserRole.SALESMAN, false));   // billing filter
    }

    @Test void approvalCellsAskForAPin() {
        assertEquals(NEEDS_APPROVAL, d("BillingService.cancelBill", UserRole.SALESMAN, false));
        assertEquals(NEEDS_APPROVAL, d("BillingService.editBill", UserRole.ADMINISTRATOR, false));
        assertEquals(NEEDS_APPROVAL, d("SaleReturnDAO.save", UserRole.SALESMAN, false));
        assertEquals(ALLOW, d("SaleReturnDAO.save", UserRole.ADMINISTRATOR, false));
        assertEquals(ALLOW, d("BillingService.cancelBill", UserRole.BRANCH_HEAD, false));
        assertEquals(ALLOW, AccessPolicy.decide("BillingService", "cancelBill", UserRole.SALESMAN, false, true));
    }

    @Test void ordersAreRegisteredOnlyAtMain() {
        assertEquals(DENY,  d("SmartOrderService.registerRequirements", UserRole.BRANCH_HEAD, false));
        assertEquals(ALLOW, d("SmartOrderService.registerRequirements", UserRole.BRANCH_HEAD, true));
        assertEquals(ALLOW, d("SmartOrderService.registerRequirements", UserRole.ORDER_REGISTERER, true));
        assertEquals(DENY,  d("PurchaseOrderDAO.saveAll", UserRole.ADMINISTRATOR, true));
        assertEquals(ALLOW, d("SmartOrderService.sendRequirements", UserRole.ADMINISTRATOR, false));
        assertEquals(DENY,  d("SmartOrderService.sendRequirements", UserRole.SALESMAN, false));
        assertEquals(DENY,  d("SmartOrderService.sendRequirements", UserRole.ORDER_REGISTERER, true)); // view only
    }

    @Test void mainOnlyCells() {
        assertEquals(DENY,  d("BranchDAO.insert", UserRole.BRANCH_HEAD, false));
        assertEquals(ALLOW, d("BranchDAO.insert", UserRole.BRANCH_HEAD, true));
        assertEquals(DENY,  d("SettingsDAO.putAll", UserRole.ADMINISTRATOR, true));
        assertEquals(DENY,  d("AuditDAO.search", UserRole.ADMINISTRATOR, true));
        assertEquals(ALLOW, d("AuditDAO.search", UserRole.BRANCH_HEAD, false));
    }

    @Test void registererSeesStockButCannotSell() {
        assertEquals(ALLOW, d("MedicineDAO.findAll", UserRole.ORDER_REGISTERER, true));
        assertEquals(DENY,  d("BillingService.createBill", UserRole.ORDER_REGISTERER, true));
        assertEquals(DENY,  d("TransferService.dispatch", UserRole.ORDER_REGISTERER, true));
        assertEquals(ALLOW, d("TransferService.findByDateRange", UserRole.ORDER_REGISTERER, true));
    }

    @Test void hospitalOperatorWorksOnlyOnTheHospitalSide() {
        UserRole h = UserRole.HOSPITAL_OPERATOR;
        assertEquals(ALLOW, d("HospitalInvoiceDAO.save", h, false));
        assertEquals(ALLOW, d("HospitalCustomerDAO.save", h, false));
        assertEquals(ALLOW, d("QuotationDAO.save", h, false));
        assertEquals(ALLOW, d("HospitalReceiptService.saveReceipt", h, false));
        assertEquals(ALLOW, d("MedicineDAO.search", h, false));      // stock look-up for invoicing
        assertEquals(ALLOW, d("MedicineDAO.findBatches", h, false));
        assertEquals(DENY,  d("MedicineDAO.update", h, true));
        assertEquals(DENY,  d("BillingService.createBill", h, true));
        assertEquals(DENY,  d("PurchaseDAO.save", h, true));
        assertEquals(DENY,  d("BillDAO.findByCustomerName", h, true));
        assertEquals(DENY,  d("ReportsDAO.getSalesSummaryByDay", h, true));
        assertTrue(UserRole.BRANCH_HEAD.canCreate(true).contains(h));
        assertTrue(UserRole.BRANCH_HEAD.canCreate(false).contains(h));
        assertTrue(UserRole.ADMINISTRATOR.canCreate(false).contains(h));
        assertTrue(h.canCreate(true).isEmpty());
        assertFalse(h.isAdmin());
        assertEquals(UserRole.HOSPITAL_OPERATOR, UserRole.parse("hospital_operator"));
        assertTrue(UserRole.HOSPITAL_OPERATOR.name().length() <= 20);   // users.role is VARCHAR(20)
    }

    @Test void roleRules() {
        assertTrue(UserRole.BRANCH_HEAD.canApprove());
        assertFalse(UserRole.ADMINISTRATOR.canApprove());
        assertEquals(java.util.Set.of(UserRole.SALESMAN, UserRole.HOSPITAL_OPERATOR), UserRole.ADMINISTRATOR.canCreate(false));
        assertFalse(UserRole.BRANCH_HEAD.canCreate(false).contains(UserRole.BRANCH_HEAD));
        assertTrue(UserRole.BRANCH_HEAD.canCreate(true).contains(UserRole.ORDER_REGISTERER));
        assertEquals(UserRole.BRANCH_HEAD, UserRole.parse("ADMIN"));
        assertTrue(UserRole.ORDER_REGISTERER.canViewAllBranches(true));
        assertFalse(UserRole.BRANCH_HEAD.canViewAllBranches(false));
        assertEquals(Permission.Access.NONE, UserRole.ORDER_REGISTERER.access(Permission.PURCHASE_RECEIVE, false));
    }
}
