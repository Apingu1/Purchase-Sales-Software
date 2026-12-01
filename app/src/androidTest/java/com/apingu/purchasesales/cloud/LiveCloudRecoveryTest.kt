package com.apingu.purchasesales.cloud

import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.apingu.purchasesales.BuildConfig
import com.apingu.purchasesales.PurchaseSalesApplication
import com.apingu.purchasesales.data.*
import com.apingu.purchasesales.ui.ImeiAssignmentStore
import com.apingu.purchasesales.util.InvoiceNumberPreferences
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Live tests are deliberately restricted to a clean, disposable Android emulator
 * and a dedicated test account. No credentials are bundled in either APK. */
@RunWith(AndroidJUnit4::class)
class LiveCloudRecoveryTest {
    private val app get() = ApplicationProvider.getApplicationContext<PurchaseSalesApplication>()
    private val marker = "purchase-sales-ci-synthetic-live-fixture-v1-A"
    private val markerB = "purchase-sales-ci-synthetic-live-fixture-v1-B"

    // Emit progress to adb immediately, without credentials or account identifiers.
    private fun progress(stage:String){
        InstrumentationRegistry.getInstrumentation().sendStatus(2,Bundle().apply{
            putString("stream","\nLIVE TEST: "+stage+"\n")
        })
    }

    private suspend fun <T> phase(stage:String,limit:Long=180000L,block:suspend ()->T):T{
        progress("START "+stage)
        val result=try { withTimeout(limit){block()} }
            catch(e:kotlinx.coroutines.TimeoutCancellationException){
                throw AssertionError("Timed out in live-test stage: "+stage,e)
            }
        progress("PASS "+stage)
        return result
    }

    private suspend fun login(): CloudApi {
        check(BuildConfig.CLOUD_BACKUP_ENABLED) { "Enable cloud development flag" }
        check(Build.FINGERPRINT.contains("generic",true) || Build.MODEL.contains("sdk",true)
            || Build.MODEL.contains("emulator",true) || Build.HARDWARE.contains("ranchu",true)) {
            "Disposable emulator required"
        }
        check(!app.getDatabasePath(databaseNameFor(LEGACY_BUSINESS)).exists()) {
            "Refusing to test against local business records"
        }
        val secretFile=File(app.filesDir,"cloud-test-credentials.json")
        check(secretFile.isFile) { "Missing ephemeral test credentials" }
        val input=JSONObject(secretFile.readText())
        check(secretFile.delete())
        val auth=FirebaseAuth.getInstance()
        val user=try {
            phase("Firebase sign-in",60000L){
                auth.signInWithEmailAndPassword(input.getString("email"),input.getString("password")).await().user
                    ?: error("No authenticated test user")
            }
        } catch (_:Exception) { error("Firebase test sign-in failed; check the test secrets and Email/Password provider") }
        phase("Reload Firebase verification state",60000L){user.reload().await()}
        if(!user.isEmailVerified){
            try { user.sendEmailVerification().await() } catch (_:Exception) {
                error("Test email is unverified; verification message could not be sent")
            }
            error("Test email is unverified. A verification link was sent. Open it, then rerun.")
        }
        progress("Firebase verified")
        return CloudApi(user.uid)
    }

    private fun assertSynthetic(latest:JSONObject){
        val files=latest.getJSONObject("manifest").getJSONArray("files")
        val hash=sha256(marker.toByteArray(Charsets.UTF_8))
        val other=sha256(markerB.toByteArray(Charsets.UTF_8))
        val entries=(0 until files.length()).map{files.getJSONObject(it)}
        require(entries.any{it.getString("path")=="businesses/legacy/documents/$hash.pdf" && it.getString("sha256")==hash}
            && entries.any{it.getString("path").endsWith("/documents/$other.pdf") && it.getString("sha256")==other}) {
            "Existing backup is not the known synthetic fixture. Refusing to replace or activate this account."
        }
    }

