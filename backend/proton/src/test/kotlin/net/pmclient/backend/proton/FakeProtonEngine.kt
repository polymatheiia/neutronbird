package net.pmclient.backend.proton

/**
 * In-memory [ProtonEngine]: folders and per-label message lists are set by the test,
 * mutations are recorded in [calls].
 */
class FakeProtonEngine : ProtonEngine {
    var folders: List<ProtonFolder> = emptyList()
    val messages: MutableMap<String, List<ProtonMessageMeta>> = mutableMapOf()
    val rfc822: MutableMap<String, ByteArray> = mutableMapOf()
    val calls: MutableList<String> = mutableListOf()

    /** Ids passed to [fetchRfc822], in order. */
    val fetched: MutableList<String> = mutableListOf()

    var loginOutcome: LoginOutcome = LoginOutcome.Success("session")
    var resumeError: Exception? = null

    /** When set, [resume] reports this rotated session to the listener, as the real engine does. */
    var rotateOnResume: String? = null
    var fetchError: Exception? = null

    /** Thrown by [listMessages] when set. */
    var listError: Exception? = null

    /** Thrown by setRead, setStarred, move and delete when set. */
    var mutationError: Exception? = null
    var resumedSession: String? = null
    var listener: ((String) -> Unit)? = null
    var lastListLimit: Int? = null

    /** Thrown by [login] when set. */
    var loginError: Exception? = null
    var lastPassword: String? = null

    override fun login(username: String, password: String): LoginOutcome {
        calls += "login $username"
        lastPassword = password
        loginError?.let { throw it }
        return loginOutcome
    }

    override fun submitTotp(code: String): LoginOutcome {
        calls += "submitTotp $code"
        return loginOutcome
    }

    override fun resume(sessionJson: String) {
        calls += "resume $sessionJson"
        resumeError?.let { throw it }
        rotateOnResume?.let { listener?.invoke(it) }
        resumedSession = sessionJson
    }

    override fun setSessionListener(listener: (String) -> Unit) {
        this.listener = listener
    }

    override fun listFolders(): List<ProtonFolder> = folders

    override fun listMessages(labelId: String, limit: Int): List<ProtonMessageMeta> {
        listError?.let { throw it }
        lastListLimit = limit
        return messages[labelId].orEmpty().take(limit)
    }

    override fun fetchRfc822(messageId: String): ByteArray {
        fetched += messageId
        fetchError?.let { throw it }
        return rfc822[messageId] ?: error("no message $messageId")
    }

    override fun setRead(ids: List<String>, read: Boolean) {
        mutationError?.let { throw it }
        calls += "setRead $ids $read"
    }

    override fun setStarred(ids: List<String>, starred: Boolean) {
        mutationError?.let { throw it }
        calls += "setStarred $ids $starred"
    }

    override fun move(ids: List<String>, fromLabelId: String, toLabelId: String) {
        mutationError?.let { throw it }
        calls += "move $ids $fromLabelId $toLabelId"
    }

    override fun delete(ids: List<String>) {
        mutationError?.let { throw it }
        calls += "delete $ids"
    }
}
