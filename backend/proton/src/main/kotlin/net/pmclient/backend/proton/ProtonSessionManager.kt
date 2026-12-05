package net.pmclient.backend.proton

import com.fsck.k9.backend.api.BackendStorage
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

private const val SESSION_KEY = "proton.session"
private const val ENCRYPTED_PREFIX = "v1:"
private const val SESSION_EXPIRED = "Proton session expired: remove and re-add the account"

/**
 * Owns one account's engine and its session. The engine is started once: from the stored
 * session, else the session handed over by account setup ([PendingSessions]), else a password
 * login. Every session the engine reports (refresh tokens rotate) is persisted in [storage].
 *
 * The session is stored only encrypted with [cipher], as `v1:` + Base64 of the ciphertext. A
 * plaintext value left by an earlier version is encrypted and persisted on the first start,
 * before the first resume attempt. A stored value that cannot be decrypted is treated as no
 * session for this start and is left untouched.
 *
 * A failure that needs the user ([ProtonAuthException]) is remembered and rethrown without
 * contacting the server again; other failures (network) are retried on the next call.
 */
class ProtonSessionManager(
    private val storage: BackendStorage,
    private val username: String,
    private val password: String?,
    private val cipher: SessionCipher,
    private val engineFactory: () -> ProtonEngine,
) {
    private var instance: ProtonEngine? = null
    private var started = false
    private var authFailure: ProtonAuthException? = null

    /**
     * True when any session value is stored, readable or not. Not synchronized: it only reads
     * [storage], and must not wait for a network login that holds the monitor in [engine].
     */
    fun hasStoredSession(): Boolean = storage.getExtraString(SESSION_KEY) != null

    @Synchronized
    fun engine(): ProtonEngine {
        authFailure?.let { throw it }

        val engine = instance ?: engineFactory().also { created ->
            created.setSessionListener(::persist)
            instance = created
        }

        if (!started) {
            try {
                start(engine)
            } catch (e: ProtonAuthException) {
                authFailure = e
                throw e
            }
            started = true
        }

        return engine
    }

    private fun start(engine: ProtonEngine) {
        readStoredSession()?.let { stored ->
            if (tryResume(engine, stored)) return
        }

        PendingSessions.take(username)?.let { pending ->
            // Persisted before resuming: the resume rotates the token and reports the new session.
            persist(pending)
            if (tryResume(engine, pending)) return
        }

        val password = password ?: throw ProtonAuthException(SESSION_EXPIRED)
        when (val outcome = engine.login(username, password)) {
            is LoginOutcome.Success -> persist(outcome.sessionJson)

            is LoginOutcome.HumanVerificationRequired,
            LoginOutcome.TotpRequired,
            -> throw ProtonAuthException(SESSION_EXPIRED)
        }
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
    private fun readStoredSession(): String? {
        val stored = storage.getExtraString(SESSION_KEY)
        return when {
            stored == null -> null

            stored.startsWith(ENCRYPTED_PREFIX) -> decrypt(stored.removePrefix(ENCRYPTED_PREFIX))

            else -> {
                // Legacy plaintext: encrypt it on disk before anything can fail.
                persist(stored)
                stored
            }
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun decrypt(encoded: String): String? {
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
