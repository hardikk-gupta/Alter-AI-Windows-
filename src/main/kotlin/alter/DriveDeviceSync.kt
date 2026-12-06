package alter

import alter.sync.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

internal data class DriveAccount(val id: String, val email: String, val access: String, val expires: Long, val refresh: String = "")

/** Direct Google authorization. This path does not use Firebase identity or Firestore. */
internal object DriveGoogleAuth {
    fun configured() = !googleDesktopClientId().isNullOrBlank()
    suspend fun connect(): DriveAccount = withContext(Dispatchers.IO) {
        val token = DesktopAuth.driveGrant()
        val access = token.getString("access_token")
        val scope = token.optString("scope").split(' ').toSet()
        require("https://www.googleapis.com/auth/drive.appdata" in scope) { "Google Drive permission was not granted." }
        val request = HttpRequest.newBuilder(URI("https://www.googleapis.com/oauth2/v3/userinfo"))
            .timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer $access").GET().build()
        val response = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build().send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200 && response.body().length <= 65536) { "Could not verify Google account." }
        val profile = JSONObject(response.body())
        DriveAccount(profile.getString("sub"), profile.getString("email"), access,
            System.currentTimeMillis() + token.getLong("expires_in").coerceIn(1,86400) * 1000, token.optString("refresh_token"))
    }
}

