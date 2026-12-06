package alter.sync

import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

class DriveSyncTransport(private val token: () -> String, private val checkAccount: () -> Unit = {},
    private val openConnection: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }) {
    data class Remote(val id: String, val name: String)
    private fun request(url: String, method: String = "GET"): HttpURLConnection {
        checkAccount()
        return openConnection(url).apply {
            instanceFollowRedirects = false; connectTimeout = 30000; readTimeout = 120000
            requestMethod = method; setRequestProperty("Authorization", "Bearer ${token()}")
        }
    }
    private fun checked(connection: HttpURLConnection) {
        checkAccount()
        check(connection.responseCode in 200..299) {
            when (connection.responseCode) { 401 -> "Reconnect Google Drive to renew permission."; 403 -> "Google Drive permission or storage quota is unavailable."; else -> "Google Drive sync failed (HTTP ${connection.responseCode})." }
        }
    }
    private fun text(connection: HttpURLConnection): String = try {
        checked(connection)
        connection.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(16384)
            while (true) { val n = input.read(buffer); if (n < 0) break; require(out.size() + n <= 32 * 1024 * 1024) { "Sync metadata exceeds 32 MB." }; out.write(buffer, 0, n) }
            out.toString("UTF-8")
        }
    } finally { connection.disconnect() }
    fun list(): List<Remote> {
        val out = mutableListOf<Remote>(); var page = ""; val seen = mutableSetOf<String>()
        do {
            val query = URLEncoder.encode("trashed = false and name contains 'AlterSync-'", "UTF-8")
            val url = "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=$query&fields=nextPageToken,files(id,name)&pageSize=1000" +
                if (page.isBlank()) "" else "&pageToken=" + URLEncoder.encode(page, "UTF-8")
            val root = JSONObject(text(request(url))); val files = root.getJSONArray("files")
            for (i in 0 until files.length()) { val f = files.getJSONObject(i); val id = f.getString("id")
                require(id.matches(Regex("[A-Za-z0-9_-]+"))); out.add(Remote(id, f.getString("name"))) }
            require(out.size <= 100000) { "Too many sync files." }
            page = root.optString("nextPageToken")
            require(page.isBlank() || seen.add(page)) { "Drive returned a repeated page." }
        } while (page.isNotBlank())
        return out
    }
    fun read(remote: Remote): JSONObject = JSONObject(text(request("https://www.googleapis.com/drive/v3/files/${remote.id}?alt=media")))
    fun download(remote: Remote, target: File, sha: String) {
        val connection = request("https://www.googleapis.com/drive/v3/files/${remote.id}?alt=media")
        val temp = File(target.parentFile, target.name + ".part")
        try {
            checked(connection); requireNotNull(target.parentFile).mkdirs()
            connection.inputStream.use { input -> temp.outputStream().use { output ->
                val buffer = ByteArray(65536); var size = 0L
                while (true) { checkAccount(); val n = input.read(buffer); if (n < 0) break; size += n
                    require(size <= 4L * 1024 * 1024 * 1024) { "A sync attachment exceeds 4 GB." }; output.write(buffer, 0, n) }
            } }
            require(SyncJson.hash(temp) == sha) { "Sync attachment verification failed." }
            check(temp.renameTo(target)) { "Cannot save sync attachment." }
        } finally { connection.disconnect(); temp.delete() }
    }
    fun upload(name: String, file: File, existing: Remote? = null): Remote {
        require(name.matches(Regex("AlterSync-(device-[A-Za-z0-9_-]+[.]json|blob-[a-f0-9]{64})")))
        val boundary = "alter" + UUID.randomUUID().toString().replace("-", "")
        val metadata = JSONObject().put("name", name)
        if (existing == null) metadata.put("parents", JSONArray(listOf("appDataFolder")))
        val prefix = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$metadata\r\n" +
            "--$boundary\r\nContent-Type: application/octet-stream\r\n\r\n").toByteArray()
        val suffix = "\r\n--$boundary--\r\n".toByteArray()
        // HttpURLConnection on older Android does not support PATCH. Resumable uploads allow PUT to the session URL.
        if (existing != null) return update(existing, file)
        val connection = request("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id", "POST")
        connection.doOutput = true; connection.setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        connection.setFixedLengthStreamingMode(prefix.size.toLong() + file.length() + suffix.size)
        try { connection.outputStream.use { output -> output.write(prefix); file.inputStream().use { input ->
            val buffer = ByteArray(65536); while (true) { checkAccount(); val n = input.read(buffer); if (n < 0) break; output.write(buffer,0,n) }
        }; output.write(suffix) }; return Remote(JSONObject(text(connection)).getString("id"), name) }
        finally { connection.disconnect() }
    }
    private fun update(existing: Remote, file: File): Remote {
        // Drive supports PATCH through POST's documented method override for restricted clients.
        val connection = request("https://www.googleapis.com/upload/drive/v3/files/${existing.id}?uploadType=media&fields=id", "POST")
        connection.setRequestProperty("X-HTTP-Method-Override", "PATCH")
        connection.setRequestProperty("Content-Type", "application/json"); connection.doOutput = true
        connection.setFixedLengthStreamingMode(file.length())
        try { connection.outputStream.use { output -> file.inputStream().use { input ->
            val buffer = ByteArray(65536); while (true) { checkAccount(); val n = input.read(buffer); if (n < 0) break; output.write(buffer,0,n) }
        } }; text(connection); return existing } finally { connection.disconnect() }
    }
}

