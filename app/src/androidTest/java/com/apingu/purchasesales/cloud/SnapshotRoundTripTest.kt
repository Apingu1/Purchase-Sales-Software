package com.apingu.purchasesales.cloud

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.apingu.purchasesales.data.*
import com.apingu.purchasesales.ui.ImeiAssignmentStore
import com.apingu.purchasesales.util.InvoiceNumberPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Disposable emulator only; never run on an existing user's phone. */
@RunWith(AndroidJUnit4::class)
class SnapshotRoundTripTest {
    @Test fun twoBusinessesRecoverWithSeparateRecordsAndSharedCustomers() = runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        check(Build.FINGERPRINT.contains("generic",true) || Build.MODEL.contains("sdk",true)
            || Build.MODEL.contains("emulator",true) || Build.HARDWARE.contains("ranchu",true)) {
            "Test requires a disposable emulator"
        }
        check(!context.getDatabasePath(databaseNameFor(LEGACY_BUSINESS)).exists()) {
            "Refusing to run against an existing database"
        }
        val first=BusinessWorkspaces(context)
        val a=first.workspace(LEGACY_BUSINESS)
        a.repository.ensureBusinessDefaults()
        val details=requireNotNull(a.database.dao().getBusiness())
        a.database.dao().saveBusiness(details.copy(businessName="Synthetic A",
            dropboxAccessToken="synthetic-secret",dropboxRefreshToken="synthetic-refresh",dropboxAutoSync=true))
        val customerId=a.repository.addCustomer(CustomerEntity(companyName="Shared Test Customer",invoiceCode="TST"))
        val id=first.add("Synthetic B")
        val b=first.workspace(id)
        assertEquals(customerId,b.repository.getFullData().customers.single().id)
        val invoiceA=File(a.context.filesDir,"documents/synthetic-a.pdf").apply {
            parentFile?.mkdirs();writeText("synthetic-invoice-a")
        }
        val invoiceB=File(b.context.filesDir,"documents/synthetic-b.pdf").apply {
            parentFile?.mkdirs();writeText("synthetic-invoice-b")
        }
        fun expense(name:String,path:String)=ExpenseEntity(expenseDateEpochDay=20500,supplier=name,details="Fixture",
            grossPence=1200,netPence=1000,vatPence=200,reverseVatPence=0,vatType="STANDARD",attachmentPath=path)
        a.database.dao().insertExpense(expense("Supplier A",invoiceA.path))
        b.database.dao().insertExpense(expense("Supplier B",invoiceB.path))
        InvoiceNumberPreferences.setAutoEnabled(a.context,false)
        InvoiceNumberPreferences.setAutoEnabled(b.context,true)
        ImeiAssignmentStore.put(a.context,1L,listOf("111111111111111"))
        ImeiAssignmentStore.put(b.context,1L,listOf("222222222222222"))
        assertEquals("Supplier A",a.database.dao().getExpenses().single().supplier)
        assertEquals("Supplier B",b.database.dao().getExpenses().single().supplier)

        val stage=File(context.noBackupFilesDir,"synthetic-recovery-test")
        check(!stage.exists())
        val payload=File(stage,"payload").apply { mkdirs() }
        SnapshotCapture.capture(first,payload)
        val manifest=BackupFiles.manifest(payload)
        assertTrue(manifest.chunks.isNotEmpty())
        // Reset only the synthetic databases, on the disposable emulator.
        a.database.close();b.database.close()
        check(context.deleteDatabase(databaseNameFor(LEGACY_BUSINESS)))
        check(context.deleteDatabase(databaseNameFor(id)))
        SnapshotRestore.install(context,stage,"synthetic-test-user",1)
        val restored=BusinessWorkspaces(context)
        assertEquals(id,restored.active.value)
        val ra=restored.workspace(LEGACY_BUSINESS)
        val rb=restored.workspace(id)
        assertEquals("Synthetic A",ra.database.dao().getBusiness()?.businessName)
        assertEquals("Synthetic B",rb.database.dao().getBusiness()?.businessName)
        assertEquals("",ra.database.dao().getBusiness()?.dropboxAccessToken)
        assertEquals(false,ra.database.dao().getBusiness()?.dropboxAutoSync)
        assertEquals(customerId,rb.repository.getFullData().customers.single().id)
        val ea=ra.database.dao().getExpenses().single()
        val eb=rb.database.dao().getExpenses().single()
        assertEquals("Supplier A",ea.supplier)
        assertEquals("Supplier B",eb.supplier)
        assertEquals("synthetic-invoice-a",File(requireNotNull(ea.attachmentPath)).readText())
        assertEquals("synthetic-invoice-b",File(requireNotNull(eb.attachmentPath)).readText())
        assertFalse(InvoiceNumberPreferences.isAutoEnabled(ra.context))
        assertTrue(InvoiceNumberPreferences.isAutoEnabled(rb.context))
        assertEquals(listOf("111111111111111"),ImeiAssignmentStore.get(ra.context,1L))
        assertEquals(listOf("222222222222222"),ImeiAssignmentStore.get(rb.context,1L))
        ra.database.close();rb.database.close()
    }
}
