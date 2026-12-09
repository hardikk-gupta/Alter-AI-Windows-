package alter

import com.example.data.AlterCard
import java.nio.file.Files
import org.json.JSONObject
import alter.sync.objects
import kotlin.test.*

class PersonalDriveTest {
    @Test fun onlyDesktopRegistrationFromPhoneProjectCanConnect() {
        val validId = "1044495271078-example.apps.googleusercontent.com"
        val file = Files.createTempFile("alter-oauth-test", ".json").toFile()
        try {
            val config = JSONObject().put("client_id", validId).put("client_secret", "synthetic")
            file.writeText(JSONObject().put("installed", config).toString())
            assertEquals(validId, GoogleDesktopClient.fromFile(file).id)
            file.writeText(JSONObject().put("web", config).toString())
            assertFailsWith<IllegalArgumentException> { GoogleDesktopClient.fromFile(file) }
            for (invalid in listOf("908052146043-example.apps.googleusercontent.com", validId + ".example", "1044495271078-.apps.googleusercontent.com")) {
                assertFailsWith<IllegalArgumentException> { GoogleDesktopClient(invalid, "synthetic") }
            }
            assertFailsWith<IllegalArgumentException> { GoogleDesktopClient(validId, " ") }
        } finally { file.delete() }
    }