/** Immutable, content-addressed media. Nothing is garbage-collected while another device may be offline. */
class SyncBlobs(val directory: File) {
    private val reference = Regex("alterblob:([a-f0-9]{64})(?:[.][a-z0-9]{1,10})?")
    fun add(file: File): String {
        require(file.isFile && file.length() <= 4L * 1024 * 1024 * 1024)
        val sha = SyncJson.hash(file); directory.mkdirs(); val target = File(directory, sha)
        if (!target.isFile) { val temp = File(directory, "$sha.part"); file.copyTo(temp, overwrite = true)
            require(SyncJson.hash(temp) == sha) { "An attachment changed during sync; retry." }; check(temp.renameTo(target)) }
        val extension = file.extension.lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
        return "alterblob:$sha.$extension"
    }
    fun references(values: Map<String, JSONObject>): Set<String> = values.values.flatMap { reference.findAll(it.toString()).map { m -> m.value }.toList() }.toSet()
    fun exchange(values: Map<String, JSONObject>, remote: List<DriveSyncTransport.Remote>, drive: DriveSyncTransport) {
        val index = remote.groupBy { it.name }
        for (ref in references(values)) {
            val sha = reference.matchEntire(ref)!!.groupValues[1]; val name = "AlterSync-blob-$sha"; val file = File(directory, sha)
            val found = index[name]?.firstOrNull()
            if (!file.isFile) { requireNotNull(found) { "An attachment is missing from Drive; no records were changed." }; drive.download(found, file, sha) }
            require(SyncJson.hash(file) == sha) { "Local sync attachment verification failed." }
            if (found == null) drive.upload(name, file)
        }
    }
    fun validatePortableCard(value: JSONObject) {
        fun inspect(v: Any) {
            when (v) {
                is JSONObject -> v.keys().forEach { key ->
                    val item = v.get(key)
                    if (key in setOf("mediaPath", "imagePathOrUri") && item != JSONObject.NULL)
                        require(item is String && reference.matches(item)) { "An attachment is not a portable sync reference. Reimport it into Alter before syncing." }
                    if (key == "personalNotes" && item is String && item.startsWith("Spoken Memo: "))
                        require(reference.matches(item.removePrefix("Spoken Memo: "))) { "A recording is unavailable for sync." }
                    inspect(item)
                }
                is JSONArray -> for (i in 0 until v.length()) inspect(v.get(i))
                is String -> if (v.startsWith("{")) runCatching { JSONObject(v) }.getOrNull()?.let(::inspect)
                    else if (v.startsWith("[")) runCatching { JSONArray(v) }.getOrNull()?.let(::inspect)
            }
        }
        inspect(value)
    }
    fun localize(value: JSONObject): JSONObject {
        fun convert(v: Any): Any = when (v) {
            is JSONObject -> JSONObject().also { out -> v.keys().forEach { out.put(it, convert(v.get(it))) } }
            is JSONArray -> JSONArray().also { out -> for (i in 0 until v.length()) out.put(convert(v.get(i))) }
            is String -> if (v.startsWith("{") && runCatching { JSONObject(v) }.isSuccess) convert(JSONObject(v)).toString()
                else if (v.startsWith("[") && runCatching { JSONArray(v) }.isSuccess) convert(JSONArray(v)).toString()
                else reference.replace(v) { match ->
                    val sha = match.groupValues[1]; val source = File(directory, sha)
                    require(source.isFile && SyncJson.hash(source) == sha)
                    val local = File(directory, sha + "." + match.value.substringAfterLast('.', "bin"))
                    if (!local.isFile) source.copyTo(local)
                    local.absolutePath
                }
            else -> v
        }
        return convert(value) as JSONObject
    }
    fun portable(value: JSONObject, allowed: List<File>): JSONObject {
        fun convert(v: Any): Any = when (v) {
            is JSONObject -> JSONObject().also { out -> v.keys().forEach { out.put(it, convert(v.get(it))) } }
            is JSONArray -> JSONArray().also { out -> for (i in 0 until v.length()) out.put(convert(v.get(i))) }
            is String -> {
                val spoken = v.startsWith("Spoken Memo: ")
                val path = if (spoken) v.removePrefix("Spoken Memo: ") else v.removePrefix("file://")
                val file = File(path)
                val permitted = file.isAbsolute && allowed.any { file.canonicalPath.startsWith(it.canonicalPath + File.separator) }
                if (permitted && file.isFile) (if (spoken) "Spoken Memo: " else "") + add(file)
                else if (v.startsWith("{")) runCatching { convert(JSONObject(v)).toString() }.getOrDefault(v)
                else if (v.startsWith("[")) runCatching { convert(JSONArray(v)).toString() }.getOrDefault(v)
                else v
            }
            else -> v
        }
        return convert(value) as JSONObject
    }
}
