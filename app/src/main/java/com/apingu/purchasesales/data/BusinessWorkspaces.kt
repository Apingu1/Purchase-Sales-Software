package com.apingu.purchasesales.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.apingu.purchasesales.sync.DropboxSyncWorker
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

const val LEGACY_BUSINESS = "legacy"
fun validBusinessId(id: String): Boolean = id == LEGACY_BUSINESS ||
    id.matches(Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
fun databaseNameFor(id: String): String {
    require(validBusinessId(id))
    return if (id == LEGACY_BUSINESS) "purchase-sales.db" else "purchase-sales-$id.db"
}

/** Pinned context: background operations never follow the currently selected business. */
class BusinessStorageContext(base: Context, val businessId: String) : ContextWrapper(base.applicationContext) {
    init { require(validBusinessId(businessId)) }
    private val scopedPrefs = setOf("imei_sale_assignments", "purchase_sales_business_settings", "dropbox_deletion_queue")
    override fun getFilesDir(): File = if (businessId == LEGACY_BUSINESS) baseContext.filesDir
        else File(baseContext.filesDir, "businesses/$businessId").apply { mkdirs() }
    override fun getCacheDir(): File = if (businessId == LEGACY_BUSINESS) baseContext.cacheDir
        else File(baseContext.cacheDir, "businesses/$businessId").apply { mkdirs() }
    override fun getDatabasePath(name: String): File =
        baseContext.getDatabasePath(if (name == "purchase-sales.db") databaseNameFor(businessId) else name)
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        baseContext.getSharedPreferences(if (businessId != LEGACY_BUSINESS && name in scopedPrefs)
            name + "_" + businessId else name, mode)
}

data class BusinessWorkspace(val id: String, val context: BusinessStorageContext,
    val database: AppDatabase, val sharedDatabase: AppDatabase, val repository: AppRepository)

/** The legacy database is preserved unchanged and remains the shared customer/mail library.
 * Every additional business has its own Room database, files and business-scoped preferences.
 */
class BusinessWorkspaces(private val context: Context) {
    private val prefs = context.getSharedPreferences("business_workspace_catalog", Context.MODE_PRIVATE)
    private val cache = mutableMapOf<String, BusinessWorkspace>()
    private val mutex = Mutex()
    private fun ids(): Set<String> = setOf(LEGACY_BUSINESS) +
        prefs.getStringSet("ids", emptySet()).orEmpty().filter(::validBusinessId)
    private fun archived(): Set<String> = prefs.getStringSet("archived", emptySet()).orEmpty()
    private val _active = MutableStateFlow(prefs.getString("active", LEGACY_BUSINESS)
        ?.takeIf { it in ids() && it !in archived() } ?: ids().firstOrNull { it !in archived() } ?: LEGACY_BUSINESS)
    val active = _active.asStateFlow()
    private val _available = MutableStateFlow(ids().filter { it !in archived() }.sortedBy { it != LEGACY_BUSINESS })
    val available = _available.asStateFlow()

    val sharedDatabase: AppDatabase by lazy { AppDatabase.create(context, databaseNameFor(LEGACY_BUSINESS)) }

    @Synchronized
    fun workspace(id: String): BusinessWorkspace {
        require(validBusinessId(id) && id in ids()) { "Unknown business" }
        return cache.getOrPut(id) {
            val scoped = BusinessStorageContext(context, id)
            val db = if (id == LEGACY_BUSINESS) sharedDatabase else AppDatabase.create(context, databaseNameFor(id))
            BusinessWorkspace(id, scoped, db, sharedDatabase, AppRepository(scoped, db, sharedDatabase))
        }
    }

    fun catalogIds(): List<String> = ids().sortedBy { it != LEGACY_BUSINESS }
    fun archivedIds(): Set<String> = archived().intersect(ids())

    suspend fun names(): Map<String, String> = withContext(Dispatchers.IO) {
        available.value.associateWith { id ->
            workspace(id).database.dao().getBusiness()?.businessName.orEmpty().ifBlank { if (id == LEGACY_BUSINESS) "Existing business" else "Unnamed business" }
        }
    }

    suspend fun add(name: String): String = mutex.withLock {
        require(name.trim().isNotBlank() && name.trim().length <= 120) { "Enter a business name" }
        val id = UUID.randomUUID().toString()
        withContext(Dispatchers.IO) {
            val scoped = BusinessStorageContext(context, id)
            val db = AppDatabase.create(context, databaseNameFor(id))
            val repo = AppRepository(scoped, db, sharedDatabase)
            try {
                repo.ensureBusinessDefaults()
                val current = requireNotNull(db.dao().getBusiness())
                db.dao().saveBusiness(current.copy(businessName = name.trim()))
                check(prefs.edit().putStringSet("ids", ids() + id).putString("active", id).commit())
                synchronized(this@BusinessWorkspaces) {
                    cache[id] = BusinessWorkspace(id, scoped, db, sharedDatabase, repo)
                }
            } catch (e: Exception) {
                db.close()
                // Do not delete the database automatically if the catalog write was interrupted.
                throw e
            }
        }
        _available.value = ids().filter { it !in archived() }.sortedBy { it != LEGACY_BUSINESS }
        _active.value = id
        id
    }

    suspend fun select(id: String) = mutex.withLock {
        require(id in available.value) { "Business is unavailable" }
        withContext(Dispatchers.IO) { check(prefs.edit().putString("active", id).commit()) }
        _active.value = id
    }

    suspend fun unarchive(id: String) = mutex.withLock {
        require(id in archived() && id in ids()) { "Archived business not found" }
        withContext(Dispatchers.IO) { check(prefs.edit().putStringSet("archived",archived()-id).commit()) }
        _available.value=ids().filter { it !in archived() }.sortedBy { it != LEGACY_BUSINESS }
    }

    suspend fun archive(id: String) = mutex.withLock {
        require(id in available.value && available.value.size > 1) { "Keep at least one business active" }
        val remaining = available.value.filter { it != id }
        val next = if (_active.value == id) remaining.first() else _active.value
        withContext(Dispatchers.IO) {
            check(prefs.edit().putStringSet("archived", archived() + id).putString("active", next).commit())
        }
        _available.value = remaining
        _active.value = next
    }
}
