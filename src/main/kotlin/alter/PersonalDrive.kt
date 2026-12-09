package alter

import alter.sync.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

internal class GoogleDesktopClient(val id: String, val secret: String) {
    init { require(id.endsWith(".apps.googleusercontent.com") && secret.isNotBlank()) { "Choose Google's Desktop app OAuth JSON." } }
}

internal class PersonalDrive(private val store: Store) {
    private val dir = store.driveDirectory
    private val mutex = Mutex()
    private val vault = digest(dir.canonicalPath.toByteArray())
    val email = MutableStateFlow(store.setting("driveEmail"))
    val status = MutableStateFlow("")
    val busy = MutableStateFlow(false)
    val revision = MutableStateFlow(0L)
    private var grant: JSONObject? = null

    private val packagedClient = File(System.getProperty("java.home")).parentFile.resolve("app/resources/desktop-oauth.json")
    private fun environmentConfigured() = !System.getenv("ALTER_GOOGLE_DESKTOP_CLIENT_ID").isNullOrBlank() &&
        !System.getenv("ALTER_GOOGLE_DESKTOP_CLIENT_SECRET").isNullOrBlank()
    fun configured() = packagedClient.isFile || environmentConfigured()

    private suspend fun run(action: suspend () -> Unit) = mutex.withLock {
        busy.value = true
        try { withContext(Dispatchers.IO) { action() } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { status.value = if (e is org.json.JSONException) "Invalid Google or sync data." else e.message ?: "Sync failed." }
        finally { busy.value = false }
    }
    suspend fun connect(config: File? = null) = run {
        val clientFile = config ?: packagedClient.takeIf { it.isFile }
        val client = if (clientFile == null) GoogleDesktopClient(System.getenv("ALTER_GOOGLE_DESKTOP_CLIENT_ID").orEmpty(),System.getenv("ALTER_GOOGLE_DESKTOP_CLIENT_SECRET").orEmpty())
        else {
            require(clientFile.length() in 1..65536)
            val installed = JSONObject(clientFile.readText()).getJSONObject("installed")
            GoogleDesktopClient(installed.getString("client_id"), installed.getString("client_secret"))
        }
        status.value = "Waiting for Google sign-in…"
        val result = DesktopAuth.driveGrant(client)
        val who = DesktopAuth.driveIdentity(result.getString("access_token"))
        val sub = who.getString("sub")
        store.driveTransaction(sub) { }
        val saved = JSONObject().put("sub",sub).put("client",client.id).put("secret",client.secret)
            .put("refresh",result.getString("refresh_token"))
        if (WindowsIntegration.available) WindowsIntegration.driveCredential("save",vault,saved.toString())
        grant = saved
        email.value = who.getString("email")
        store.setting("driveEmail",if (WindowsIntegration.available) email.value else "",true)
        syncLocked()
    }
    suspend fun sync() = run { if (email.value.isNotBlank()) syncLocked() }
    private fun syncLocked() {
        status.value = "Syncing personal workspace…"
        val auth = grant ?: JSONObject(WindowsIntegration.driveCredential("load",vault))
        val owner = auth.getString("sub")
        val token = DesktopAuth.refreshDrive(GoogleDesktopClient(auth.getString("client"),auth.getString("secret")),auth.getString("refresh")).getString("access_token")
        check(DesktopAuth.driveIdentity(token).getString("sub") == owner) { "Reconnect the linked Google account." }
        exchange(owner, token)
        status.value = "Synced at " + java.time.LocalTime.now().withNano(0)
    }
    internal fun exchange(owner: String, token: String, endpoint: String = "https://www.googleapis.com") {
        val drive = DriveExchange(token,File(dir,"batches"),File(dir,"assets"),endpoint)
        val pending = store.driveTransaction(owner) { it.state.pending }
        drive.list()
        if (pending.length() > 0) { drive.send(pending); store.driveTransaction(owner) { it.state.acknowledged(pending) } }
        val unseen = store.driveTransaction(owner) { it.state.unseen(drive.batches()) }
        val events = drive.receive(unseen)
        val upload = store.driveTransaction(owner) { records ->
            val changes = records.state.reconcile(records.snapshot(), events)
            records.apply(changes)
            records.state.markSeen(unseen)
            if (changes.isNotEmpty()) revision.value++
            records.state.pending
        }
        if (upload.length() > 0) { drive.send(upload); store.driveTransaction(owner) { it.state.acknowledged(upload) } }
    }
    internal fun library(): List<DriveLibraryItem> {
        val heads = JSONObject(store.setting("personalDriveState", "{}")).optJSONObject("heads") ?: return emptyList()
        return buildList {
            for (key in heads.namesList().sorted()) {
                val data = heads.getJSONObject(key).optJSONObject("data") ?: continue
                if (data.optBoolean("isDeleted")) continue
                if (key.startsWith("memory/")) {
                    add(DriveLibraryItem(data.optString("kind", "Memory"), data.getString("text")))
                    continue
                }
                val title = data.optString("rawInput").ifBlank { data.optString("text", "Attachment") }.lineSequence().first().take(80)
                val names = data.optJSONArray("files")?.objects().orEmpty().associate { it.getString("asset") to it.getString("name") }
                val refs = data.optJSONArray("assets") ?: continue
                for (i in 0 until refs.length()) {
                    val name = refs.getString(i)
                    if (assetName.matches(name)) {
                        val file = File(File(dir, "assets"), name)
                        if (file.isFile) add(DriveLibraryItem(title, names[name] ?: file.name, file))
                    }
                }
            }
        }
    }
    suspend fun disconnect() = run {
        if (WindowsIntegration.available) WindowsIntegration.driveCredential("forget",vault)
        grant = null; email.value = ""; store.setting("driveEmail","",true)
        status.value = "Disconnected from Google Drive."
    }
}

internal data class DriveLibraryItem(val title: String, val text: String, val file: File? = null)
