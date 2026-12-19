package net.pmclient.backend.proton

import com.fsck.k9.backend.api.BackendStorage
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

private const val SESSION_KEY = "proton.session"
private const val ENCRYPTED_PREFIX = "v1:"
private const val SESSION_EXPIRED = "Proton session expired: remove and re-add the account"

/**
 * Owns one account's engine and its session. The engine is started once: from the stored
 * session, else the session handed over by account setup ([pendingSessions]). Every session the
 * engine reports (refresh tokens rotate) is persisted in [storage].
 *
 * The session is stored only encrypted with [cipher], as `v1:` + Base64 of the ciphertext. A
 * stored value that cannot be decrypted is treated as no session for this start and is left
 * untouched.
 *
 * A failure that needs the user ([ProtonAuthException]) is remembered and rethrown without
 * contacting the server again; other failures (network) are retried on the next call.
 */
class ProtonSessionManager(
    private val storage: BackendStorage,
    private val username: String,
    private val cipher: SessionCipher,
    private val pendingSessions: PendingSessions,
    private val engineFactory: () -> ProtonEngine,
) {
    private sealed interface State {
        data object New : State
        data class Created(val engine: ProtonEngine) : State
        data class Ready(val engine: ProtonEngine) : State
        data class Failed(val exception: ProtonAuthException) : State
    }

    private var state: State = State.New

    @Synchronized
    fun engine(): ProtonEngine {
        val engine = when (val current = state) {
            is State.Ready -> return current.engine
            is State.Failed -> throw current.exception
            is State.Created -> current.engine
            State.New -> createEngine()
        }

        try {
            start(engine)
        } catch (e: ProtonAuthException) {
            state = State.Failed(e)
            throw e
        }

        state = State.Ready(engine)
        return engine
    }

    private fun createEngine(): ProtonEngine {
        val engine = engineFactory()
        engine.setSessionListener(::persist)
        state = State.Created(engine)
        return engine
    }

    private fun start(engine: ProtonEngine) {
        readStoredSession()?.let { stored ->
            if (tryResume(engine, stored)) return
        }

        pendingSessions.take(username)?.let { pending ->
            // Persisted before resuming: the resume rotates the token and reports the new session.
            persist(pending)
            if (tryResume(engine, pending)) return
        }

        throw ProtonAuthException(SESSION_EXPIRED)
    }

    /** False when the server rejected [sessionJson]; transport errors propagate. */
    private fun tryResume(engine: ProtonEngine, sessionJson: String): Boolean {
        return try {
            engine.resume(sessionJson)
            true
        } catch (_: ProtonAuthException) {
            false
        }
    }

    /** The stored session JSON, or null when there is none or it cannot be decrypted. */
    @OptIn(ExperimentalEncodingApi::class)
    private fun readStoredSession(): String? {
        val encoded = storage.getExtraString(SESSION_KEY)?.removePrefix(ENCRYPTED_PREFIX) ?: return null

        return try {
            cipher.decrypt(Base64.Default.decode(encoded)).decodeToString()
        } catch (_: SessionCipherException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun persist(sessionJson: String) {
        val encrypted = cipher.encrypt(sessionJson.encodeToByteArray())
        storage.setExtraString(SESSION_KEY, ENCRYPTED_PREFIX + Base64.Default.encode(encrypted))
    }
}
