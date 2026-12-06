package alter.sync

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Wire contract v1, shared verbatim by Android and Windows. No wall-clock ordering. */
object SyncJson {
    fun canonical(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> value.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
        is String -> {
            val nested = when { value.startsWith("{") -> runCatching { JSONObject(value) }.getOrNull()
                value.startsWith("[") -> runCatching { JSONArray(value) }.getOrNull(); else -> null }
            JSONObject.quote(if (nested == null) value else canonical(nested))
        }
        else -> value.toString()
    }
    fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun hash(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(65536); while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    fun write(file: File, text: String) {
        file.parentFile.mkdirs()
        val temp = File(file.parentFile, file.name + ".new")
        java.io.FileOutputStream(temp).use { it.write(text.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        val backup = File(file.parentFile, file.name + ".bak")
        if (file.exists()) { if (backup.exists()) check(backup.delete()); check(file.renameTo(backup)) }
        if (!temp.renameTo(file)) { backup.renameTo(file); error("Cannot save sync checkpoint.") }
        backup.delete()
    }
}

private data class Version(val writer: String, val clock: Map<String, Long>, val value: JSONObject?) {
    fun json() = JSONObject().put("writer", writer).put("clock", JSONObject(clock)).put("value", value ?: JSONObject.NULL)
    val identity get() = SyncJson.canonical(json())
    fun dominates(other: Version): Boolean = other.clock.all { (k,v) -> (clock[k] ?: 0) >= v } && clock != other.clock
}

/** Multi-value register: causal edits replace ancestors; concurrent edits survive as conflict records. */
class SyncReplica private constructor(val device: String, private val records: MutableMap<String, List<Version>> = linkedMapOf()) {
    constructor(device: String) : this(device, linkedMapOf())
    init { require(device.matches(Regex("[A-Za-z0-9_-]{1,128}"))) }
    fun json(): JSONObject = JSONObject().put("app", "AlterSync").put("version", 1).put("records", JSONObject().also { out ->
        records.toSortedMap().forEach { (key, versions) -> out.put(key, JSONArray(versions.sortedBy { it.identity }.map { it.json() })) }
    })
    fun copy() = parse(device, json())
    fun merge(other: SyncReplica) {
        for ((key, incoming) in other.records) {
            val all = (records[key].orEmpty() + incoming).distinctBy { it.identity }
            require(all.size <= 256) { "Too many concurrent versions; sync paused without discarding data." }
            records[key] = all.filter { candidate -> all.none { it.dominates(candidate) } }
        }
        require(records.size <= 100000) { "Sync record limit reached." }
    }
    fun materialize(): Map<String, JSONObject> {
        val out = linkedMapOf<String, JSONObject>()
        records.toSortedMap().forEach { (key, versions) ->
            val live = versions.filter { it.value != null }.sortedBy { it.identity }
            live.lastOrNull()?.let { out[key] = JSONObject(it.value.toString()) }
            live.dropLast(1).forEach { v ->
                val conflict = key + "~" + SyncJson.hash(v.identity.toByteArray()).take(24)
                // An explicitly edited/deleted conflict record takes precedence over the generated copy.
                if (conflict !in records) out[conflict] = JSONObject(v.value.toString())
            }
        }
        return out
    }
    /** Compare against last applied values, not creation timestamps. Missing known records become tombstones. */
    fun capture(local: Map<String, JSONObject>, baseline: Map<String, JSONObject> = materialize()) {
        for (key in (baseline.keys + local.keys).sorted()) {
            val value = local[key]
            if (SyncJson.canonical(value) == SyncJson.canonical(baseline[key])) continue
            require(key.length <= 512 && key.substringBefore('/') in setOf("card", "chat", "memory", "file", "preference", "project"))
            val previous = records[key].orEmpty()
            val clock = mutableMapOf<String, Long>()
            previous.forEach { v -> v.clock.forEach { (k,n) -> clock[k] = maxOf(clock[k] ?: 0, n) } }
            clock[device] = Math.addExact(clock[device] ?: 0, 1)
            records[key] = listOf(Version(device, clock, value?.let { JSONObject(it.toString()) }))
        }
    }
    companion object {
        fun parse(device: String, root: JSONObject): SyncReplica {
            require(root.getString("app") == "AlterSync" && root.getInt("version") == 1) { "Unsupported Alter sync format." }
            val data = root.getJSONObject("records")
            require(data.length() <= 100000)
            val records = linkedMapOf<String, List<Version>>()
            data.keys().forEach { key ->
                require(key.length <= 512 && key.substringBefore('/') in setOf("card", "chat", "memory", "file", "preference", "project"))
                val array = data.getJSONArray(key); require(array.length() in 1..256)
                records[key] = (0 until array.length()).map { i ->
                    val v = array.getJSONObject(i); val clock = v.getJSONObject("clock")
                    require(clock.length() in 1..1000)
                    val map = clock.keys().asSequence().associateWith { clock.getLong(it).also { n -> require(n > 0) } }
                    val writer = v.getString("writer"); require(writer in map)
                    Version(writer, map, if (v.isNull("value")) null else v.getJSONObject("value"))
                }
            }
            return SyncReplica(device, records)
        }
    }
}

/** Account-scoped local checkpoint. A failed download never means remote deletion. */
class SyncCheckpoint(private val file: File) {
    val device: String
    var replica: SyncReplica
        private set
    var applied: Map<String, JSONObject>
        private set
    val ids: JSONObject
    init {
        val backup = File(file.parentFile, file.name + ".bak")
        if (!file.exists() && backup.exists()) check(backup.renameTo(file))
        val root = if (file.isFile) JSONObject(file.readText()) else JSONObject()
        device = root.optString("device").ifBlank { UUID.randomUUID().toString() }
        replica = if (root.has("replica")) SyncReplica.parse(device, root.getJSONObject("replica")) else SyncReplica(device)
        applied = root.optJSONObject("applied")?.let { obj -> obj.keys().asSequence().associateWith { obj.getJSONObject(it) } }.orEmpty()
        ids = root.optJSONObject("ids") ?: JSONObject()
    }
    fun save(next: SyncReplica = replica, values: Map<String, JSONObject> = applied) {
        SyncJson.write(file, JSONObject().put("device", device).put("replica", next.json()).put("applied", JSONObject(values)).put("ids", ids).toString())
        replica = next; applied = values
    }
    fun key(kind: String, localId: String): String {
        val local = "$kind:$localId"
        return ids.optString(local).ifBlank { "$kind/${UUID.randomUUID()}".also { ids.put(local, it) } }
    }
}
