package net.pmclient.backend.proton

import com.fsck.k9.backend.api.SyncListener

/** Records the per-message and terminal sync events as short strings, e.g. `"new m1"`. */
class RecordingSyncListener : SyncListener {
    val events: MutableList<String> = mutableListOf()
    var failure: Pair<String, Exception?>? = null

    override fun syncStarted(folderServerId: String) = Unit
    override fun syncAuthenticationSuccess() = Unit
    override fun syncHeadersStarted(folderServerId: String) = Unit
    override fun syncHeadersProgress(folderServerId: String, completed: Int, total: Int) = Unit
    override fun syncHeadersFinished(folderServerId: String, totalMessagesInMailbox: Int, numNewMessages: Int) = Unit
    override fun syncProgress(folderServerId: String, completed: Int, total: Int) = Unit
    override fun folderStatusChanged(folderServerId: String) = Unit

    override fun syncNewMessage(folderServerId: String, messageServerId: String, isOldMessage: Boolean) {
        events += "new $messageServerId"
    }

    override fun syncRemovedMessage(folderServerId: String, messageServerId: String) {
        events += "removed $messageServerId"
    }

    override fun syncFlagChanged(folderServerId: String, messageServerId: String) {
        events += "flags $messageServerId"
    }

    override fun syncFinished(folderServerId: String) {
        events += "finished"
    }

    override fun syncFailed(folderServerId: String, message: String, exception: Exception?) {
        events += "failed $message"
        failure = message to exception
    }
}
