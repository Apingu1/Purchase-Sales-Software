package com.apingu.purchasesales.cloud

import android.content.Context
import com.apingu.purchasesales.BuildConfig
import com.apingu.purchasesales.PurchaseSalesApplication
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Serialize capture against app-level mutations; only immutable staged files are transferred. */
object CloudMutationGate {
    val mutex = Mutex()
    suspend fun <T> mutate(context: Context,block: suspend () -> T): T = mutex.withLock {
        try { block() } finally { runCatching { CloudBackupWorker.changed(context) } }
    }
}
class CloudState(context: Context) {
    private val prefs=context.getSharedPreferences("cloud_backup_state",Context.MODE_PRIVATE)
    val owner: String? get()=prefs.getString("owner",null)
    val ready: Boolean get()=prefs.getBoolean("ready",false)
    val revision: Long get()=prefs.getLong("revision",0)
    val epoch: Long get()=prefs.getLong("epoch",0)
    val dirty: Long get()=prefs.getLong("dirty",0)
    val synced: Long get()=prefs.getLong("synced",0)
    val lastSuccess: Long get()=prefs.getLong("lastSuccess",0)
    val status: String get()=prefs.getString("status","Not configured").orEmpty()
    val pendingId: String? get()=prefs.getString("pendingId",null)
    val pendingDirty: Long get()=prefs.getLong("pendingDirty",0)
    @Synchronized fun deviceId(): String {
        prefs.getString("deviceId",null)?.let { return it }
        val id=UUID.randomUUID().toString()
        check(prefs.edit().putString("deviceId",id).commit());return id
    }
    fun bind(uid: String,device: CloudDevice,revision: Long) {
        require(owner==null||owner==uid)
        check(prefs.edit().putString("owner",uid).putLong("epoch",device.epoch).putLong("revision",revision).commit())
    }
    fun markReady() { check(prefs.edit().putBoolean("ready",true).commit()) }
    fun setStatus(value: String) { prefs.edit().putString("status",value).apply() }
    private companion object { val dirtyLock=Any() }
    fun markDirty() { synchronized(dirtyLock) { check(prefs.edit().putLong("dirty",dirty+1).commit()) } }
    fun pending(id: String,version: Long) { check(prefs.edit().putString("pendingId",id).putLong("pendingDirty",version).commit()) }
    fun complete(revision: Long,version: Long,initial: Boolean=false) {
        val edit=prefs.edit().putLong("revision",revision).putLong("synced",version)
            .putLong("lastSuccess",System.currentTimeMillis()).remove("pendingId").remove("pendingDirty")
            .putString("status",if(dirty>version) "Changes awaiting backup" else "Up to date")
        if(initial)edit.putBoolean("ready",true)
        check(edit.commit())
    }
}

class PhoneActivationRequired : Exception("Confirm that this phone should replace the previous backup device.")

