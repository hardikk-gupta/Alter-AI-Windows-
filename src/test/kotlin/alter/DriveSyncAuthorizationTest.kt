package alter

import com.example.data.AlterCard
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import java.nio.file.Files

class DriveSyncAuthorizationTest {
    @Test fun failedBackgroundRenewalReplacesOldStatusAndKeepsLocalData() = runBlocking {
        val directory = Files.createTempDirectory("alter-renew-failure")
        try { Store(directory).use { store ->
            store.save(AlterCard(type="note",rawInput="Local note",processedContent="Keep this note"))
            var renewals = 0
            val sync = DriveDeviceSync(store, refreshGoogle = { renewals++; error("synthetic provider failure") }, credentials = null)
            sync.connect(DriveAccount("synthetic-account","fixture@example.test","expired",0,"synthetic-refresh"))
            sync.setEnabled(true)
            val previous = sync.status
            val failure = try { sync.sync(); null } catch (e: IllegalStateException) { e }
            assertNotNull(failure)
            assertNotEquals(previous,sync.status)
            assertTrue(sync.status.contains("could not be renewed"))
            assertTrue(sync.status.contains("reconnect Google Drive"))
            assertEquals(1,renewals)
            assertEquals("Keep this note",store.cards().single().processedContent)
            assertEquals("synthetic-account",sync.account?.id)
            assertTrue(sync.enabled)
        } } finally { directory.toFile().deleteRecursively() }
    }
    @Test fun expiredPermissionWithoutRefreshShowsReconnectInsteadOfConnected() = runBlocking {
        val directory = Files.createTempDirectory("alter-renew-missing")
        try { Store(directory).use { store ->
            var renewals = 0
            val sync = DriveDeviceSync(store, refreshGoogle = { renewals++; error("Must not renew without a token") }, credentials = null)
            sync.connect(DriveAccount("synthetic-account","fixture@example.test","expired",0))
            sync.setEnabled(true)
            val failure = try { sync.sync(); null } catch (e: IllegalStateException) { e }
            assertNotNull(failure)
            assertEquals("Reconnect Google Drive to renew permission.",sync.status)
            assertEquals(0,renewals)
            assertTrue(store.cards().isEmpty())
        } } finally { directory.toFile().deleteRecursively() }
    }
}
