package com.apingu.purchasesales.cloud

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import com.apingu.purchasesales.data.BusinessWorkspace
import com.apingu.purchasesales.data.BusinessWorkspaces
import com.apingu.purchasesales.data.LEGACY_BUSINESS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/** Copy records from a Room transaction into a new SQLite database.
 * Never copy the live database or WAL while writes might be in progress.
 */
object SnapshotCapture {
    private val documentColumns = setOf("invoicePath","filePath","attachmentPath","pdfPath")
    private val secretColumns = setOf("dropboxAccessToken","dropboxAppKey","dropboxRefreshToken")
    val prefsNames = listOf("imei_sale_assignments","purchase_sales_business_settings")
    private fun quote(s: String): String { require(s.matches(Regex("[A-Za-z0-9_]+"))); return "\"$s\"" }
    private fun fileHash(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { i ->
            val buf = ByteArray(65536)
            while (true) { val n=i.read(buf); if(n<0)break;md.update(buf,0,n) }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun stageDocument(workspace: BusinessWorkspace,root: File,path: String): String {
        val source = File(path).canonicalFile
        val base = workspace.context.filesDir.canonicalFile
        require(source.isFile && source.path.startsWith(base.path + File.separator)) { "A referenced invoice or receipt is missing or outside this business" }
        if (workspace.id == LEGACY_BUSINESS) require(!source.path.startsWith(File(base,"businesses").canonicalPath + File.separator))
        val hash = fileHash(source)
        val ext = source.extension.lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
        val relative = "businesses/${workspace.id}/documents/$hash.$ext"
        val target = checkedBackupFile(root,relative)
        if (!target.exists()) { target.parentFile?.mkdirs();source.copyTo(target) }
        require(fileHash(target) == hash) { "A document changed during backup" }
        return "cloud://$relative"
    }
    suspend fun capture(workspaces: BusinessWorkspaces,root: File) = withContext(Dispatchers.IO) {
        require(root.exists() && root.listFiles().orEmpty().isEmpty())
        val ids=workspaces.catalogIds()
        val catalog=JSONObject().put("format",1).put("ids",JSONArray(ids))
            .put("archived",JSONArray(workspaces.archivedIds().toList())).put("active",workspaces.active.value)
        checkedBackupFile(root,"account/catalog.json").apply { parentFile?.mkdirs();writeText(catalog.toString()) }
        for(id in ids) {
            val workspace=workspaces.workspace(id)
            workspace.repository.ensureBusinessDefaults()
            val folder=checkedBackupFile(root,"businesses/$id").apply { mkdirs() }
            val temporary=File(folder,"database.sqlite")
            val docCache=mutableMapOf<String,String>()
            workspace.database.withTransaction {
                val source=workspace.database.openHelper.writableDatabase
                val schema=mutableListOf<Triple<String,String,String>>()
                source.query("SELECT type,name,sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' AND name <> 'android_metadata' ORDER BY CASE type WHEN 'table' THEN 0 ELSE 1 END").use { c ->
                    while(c.moveToNext()) schema.add(Triple(c.getString(0),c.getString(1),c.getString(2)))
                }
                SQLiteDatabase.openOrCreateDatabase(temporary,null).use { dest ->
                    dest.setForeignKeyConstraintsEnabled(false)
                    dest.beginTransaction()
                    try {
                        schema.filter { it.first=="table" }.forEach { dest.execSQL(it.third) }
                        for ((_,table,_) in schema.filter { it.first=="table" }) {
                            source.query("SELECT * FROM "+quote(table)).use { cursor ->
                                val names=cursor.columnNames
                                val statement=dest.compileStatement("INSERT INTO "+quote(table)+" ("+names.joinToString(","){quote(it)}+") VALUES ("+names.joinToString(","){"?"}+")")
                                statement.use { insert ->
                                    while(cursor.moveToNext()) {
                                        insert.clearBindings()
                                        for(i in names.indices) {
                                            val column=names[i]
                                            val index=i+1
                                            when {
                                                table=="business" && column in secretColumns -> insert.bindString(index,"")
                                                table=="business" && column=="dropboxAutoSync" -> insert.bindLong(index,0)
                                                table=="email_accounts" && column=="connectionState" -> insert.bindString(index,"DISCONNECTED")
                                                table=="email_accounts" && column=="isEnabled" -> insert.bindLong(index,0)
                                                cursor.isNull(i) -> insert.bindNull(index)
                                                column in documentColumns && cursor.getType(i)==Cursor.FIELD_TYPE_STRING && cursor.getString(i).isNotBlank() ->
                                                    insert.bindString(index,docCache.getOrPut(cursor.getString(i)) { stageDocument(workspace,root,cursor.getString(i)) })
                                                else -> when(cursor.getType(i)) {
                                                    Cursor.FIELD_TYPE_INTEGER -> insert.bindLong(index,cursor.getLong(i))
                                                    Cursor.FIELD_TYPE_FLOAT -> insert.bindDouble(index,cursor.getDouble(i))
                                                    Cursor.FIELD_TYPE_BLOB -> insert.bindBlob(index,cursor.getBlob(i))
                                                    Cursor.FIELD_TYPE_STRING -> insert.bindString(index,cursor.getString(i))
                                                    else -> insert.bindNull(index)
                                                }
                                            }
                                        }
                                        insert.executeInsert()
                                    }
                                }
                            }
                        }
                        source.query("SELECT name FROM sqlite_master WHERE name='sqlite_sequence'").use { exists ->
                            if(exists.moveToFirst()) {
                                dest.execSQL("DELETE FROM sqlite_sequence")
                                source.query("SELECT name,seq FROM sqlite_sequence").use { c ->
                                    while(c.moveToNext()) dest.execSQL("INSERT INTO sqlite_sequence(name,seq) VALUES (?,?)", arrayOf(c.getString(0),c.getLong(1)))
                                }
                            }
                        }
                        schema.filter { it.first!="table" }.forEach { dest.execSQL(it.third) }
                        dest.version=source.version
                        dest.setTransactionSuccessful()
                    } finally { dest.endTransaction() }
                    dest.rawQuery("PRAGMA integrity_check",null).use { c -> check(c.moveToFirst() && c.getString(0)=="ok") }
                    dest.rawQuery("PRAGMA foreign_key_check",null).use { c -> check(!c.moveToFirst()) }
                }
            }
            GZIPOutputStream(File(folder,"database.sqlite.gz").outputStream()).use { output -> temporary.inputStream().use { it.copyTo(output) } }
            check(temporary.delete())
            val prefs=JSONObject()
            prefsNames.forEach { name ->
                val entries=JSONObject()
                workspace.context.getSharedPreferences(name,Context.MODE_PRIVATE).all.forEach { (key,value) ->
                    when(value) {
                        is String -> entries.put(key,JSONObject().put("type","string").put("value",value))
                        is Boolean -> entries.put(key,JSONObject().put("type","boolean").put("value",value))
                        is Set<*> -> entries.put(key,JSONObject().put("type","strings").put("value",JSONArray(value.filterIsInstance<String>().sorted())))
                    }
                }
                prefs.put(name,entries)
            }
            File(folder,"preferences.json").writeText(prefs.toString())
        }
    }
}