object CloudCoordinator {
    private val operation=Mutex()
    suspend fun bootstrap(app: PurchaseSalesApplication,allowTakeover: Boolean) = operation.withLock {
        require(BuildConfig.CLOUD_BACKUP_ENABLED) { "Cloud development feature disabled" }
        val auth=FirebaseAuth.getInstance()
        val user=auth.currentUser ?: error("Sign in first")
        val state=CloudState(app)
        require(state.owner==null||state.owner==user.uid) { "This phone contains another account's records. No records have been changed." }
        if(state.ready) return@withLock
        user.reload().await()
        require(user.isEmailVerified) { "Verify your email address before setting up cloud backup." }
        user.getIdToken(true).await()
        val api=CloudApi(user.uid)
        val account=api.account()
        val remoteRevision=account.getLong("revision")
        val deviceId=state.deviceId()
        val remoteActive=account.optString("activeDevice","").takeUnless { it=="null" }.orEmpty()
        val takeover=remoteActive.isNotBlank()&&remoteActive!=deviceId
        val journal=File(app.noBackupFilesDir,"cloud-restore-journal.json")
        val hasLocal=app.getDatabasePath("purchase-sales.db").exists()
        if(remoteRevision>0 && state.owner==user.uid && state.pendingId!=null && !journal.exists()){
            // A lost HTTP response after publishing the initial migration must not cause overwrite.
            val latest=api.latest()
            if(latest.optString("backupId")==state.pendingId && remoteActive==deviceId){
                state.complete(remoteRevision,state.pendingDirty,initial=true);return@withLock
            }
        }
        if(remoteRevision>0){
            require(!hasLocal||journal.exists()) { "Both this phone and your online account contain records. Neither copy has been overwritten. Keep both copies." }
        }
        if(takeover&&!allowTakeover)throw PhoneActivationRequired()
        if(remoteRevision>0){
            val stage=File(app.noBackupFilesDir,"cloud-restore-"+sha256(user.uid.toByteArray()).take(16)+"-"+remoteRevision)
            val ready=File(stage,"download-verified")
            if(!ready.exists()){
                withContext(Dispatchers.IO){stage.deleteRecursively();stage.mkdirs()}
                val latest=api.latest()
                require(latest.getLong("revision")==remoteRevision) { "Backup changed; retry recovery" }
                withContext(Dispatchers.IO){BackupFiles.download(api,latest.getJSONObject("manifest"),File(stage,"payload").apply{mkdirs()});ready.writeText("verified")}
            }
            // Claim only after the entire backup has downloaded and passed hashes.
            val device=api.claim(deviceId,remoteRevision,takeover)
            state.bind(user.uid,device,remoteRevision)
            CloudMutationGate.mutex.withLock {
                withContext(Dispatchers.IO){SnapshotRestore.install(app,stage,user.uid,remoteRevision)}
                state.complete(remoteRevision,state.dirty,initial=true)
                withContext(Dispatchers.IO){journal.delete();stage.deleteRecursively()}
            }
        } else {
            val device=api.claim(deviceId,0,takeover)
            state.bind(user.uid,device,0)
            state.markDirty()
            syncLocked(app,state,api,device,initial=true)
        }
    }

    suspend fun sync(app: PurchaseSalesApplication,force: Boolean=false) = operation.withLock {
        val state=CloudState(app)
        if(!BuildConfig.CLOUD_BACKUP_ENABLED||!state.ready)return@withLock
        val user=FirebaseAuth.getInstance().currentUser ?: error("Sign in to resume backups")
        require(state.owner==user.uid)
        if(!force&&state.dirty<=state.synced)return@withLock
        syncLocked(app,state,CloudApi(user.uid),CloudDevice(state.deviceId(),state.epoch))
    }

    private suspend fun syncLocked(app: PurchaseSalesApplication,state: CloudState,api: CloudApi,device: CloudDevice,initial: Boolean=false) {
        state.setStatus("Backing up")
        val root=File(app.noBackupFilesDir,"cloud-capture-"+UUID.randomUUID()).apply{mkdirs()}
        try {
            val account=api.account()
            require(account.optString("activeDevice")==device.id&&account.getLong("deviceEpoch")==device.epoch) { "Another phone is now active. Local records are preserved; backup is blocked." }
            var revision=account.getLong("revision")
            if(revision!=state.revision){
                val latest=api.latest()
                require(state.pendingId!=null&&latest.optString("backupId")==state.pendingId) { "Cloud backup revision changed. Local records are preserved." }
                state.complete(revision,state.pendingDirty)
            }
            val version=CloudMutationGate.mutex.withLock {
                val capturedVersion=state.dirty
                SnapshotCapture.capture(app.workspaces,root)
                capturedVersion
            }
            val manifest=withContext(Dispatchers.IO){BackupFiles.manifest(root)}
            if(revision>0){
                val latest=api.latest()
                require(latest.getLong("revision")==revision)
                if(latest.getJSONObject("manifest").toString()==manifest.json.toString()){
                    state.complete(revision,version,initial);return
                }
            }
            withContext(Dispatchers.IO){BackupFiles.upload(api,manifest,device)}
            val backupId=UUID.randomUUID().toString()
            state.pending(backupId,version)
            revision=api.publish(backupId,revision,manifest.json,device)
            val verified=api.latest()
            require(verified.getLong("revision")==revision&&verified.optString("backupId")==backupId) { "Backup publication could not be verified" }
            state.complete(revision,version,initial)
        } catch(e:Exception){
            state.setStatus(e.message?.take(200) ?: "Backup failed; local data retained")
            throw e
        } finally { withContext(Dispatchers.IO){root.deleteRecursively()} }
    }
}
