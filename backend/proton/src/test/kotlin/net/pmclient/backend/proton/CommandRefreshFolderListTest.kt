package net.pmclient.backend.proton

import app.k9mail.backend.testing.InMemoryBackendStorage
import assertk.assertThat
import assertk.assertions.containsExactlyInAnyOrder
import assertk.assertions.isEqualTo
import com.fsck.k9.mail.FolderType
import net.thunderbird.components.core.logging.testing.TestLogger
import org.junit.Test

class CommandRefreshFolderListTest {
    private val storage = InMemoryBackendStorage(TestLogger())
    private val engine = FakeProtonEngine()
    private val command = CommandRefreshFolderList(storage) { engine }

    private val inbox = ProtonFolder("0", "Inbox", ProtonFolderKind.SYSTEM, null)
    private val trash = ProtonFolder("3", "Trash", ProtonFolderKind.SYSTEM, null)
    private val work = ProtonFolder("w1", "Work", ProtonFolderKind.FOLDER, null)
    private val year = ProtonFolder("c1", "2026", ProtonFolderKind.FOLDER, "w1")
    private val receipts = ProtonFolder("r1", "Receipts", ProtonFolderKind.LABEL, null)

    @Test
    fun createsFoldersWithPathsAndTypes() {
        engine.folders = listOf(inbox, trash, work, year, receipts)

        val delimiter = command.refreshFolderList()

        assertThat(delimiter).isEqualTo("/")
        assertThat(storage.getFolderServerIds()).containsExactlyInAnyOrder("0", "3", "w1", "c1", "r1")
        assertFolder("0", "Inbox", FolderType.INBOX)
        assertFolder("3", "Trash", FolderType.TRASH)
        assertFolder("w1", "Work", FolderType.REGULAR)
        assertFolder("c1", "Work/2026", FolderType.REGULAR)
        assertFolder("r1", "Labels/Receipts", FolderType.REGULAR)
    }

    @Test
    fun deletesFoldersGoneFromServer() {
        engine.folders = listOf(inbox, trash, work, year, receipts)
        command.refreshFolderList()

        engine.folders = listOf(inbox, trash, work, year)
        command.refreshFolderList()

        assertThat(storage.getFolderServerIds()).containsExactlyInAnyOrder("0", "3", "w1", "c1")
    }

    @Test
    fun renamesFoldersRenamedOnServer() {
        engine.folders = listOf(inbox, work, year)
        command.refreshFolderList()

        engine.folders = listOf(inbox, work.copy(name = "Job"), year)
        command.refreshFolderList()

        assertFolder("w1", "Job", FolderType.REGULAR)
        assertFolder("c1", "Job/2026", FolderType.REGULAR)
    }

    private fun assertFolder(serverId: String, name: String, type: FolderType) {
        val folder = storage.getFolder(serverId)
        assertThat(folder.name).isEqualTo(name)
        assertThat(folder.type).isEqualTo(type)
    }
}
