package net.pmclient.backend.proton

/**
 * The Proton Mail engine as seen by the backend. Implemented in the app on top of the
 * gomobile engine; tests use a fake. All calls block and may throw.
 */
interface ProtonEngine {
    fun login(username: String, password: String): LoginOutcome

    fun submitTotp(code: String): LoginOutcome

    /** Resumes a stored session; throws [ProtonAuthException] when it is no longer valid. */
    fun resume(sessionJson: String)

    /** [listener] receives every new session JSON (refresh tokens rotate). */
    fun setSessionListener(listener: (String) -> Unit)

    fun listFolders(): List<ProtonFolder>

    /** Up to [limit] messages of [labelId], newest first. */
    fun listMessages(labelId: String, limit: Int): List<ProtonMessageMeta>

    fun fetchRfc822(messageId: String): ByteArray

    fun setRead(ids: List<String>, read: Boolean)

    fun setStarred(ids: List<String>, starred: Boolean)

    fun move(ids: List<String>, fromLabelId: String, toLabelId: String)

    /** Deletes permanently. */
    fun delete(ids: List<String>)
}

sealed interface LoginOutcome {
    data class Success(val sessionJson: String) : LoginOutcome

    /** The user must solve the challenge at [url], then log in again. */
    data class HumanVerificationRequired(val url: String) : LoginOutcome

    data object TotpRequired : LoginOutcome
}

/** The Proton session is invalid and an interactive login is needed. */
class ProtonAuthException(override val message: String) : Exception(message)