    private suspend fun seed(){
        val a=app.workspaces.workspace(LEGACY_BUSINESS)
        a.repository.ensureBusinessDefaults()
        val details=requireNotNull(a.database.dao().getBusiness())
        a.database.dao().saveBusiness(details.copy(businessName="CI Synthetic A",
            dropboxAccessToken="synthetic-not-a-real-secret",dropboxAutoSync=false))
        a.repository.addCustomer(CustomerEntity(companyName="CI Shared Customer",invoiceCode="CIT"))
        val id=app.workspaces.add("CI Synthetic B")
        val b=app.workspaces.workspace(id)
        val invoiceA=File(a.context.filesDir,"documents/synthetic-a.pdf").apply{parentFile?.mkdirs();writeText(marker)}
        val invoiceB=File(b.context.filesDir,"documents/synthetic-b.pdf").apply{parentFile?.mkdirs();writeText(markerB)}
        fun expense(name:String,path:String)=ExpenseEntity(expenseDateEpochDay=20500,supplier=name,details="Fixture",
            grossPence=1200,netPence=1000,vatPence=200,reverseVatPence=0,vatType="STANDARD",attachmentPath=path)
        a.database.dao().insertExpense(expense("CI Supplier A",invoiceA.path))
        b.database.dao().insertExpense(expense("CI Supplier B",invoiceB.path))
        InvoiceNumberPreferences.setAutoEnabled(a.context,false)
        InvoiceNumberPreferences.setAutoEnabled(b.context,true)
        ImeiAssignmentStore.put(a.context,1L,listOf("111111111111111"))
        ImeiAssignmentStore.put(b.context,1L,listOf("222222222222222"))
    }

    private suspend fun verifyRestored(requireUpdate:Boolean, restored:Boolean){
        val ids=app.workspaces.catalogIds()
        assertEquals(2,ids.size)
        val a=app.workspaces.workspace(LEGACY_BUSINESS)
        val id=ids.single{it!=LEGACY_BUSINESS}
        val b=app.workspaces.workspace(id)
        assertEquals("CI Synthetic A",a.database.dao().getBusiness()?.businessName)
        assertEquals("CI Synthetic B",b.database.dao().getBusiness()?.businessName)
        if(restored)assertEquals("",a.database.dao().getBusiness()?.dropboxAccessToken)
        assertEquals("CI Shared Customer",a.repository.getFullData().customers.single().companyName)
        assertEquals(a.repository.getFullData().customers,b.repository.getFullData().customers)
        val ea=a.database.dao().getExpenses().single()
        val eb=b.database.dao().getExpenses().single()
        assertEquals("CI Supplier A",ea.supplier)
        assertEquals("CI Supplier B",eb.supplier)
        assertEquals(marker,File(requireNotNull(ea.attachmentPath)).readText())
        assertEquals(markerB,File(requireNotNull(eb.attachmentPath)).readText())
        if(requireUpdate)assertTrue(eb.details.startsWith("CI queued update "))
        assertFalse(InvoiceNumberPreferences.isAutoEnabled(a.context))
        assertTrue(InvoiceNumberPreferences.isAutoEnabled(b.context))
        assertEquals(listOf("111111111111111"),ImeiAssignmentStore.get(a.context,1L))
        assertEquals(listOf("222222222222222"),ImeiAssignmentStore.get(b.context,1L))
    }

    @Test fun uploadAndAutomaticBackup() = runBlocking {
        val api=login()
        val before=phase("Check approved account",60000L){api.account().getLong("revision")}
        if(before==0L)phase("Seed two synthetic local businesses"){seed()}
        else phase("Validate existing synthetic fixture"){assertSynthetic(api.latest())}
        phase("Initial backup or existing fixture restore",360000L){CloudCoordinator.bootstrap(app,allowTakeover=true)}
        val state=CloudState(app)
        assertTrue(state.ready)
        assertTrue(state.revision>0)
        phase("Validate published backup and local records"){
            assertSynthetic(api.latest())
            verifyRestored(false,before>0L)
        }

        val previous=state.revision
        val b=app.workspaces.workspace(app.workspaces.catalogIds().single{it!=LEGACY_BUSINESS})
        phase("Commit local change and queue automatic backup"){
            CloudMutationGate.mutate(app) {
                val expense=b.database.dao().getExpenses().single()
                b.database.dao().updateExpense(expense.copy(details="CI queued update "+UUID.randomUUID()))
            }
        }
        // WorkManager, not a manual call to sync(), must publish this change.
        phase("Wait for automatic WorkManager backup",240000L){
            while(state.revision<=previous || state.dirty>state.synced)delay(1500)
        }
        progress("Automatic backup committed")
        val latest=api.latest()
        assertEquals(state.revision,latest.getLong("revision"))
        assertSynthetic(latest)
        assertTrue(api.history().getJSONArray("backups").length()>=2)
        verifyRestored(true,false)
        File(app.filesDir,"cloud-test-device.json").writeText(JSONObject()
            .put("id",state.deviceId()).put("epoch",state.epoch).put("revision",state.revision).toString())
    }