    @Test fun switchingDriveProjectsRequiresConsentAndOnlyCopiesCurrentRecords() {
        val directory = Files.createTempDirectory("alter-drive-project-test")
        try {
            Store(directory).use { store ->
                val drive = PersonalDrive(store)
                assertFalse(drive.needsCopyConfirmation())
                store.save(AlterCard(type = "note", rawInput = "Current note", processedContent = "Live text"))
                store.driveTransaction("same-account") { records ->
                    records.state.reconcile(records.snapshot(), emptyList())
                    records.state.markSeen(setOf("older-folder-batch"))
                    records.state.json.put("oauthProject", "908052146043")
                }
                assertTrue(drive.needsCopyConfirmation())
                for (existingGrant in listOf(false, true)) {
                    assertFailsWith<IllegalStateException> {
                        store.driveTransaction("same-account") { it.state.bindDriveProject(existingGrant = existingGrant) }
                    }
                }
                store.driveTransaction("same-account") { records ->
                    assertTrue(records.state.pending.length() > 0)
                    records.state.bindDriveProject(allowCopy = true)
                    assertEquals(0, records.state.pending.length())
                    assertEquals(setOf("older-folder-batch"), records.state.unseen(setOf("older-folder-batch")))
                }
            }
            Store(directory).use { store ->
                assertFalse(PersonalDrive(store).needsCopyConfirmation())
                store.driveTransaction("same-account") { records ->
                    records.state.bindDriveProject(existingGrant = true)
                    assertTrue(records.reconcile(emptyList()).isEmpty())
                    val event = records.state.pending.objects().single()
                    assertEquals("Live text", event.getJSONObject("data").getString("processedContent"))
                    assertEquals(1L, event.getLong("n"))
                    records.state.acknowledged(records.state.pending)
                    assertTrue(records.reconcile(emptyList()).isEmpty())
                    assertEquals(0, records.state.pending.length())
                }
                assertFailsWith<IllegalArgumentException> { store.driveTransaction("different-account") { it.state.bindDriveProject(true) } }
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun reconnectingLegacyProfileDoesNotResurrectRemotelyDeletedNote() {
        val directory = Files.createTempDirectory("alter-drive-legacy")
        try {
            Store(directory).use { store ->
                store.save(AlterCard(type = "note", rawInput = "Draft", processedContent = "Previous value"))
                val key = store.driveTransaction("account") { records ->
                    records.state.reconcile(records.snapshot(), emptyList())
                    val wire = records.state.pending.objects().single().getString("key")
                    records.state.acknowledged(records.state.pending)
                    wire
                }
                store.driveTransaction("account") { records ->
                    records.state.bindDriveProject(allowCopy = true)
                    val deletion = JSONObject().put("key", key).put("actor", "phone").put("n", 2).put("data", JSONObject.NULL)
                    records.apply(records.reconcile(listOf(deletion)))
                    assertEquals(0, records.state.pending.length())
                }
                assertTrue(store.cards().isEmpty())
            }
        } finally { directory.toFile().deleteRecursively() }
    }

    @Test fun deletedSyncedIdentitiesSurviveRestart() {
        val dir = Files.createTempDirectory("alter-drive-identities")
        val card = org.json.JSONObject().put("type", "note").put("rawInput", "Portable note")
            .put("processedContent", "First version").put("isDeleted", false).put("timestamp", 1L)
        try {
            val deletedThread = Store(dir).use { store ->
                store.driveTransaction("account") { records ->
                    records.apply(mapOf("thread/from-phone" to org.json.JSONObject().put("title", "Empty chat"),
                        "card/from-phone" to card))
                }
                val id = store.threads().single().id
                store.deleteThread(id)
                store.driveTransaction("account") { records -> records.apply(mapOf("card/from-phone" to null)) }
                id
            }
            Store(dir).use { store ->
                val newThread = store.addMessage(null, "user", "New conversation")
                assertNotEquals(deletedThread, newThread)
                store.driveTransaction("account") { records ->
                    assertNotEquals("from-phone", records.state.ids.wire("thread", newThread.toString()))
                    records.apply(mapOf("card/from-phone" to card.put("processedContent", "Later edit")))
                }
                assertEquals("Later edit", store.cards().single().processedContent)
            }
        } finally { dir.toFile().deleteRecursively() }
    }

    @Test fun divergentOfflineCardEditsKeepBothVersionsAfterRetry() {
        fun record(text: String) = org.json.JSONObject().put("rawInput", "Draft").put("processedContent", text)
        val key = "card/example"
        val state = alter.sync.SyncState(org.json.JSONObject().put("actor", "pc-one"))
        state.reconcile(mapOf(key to record("Original")), emptyList())
        state.acknowledged(state.pending)
        val remote = org.json.JSONObject().put("key", key).put("actor", "pc-two").put("n",2).put("data",record("Remote edit"))
        val local = mutableMapOf(key to record("Local edit"))
        val changes = state.reconcile(local, listOf(remote))
        val conflict = changes.entries.single()
        assertNotEquals(key, conflict.key)
        assertEquals("Remote edit", conflict.value!!.getString("processedContent"))
        local[conflict.key] = conflict.value!!
        state.acknowledged(state.pending)
        assertTrue(state.reconcile(local, listOf(remote)).isEmpty())
        assertEquals(0, state.pending.length())
    }

    @Test fun personalDriveRoundTrip() {
        val external = System.getenv("ALTER_DRIVE_FIXTURE")
        val python = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
        val fixture = if (external == null) ProcessBuilder(python,"scripts/drive_sync_fixture.py").start() else null
        val endpoint = external ?: fixture!!.inputStream.bufferedReader().readLine()
        val root = Files.createTempDirectory("alter-drive-pc")
        try { Store(root.resolve("one")).use { store ->
            val drive = PersonalDrive(store)
            fun sync() = drive.exchange("fixture-account","fixture",endpoint)
            when (System.getenv("ALTER_DRIVE_PHASE").orEmpty()) {
                "edit" -> {
                    sync()
                    val card = store.cards().single { it.rawInput == "Shared sketch" }
                    assertEquals("First draft",card.processedContent)
                    assertEquals("synthetic image bytes",java.io.File(card.mediaPath!!).readText())
                    assertTrue(drive.library().any { it.text == "I prefer short answers." })
                    assertTrue(drive.library().any { it.text == "sketch.png" && it.file != null })
                    assertTrue(store.driveDirectory.resolve("assets").listFiles()!!.any { it.readText() == "synthetic image bytes" })
                    val thread = store.threads().single()
                    assertTrue(store.messages(thread.id).single().second.contains("[Card #${card.id}:"))
                    store.save(card.copy(processedContent="Edited on Windows")); store.addMessage(thread.id,"assistant","Checked the sketch.")
                    store.delete(store.cards().single { it.rawInput == "Review notes" }.id)
                    sync(); sync()
                }
                "verify" -> {
                    sync()
                    assertEquals("Edited on second phone",store.cards().single().processedContent)
                    val thread = store.threads().single()
                    assertEquals(2,store.messages(thread.id).size)
                    store.deleteThread(thread.id); sync()
                }
                else -> {
                    store.save(AlterCard(type="note",rawInput="From PC",processedContent="Hello",source="Chat draft")); sync()
                    Store(root.resolve("two")).use { second ->
                        val other = PersonalDrive(second)
                        other.exchange("fixture-account","fixture",endpoint)
                        val card = second.cards().single()
                        assertEquals("Chat draft", card.source)
                        second.save(card.copy(processedContent="Another PC")); other.exchange("fixture-account","fixture",endpoint)
                        sync(); assertEquals("Another PC",store.cards().single().processedContent)
                        assertFails { other.exchange("wrong-account","fixture",endpoint) }
                    }
                }
            }
        } } finally { fixture?.destroy(); root.toFile().deleteRecursively() }
    }
}
