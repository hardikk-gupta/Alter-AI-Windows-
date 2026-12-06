package alter

import alter.sync.*
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import java.nio.file.Files

class SyncReplicaTest {
    private fun value(text: String) = JSONObject().put("text",text)
    @Test fun offlineEditsConvergeAndPreserveBothVersions() {
        val phone = SyncReplica("phone"); phone.capture(mapOf("card/a" to value("first")))
        val pc = SyncReplica.parse("pc",phone.json())
        phone.capture(mapOf("card/a" to value("phone edit")))
        pc.capture(mapOf("card/a" to value("pc edit")))
        val a = phone.copy(); a.merge(pc)
        val b = pc.copy(); b.merge(phone)
        assertEquals(SyncJson.canonical(a.json()), SyncJson.canonical(b.json()))
        assertEquals(setOf("phone edit","pc edit"),a.materialize().values.map { it.getString("text") }.toSet())
        a.merge(b); assertEquals(2,a.materialize().size)
    }
    @Test fun sequentialEditsAndDeletionUseCausalityNotDeviceTime() {
        val phone = SyncReplica("phone"); phone.capture(mapOf("card/a" to value("first")))
        val pc = SyncReplica.parse("pc",phone.json()); pc.capture(mapOf("card/a" to value("second")))
        phone.merge(pc); assertEquals("second",phone.materialize().getValue("card/a").getString("text"))
        pc.capture(emptyMap()); phone.merge(pc); assertTrue(phone.materialize().isEmpty())
        val stale = SyncReplica("old"); stale.merge(phone); stale.merge(SyncReplica.parse("x",pc.json()))
        assertTrue(stale.materialize().isEmpty())
    }
    @Test fun concurrentDeletionKeepsTheEditedCopy() {
        val a = SyncReplica("a"); a.capture(mapOf("chat/x" to value("first")))
        val b = SyncReplica.parse("b",a.json()); a.capture(emptyMap()); b.capture(mapOf("chat/x" to value("offline reply")))
        a.merge(b); assertEquals("offline reply",a.materialize().getValue("chat/x").getString("text"))
    }
    @Test fun restoredCheckpointKeepsStableIdsAndPendingChanges() {
        val dir = Files.createTempDirectory("alter-sync-test").toFile()
        try {
            val file = java.io.File(dir,"checkpoint.json"); val state = SyncCheckpoint(file)
            val key = state.key("card","1"); val next = state.replica.copy(); next.capture(mapOf(key to value("new")))
            state.save(next)
            val restored = SyncCheckpoint(file)
            assertEquals(key,restored.key("card","1")); assertEquals("new",restored.replica.materialize().getValue(key).getString("text"))
            assertTrue(restored.applied.isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun threeReplicasConvergeRegardlessOfMergeOrder() {
        val base = SyncReplica("base"); base.capture(mapOf("card/a" to value("original")))
        val replicas = listOf("a","b","c").map { id -> SyncReplica.parse(id,base.json()).apply { capture(mapOf("card/a" to value(id))) } }
        val left = base.copy(); replicas.forEach(left::merge)
        val right = base.copy(); replicas.reversed().forEach(right::merge)
        assertEquals(SyncJson.canonical(left.json()),SyncJson.canonical(right.json()))
        assertEquals(3,left.materialize().size)
    }
    @Test fun mediaRemapsNestedCanvasJsonAndRejectsCorruption() {
        val dir = Files.createTempDirectory("alter-media-test").toFile()
        try {
            val source = java.io.File(dir,"image.png").apply { writeText("synthetic test bytes") }
            val blobs = SyncBlobs(java.io.File(dir,"blobs"))
            val input = JSONObject().put("canvasData",JSONObject().put("image",source.absolutePath).toString()).put("rawInput","{plain text")
            val portable = blobs.portable(input,listOf(dir)); assertFalse(portable.toString().contains(source.absolutePath))
            val local = blobs.localize(portable)
            assertEquals("synthetic test bytes",java.io.File(JSONObject(local.getString("canvasData")).getString("image")).readText())
            val ref = blobs.references(mapOf("card/a" to portable)).single()
            java.io.File(blobs.directory,ref.substringAfter(':').substringBefore('.')).writeText("corrupt")
            assertThrows(IllegalArgumentException::class.java) { blobs.localize(portable) }
        } finally { dir.deleteRecursively() }
    }
}
