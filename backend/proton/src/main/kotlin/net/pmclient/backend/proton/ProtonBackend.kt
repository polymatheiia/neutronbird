package net.pmclient.backend.proton

import com.fsck.k9.backend.api.Backend
import com.fsck.k9.backend.api.BackendPusher
import com.fsck.k9.backend.api.BackendPusherCallback
import com.fsck.k9.backend.api.BackendStorage
import com.fsck.k9.backend.api.SyncConfig
import com.fsck.k9.backend.api.SyncListener
import com.fsck.k9.mail.BodyFactory
import com.fsck.k9.mail.Message
import com.fsck.k9.mail.MessageDownloadState
import com.fsck.k9.mail.Part
import com.fsck.k9.mail.internet.MimeMessage
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.thunderbird.components.core.logging.Logger
import net.thunderbird.core.common.exception.MessagingException
import net.thunderbird.core.common.mail.Flag
import net.thunderbird.feature.mail.folder.api.FolderPathDelimiter

private const val NOT_SUPPORTED = "not supported by the Proton backend"
private const val SEND_NOT_SUPPORTED = "Sending is not supported for Proton accounts yet"

/** Flags that Proton keeps per message; the rest are local to Thunderbird. */
private val PROTON_FLAGS = setOf(Flag.SEEN, Flag.FLAGGED, Flag.ANSWERED)

/**
 * Thunderbird [Backend] for a Proton Mail account: folder sync, download, flags, move and
 * delete. Message server ids are Proton message ids, the same in every folder (label).
 */
@Suppress("TooManyFunctions")
class ProtonBackend(
    private val backendStorage: BackendStorage,
    private val sessions: ProtonSessionManager,
    private val logger: Logger,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : Backend {
    private val commandSync = CommandSync(backendStorage, sessions::engine, logger)
    private val commandRefreshFolderList = CommandRefreshFolderList(backendStorage, sessions::engine)

    override val supportsFlags: Boolean = true
    override val supportsExpunge: Boolean = false
    override val supportsMove: Boolean = true
    override val supportsCopy: Boolean = false
    override val supportsUpload: Boolean = false
    override val supportsTrashFolder: Boolean = true
    override val supportsSearchByDate: Boolean = false
    override val supportsFolderSubscriptions: Boolean = false
    override val isPushCapable: Boolean = false

    override fun refreshFolderList(): FolderPathDelimiter = commandRefreshFolderList.refreshFolderList()

    override fun sync(folderServerId: String, syncConfig: SyncConfig, listener: SyncListener) =
        runBlocking(ioDispatcher) {
            commandSync.sync(folderServerId, syncConfig, listener)
        }

    override fun downloadMessage(syncConfig: SyncConfig, folderServerId: String, messageServerId: String) =
        runBlocking(ioDispatcher) {
            download(folderServerId, messageServerId)
        }

    override suspend fun downloadCompleteMessage(folderServerId: String, messageServerId: String) =
        withContext(ioDispatcher) {
            download(folderServerId, messageServerId)
        }

    override fun setFlag(folderServerId: String, messageServerIds: List<String>, flag: Flag, newState: Boolean) {
        when (flag) {
            Flag.SEEN -> remote { setRead(messageServerIds, newState) }
            Flag.FLAGGED -> remote { setStarred(messageServerIds, newState) }
            else -> Unit
        }
    }

    /** Marks the whole folder read on the server, including messages older than the local window. */
    override fun markAllAsRead(folderServerId: String) {
        remote {
            val unreadIds = listMessages(folderServerId, Int.MAX_VALUE).filter { it.unread }.map { it.id }
            if (unreadIds.isNotEmpty()) setRead(unreadIds, true)
        }
    }

    override fun deleteMessages(folderServerId: String, messageServerIds: List<String>) {
        remote { delete(messageServerIds) }
    }

    /** Empties the folder on the server, including messages older than the local window. */
    override fun deleteAllMessages(folderServerId: String) {
        remote { delete(listMessages(folderServerId, Int.MAX_VALUE).map { it.id }) }
    }

    override fun moveMessages(
        sourceFolderServerId: String,
        targetFolderServerId: String,
        messageServerIds: List<String>,
    ): Map<String, String> {
        remote { move(messageServerIds, sourceFolderServerId, targetFolderServerId) }
        return messageServerIds.withUnchangedIds()
    }

    override fun moveMessagesAndMarkAsRead(
        sourceFolderServerId: String,
        targetFolderServerId: String,
        messageServerIds: List<String>,
    ): Map<String, String> {
        remote {
            move(messageServerIds, sourceFolderServerId, targetFolderServerId)
            setRead(messageServerIds, true)
        }
        return messageServerIds.withUnchangedIds()
    }

    override fun search(
        folderServerId: String,
        query: String?,
        requiredFlags: Set<Flag>?,
        forbiddenFlags: Set<Flag>?,
        performFullTextSearch: Boolean,
    ): List<String> = emptyList()

    override fun findByMessageId(folderServerId: String, messageId: String): String? = null

    override fun createPusher(callback: BackendPusherCallback): BackendPusher = NoOpPusher

    override fun downloadMessageStructure(folderServerId: String, messageServerId: String) = unsupported()

    override fun expunge(folderServerId: String) = unsupported()

    override fun copyMessages(
        sourceFolderServerId: String,
        targetFolderServerId: String,
        messageServerIds: List<String>,
    ): Map<String, String> = unsupported()

    override fun fetchPart(folderServerId: String, messageServerId: String, part: Part, bodyFactory: BodyFactory) =
        unsupported()

    override fun uploadMessage(folderServerId: String, message: Message): String = unsupported()

    /** A permanent failure: the outbox shows the message instead of retrying or crashing. */
    override fun sendMessage(message: Message): Unit =
        throw MessagingException(SEND_NOT_SUPPORTED, isPermanentFailure = true)

    /** Replaces the local copy with the full message, keeping its Proton flags. */
    private suspend fun download(folderServerId: String, messageServerId: String) {
        val backendFolder = backendStorage.getFolder(folderServerId)
        val bytes = remote { fetchRfc822(messageServerId) }

        val message = MimeMessage.parseMimeMessage(bytes.inputStream(), false, logger)
        message.uid = messageServerId
        for (flag in backendFolder.getMessageFlags(messageServerId) intersect PROTON_FLAGS) {
            message.setFlag(flag, true)
        }

        backendFolder.saveMessage(message, MessageDownloadState.FULL)
    }

    /**
     * Runs [block] on the started engine. Failures become [MessagingException]s, which the
     * pending-command queue understands: an invalid session or a transport failure is retried
     * later, any other server error drops the command (the next sync restores server state).
     */
    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> remote(block: ProtonEngine.() -> T): T {
        try {
            return sessions.engine().block()
        } catch (e: Exception) {
            throw e.toMessagingException()
        }
    }

    private fun Exception.toMessagingException(): Exception = when (this) {
        is CancellationException, is MessagingException -> this
        is ProtonAuthException, is IOException, is SessionCipherException -> MessagingException(message, this)
        else -> MessagingException(message, isPermanentFailure = true, cause = this)
    }

    /** A message keeps its Proton id when it moves: the id is the same in every folder. */
    private fun List<String>.withUnchangedIds(): Map<String, String> = associateWith { it }

    private fun unsupported(): Nothing = throw UnsupportedOperationException(NOT_SUPPORTED)

    private object NoOpPusher : BackendPusher {
        override fun start() = Unit
        override fun updateFolders(folderServerIds: Collection<String>) = Unit
        override fun stop() = Unit
        override fun reconnect() = Unit
    }
}
