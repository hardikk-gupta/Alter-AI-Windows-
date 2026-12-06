package alter

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun AccountPanel(account: AccountSession?, change: (AccountSession?) -> Unit, drive: DriveDeviceSync) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DriveSyncPanel(drive)
        HorizontalDivider()
        Text("Account", style = MaterialTheme.typography.headlineSmall)
        Text(account?.label ?: "Using Alter as a local guest")
        for ((provider, title) in listOf("google.com" to "Google", "github.com" to "GitHub")) {
            val configured = DesktopAuth.configured(provider)
            Button(enabled = configured && job == null, onClick = {
                job = scope.launch {
                    status = "Opening $title sign-in…"
                    try {
                        change(DesktopAuth.signIn(provider, account) { message -> withContext(Dispatchers.Main) { status = message } })
                        status = if (account == null) "Signed in." else "Provider linked."
                    } catch (e: CancellationException) { status = "Sign-in cancelled."; throw e }
                    catch (e: Exception) { status = e.message ?: "Sign-in failed." }
                    finally { job = null }
                }
            }) { Text(if (!configured) "$title · setup required" else if (account == null) "Continue with $title" else "Link $title") }
        }
        if (status.isNotBlank()) Text(status)
        if (job != null) TextButton(onClick = { job?.cancel() }) { Text("Cancel sign-in") }
        if (account != null) TextButton(enabled = job == null, onClick = { change(null); status = "" }) { Text("Sign out") }
        Text("Workspace records stay on this PC. This sign-in lasts for the current session.")
    }
}

@Composable
internal fun DriveSyncPanel(drive: DriveDeviceSync) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(drive) { while (true) { delay(1000); revision++ } }
    @Suppress("UNUSED_VARIABLE") val observed = revision
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Google Drive sync", style = MaterialTheme.typography.headlineSmall)
        Text(drive.account?.email ?: "Sync your Personal workspace with Alter on phones and PCs.")
        fun run(action: suspend () -> Unit) {
            busy = true; error = ""
            scope.launch { try { action() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = if (e is org.json.JSONException) "Unreadable sync data." else e.message ?: "Google Drive sync failed." }
                finally { busy = false; revision++ } }
        }
        if (drive.account == null || (drive.account?.refresh.isNullOrBlank() && System.currentTimeMillis() >= (drive.account?.expires ?: 0))) {
            Button(enabled = !busy && DriveGoogleAuth.configured(), onClick = { run { drive.connect(DriveGoogleAuth.connect()) } }) {
                Text(if (DriveGoogleAuth.configured()) "Connect Google Drive" else "Google Drive · setup required")
            }
        }
        if (drive.account != null) {
            Row { Text("Sync phones & Windows"); Switch(checked = drive.enabled, enabled = !busy, onCheckedChange = { enabled -> run {
                drive.setEnabled(enabled); if (enabled) drive.sync()
            } }) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && drive.enabled, onClick = { run { drive.sync() } }) { Text("Sync now") }
                TextButton(enabled = !busy, onClick = { drive.disconnect(); revision++ }) { Text("Disconnect") }
            }
        }
        Text(error.ifBlank { drive.status }, style = MaterialTheme.typography.bodySmall)
        if (busy) LinearProgressIndicator()
    }
}
