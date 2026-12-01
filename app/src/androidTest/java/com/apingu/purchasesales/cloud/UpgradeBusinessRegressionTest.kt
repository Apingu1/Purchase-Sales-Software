package com.apingu.purchasesales.cloud

import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.apingu.purchasesales.PurchaseSalesApplication
import com.apingu.purchasesales.data.*
import com.apingu.purchasesales.util.VatTypes
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class UpgradeBusinessRegressionTest {
    @Test fun existingBusinessAndNewBusinessRemainSeparate()=runBlocking {
        check(Build.FINGERPRINT.contains("generic",true)||Build.MODEL.contains("sdk",true)||Build.HARDWARE.contains("ranchu",true))
        val app=ApplicationProvider.getApplicationContext<PurchaseSalesApplication>()
        check(File(app.filesDir,"legacy-ci-sale-hash").isFile) { "Legacy seed must have run before this test" }
        val a=app.workspaces.workspace(LEGACY_BUSINESS)
        val original=a.repository.getFullData()
        val customer=original.customers.single().id
        val id=app.workspaces.add("Second CI Business")
        val b=app.workspaces.workspace(id)
        assertEquals(original.customers,b.repository.getFullData().customers)
        assertEquals(a.repository.emailAccounts.first(),b.repository.emailAccounts.first())
        assertTrue(b.repository.getFullData().purchases.isEmpty())
        assertTrue(b.repository.getFullData().sales.isEmpty())
        assertTrue(b.repository.getFullData().expenses.isEmpty())
        assertTrue(b.repository.getFullData().creditNotes.isEmpty())
        assertNotEquals(a.database.dao().getAccountingPeriods(),b.database.dao().getAccountingPeriods())
        val draft=SaleDraft(dateEpochDay=20501,customerId=customer,vatType=VatTypes.STANDARD,notes="second sale",lines=listOf(SaleLineDraft("CI Phone",1,20000)),manualInvoiceNo="LEG-CI-001")
        try { b.repository.saveSale(draft);fail("Another business's stock must not satisfy this sale") }
        catch(e:IllegalArgumentException){assertTrue(e.message.orEmpty().contains("Not enough received inventory"))}
        assertTrue(b.repository.getFullData().sales.isEmpty())
        b.repository.savePurchaseOrder(PurchaseOrderDraft(dateEpochDay=20500,supplier="Second Supplier",orderNumber="SECOND-PO",accountUsername="",vatType=VatTypes.STANDARD,paymentMethod="Card",notes="",items=listOf(PurchaseItemDraft(item="CI Phone",quantity=2,grossPence=24000,receivedQty=2))))
        b.repository.saveSale(draft)
        val second=b.repository.getFullData()
        assertEquals(1,second.sales.size)
        assertEquals(20000L,second.sales.single().netPence)
        assertEquals(4000L,second.sales.single().vatPence)
        assertEquals(1,second.allocations.sumOf{it.quantity})
        assertEquals("SECOND-PO",second.purchaseOrders.single().orderNumber)
        assertEquals(original,a.repository.getFullData())
        val stage=File(app.noBackupFilesDir,"upgrade-regression-capture").apply{mkdirs()}
        SnapshotCapture.capture(app.workspaces,stage)
        val manifest=BackupFiles.manifest(stage).json.getJSONArray("files")
        val paths=(0 until manifest.length()).map{manifest.getJSONObject(it).getString("path")}
        assertTrue(paths.contains("businesses/legacy/database.sqlite.gz"))
        assertTrue(paths.contains("businesses/$id/database.sqlite.gz"))
        assertTrue(paths.count{it.startsWith("businesses/legacy/documents/")}>=3)
        assertTrue(paths.any{it.startsWith("businesses/$id/documents/")})
    }
}
