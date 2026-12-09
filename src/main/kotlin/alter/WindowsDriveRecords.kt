package alter

import alter.sync.*
import org.json.JSONArray
import org.json.JSONObject
import java.sql.Connection

internal class WindowsDriveRecords(private val db: Connection, val state: SyncState) {
    private fun execute(sql: String, vararg args: Any?) = db.prepareStatement(sql).use { s ->
        args.forEachIndexed { i, value -> s.setObject(i + 1, value) }
        s.executeUpdate()
    }
    private fun insert(sql: String, vararg args: Any?): Long = db.prepareStatement(sql).use { s ->
        args.forEachIndexed { i, value -> s.setObject(i + 1, value) }
        s.executeQuery().use { check(it.next()); it.getLong(1) }
    }

    fun snapshot(): Map<String, JSONObject> = buildMap {
        db.createStatement().use { sql ->
            sql.executeQuery("SELECT * FROM cards").use { rows -> while (rows.next()) {
                val key = "card/" + state.ids.wire("card", rows.getString("id"))
                val data = state.previous(key)
                if (!data.has("assets")) data.put("assets", JSONArray()).put("mediaPath", JSONObject.NULL)
                    .put("personalNotes", "").put("canvasData", JSONObject.NULL).put("isPendingAi", false).put("lastError", JSONObject.NULL)
                data.put("type", rows.getString("type")).put("rawInput", rows.getString("rawInput"))
                    .put("processedContent", rows.getString("processedContent")).put("timestamp", rows.getLong("timestamp"))
                    .put("isDeleted", rows.getBoolean("isDeleted")).put("deletedTimestamp", rows.getObject("deletedTimestamp") ?: JSONObject.NULL)
                val source = rows.getString("source")
                if (source != "Local entry" || data.has("source")) data.put("source", source)
                put(key, data)
            } }
            sql.executeQuery("""SELECT m.threadId, (SELECT first.text FROM messages first WHERE first.threadId=m.threadId ORDER BY first.timestamp,first.id LIMIT 1) AS title,
                max(m.timestamp) AS ts, coalesce(o.favorite,0) AS fav, coalesce(o.archived,0) AS arch
                FROM messages m LEFT JOIN thread_options o ON m.threadId=o.threadId GROUP BY m.threadId""").use { r -> while (r.next()) {
                val key = "thread/" + state.ids.wire("thread", r.getString("threadId"))
                val prev = state.previous(key)
                if (!prev.has("title")) prev.put("title", r.getString("title").lineSequence().first().take(90))
                prev.put("timestamp", maxOf(prev.optLong("timestamp"), r.getLong("ts")))
                if (r.getBoolean("fav") || prev.has("favorite")) prev.put("favorite", r.getBoolean("fav"))
                if (r.getBoolean("arch") || prev.has("archived")) prev.put("archived", r.getBoolean("arch"))
                put(key, prev)
            } }
            sql.executeQuery("SELECT id FROM drive_threads WHERE id NOT IN (SELECT threadId FROM messages)").use { r -> while (r.next()) {
                val key = "thread/" + state.ids.wire("thread", r.getString(1))
                val previous = state.previous(key)
                if (previous.has("title")) put(key, previous)
            } }
            sql.executeQuery("SELECT * FROM messages ORDER BY timestamp,id").use { r -> while (r.next()) {
                val key = "msg/" + state.ids.wire("msg", r.getString("id"))
                val data = state.previous(key)
                if (!data.has("files")) data.put("files", JSONArray()).put("assets", JSONArray())
                put(key, data.put("thread", state.ids.wire("thread", r.getString("threadId"))).put("sender", when (r.getString("sender")) {
                    "user" -> "USER"; "action" -> "ACTION"; else -> "AI"
                }).put("text", portableCitations(r.getString("text")) { state.ids.wire("card", it) }).put("timestamp", r.getLong("timestamp")))
            } }
            sql.executeQuery("SELECT id,data FROM drive_memories").use { r -> while (r.next()) put("memory/" + r.getString(1), JSONObject(r.getString(2))) }
        }
    }

