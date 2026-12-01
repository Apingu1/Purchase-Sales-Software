package com.apingu.purchasesales.cloud

import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

const val CHUNK_BYTES = 8 * 1024 * 1024
const val API_BASE = "https://purchase-sales-api.mumar1.workers.dev"
fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
class CloudFailure(val status: Int, message: String) : Exception(message)
data class CloudDevice(val id: String, val epoch: Long)

/** The only cloud credential sent by Android is a Firebase user ID token.
 * Cloudflare management credentials never leave the server.
 */
class CloudApi(private val uid: String, private val auth: FirebaseAuth = FirebaseAuth.getInstance()) {
    private suspend fun request(method: String, path: String, data: ByteArray? = null,
        device: CloudDevice? = null, maxResponse: Int = 512 * 1024, binary: Boolean = false): ByteArray {
        require(path.startsWith("/v1/") && !path.contains(".."))
        val user = auth.currentUser ?: error("Sign in to back up your business records")
        require(user.uid == uid) { "The signed-in account changed" }
        for (attempt in 0..1) {
            val token = user.getIdToken(attempt > 0).await().token ?: error("Unable to authenticate")
            require(auth.currentUser?.uid == uid) { "The signed-in account changed" }
            val result = withContext(Dispatchers.IO) {
                val connection = URL(API_BASE + path).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = method
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 20000
                    connection.readTimeout = 60000
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Accept", if (binary) "application/octet-stream" else "application/json")
                    device?.let {
                        connection.setRequestProperty("X-Device-ID", it.id)
                        connection.setRequestProperty("X-Device-Epoch", it.epoch.toString())
                    }
                    if (data != null) {
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", if (binary) "application/octet-stream" else "application/json")
                        connection.setFixedLengthStreamingMode(data.size)
                        connection.outputStream.use { it.write(data) }
                    }
                    val status = connection.responseCode
                    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                    val bytes = stream?.use { input ->
                        val output = ByteArrayOutputStream()
                        val buf = ByteArray(16384)
                        while (true) {
                            val count = input.read(buf)
                            if (count < 0) break
                            require(output.size().toLong() + count <= maxResponse) { "Cloud response exceeds limit" }
                            output.write(buf, 0, count)
                        }
                        output.toByteArray()
                    } ?: ByteArray(0)
                    status to bytes
                } finally { connection.disconnect() }
            }
            if (result.first in 200..299) return result.second
            if (result.first == 401 && attempt == 0) continue
            val message = runCatching { JSONObject(result.second.toString(Charsets.UTF_8)).optString("error") }
                .getOrNull()?.takeIf { it.isNotBlank() } ?: "Cloud request failed"
            throw CloudFailure(result.first, message)
        }
        error("Authentication failed")
    }
    private suspend fun json(method: String, path: String, data: JSONObject? = null,
        device: CloudDevice? = null): JSONObject =
        JSONObject(request(method,path,data?.toString()?.toByteArray(Charsets.UTF_8),device).toString(Charsets.UTF_8))
    suspend fun account(): JSONObject = json("GET","/v1/account")
    suspend fun latest(): JSONObject = json("GET","/v1/backups/latest")
    suspend fun history(): JSONObject = json("GET","/v1/backups")
    suspend fun claim(deviceId: String, revision: Long, takeover: Boolean): CloudDevice {
        val r = json("POST","/v1/device/claim",JSONObject().put("deviceId",deviceId)
            .put("expectedRevision",revision).put("takeover",takeover))
        return CloudDevice(deviceId,r.getLong("deviceEpoch"))
    }
    suspend fun missing(hashes: Collection<String>, device: CloudDevice): Set<String> {
        val result = mutableSetOf<String>()
        hashes.chunked(90).forEach { group ->
            val r = json("POST","/v1/objects/missing",JSONObject().put("hashes",JSONArray(group)),device)
                .getJSONArray("missing")
            for (i in 0 until r.length()) result.add(r.getString(i))
        }
        require(result.all { it in hashes })
        return result
    }
    suspend fun put(hash: String, data: ByteArray, device: CloudDevice) {
        require(data.size in 1..CHUNK_BYTES && sha256(data) == hash)
        val r = JSONObject(request("PUT","/v1/objects/$hash",data,device,binary=true).toString(Charsets.UTF_8))
        require(r.getString("sha256") == hash && r.getInt("bytes") == data.size)
    }
    suspend fun get(hash: String, bytes: Int): ByteArray {
        require(hash.matches(Regex("[0-9a-f]{64}")) && bytes in 1..CHUNK_BYTES)
        val data = request("GET","/v1/objects/$hash",maxResponse=CHUNK_BYTES,binary=true)
        require(data.size == bytes && sha256(data) == hash) { "Downloaded backup chunk failed integrity check" }
        return data
    }
    suspend fun publish(id: String, expectedRevision: Long, manifest: JSONObject, device: CloudDevice): Long =
        json("POST","/v1/backups",JSONObject().put("backupId",id)
            .put("expectedRevision",expectedRevision).put("manifest",manifest),device).getLong("revision")
}
