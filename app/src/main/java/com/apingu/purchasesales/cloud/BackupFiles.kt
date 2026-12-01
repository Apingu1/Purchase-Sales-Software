package com.apingu.purchasesales.cloud

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

private val hashPattern = Regex("[0-9a-f]{64}")
fun safeBackupPath(path: String): Boolean = path.length in 1..240 &&
    path.split("/").all { it != "." && it != ".." && it.matches(Regex("[A-Za-z0-9_.-]+")) }
fun checkedBackupFile(root: File, path: String): File {
    require(safeBackupPath(path)) { "Invalid backup path" }
    val file = File(root,path).canonicalFile
    require(file.path.startsWith(root.canonicalPath + File.separator))
    return file
}
private fun digestHex(md: MessageDigest): String = md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
data class ChunkLocation(val file: File,val offset: Long,val bytes: Int)
data class BackupManifest(val json: JSONObject,val chunks: Map<String,ChunkLocation>)

object BackupFiles {
    fun manifest(root: File): BackupManifest {
        val files = JSONArray()
        val chunks = linkedMapOf<String,ChunkLocation>()
        var count = 0
        var total = 0L
        root.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }.forEach { file ->
            val relative = file.relativeTo(root).invariantSeparatorsPath
            require(safeBackupPath(relative) && checkedBackupFile(root,relative) == file.canonicalFile)
            val digest = MessageDigest.getInstance("SHA-256")
            val parts = JSONArray()
            var offset = 0L
            file.inputStream().use { input ->
                val buffer = ByteArray(CHUNK_BYTES)
                while (true) {
                    var n = 0
                    while (n < buffer.size) {
                        val got = input.read(buffer,n,buffer.size-n)
                        if (got < 0) break
                        n += got
                    }
                    if (n == 0) break
                    val hash = sha256(if (n == buffer.size) buffer else buffer.copyOf(n))
                    digest.update(buffer,0,n)
                    chunks.putIfAbsent(hash,ChunkLocation(file,offset,n))
                    parts.put(JSONObject().put("sha256",hash).put("bytes",n))
                    offset += n
                    count++
                }
            }
            require(offset == file.length())
            total += offset
            require(count <= 3000 && total <= 2000000000L && files.length() < 2000) { "Backup exceeds current storage limits" }
            files.put(JSONObject().put("path",relative).put("bytes",offset)
                .put("sha256",digestHex(digest)).put("chunks",parts))
        }
        require(File(root,"account/catalog.json").isFile)
        val manifest = JSONObject().put("format",1).put("files",files)
        require(manifest.toString().toByteArray(Charsets.UTF_8).size <= 500 * 1024)
        return BackupManifest(manifest,chunks)
    }

    suspend fun upload(api: CloudApi, manifest: BackupManifest, device: CloudDevice) {
        val missing = api.missing(manifest.chunks.keys,device)
        for (hash in missing) {
            val location = requireNotNull(manifest.chunks[hash])
            val data = ByteArray(location.bytes)
            RandomAccessFile(location.file,"r").use { f -> f.seek(location.offset); f.readFully(data) }
            api.put(hash,data,device)
        }
    }

    suspend fun download(api: CloudApi, manifest: JSONObject, root: File) {
        require(manifest.getInt("format") == 1)
        val files = manifest.getJSONArray("files")
        require(files.length() in 1..2000)
        val paths = mutableSetOf<String>()
        var total = 0L
        var count = 0
        for (i in 0 until files.length()) {
            val entry = files.getJSONObject(i)
            val path = entry.getString("path")
            require(paths.add(path)) { "Duplicate backup path" }
            val file = checkedBackupFile(root,path)
            val length = entry.getLong("bytes")
            require(length in 0..2000000000L)
            total += length
            require(total <= 2000000000L)
            val expected = entry.getString("sha256")
            require(hashPattern.matches(expected))
            val chunks = entry.getJSONArray("chunks")
            val digest = MessageDigest.getInstance("SHA-256")
            file.parentFile?.mkdirs()
            var bytes = 0L
            file.outputStream().use { output ->
                for (n in 0 until chunks.length()) {
                    require(++count <= 3000)
                    val chunk = chunks.getJSONObject(n)
                    val content = api.get(chunk.getString("sha256"),chunk.getInt("bytes"))
                    bytes += content.size
                    require(bytes <= length)
                    digest.update(content)
                    output.write(content)
                }
            }
            require(bytes == length && digestHex(digest) == expected) { "Backup file failed verification" }
        }
        require("account/catalog.json" in paths)
    }
}
