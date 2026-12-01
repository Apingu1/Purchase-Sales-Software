package com.apingu.purchasesales.cloud

import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.apingu.purchasesales.PurchaseSalesApplication
import com.apingu.purchasesales.data.*
import com.apingu.purchasesales.ui.ImeiAssignmentStore
import com.apingu.purchasesales.util.InvoiceNumberPreferences
import com.apingu.purchasesales.util.VatTypes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/** Compiled unchanged against the actual legacy source and the upgrade source. */
@RunWith(AndroidJUnit4::class)
class LegacyUpgradeFixtureTest {
    private val app get()=ApplicationProvider.getApplicationContext<PurchaseSalesApplication>()
    private val day=20500L
    private fun safe(){
        check(Build.FINGERPRINT.contains("generic",true)||Build.MODEL.contains("sdk",true)||Build.HARDWARE.contains("ranchu",true))
    }
    private fun hash(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it.toInt() and 255)}
    @Test fun seedLegacy()=runBlocking {
        safe()
        check(!app.getDatabasePath("purchase-sales.db").exists()) { "Refusing to seed existing records" }
        val repo=app.repository
        val dao=app.database.dao()
        repo.ensureBusinessDefaults()
        repo.saveBusiness(requireNotNull(dao.getBusiness()).copy(businessName="Legacy CI Business",invoiceIdentifier="LEG",dropboxRoot="/SyntheticLegacy"))
        val period=repo.saveAccountingPeriod(AccountingPeriodEntity(name="Legacy historical period",startEpochDay=18000,endEpochDay=18030))
        repo.selectAccountingPeriod(period)
        val customer=repo.addCustomer(CustomerEntity(companyName="Legacy CI Customer",invoiceCode="LGC"))
        dao.insertEmailAccount(EmailAccountEntity(emailAddress="fixture@example.invalid",provider="GMAIL",displayName="Shared mailbox",isEnabled=false))
        val purchasePdf=File(app.filesDir,"documents/legacy-purchase.pdf").apply{parentFile?.mkdirs();writeText("legacy purchase fixture")}
        val expensePdf=File(app.filesDir,"documents/legacy-expense.pdf").apply{parentFile?.mkdirs();writeText("legacy expense fixture")}
        repo.savePurchaseOrder(PurchaseOrderDraft(dateEpochDay=day,supplier="Legacy Supplier",orderNumber="LEG-PO",accountUsername="",vatType=VatTypes.STANDARD,paymentMethod="Card",notes="legacy order",items=listOf(PurchaseItemDraft(item="CI Phone",quantity=4,grossPence=48000,receivedQty=4)),existingInvoicePath=purchasePdf.path,deliveryGrossPence=1200))
        val sale=repo.saveSale(SaleDraft(dateEpochDay=day+1,customerId=customer,vatType=VatTypes.STANDARD,notes="legacy sale",lines=listOf(SaleLineDraft("CI Phone",2,15000)),manualInvoiceNo="LEG-CI-001"))
        val line=dao.getSaleLinesForSale(sale).single()
        ImeiAssignmentStore.put(app,line.id,listOf("111111111111111","222222222222222"))
        repo.saveCreditNote(CreditNoteDraft(saleId=sale,dateEpochDay=day+2,notes="legacy return",lines=listOf(CreditNoteLineDraft(saleLineId=line.id,quantity=1,restock=true))))
        repo.saveExpense(ExpenseDraft(dateEpochDay=day,supplier="Legacy Expense",details="Synthetic expense",account="General",grossPence=1200,vatType=VatTypes.STANDARD,paymentMethod="Card",comments="legacy expense",existingAttachmentPath=expensePdf.path))
        InvoiceNumberPreferences.setAutoEnabled(app,false)
        File(app.filesDir,"legacy-ci-sale-hash").writeText(hash(File(requireNotNull(dao.getSale(sale)?.pdfPath))))
        verify()
    }
    @Test fun verifyInstalledRecords()=runBlocking { safe();verify() }

    private suspend fun verify(){
        val dao=app.database.dao()
        val data=app.repository.getFullData()
        assertEquals("Legacy CI Business",data.business.businessName)
        assertEquals("LEG",data.business.invoiceIdentifier)
        assertEquals("/SyntheticLegacy",data.business.dropboxRoot)
        assertEquals("Legacy historical period",dao.getAccountingPeriod(data.business.selectedAccountingPeriodId)?.name)
        assertEquals("Legacy CI Customer",data.customers.single().companyName)
        assertEquals("fixture@example.invalid",dao.getEmailAccounts().single().emailAddress)
        assertEquals("LEG-PO",data.purchaseOrders.single().orderNumber)
        assertEquals(1200L,data.purchaseOrders.single().deliveryGrossPence)
        assertEquals("legacy purchase fixture",File(requireNotNull(data.purchaseOrders.single().invoicePath)).readText())
        val purchase=data.purchases.single()
        assertEquals(4,purchase.receivedQty)
        assertEquals(40000L,purchase.netPence)
        assertEquals(8000L,purchase.vatPence)
        val sale=data.sales.single()
        assertEquals("LEG-CI-001",sale.invoiceNo)
        assertEquals(30000L,sale.netPence)
        assertEquals(6000L,sale.vatPence)
        assertEquals(36000L,sale.grossPence)
        assertEquals(File(app.filesDir,"legacy-ci-sale-hash").readText(),hash(File(requireNotNull(sale.pdfPath))))
        assertEquals(2,data.allocations.sumOf{it.quantity})
        assertEquals(purchase.id,data.allocations.single().purchaseId)
        assertEquals(15000L,data.creditNotes.single().netPence)
        assertEquals(1,data.saleReturns.single().quantity)
        assertEquals(1,data.returnAllocations.sumOf{it.quantity})
        val line=data.saleLines.single()
        assertEquals(listOf("111111111111111","222222222222222"),ImeiAssignmentStore.get(app,line.id))
        assertEquals(1000L,data.expenses.single().netPence)
        assertEquals(200L,data.expenses.single().vatPence)
        assertEquals("legacy expense fixture",File(requireNotNull(data.expenses.single().attachmentPath)).readText())
        assertFalse(InvoiceNumberPreferences.isAutoEnabled(app))
    }
}
