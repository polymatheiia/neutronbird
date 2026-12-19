package net.pmclient.backend.proton

import app.k9mail.backend.testing.InMemoryBackendStorage
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.containsOnly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNotNull
import com.fsck.k9.backend.api.BackendFolder
import com.fsck.k9.backend.api.BackendFolder.MoreMessages
import com.fsck.k9.backend.api.BackendStorage
import com.fsck.k9.backend.api.FolderInfo
import com.fsck.k9.backend.api.SyncConfig
import com.fsck.k9.backend.api.SyncConfig.ExpungePolicy
import com.fsck.k9.backend.api.updateFolders
import com.fsck.k9.mail.FolderType
import com.fsck.k9.mail.internet.BinaryTempFileBody
import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import net.thunderbird.components.core.logging.testing.TestLogger
import net.thunderbird.core.common.mail.Flag
import org.junit.Before
import org.junit.Test

class CommandSyncTest {
    private val storage = InMemoryBackendStorage(TestLogger())
    private val engine = FakeProtonEngine()
    private val listener = RecordingSyncListener()
    private val checkedAt = mutableListOf<Long>()
    private val command = CommandSync(recordingLastChecked(storage), { engine }, TestLogger())

    @Before
    fun setUp() {
        BinaryTempFileBody.setTempDirectory(File(System.getProperty("java.io.tmpdir")))
        storage.updateFolders { createFolders(listOf(FolderInfo(INBOX, "Inbox", FolderType.INBOX))) }
    }

    @Test
    fun newMessagesSaved() = runTest {
        remote(meta("m1"), meta("m2"), meta("m3"))

        sync()

        assertThat(folder().getMessageServerIds()).containsExactlyInAnyOrder("m1", "m2", "m3")
        assertThat(listener.events.filter { it.startsWith("new ") })
            .containsExactly("new m1", "new m2", "new m3")
        assertThat(listener.events.last()).isEqualTo("finished")
    }

    @Test
    fun newMessagesGetRemoteFlags() = runTest {
        remote(meta("m1", unread = false, starred = true, replied = true), meta("m2"))

        sync()

        assertThat(folder().getMessageFlags("m1")).containsOnly(
            Flag.SEEN,
            Flag.FLAGGED,
            Flag.ANSWERED,
            Flag.X_DOWNLOADED_FULL,
        )
        assertThat(folder().getMessageFlags("m2")).containsOnly(Flag.X_DOWNLOADED_FULL)
    }

    @Test
    fun flagsRefreshedForExisting() = runTest {
        remote(meta("m1"))
        sync()
        listener.events.clear()

        remote(meta("m1", unread = false, starred = true))
        sync()

        assertThat(folder().getMessageFlags("m1")).containsOnly(Flag.SEEN, Flag.FLAGGED, Flag.X_DOWNLOADED_FULL)
        assertThat(listener.events).containsExactly("flags m1", "finished")
    }

    @Test
    fun removedMessagesDestroyed() = runTest {
        remote(meta("m1"), meta("m2"))
        sync()
        listener.events.clear()

        remote(meta("m2"))
        sync()

        assertThat(folder().getMessageServerIds()).containsOnly("m2")
        assertThat(listener.events).containsExactly("removed m1", "finished")
    }

    @Test
    fun respectsVisibleLimit() = runTest {
        folder().visibleLimit = 2
        remote(meta("m1"), meta("m2"), meta("m3"))

        sync()

        assertThat(engine.lastListLimit).isEqualTo(2)
        assertThat(folder().getMessageServerIds()).containsExactlyInAnyOrder("m1", "m2")
        assertThat(folder().getMoreMessages()).isEqualTo(MoreMessages.TRUE)
    }

    @Test
    fun fewerThanVisibleLimitMeansNoMoreMessages() = runTest {
        remote(meta("m1"))

        sync()

        assertThat(folder().getMoreMessages()).isEqualTo(MoreMessages.FALSE)
    }

    @Test
    fun negativeVisibleLimitUsesDefault() = runTest {
        folder().visibleLimit = -1

        sync()

        assertThat(engine.lastListLimit).isEqualTo(DEFAULT_VISIBLE_LIMIT)
    }

    @Test
    fun zeroVisibleLimitSyncsAll() = runTest {
        folder().visibleLimit = 0
        remote(meta("m1"), meta("m2"))

        sync()

        assertThat(engine.lastListLimit).isEqualTo(Int.MAX_VALUE)
        assertThat(folder().getMessageServerIds()).containsExactlyInAnyOrder("m1", "m2")
        assertThat(folder().getMoreMessages()).isEqualTo(MoreMessages.FALSE)
    }

