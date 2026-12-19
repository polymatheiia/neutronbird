package net.pmclient.backend.proton

import com.fsck.k9.backend.api.BackendFolder
import com.fsck.k9.backend.api.BackendFolder.MoreMessages
import com.fsck.k9.backend.api.BackendStorage
import com.fsck.k9.backend.api.SyncConfig
import com.fsck.k9.backend.api.SyncListener
import com.fsck.k9.mail.MessageDownloadState
import com.fsck.k9.mail.internet.MimeMessage
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import net.thunderbird.components.core.logging.Logger
import net.thunderbird.core.common.mail.Flag

private const val TAG = "ProtonSync"

/**
 * Syncs one folder: the newest `visibleLimit` messages of the Proton label are downloaded
 * when new, their flags refreshed when already present, and local messages no longer in the
 * label are removed.
 */
internal class CommandSync(
    private val backendStorage: BackendStorage,
    private val engineProvider: () -> ProtonEngine,
    private val logger: Logger,
) {

    @Suppress("TooGenericExceptionCaught")
    suspend fun sync(folderServerId: String, syncConfig: SyncConfig, listener: SyncListener) {
        listener.syncStarted(folderServerId)

        try {
            syncFolder(folderServerId, syncConfig, listener)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProtonAuthException) {
            listener.syncFailed(folderServerId, e.message, e)
        } catch (e: Exception) {
            // Network drops and engine bugs must end the sync visibly, not leave the folder "refreshing".
            listener.syncFailed(folderServerId, e.rootMessage(), e)
        }
    }

    private fun Throwable.rootMessage(): String =
        generateSequence(this) { it.cause }.last().message ?: message ?: javaClass.simpleName

    private suspend fun syncFolder(folderServerId: String, syncConfig: SyncConfig, listener: SyncListener) {
        val engine = engineProvider()
        val backendFolder = backendStorage.getFolder(folderServerId)

        // Same convention as IMAP: negative = account default, 0 = all messages.
        val visibleLimit = backendFolder.visibleLimit.let { if (it < 0) syncConfig.defaultVisibleLimit else it }
        // Listing pages by index, so mail arriving meanwhile can repeat a message on two pages.
        val remote = engine.listMessages(folderServerId, if (visibleLimit > 0) visibleLimit else Int.MAX_VALUE)
            .distinctBy { it.id }
        val localIds = backendFolder.getMessageServerIds()

        for (meta in remote) {
            if (meta.id in localIds) {
                if (updateFlags(backendFolder, meta)) {
                    listener.syncFlagChanged(folderServerId, meta.id)
                }
            } else if (download(engine, backendFolder, meta)) {
                listener.syncNewMessage(folderServerId, meta.id, isOldMessage = false)
            }
        }

        val removedIds = (localIds - remote.map { it.id }.toSet()).toList()
        backendFolder.destroyMessages(removedIds)
        for (id in removedIds) {
            listener.syncRemovedMessage(folderServerId, id)
        }

        val more = visibleLimit > 0 && remote.size == visibleLimit
        backendFolder.setMoreMessages(if (more) MoreMessages.TRUE else MoreMessages.FALSE)
        backendFolder.setLastChecked(System.currentTimeMillis())

        listener.syncFinished(folderServerId)
    }

    /**
     * Saves the message; a message that cannot be parsed is logged and skipped.
     * An invalid session or a network failure fails the whole sync instead.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun download(engine: ProtonEngine, backendFolder: BackendFolder, meta: ProtonMessageMeta): Boolean {
        try {
            val message = MimeMessage.parseMimeMessage(engine.fetchRfc822(meta.id).inputStream(), false, logger)
            message.uid = meta.id
            for ((flag, value) in meta.flags()) {
                message.setFlag(flag, value)
            }

            backendFolder.saveMessage(message, MessageDownloadState.FULL)
            return true
        } catch (e: Exception) {
            if (e is CancellationException || e is ProtonAuthException || e is IOException) throw e

            logger.warn(TAG, e) { "Skipping message ${meta.id}: ${e.message}" }
            return false
        }
    }

    private fun updateFlags(backendFolder: BackendFolder, meta: ProtonMessageMeta): Boolean {
        val local = backendFolder.getMessageFlags(meta.id)
        var changed = false

        for ((flag, value) in meta.flags()) {
            if ((flag in local) != value) {
                backendFolder.setMessageFlag(meta.id, flag, value)
                changed = true
            }
        }

        return changed
    }

    private fun ProtonMessageMeta.flags() = listOf(
        Flag.SEEN to !unread,
        Flag.FLAGGED to starred,
        Flag.ANSWERED to replied,
    )
}
