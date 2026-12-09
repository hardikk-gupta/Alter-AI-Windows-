package alter

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun AccountPanel(account: AccountSession?, change: (AccountSession?) -> Unit) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        Text("This identity session lasts until you close Alter. Google Drive sync has its own connection.")
    }
}

@Composable
internal fun PersonalDrivePanel(drive: PersonalDrive) {
    val scope = rememberCoroutineScope()
    val email by drive.email.collectAsState()
    val busy by drive.busy.collectAsState()
    val status by drive.status.collectAsState()
    Text("Personal Google Drive", style = MaterialTheme.typography.titleLarge)
    Text(email.ifBlank { "Sync your personal workspace across phones and PCs." })
    var confirmCopy by remember { mutableStateOf(false) }
    fun connect(allowCopy: Boolean) {
        val config = if (drive.configured()) null else {
            val dialog = java.awt.FileDialog(null as java.awt.Frame?,
                "Choose the Desktop OAuth JSON for project $DRIVE_PROJECT_NUMBER", java.awt.FileDialog.LOAD)
            try { dialog.isVisible = true; dialog.files.firstOrNull() ?: return } finally { dialog.dispose() }
        }
        scope.launch { drive.connect(config, allowCopy) }
    }
    if (confirmCopy) AlertDialog(onDismissRequest = { confirmCopy = false },
        title = { Text("Copy Personal workspace to the phone’s Drive folder?") },
        text = { Text("This PC has earlier Drive sync history. Connecting will merge the current cards, chats, memories and attachments with the private folder for project $DRIVE_PROJECT_NUMBER. The original client can still access the previous Drive folder.") },
        confirmButton = { TextButton(onClick = { confirmCopy = false; connect(true) }) { Text("Copy and connect") } },
        dismissButton = { TextButton(onClick = { confirmCopy = false }) { Text("Cancel") } })
    if (email.isBlank()) Button(enabled = !busy, onClick = {
        if (drive.needsCopyConfirmation()) confirmCopy = true else connect(false)
    }) { Text("Connect Google Drive and sync") }
    else Row {
        TextButton(enabled = !busy, onClick = { scope.launch { drive.sync() } }) { Text("Sync now") }
        TextButton(enabled = !busy, onClick = { scope.launch { drive.disconnect() } }) { Text("Disconnect Drive") }
    }
    var showLibrary by remember { mutableStateOf(false) }
    TextButton(onClick = { showLibrary = true }) { Text("Synced memories and attachments") }
    if (showLibrary) DriveLibraryDialog(drive) { showLibrary = false }
    if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun DriveLibraryDialog(drive: PersonalDrive, dismiss: () -> Unit) {
    val revision by drive.revision.collectAsState()
    val items by produceState(emptyList<DriveLibraryItem>(), revision) {
        value = withContext(Dispatchers.IO) { drive.library() }
    }
    var error by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Synced memories and attachments") }, text = {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 430.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (items.isEmpty()) item { Text("No synced memories or attachments yet.") }
            items(items.size) { index ->
                val item = items[index]
                Text(item.title, style = MaterialTheme.typography.labelMedium)
                Text(item.text)
                item.file?.let { file ->
                    TextButton(onClick = {
                        val picker = javax.swing.JFileChooser()
                        picker.selectedFile = java.io.File(java.io.File(item.text).name)
                        if (picker.showSaveDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                            val target = picker.selectedFile
                            if (!target.exists() || javax.swing.JOptionPane.showConfirmDialog(null,
                                "Replace ${target.name}?", "Save attachment", javax.swing.JOptionPane.YES_NO_OPTION) == javax.swing.JOptionPane.YES_OPTION) {
                                runCatching { file.copyTo(target, overwrite = true) }.onFailure { error = "Could not save the attachment." }
                            }
                        }
                    }) { Text("Save a copy") }
                }
            }
            if (error.isNotEmpty()) item { Text(error) }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Done") } })
}
