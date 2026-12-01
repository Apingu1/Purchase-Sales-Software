package com.apingu.purchasesales.cloud

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.apingu.purchasesales.data.BusinessStorageContext
import com.apingu.purchasesales.data.LEGACY_BUSINESS
import com.apingu.purchasesales.data.databaseNameFor
import com.apingu.purchasesales.data.validBusinessId
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import org.json.JSONArray
import org.json.JSONObject

/** Clean-device recovery only. Never replaces an existing database.
 * The journal allows an interrupted clean install to resume idempotently.
 */
object SnapshotRestore {
    private val documentColumns = setOf("invoicePath","filePath","attachmentPath","pdfPath")
    private val identifier = Regex("[A-Za-z0-9_]+")
    private fun quote(s: String): String { require(identifier.matches(s)); return "\"$s\"" }
    private fun strings(array: JSONArray): List<String> = (0 until array.length()).map { array.getString(it) }
    private fun hash(file: File): String {
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf=ByteArray(65536)
            while(true){val n=input.read(buf);if(n<0)break;md.update(buf,0,n)}
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun copyNoReplace(source: File,target: File) {
        require(source.isFile)
        target.parentFile?.mkdirs()
        if(target.exists()) {
            require(target.isFile && hash(target)==hash(source)) { "Existing data differs; restore stopped without overwriting" }
            return
        }
        val temp=File(target.parentFile,target.name+".cloud-install")
        // A temp file is never the live database.
        source.copyTo(temp,overwrite=true)
        require(hash(temp)==hash(source))
        require(!target.exists() && temp.renameTo(target)) { "Unable to install restored file safely" }
    }

    fun install(context: Context, stage: File, uid: String, revision: Long) {
        val payload=File(stage,"payload")
        val prepared=File(stage,"prepared").apply { mkdirs() }
        val catalog=JSONObject(checkedBackupFile(payload,"account/catalog.json").readText())
        require(catalog.getInt("format")==1)
        val ids=strings(catalog.getJSONArray("ids"))
        val archived=strings(catalog.getJSONArray("archived")).toSet()
        val active=catalog.getString("active")
        require(ids.size in 1..100 && ids.distinct().size==ids.size && ids.all(::validBusinessId) &&
            LEGACY_BUSINESS in ids && archived.all { it in ids } && active in ids && active !in archived)
        val journal=File(context.noBackupFilesDir,"cloud-restore-journal.json")
        if(journal.exists()){
            val j=JSONObject(journal.readText())
            require(j.getString("uid")==uid && j.getLong("revision")==revision) { "A different restore is unfinished" }
        } else {
            require(ids.none { context.getDatabasePath(databaseNameFor(it)).exists() }) { "Local records already exist; automatic restore is blocked" }
        }
        // Prepare and check each database before touching any live records.
        val marker=File(prepared,"ready")
        if(!marker.exists()) {
            prepared.listFiles().orEmpty().forEach { it.deleteRecursively() }
            for(id in ids) {
                val scope=BusinessStorageContext(context,id)
                val dbFile=File(prepared,databaseNameFor(id))
                GZIPInputStream(checkedBackupFile(payload,"businesses/$id/database.sqlite.gz").inputStream()).use { input ->
                    dbFile.outputStream().use { output ->
                        val buf=ByteArray(65536);var bytes=0L
                        while(true){val n=input.read(buf);if(n<0)break;bytes+=n;require(bytes<=2000000000L);output.write(buf,0,n)}
                    }
                }
                SQLiteDatabase.openDatabase(dbFile.path,null,SQLiteDatabase.OPEN_READWRITE).use { db ->
                    require(db.version==10) { "Unsupported backup database version" }
                    val tableNames=mutableListOf<String>()
                    db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'",null).use { c ->
                        while(c.moveToNext()) tableNames.add(c.getString(0))
                    }
                    require(listOf("business","customers","purchases","sales","expenses","room_master_table").all { it in tableNames })
                    db.beginTransaction()
                    try {
                        for(table in tableNames) {
                            val columns=mutableListOf<String>()
                            db.rawQuery("PRAGMA table_info("+quote(table)+")",null).use { c -> while(c.moveToNext()) columns.add(c.getString(1)) }
                            for(column in columns.filter { it in documentColumns }) {
                                val paths=mutableListOf<String>()
                                db.rawQuery("SELECT DISTINCT "+quote(column)+" FROM "+quote(table)+" WHERE "+quote(column)+" IS NOT NULL AND "+quote(column)+" <> ''",null)
                                    .use { c -> while(c.moveToNext())paths.add(c.getString(0)) }
                                for(path in paths) {
                                    require(path.startsWith("cloud://businesses/$id/documents/")) { "Unexpected document location in backup" }
                                    val relative=path.removePrefix("cloud://")
                                    val source=checkedBackupFile(payload,relative)
                                    require(source.isFile && source.name.matches(Regex("[0-9a-f]{64}\\.[a-z0-9]{1,10}")))
                                    require(hash(source)==source.name.substringBefore("."))
                                    val final=File(scope.filesDir,"cloud-restored/"+source.name).canonicalFile
                                    require(final.path.startsWith(scope.filesDir.canonicalPath+File.separator))
                                    db.execSQL("UPDATE "+quote(table)+" SET "+quote(column)+"=? WHERE "+quote(column)+"=?",arrayOf(final.path,path))
                                }
                            }
                        }
                        db.execSQL("UPDATE business SET dropboxAccessToken='',dropboxAppKey='',dropboxRefreshToken='',dropboxAutoSync=0")
                        db.execSQL("UPDATE email_accounts SET connectionState='DISCONNECTED',isEnabled=0")
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    db.rawQuery("PRAGMA integrity_check",null).use { c -> require(c.moveToFirst()&&c.getString(0)=="ok") }
                    db.rawQuery("PRAGMA foreign_key_check",null).use { c -> require(!c.moveToFirst()) }
                }
                require(checkedBackupFile(payload,"businesses/$id/preferences.json").isFile)
            }
            marker.writeText("verified")
        }
        if(!journal.exists()){
            val tmp=File(journal.parentFile,journal.name+".tmp")
            tmp.writeText(JSONObject().put("uid",uid).put("revision",revision).toString())
            check(tmp.renameTo(journal))
        }
        for(id in ids) {
            val scope=BusinessStorageContext(context,id)
            val docs=checkedBackupFile(payload,"businesses/$id/documents")
            docs.listFiles().orEmpty().forEach { source ->
                require(source.isFile && source.name.matches(Regex("[0-9a-f]{64}\\.[a-z0-9]{1,10}")) && hash(source)==source.name.substringBefore("."))
                copyNoReplace(source,File(scope.filesDir,"cloud-restored/"+source.name))
            }
            val prefs=JSONObject(checkedBackupFile(payload,"businesses/$id/preferences.json").readText())
            for(name in SnapshotCapture.prefsNames) {
                val entries=prefs.getJSONObject(name)
                val editor=scope.getSharedPreferences(name,Context.MODE_PRIVATE).edit().clear()
                entries.keys().forEach { key ->
                    val item=entries.getJSONObject(key)
                    when(item.getString("type")){
                        "string"->editor.putString(key,item.getString("value"))
                        "boolean"->editor.putBoolean(key,item.getBoolean("value"))
                        "strings"->editor.putStringSet(key,strings(item.getJSONArray("value")).toSet())
                        else->error("Invalid preferences in backup")
                    }
                }
                check(editor.commit())
            }
            copyNoReplace(File(prepared,databaseNameFor(id)),context.getDatabasePath(databaseNameFor(id)))
        }
        check(context.getSharedPreferences("business_workspace_catalog",Context.MODE_PRIVATE).edit()
            .putStringSet("ids",ids.toSet()).putStringSet("archived",archived).putString("active",active).commit())
        // Caller records authenticated owner/revision before removing this journal.
    }
}
