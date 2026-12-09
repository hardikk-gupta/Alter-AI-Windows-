package alter.sync

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal fun JSONObject.namesList() = keys().asSequence().toList()
internal fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
internal fun canonical(value: Any?): String = when (value) {
    is JSONObject -> value.namesList().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
    is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
    is String -> JSONObject.quote(value)
    null, JSONObject.NULL -> "null"
    else -> value.toString()
}
internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
internal fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
internal fun sha(file: File): String = file.inputStream().use { input ->
    val md = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65536)
    while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
    md.digest().hex()
}
internal val safeId = Regex("[A-Za-z0-9_.-]{1,160}")
internal val assetName = Regex("[0-9a-f]{64}(?:[.][a-z0-9]{1,8})?")
internal class SyncIds(private val entries: JSONObject) {
    fun wire(kind: String, local: String): String {
        val key = "$kind/$local"
        return entries.optString(key).ifEmpty { UUID.randomUUID().toString().also { entries.put(key, it) } }
    }
    fun local(kind: String, wire: String): String? =
        entries.namesList().firstOrNull { it.startsWith("$kind/") && entries.getString(it) == wire }?.substringAfter('/')
    fun bind(kind: String, local: String, wire: String) { entries.put("$kind/$local", wire) }
}

internal class SyncState(val json: JSONObject) {
    val actor: String = json.optString("actor").ifBlank { UUID.randomUUID().toString().also { json.put("actor", it) } }
    private fun section(key: String) = json.optJSONObject(key) ?: JSONObject().also { json.put(key, it) }
    val ids = SyncIds(section("ids"))
    private val heads = section("heads")
    fun previous(key: String): JSONObject = heads.optJSONObject(key)?.optJSONObject("data")?.let { JSONObject(it.toString()) } ?: JSONObject()
    val pending: JSONArray get() = json.optJSONArray("pending") ?: JSONArray()
    fun unseen(batches: Set<String>) = batches - section("seen").namesList().toSet()
    fun markSeen(batches: Set<String>) { val seen = section("seen"); batches.forEach { seen.put(it,true) } }
    fun acknowledged(sent: JSONArray) {
        check(canonical(pending) == canonical(sent)) { "Changes are pending from another sync. Try again." }
        json.remove("pending")
    }
    fun checkOwner(sub: String) {
        require(sub.isNotBlank() && json.optString("owner", sub) == sub) { "This workspace belongs to another Google account." }
        json.put("owner", sub)
    }

    /** Called inside the same local transaction as reading and applying the records. */
    fun reconcile(local: Map<String, JSONObject>, incoming: Iterable<JSONObject>): Map<String, JSONObject?> {
        check(pending.length() == 0) { "Finish uploading pending changes before merging." }
        val winners = mutableMapOf<String, JSONObject>()
        val conflicts = linkedMapOf<String, JSONObject>()
        fun preserve(event: JSONObject) {
            if (!event.getString("key").startsWith("card/")) return
            val value = event.optJSONObject("data") ?: return
            if (value.optBoolean("isDeleted")) return
            val identity = listOf(event.getString("key"), event.getLong("n"), event.getString("actor")).joinToString("/")
            val copyKey = "card/" + UUID.nameUUIDFromBytes(identity.toByteArray(Charsets.UTF_8))
            if (heads.has(copyKey)) return
            val copy = JSONObject(value.toString())
            copy.put("rawInput", copy.optString("rawInput") + " (conflict copy)")
            conflicts[copyKey] = JSONObject().put("key", copyKey).put("n", 1).put("actor", event.getString("actor")).put("data", copy)
        }
        fun accept(event: JSONObject) {
            val key = event.getString("key")
            require(key.substringBefore('/') in setOf("card","thread","msg","memory") &&
                safeId.matches(key.substringAfter('/')) && event.getLong("n") in 1 until Long.MAX_VALUE &&
                safeId.matches(event.getString("actor")) && event.has("data"))
            val old = winners[key] ?: heads.optJSONObject(key)
            if (old != null && old.getLong("n") == event.getLong("n") &&
                old.getString("actor") != event.getString("actor") && canonical(old.optJSONObject("data")) != canonical(event.optJSONObject("data"))) {
                preserve(if (old.getString("actor") < event.getString("actor")) old else event)
            }
            if (old == null || event.getLong("n") > old.getLong("n") ||
                (event.getLong("n") == old.getLong("n") && event.getString("actor") > old.getString("actor"))) winners[key] = event
        }
        incoming.forEach(::accept)
        val outgoing = JSONArray()
        for (key in (local.keys + heads.namesList()).sorted()) {
            val value = local[key]
            val old = heads.optJSONObject(key)
            if (canonical(value) == canonical(old?.optJSONObject("data"))) continue
            val remote = winners[key]
            if (remote != null && canonical(value) != canonical(remote.optJSONObject("data"))) preserve(remote)
            val n = maxOf(old?.getLong("n") ?: 0, remote?.getLong("n") ?: 0) + 1
            val event = JSONObject().put("key", key).put("n", n).put("actor", actor).put("data", value ?: JSONObject.NULL)
            outgoing.put(event)
            accept(event)
        }
        for ((key, copy) in conflicts) {
            if (key !in winners && !heads.has(key)) {
                outgoing.put(copy)
                winners[key] = copy
            }
        }
        val apply = mutableMapOf<String, JSONObject?>()
        for ((key, event) in winners) {
            val value = event.optJSONObject("data")
            if (canonical(value) != canonical(local[key])) apply[key] = value
            heads.put(key, event)
        }
        if (outgoing.length() > 0) json.put("pending", outgoing)
        return apply
    }
}

internal class SyncAssets(val directory: File, private val roots: List<File>) {
    init { directory.mkdirs() }
    fun export(path: String, used: MutableSet<String>): String {
        val file = File(if (path.startsWith("file:")) java.net.URI(path).path else path).canonicalFile
        require((roots + directory).any { file.path.startsWith(it.canonicalPath + File.separator) } && file.isFile) {
            "An attachment is unavailable in Alter storage. Reattach it before syncing."
        }
        val ext = file.extension.lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,8}")) }
        val name = sha(file) + (ext?.let { ".$it" } ?: "")
        val target = File(directory, name)
        if (!target.isFile) {
            val tmp = File.createTempFile("asset", ".tmp", directory)
            try { file.copyTo(tmp, overwrite = true); check(sha(tmp) == name.substringBefore('.')); check(tmp.renameTo(target) || target.isFile) }
            finally { tmp.delete() }
        }
        used += name
        return name
    }
    fun path(name: String): String {
        require(assetName.matches(name))
        val file = File(directory, name)
        check(file.isFile) { "A synced attachment is still missing." }
        return file.absolutePath
    }
}

// Keep device-local numeric card IDs out of shared citations.
internal fun portableCitations(text: String, wire: (String) -> String) =
    Regex("""(\[Card\s*#?)(\d+)(?=[:\s\]])""", RegexOption.IGNORE_CASE).replace(text) { "${it.groupValues[1]}@${wire(it.groupValues[2])}" }
internal fun localCitations(text: String, local: (String) -> String?) =
    Regex("""(\[Card\s*#?)@([A-Za-z0-9_.-]+)(?=[:\s\]])""", RegexOption.IGNORE_CASE).replace(text) {
        local(it.groupValues[2])?.let { id -> it.groupValues[1] + id } ?: it.value
    }