internal class DriveDeviceSync(private val store: Store,
    private val refreshGoogle: (String) -> JSONObject = DesktopAuth::refreshDrive,
    private val credentials: ((String, String, String) -> String)? = if (WindowsIntegration.available) WindowsIntegration::driveCredential else null) {
    @Volatile var account: DriveAccount? = null
        private set
    @Volatile var enabled = false
        private set
    @Volatile var status = "Connect Google Drive to sync your Personal workspace across devices."
        private set
    private val lock = Mutex()
    private val credentialProfile = SyncJson.hash(store.directory.toAbsolutePath().normalize().toString().toByteArray())
    suspend fun restore() = withContext(Dispatchers.IO) {
        if (credentials != null && DriveGoogleAuth.configured()) {
            val raw = runCatching { credentials.invoke("load", credentialProfile, "") }.getOrNull() ?: return@withContext
            val saved = JSONObject(raw)
            if (saved.optString("client") != googleDesktopClientId()) return@withContext
            val restored = DriveAccount(saved.getString("id"),saved.getString("email"),"",0,saved.getString("refresh"))
            check(store.setting("drive_sync_owner").let { it.isBlank() || it == restored.id })
            account = restored; enabled = store.setting("drive_sync_enabled") == "true"
        }
    }
    fun connect(value: DriveAccount) {
        val owner = store.setting("drive_sync_owner")
        check(owner.isBlank() || owner == value.id) { "This workspace belongs to another Google account. Reconnect that account to sync." }
        if (credentials != null && value.refresh.isNotBlank()) credentials.invoke("save",credentialProfile,
            JSONObject().put("id",value.id).put("email",value.email).put("refresh",value.refresh).put("client",googleDesktopClientId()).toString())
        account = value
        status = "Connected as ${value.email}. Enable sync to share this workspace."
    }
    fun setEnabled(value: Boolean) {
        if (value) {
            val owner = requireNotNull(account) { "Connect Google Drive first." }.id
            check(store.setting("drive_sync_owner").let { it.isBlank() || it == owner })
            store.setting("drive_sync_owner", owner, true)
        }
        enabled = value
        store.setting("drive_sync_enabled", value.toString(), true)
        if (!value) status = "Google Drive sync paused. Local data is kept."
    }
    fun disconnect() { credentials?.invoke("forget",credentialProfile, "")
        enabled = false; store.setting("drive_sync_enabled","false",true); account = null; status = "Google Drive disconnected. Local data is kept." }
    suspend fun sync() = lock.withLock { withContext(Dispatchers.IO) {
        var session = requireNotNull(account) { "Connect Google Drive first." }
        val syncJob = currentCoroutineContext()[Job]
        fun allowed() {
            syncJob?.ensureActive()
            check(enabled && account === session) { "Google Drive sync paused or account changed." }
            check(System.currentTimeMillis() < session.expires - 30000) { "Reconnect Google Drive to renew permission." }
            check(!Thread.currentThread().isInterrupted)
        }
        try {
            if (enabled && System.currentTimeMillis() >= session.expires - 60000 && session.refresh.isNotBlank()) {
                val token = try { refreshGoogle(session.refresh) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { throw IllegalStateException("Google Drive access could not be renewed. Check your connection or reconnect Google Drive.", e) }
                check(account === session && enabled) { "Google Drive disconnected during renewal." }
                session = session.copy(access = token.getString("access_token"), expires = System.currentTimeMillis() + token.getLong("expires_in").coerceIn(1,86400)*1000)
                account = session
            }
            allowed(); status = "Syncing with Google Drive…"
            val directory = store.directory.resolve("drive-sync").resolve(SyncJson.hash(session.id.toByteArray())).toFile()
            val checkpoint = SyncCheckpoint(File(directory, "checkpoint.json"))
            val blobs = SyncBlobs(File(directory, "media"))
            val before = store.syncExport(checkpoint, blobs)
            checkpoint.save()
            val next = checkpoint.replica.copy(); next.capture(before, checkpoint.applied)
            val drive = DriveSyncTransport({ session.access }, ::allowed)
            val files = drive.list()
            files.filter { it.name.startsWith("AlterSync-device-") && it.name.endsWith(".json") }.forEach {
                next.merge(SyncReplica.parse(checkpoint.device, drive.read(it)))
            }
            val values = next.materialize()
            values.filterKeys { it.startsWith("card/") }.values.forEach(blobs::validatePortableCard)
            blobs.exchange(values, files, drive)
            allowed(); currentCoroutineContext().ensureActive()
            checkpoint.save(next)
            store.syncApply(checkpoint, blobs, before, values, ::allowed)
            checkpoint.save(next, store.syncExport(checkpoint, blobs))
            val upload = File(directory, "upload.json")
            try {
                upload.writeText(next.json().toString()); require(upload.length() <= 32 * 1024 * 1024)
                val name = "AlterSync-device-${checkpoint.device}.json"
                drive.upload(name, upload, files.firstOrNull { it.name == name })
            } finally { upload.delete() }
            status = "Synced with Google Drive · ${java.time.LocalTime.now().withNano(0)}"
        } catch (e: CancellationException) { status = "Sync cancelled."; throw e }
        catch (e: Exception) { status = if (e is org.json.JSONException) "Unreadable sync data; local records were kept." else e.message ?: "Sync failed; try again."; throw e }
    } }
}

internal fun Store.syncExport(state: SyncCheckpoint, blobs: SyncBlobs,
    retained: Map<String, JSONObject> = state.applied + state.replica.materialize()): Map<String, JSONObject> = synchronized(this) {
    // Unsupported Android data remains portable and intact, including canvas fields and memory records.
    val options = threads().associateBy { it.id }
    val result = retained.filterKeys { !it.startsWith("card/") && !it.startsWith("chat/") }.toMutableMap()
    db.createStatement().use { s -> s.executeQuery("SELECT * FROM cards").use { r -> while (r.next()) {
        val key = state.key("card", r.getLong("id").toString())
        val value = JSONObject(retained[key]?.toString() ?: "{}")
        value.put("type", r.getString("type")).put("rawInput", r.getString("rawInput")).put("processedContent", r.getString("processedContent"))
            .put("timestamp", r.getLong("timestamp")).put("isDeleted", r.getBoolean("isDeleted"))
            .put("deletedTimestamp", r.getObject("deletedTimestamp") ?: JSONObject.NULL)
        if (key !in retained || value.has("source")) value.put("source", r.getString("source"))
        for (field in listOf("mediaPath", "canvasData")) if (!value.has(field)) value.put(field, JSONObject.NULL)
        if (!value.has("personalNotes")) value.put("personalNotes", "")
        result[key] = blobs.portable(value, listOf(directory.toFile()))
    } } }
    db.createStatement().use { s -> s.executeQuery("SELECT DISTINCT threadId FROM messages ORDER BY threadId").use { threads -> while (threads.next()) {
        val id = threads.getLong(1); val key = state.key("chat", id.toString()); val messages = JSONArray()
        val prior = retained[key]
        val oldMessages = prior?.optJSONArray("messages")?.let { array ->
            (0 until array.length()).associate { i -> array.getJSONObject(i).let { it.getString("id") to it } }
        }.orEmpty()
        db.prepareStatement("SELECT * FROM messages WHERE threadId=? ORDER BY timestamp,id").use { query -> query.setLong(1,id)
            query.executeQuery().use { r -> while (r.next()) {
                val sender = r.getString("sender")
                if (sender in setOf("user", "assistant")) {
                    val native = r.getLong("id").toString()
                    val messageId = state.ids.optString("message:$native").ifBlank { UUID.randomUUID().toString().also { state.ids.put("message:$native", it) } }
                    state.ids.put("remote-message:$key:$messageId", native)
                    messages.put(JSONObject(oldMessages[messageId]?.toString() ?: "{}").put("id", messageId).put("sender", if (sender == "user") "USER" else "AI")
                        .put("text", r.getString("text")).put("timestamp", r.getLong("timestamp")))
                }
            } }
        }
        val ordered = JSONArray((0 until messages.length()).map { messages.getJSONObject(it) }.sortedWith(compareBy<JSONObject> { it.getLong("timestamp") }.thenBy { it.getString("id") }))
        if (messages.length() > 0) {
            val value = JSONObject(prior?.toString() ?: "{}").put("title", prior?.optString("title") ?: messages.getJSONObject(0).getString("text").take(90))
                .put("timestamp", prior?.optLong("timestamp") ?: messages.getJSONObject(0).getLong("timestamp")).put("messages", ordered)
            val thread = options[id]
            if (prior == null || value.has("favorite") || thread?.favorite == true) value.put("favorite", thread?.favorite ?: false)
            if (prior == null || value.has("archived") || thread?.archived == true) value.put("archived", thread?.archived ?: false)
            result[key] = value
        }
    } } }
    result["preference/theme"] = JSONObject().put("value", when(setting("theme", "Pitch Black")) { "Light" -> "light"; "System" -> "system"; else -> "dark" })
    result
}

internal fun Store.syncApply(state: SyncCheckpoint, blobs: SyncBlobs, before: Map<String, JSONObject>, values: Map<String, JSONObject>, allowed: () -> Unit) = synchronized(this) {
    require(SyncJson.canonical(JSONObject(syncExport(state,blobs,before))) == SyncJson.canonical(JSONObject(before))) { "Local data changed while syncing; retry to keep the edit." }
    val reverse = state.ids.keys().asSequence().filter { it.startsWith("card:") || it.startsWith("chat:") }.associate { state.ids.getString(it) to it }.toMutableMap()
    fun local(key: String): Long = reverse[key]?.substringAfter(':')?.toLong() ?: run {
        val kind = key.substringBefore('/'); val table = if (kind == "card") "cards" else "messages"
        var id = db.createStatement().use { s -> s.executeQuery("SELECT coalesce(max(${if(kind == "card") "id" else "threadId"}),0)+1 FROM $table").use { it.next(); it.getLong(1) } }
        while (state.ids.has("$kind:$id")) id++
        state.ids.put("$kind:$id", key); reverse[key] = "$kind:$id"; id
    }
    values.keys.filter { it.startsWith("card/") || it.startsWith("chat/") }.forEach { local(it) }
    state.save()
    // Validate all incoming supported data before starting the transaction.
    values.filterKeys { it.startsWith("card/") }.values.forEach { v ->
        require(v.getString("type") in setOf("text", "note", "upcoming", "audio", "image", "pdf"))
        v.getString("rawInput"); v.getString("processedContent"); v.getLong("timestamp"); v.getBoolean("isDeleted")
    }
    values.filterKeys { it.startsWith("chat/") }.values.forEach { v -> val a = v.getJSONArray("messages")
        for (flag in listOf("favorite", "archived")) if (v.has(flag)) require(v.get(flag) is Boolean) { "Invalid conversation state." }
        v.getString("title"); v.getLong("timestamp"); for (i in 0 until a.length()) { val m = a.getJSONObject(i)
            require(m.getString("sender") in setOf("USER", "AI")); m.getString("id"); m.getString("text"); m.getLong("timestamp") }
    }
    val existingOptions = threads().associateBy { it.id }
    allowed(); db.autoCommit = false
    try {
        values.filterKeys { it.startsWith("card/") }.forEach { (key,value) ->
            val v = blobs.localize(value)
            db.prepareStatement("""INSERT INTO cards(id,type,rawInput,processedContent,timestamp,isDeleted,deletedTimestamp,source) VALUES(?,?,?,?,?,?,?,?)
                ON CONFLICT(id) DO UPDATE SET type=excluded.type,rawInput=excluded.rawInput,processedContent=excluded.processedContent,
                timestamp=excluded.timestamp,isDeleted=excluded.isDeleted,deletedTimestamp=excluded.deletedTimestamp,source=excluded.source""").use { s ->
                s.setLong(1, local(key)); s.setString(2,v.getString("type")); s.setString(3,v.getString("rawInput")); s.setString(4,v.getString("processedContent"))
                s.setLong(5,v.getLong("timestamp")); s.setBoolean(6,v.getBoolean("isDeleted")); s.setObject(7,if(v.isNull("deletedTimestamp")) null else v.getLong("deletedTimestamp"))
                s.setString(8, v.optString("source").takeIf { it.isNotBlank() } ?: "Google Drive"); s.executeUpdate()
            }
        }
        values.filterKeys { it.startsWith("card/") }.forEach { (key, value) ->
            db.prepareStatement("INSERT INTO sync_card_data(cardId,payload) VALUES(?,?) ON CONFLICT(cardId) DO UPDATE SET payload=excluded.payload").use {
                it.setLong(1, local(key)); it.setString(2, blobs.localize(value).toString()); it.executeUpdate()
            }
        }
        (before.keys - values.keys).forEach { key -> if (key.startsWith("card/")) {
            db.prepareStatement("UPDATE cards SET isDeleted=1,deletedTimestamp=? WHERE id=?").use { s -> s.setLong(1,System.currentTimeMillis()); s.setLong(2,local(key)); s.executeUpdate() }
        } else if (key.startsWith("chat/")) db.prepareStatement("DELETE FROM messages WHERE threadId=?").use { s -> s.setLong(1,local(key)); s.executeUpdate() } }
        values.filterKeys { it.startsWith("chat/") }.forEach { (key,v) ->
            val thread = local(key); val array = v.getJSONArray("messages")
            val existing = existingOptions[thread]
            updateThread(ChatThread(thread, v.getString("title"), v.optBoolean("favorite", existing?.favorite ?: false), v.optBoolean("archived", existing?.archived ?: false)))
            for (i in 0 until array.length()) {
                val m = array.getJSONObject(i); val marker = "remote-message:$key:${m.getString("id")}"
                val native = state.ids.optString(marker).toLongOrNull()
                if (native == null) db.prepareStatement("INSERT INTO messages(threadId,sender,text,timestamp) VALUES(?,?,?,?) RETURNING id").use { s ->
                    s.setLong(1,thread); s.setString(2,if(m.getString("sender") == "USER") "user" else "assistant"); s.setString(3,m.getString("text")); s.setLong(4,m.getLong("timestamp"))
                    s.executeQuery().use { r -> r.next(); val id = r.getLong(1); state.ids.put(marker,id.toString()); state.ids.put("message:$id",m.getString("id")) }
                } else db.prepareStatement("UPDATE messages SET text=? WHERE id=? AND threadId=?").use { s -> s.setString(1,m.getString("text")); s.setLong(2,native); s.setLong(3,thread); s.executeUpdate() }
            }
        }
        values["preference/theme"]?.getString("value")?.let { theme -> setting("theme", when(theme) { "light" -> "Light"; "system" -> "System"; else -> "Pitch Black" }, true) }
        allowed(); db.commit()
    } catch (e: Exception) { db.rollback(); throw e }
    finally { db.autoCommit = true }
    // Preserve wire values, including fields the desktop does not render, for reciprocal exports.
    state.save(values = values)
}