    @Test
    fun oneBadMessageDoesNotAbort() = runTest {
        remote(meta("m1"), meta("m2"), meta("m3"))
        engine.rfc822.remove("m2")

        sync()

        assertThat(folder().getMessageServerIds()).containsExactlyInAnyOrder("m1", "m3")
        assertThat(listener.events.last()).isEqualTo("finished")
        assertThat(listener.events.map { it.substringBefore(' ') }).doesNotContain("failed")
    }

    @Test
    fun authErrorDuringFetchFailsSync() = runTest {
        remote(meta("m1"))
        engine.fetchError = ProtonAuthException("Proton session expired")

        sync()

        assertThat(listener.events).containsExactly("failed Proton session expired")
        assertThat(folder().getMessageServerIds()).isEmpty()
    }

    @Test
    fun ioErrorWhileListingFailsSync() = runTest {
        engine.listError = IOException("PMNET: offline")

        sync()

        assertThat(listener.events).containsExactly("failed PMNET: offline")
    }

    @Test
    fun unexpectedErrorWhileListingFailsSync() = runTest {
        engine.listError = IllegalStateException("engine bug")

        sync()

        assertThat(listener.events).containsExactly("failed engine bug")
        assertThat(listener.failure?.second).isNotNull()
    }

    @Test
    fun ioErrorDuringFetchFailsSyncWithoutMarkingChecked() = runTest {
        remote(meta("m1"), meta("m2"))
        engine.fetchError = IOException("PMNET: connection lost")

        sync()

        assertThat(listener.events).containsExactly("failed PMNET: connection lost")
        assertThat(listener.events).doesNotContain("finished")
        assertThat(checkedAt).isEmpty()
        assertThat(folder().getMessageServerIds()).isEmpty()
    }

    @Test
    fun duplicateIdsInListingAreSavedOnce() = runTest {
        // Paging by index while mail arrives can list the same message on two pages.
        remote(meta("m1"), meta("m2"), meta("m1"))

        sync()

        assertThat(folder().getMessageServerIds()).containsExactlyInAnyOrder("m1", "m2")
        assertThat(listener.events.filter { it.startsWith("new ") }).containsExactly("new m1", "new m2")
        assertThat(engine.fetched).containsExactly("m1", "m2")
    }

    /** Wraps [delegate] so the tests can see whether a sync stamped a folder as checked. */
    private fun recordingLastChecked(delegate: BackendStorage) = object : BackendStorage by delegate {
        override fun getFolder(folderServerId: String): BackendFolder {
            val folder = delegate.getFolder(folderServerId)

            return object : BackendFolder by folder {
                override fun setLastChecked(timestamp: Long) {
                    checkedAt += timestamp
                    folder.setLastChecked(timestamp)
                }
            }
        }
    }

    private suspend fun sync() = command.sync(INBOX, syncConfig, listener)

    private fun folder() = storage.getFolder(INBOX)

    private fun remote(vararg metas: ProtonMessageMeta) {
        engine.messages[INBOX] = metas.toList()
        for (m in metas) engine.rfc822[m.id] = rfc822(m.id)
    }

    private fun meta(id: String, unread: Boolean = true, starred: Boolean = false, replied: Boolean = false) =
        ProtonMessageMeta(id, time = 1_764_835_200, unread = unread, starred = starred, replied = replied)

    private fun rfc822(id: String): ByteArray =
        (
            "From: Sender <sender@example.org>\r\n" +
                "To: user@proton.me\r\n" +
                "Subject: $id\r\n" +
                "Date: Thu, 04 Dec 2025 09:00:00 +0000\r\n" +
                "Message-ID: <$id@example.org>\r\n" +
                "Content-Type: text/plain; charset=utf-8\r\n" +
                "\r\n" +
                "body of $id\r\n"
            ).toByteArray()

    private companion object {
        const val INBOX = "0"
        const val DEFAULT_VISIBLE_LIMIT = 25

        val syncConfig = SyncConfig(
            expungePolicy = ExpungePolicy.MANUALLY,
            earliestPollDate = null,
            syncRemoteDeletions = true,
            maximumAutoDownloadMessageSize = 0,
            defaultVisibleLimit = DEFAULT_VISIBLE_LIMIT,
            syncFlags = emptySet(),
        )
    }
}