    fun reconcile(incoming: List<JSONObject>): Map<String, JSONObject?> {
        val local = snapshot()
        val pendingCopy = state.json.optJSONArray("copyPendingKeys")
        if (pendingCopy != null) {
            val unpublished = (0 until pendingCopy.length()).mapTo(mutableSetOf()) { pendingCopy.getString(it) }
            val remote = incoming.mapTo(mutableSetOf()) { it.getString("key") }
            val heads = state.json.getJSONObject("heads")
            for (key in heads.namesList()) {
                // A disconnected legacy profile can reconnect to its original folder. Retain the
                // baseline for matching records so unchanged local rows respect remote deletions
                // and edits. Revision numbers and old outgoing batches belong to the old folder.
                if (key in remote && key in local && key !in unpublished) heads.getJSONObject(key).put("n", 0)
                else heads.remove(key)
            }
            state.json.remove("copyPendingKeys")
        }
        return state.reconcile(local, incoming)
    }

    fun apply(changes: Map<String, JSONObject?>) {
        for (kind in listOf("card", "thread", "msg", "memory")) for ((key, data) in changes.filterKeys { it.startsWith("$kind/") }) {
            val wire = key.substringAfter('/')
            val id = state.ids.local(kind, wire)?.toLong()
            when (kind) {
                "card" -> {
                    if (data == null) {
                        execute("DELETE FROM drive_cards WHERE id=?", id)
                        execute("DELETE FROM cards WHERE id=?", id)
                        continue
                    }
                    val fields = arrayOf<Any?>(data.getString("type"), data.getString("rawInput"), data.getString("processedContent"),
                        data.getLong("timestamp"), data.getBoolean("isDeleted"), if (data.isNull("deletedTimestamp")) null else data.getLong("deletedTimestamp"),
                        data.optString("source", "Local entry"))
                    val local = insert("""INSERT INTO cards(id,type,rawInput,processedContent,timestamp,isDeleted,deletedTimestamp,source)
                        VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET type=excluded.type,rawInput=excluded.rawInput,
                        processedContent=excluded.processedContent,timestamp=excluded.timestamp,isDeleted=excluded.isDeleted,
                        deletedTimestamp=excluded.deletedTimestamp,source=excluded.source RETURNING id""", id, *fields)
                    execute("INSERT OR REPLACE INTO drive_cards VALUES(?,?)", local, data.toString())
                    state.ids.bind(kind, local.toString(), wire)
                }
                "thread" -> {
                    if (data == null) {
                        execute("DELETE FROM messages WHERE threadId=?", id); execute("DELETE FROM thread_options WHERE threadId=?", id)
                        execute("DELETE FROM drive_threads WHERE id=?", id); continue
                    }
                    val local = id ?: db.allocateThreadId()
                    execute("INSERT OR REPLACE INTO drive_threads(id,title) VALUES(?,?)",local,data.getString("title"))
                    execute("INSERT OR REPLACE INTO thread_options VALUES(?,?,?)", local, data.optBoolean("favorite"), data.optBoolean("archived"))
                    state.ids.bind(kind, local.toString(), wire)
                }
                "msg" -> {
                    if (data == null) { execute("DELETE FROM messages WHERE id=?", id); continue }
                    val thread = data.getString("thread")
                    if (state.previous("thread/$thread").length() == 0) continue
                    val localThread = requireNotNull(state.ids.local("thread", thread)).toLong()
                    val sender = when (data.getString("sender")) { "USER" -> "user"; "AI" -> "assistant"; "ACTION" -> "action"; else -> error("Unknown message sender.") }
                    val text = localCitations(data.getString("text")) { state.ids.local("card", it) }
                    val local = insert("INSERT OR REPLACE INTO messages(id,threadId,sender,text,timestamp) VALUES(?,?,?,?,?) RETURNING id",
                        id,localThread,sender,text,data.getLong("timestamp"))
                    state.ids.bind(kind,local.toString(),wire)
                }
                "memory" -> if (data == null) execute("DELETE FROM drive_memories WHERE id=?",wire)
                    else execute("INSERT OR REPLACE INTO drive_memories VALUES(?,?)",wire,data.toString())
            }
        }
    }
}