    @Test fun offlineChangeAutomaticallyBacksUpOnReconnect() = runBlocking {
        val api=login()
        phase("Validate synthetic account"){assertSynthetic(api.latest())}
        phase("Restore fixture before offline test",360000L){CloudCoordinator.bootstrap(app,allowTakeover=true)}
        val state=CloudState(app)
        val previous=state.revision
        val b=app.workspaces.workspace(app.workspaces.catalogIds().single{it!=LEGACY_BUSINESS})
        val cm=app.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        fun command(cmd:String){
            automation.executeShellCommand(cmd).use{fd ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(android.os.ParcelFileDescriptor.dup(fd.fileDescriptor)).use{it.readBytes()}
            }
        }
        val update="CI queued update offline "+UUID.randomUUID()
        try {
            phase("Disable Wi-Fi and mobile data and confirm no active network",60000L){
                command("svc wifi disable")
                command("svc data disable")
                while(cm.activeNetwork!=null)delay(500)
            }
            phase("Save a real local edit while offline"){
                CloudMutationGate.mutate(app){
                    val expense=b.database.dao().getExpenses().single()
                    b.database.dao().updateExpense(expense.copy(details=update))
                }
                assertEquals(update,b.database.dao().getExpenses().single().details)
                delay(15000)
                assertNull("Emulator must remain offline",cm.activeNetwork)
                assertEquals(previous,state.revision)
                assertTrue(state.dirty>state.synced)
            }
        } finally {
            command("svc data enable")
            command("svc wifi enable")
        }
        phase("Reconnect network",60000L){while(cm.activeNetwork==null)delay(500)}
        phase("Wait for WorkManager to publish queued offline edit",240000L){
            while(state.revision<=previous||state.dirty>state.synced)delay(1500)
        }
        assertEquals(update,b.database.dao().getExpenses().single().details)
        val latest=api.latest()
        assertEquals(state.revision,latest.getLong("revision"))
        assertSynthetic(latest)
        File(app.filesDir,"cloud-test-device.json").writeText(JSONObject()
            .put("id",state.deviceId()).put("epoch",state.epoch).put("revision",state.revision).put("offlineUpdate",update).toString())
    }

    @Test fun restoreAfterDeviceResetAndRejectStaleDevice() = runBlocking {
        val api=login()
        val previousFile=File(app.filesDir,"cloud-test-device.json")
        val previous=JSONObject(previousFile.readText())
        check(previousFile.delete())
        val latest=phase("Fetch and validate latest backup"){
            api.latest().also{
                assertSynthetic(it)
                assertEquals(previous.getLong("revision"),it.getLong("revision"))
            }
        }
        phase("Download, verify and restore replacement device",360000L){CloudCoordinator.bootstrap(app,allowTakeover=true)}
        val state=CloudState(app)
        assertTrue(state.ready)
        assertEquals(previous.getLong("revision"),state.revision)
        assertNotEquals(previous.getString("id"),state.deviceId())
        assertTrue(state.epoch>previous.getLong("epoch"))
        phase("Verify recovered business records and attachments"){verifyRestored(true,true)}
        if(previous.has("offlineUpdate")){
            val b=app.workspaces.workspace(app.workspaces.catalogIds().single{it!=LEGACY_BUSINESS})
            assertEquals(previous.getString("offlineUpdate"),b.database.dao().getExpenses().single().details)
        }
        progress("Check stale device and stale revision rejection")
        val old=CloudDevice(previous.getString("id"),previous.getLong("epoch"))
        try {
            api.missing(listOf(sha256(marker.toByteArray(Charsets.UTF_8))),old)
            fail("Stale device must not be allowed to write")
        } catch(e:CloudFailure){assertEquals(409,e.status)}
        // A current device also cannot publish against an outdated revision.
        val current=CloudDevice(state.deviceId(),state.epoch)
        try {
            api.publish(UUID.randomUUID().toString(),state.revision-1,latest.getJSONObject("manifest"),current)
            fail("Outdated revision must not be accepted")
        } catch(e:CloudFailure){assertEquals(409,e.status)}
        assertEquals(state.revision,api.latest().getLong("revision"))
    }
}
