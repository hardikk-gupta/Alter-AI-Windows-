package alter

import alter.sync.*
import com.example.data.AlterCard
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.nio.file.Files

class DriveSyncStoreTest {
    @Test fun reciprocalPhoneDesktopRoundTripKeepsIdsMediaAndUnknownFields() {
        val dir = Files.createTempDirectory("alter-reciprocal").toFile()
        try { Store(dir.toPath()).use { store ->
            val state = SyncCheckpoint(File(dir,"checkpoint.json")); val blobs = SyncBlobs(File(dir,"blobs"))
            val image = File(dir,"image.png").apply { writeText("synthetic canvas bytes") }
            val card = JSONObject().put("type","note").put("rawInput","Phone note").put("processedContent","Phone note")
                .put("timestamp",10).put("isDeleted",false).put("deletedTimestamp",JSONObject.NULL).put("mediaPath",blobs.add(image))
                .put("personalNotes","kept").put("canvasData","[{\"type\":\"BODY\",\"text\":\"rich block\"}]")
            val chat = JSONObject().put("title","Phone conversation").put("timestamp",20).put("messages",JSONArray().put(
                JSONObject().put("id","phone-message").put("sender","USER").put("text","hello").put("timestamp",20)))
            val phone = SyncReplica("phone"); phone.capture(mapOf("card/phone" to card,"chat/phone" to chat))
            val before = store.syncExport(state,blobs)
            val replica = state.replica.copy(); replica.capture(before,state.applied); replica.merge(phone)
            state.save(replica)
            store.syncApply(state,blobs,before,replica.materialize()) {}
            val after = store.syncExport(state,blobs); state.save(replica,after)
            assertEquals(1,store.cards().size); assertEquals(1,store.threads().size)
            assertEquals(listOf("user" to "hello"),store.messages(store.threads().single().id))
            assertEquals("kept",after.getValue("card/phone").getString("personalNotes"))
            assertEquals(SyncJson.canonical(JSONArray(card.getString("canvasData"))),SyncJson.canonical(JSONArray(after.getValue("card/phone").getString("canvasData"))))
            assertEquals("phone-message",after.getValue("chat/phone").getJSONArray("messages").getJSONObject(0).getString("id"))
            repeat(3) {
                val input = store.syncExport(state,blobs); val next = state.replica.copy(); next.capture(input,state.applied)
                state.save(next)
                store.syncApply(state,blobs,input,next.materialize()) {}; state.save(next,store.syncExport(state,blobs))
            }
            assertEquals(1,store.messages(store.threads().single().id).size)
            val saved = store.cards().single(); store.save(saved.copy(rawInput="Desktop edit",processedContent="Desktop edit"))
            val next = state.replica.copy(); next.capture(store.syncExport(state,blobs),state.applied); phone.merge(next)
            assertEquals("Desktop edit",phone.materialize().getValue("card/phone").getString("rawInput"))
            assertEquals(2,phone.materialize().filterKeys { it.startsWith("card/") || it.startsWith("chat/") }.size)
        } } finally { dir.deleteRecursively() }
    }
    @Test fun ownNewMessagesNeverDuplicateAndConcurrentLocalEditsAbortImport() {
        val dir = Files.createTempDirectory("alter-own-sync").toFile()
        try { Store(dir.toPath()).use { store ->
            store.save(AlterCard(type="note",rawInput="local",processedContent="local"))
            val thread = store.addMessage(null,"user","local chat")
            val state = SyncCheckpoint(File(dir,"checkpoint.json")); val blobs = SyncBlobs(File(dir,"blobs"))
            val before = store.syncExport(state,blobs); val next = state.replica.copy(); next.capture(before,state.applied)
            state.save(next)
            store.syncApply(state,blobs,before,next.materialize()) {}; state.save(next,store.syncExport(state,blobs))
            assertEquals(1,store.messages(thread).size)
            val snapshot = store.syncExport(state,blobs)
            store.save(store.cards().single().copy(rawInput="edited during network"))
            assertThrows(IllegalArgumentException::class.java) { store.syncApply(state,blobs,snapshot,next.materialize()) {} }
            assertEquals("edited during network",store.cards().single().rawInput)
        } } finally { dir.deleteRecursively() }
    }
    @Test fun provenanceFavoritesAndArchiveSurviveASecondPcAndRemoteUpdates() {
        val root = Files.createTempDirectory("alter-metadata-sync").toFile()
        try { Store(File(root,"first").toPath()).use { first -> Store(File(root,"second").toPath()).use { second ->
            first.save(AlterCard(type="note",rawInput="Title",processedContent="Saved note",source="Imported Markdown"))
            val thread = first.addMessage(null,"user","Saved conversation")
            first.updateThread(first.threads().single().copy(favorite=true,archived=true))
            val a = SyncCheckpoint(File(root,"first.json")); val b = SyncCheckpoint(File(root,"second.json"))
            val blobsA = SyncBlobs(File(root,"blobs-a")); val blobsB = SyncBlobs(File(root,"blobs-b"))
            val original = first.syncExport(a,blobsA); val replica = a.replica.copy(); replica.capture(original,a.applied); a.save(replica,original)
            val before = second.syncExport(b,blobsB); val merged = b.replica.copy(); merged.capture(before,b.applied); merged.merge(replica); b.save(merged)
            second.syncApply(b,blobsB,before,merged.materialize()) {}; b.save(merged,second.syncExport(b,blobsB))
            assertEquals("Imported Markdown",second.cards().single().source)
            assertTrue(second.threads().single().favorite); assertTrue(second.threads().single().archived)
            second.updateThread(second.threads().single().copy(favorite=false,archived=false))
            second.save(second.cards().single().copy(processedContent="Second PC edit"))
            val edits = second.syncExport(b,blobsB); val updated = b.replica.copy(); updated.capture(edits,b.applied)
            val beforeFirst = first.syncExport(a,blobsA); val inbound = a.replica.copy(); inbound.merge(updated); a.save(inbound)
            first.syncApply(a,blobsA,beforeFirst,inbound.materialize()) {}; a.save(inbound,first.syncExport(a,blobsA))
            assertEquals("Second PC edit",first.cards().single().processedContent)
            assertEquals("Imported Markdown",first.cards().single().source)
            assertFalse(first.threads().single().favorite); assertFalse(first.threads().single().archived)
            assertEquals(1,first.messages(thread).size)
            val phone = SyncReplica.parse("phone",inbound.json())
            val changedMetadata = phone.materialize().toMutableMap()
            val key = changedMetadata.keys.single { it.startsWith("card/") }
            changedMetadata[key] = JSONObject(changedMetadata.getValue(key).toString()).put("personalNotes","New phone detail")
            phone.capture(changedMetadata)
            val beforeMetadata = first.syncExport(a,blobsA); val newest = a.replica.copy(); newest.merge(phone); a.save(newest)
            first.syncApply(a,blobsA,beforeMetadata,newest.materialize()) {}; a.save(newest,first.syncExport(a,blobsA))
            assertEquals("New phone detail",first.cards().single().personalNotes)
            assertEquals("New phone detail",first.syncExport(a,blobsA).getValue(key).getString("personalNotes"))
            val reopened = SyncCheckpoint(File(root,"first.json"))
            assertEquals(SyncJson.canonical(JSONObject(a.applied)),SyncJson.canonical(JSONObject(first.syncExport(reopened,blobsA))))
        } } } finally { root.deleteRecursively() }
    }

}
