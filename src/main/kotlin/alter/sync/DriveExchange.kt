package alter.sync

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** Immutable content-addressed batches and blobs in the user's private Drive appDataFolder. */
internal class DriveExchange(private val access: String, private val cache: File, private val assets: File, private val api: String = "https://www.googleapis.com") {
    private val known = mutableMapOf<String, String>()
    init { require(api == "https://www.googleapis.com" || api.matches(Regex("http://127[.]0[.]0[.]1:[0-9]+"))) }
    private fun get(url: String, consume: (java.io.InputStream) -> Unit) {
        val connection = open(url)
        try { success(connection); connection.inputStream.use(consume) } finally { connection.disconnect() }
    }
    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = false
        connectTimeout = 15000; readTimeout = 120000
        setRequestProperty("Authorization", "Bearer $access")
    }
    private fun success(c: HttpURLConnection) { check(c.responseCode in 200..299) { "Google Drive returned HTTP ${c.responseCode}. Reconnect if permission expired." } }
    private fun encode(v: String) = URLEncoder.encode(v, "UTF-8")
    fun list() {
        known.clear()
        var page = ""
        val seen = mutableSetOf<String>()
        do {
            val q = "trashed = false and appProperties has { key='alterSync' and value='1' }"
            val fields = "nextPageToken,files(id,name)"
            get("$api/drive/v3/files?spaces=appDataFolder&pageSize=1000&q=${encode(q)}&fields=${encode(fields)}&pageToken=${encode(page)}") { input ->
                val result = JSONObject(input.bufferedReader().readText())
                result.getJSONArray("files").objects().forEach {
                    val id = it.getString("id")
                    require(safeId.matches(id))
                    known[it.getString("name")] = id
                }
                page = result.optString("nextPageToken")
            }
        } while (page.isNotEmpty() && seen.add(page))
        check(page.isEmpty()) { "Drive returned an incomplete listing." }
    }
    private fun fetch(name: String, dir: File, filename: String): File {
        val id = known[name] ?: error("Drive is missing part of a sync batch. Try again.")
        dir.mkdirs()
        val dest = File(dir, filename)
        val hash = filename.substringBefore('.')
        if (dest.isFile && sha(dest) == hash) return dest
        val tmp = File.createTempFile("download", ".tmp", dir)
        try {
            val limit = if (name.startsWith("asset-")) 4L * 1024 * 1024 * 1024 else 32L * 1024 * 1024
            get("$api/drive/v3/files/$id?alt=media") { input -> tmp.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= limit) { "Drive file exceeds the sync size limit." }
                    out.write(buffer, 0, count)
                }
            } }
            check(sha(tmp) == hash) { "Drive sync file verification failed." }
            check(tmp.renameTo(dest)) { "Could not install the sync file." }
            return dest
        } finally { tmp.delete() }
    }
    fun batches() = known.keys.filter { it.matches(Regex("batch-[0-9a-f]{64}")) }.toSet()

    fun receive(names: Set<String>): List<JSONObject> = names.flatMap { name ->
        val file = fetch(name, cache, name.removePrefix("batch-"))
        require(file.length() <= 32L * 1024 * 1024)
        val batch = JSONObject(file.readText())
        require(batch.getInt("format") == 1)
        val parts = batch.getJSONArray("parts")
        (0 until parts.length()).flatMap { index ->
            val hash = parts.getString(index)
            require(hash.matches(Regex("[0-9a-f]{64}")))
            val part = fetch("part-$hash", cache, hash)
            require(part.length() <= 32L * 1024 * 1024)
            JSONArray(part.readText()).objects()
        }.onEach { event ->
            val refs = event.optJSONObject("data")?.optJSONArray("assets") ?: JSONArray()
            for (i in 0 until refs.length()) {
                val ref = refs.getString(i)
                require(assetName.matches(ref))
                fetch("asset-$ref", assets, ref)
            }
        }
    }
    fun send(records: JSONArray) {
        if (records.length() == 0) return
        cache.mkdirs()
        val parts = JSONArray()
        var chunk = JSONArray()
        var size = 2
        fun publish(prefix: String, bytes: ByteArray): String {
            val hash = digest(bytes)
            val file = File(cache, hash)
            if (!file.isFile || sha(file) != hash) file.writeBytes(bytes)
            upload("$prefix-$hash", file)
            return hash
        }
        fun flush() {
            if (chunk.length() > 0) parts.put(publish("part", canonical(chunk).toByteArray()))
            chunk = JSONArray(); size = 2
        }
        records.objects().forEach { event ->
            val refs = event.optJSONObject("data")?.optJSONArray("assets") ?: JSONArray()
            for (i in 0 until refs.length()) {
                val ref = refs.getString(i)
                require(assetName.matches(ref))
                upload("asset-$ref", File(assets, ref))
            }
            val length = canonical(event).toByteArray().size + 1
            require(length < 32 * 1024 * 1024 - 2) { "A record exceeds the Drive sync size limit." }
            if (size + length > 4 * 1024 * 1024) flush()
            chunk.put(event); size += length
        }
        flush()
        // Publish only after every referenced object exists. Other clients see the full transaction together.
        publish("batch", canonical(JSONObject().put("format", 1).put("parts", parts)).toByteArray())
    }
    private fun upload(name: String, file: File) {
        if (name in known) return
        require(file.isFile && file.length() <= 4L * 1024 * 1024 * 1024) { "Attachment is missing or exceeds the sync size limit." }
        val delimiter = "alter-${UUID.randomUUID()}"
        val meta = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder"))
            .put("appProperties", JSONObject().put("alterSync", "1"))
        val start = "--$delimiter\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$delimiter\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray()
        val end = "\r\n--$delimiter--\r\n".toByteArray()
        val c = open("$api/upload/drive/v3/files?uploadType=multipart&fields=id")
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "multipart/related; boundary=$delimiter")
            c.setFixedLengthStreamingMode(file.length() + start.size + end.size)
            c.outputStream.use { it.write(start); file.inputStream().use { src -> src.copyTo(it) }; it.write(end) }
            success(c)
            known[name] = c.inputStream.bufferedReader().use { JSONObject(it.readText()).getString("id") }
        } finally { c.disconnect() }
    }
}
