package alter

import com.example.data.AlterCard
import java.nio.file.Files
import kotlin.test.*

class PersonalDriveTest {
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
