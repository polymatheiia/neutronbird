package net.pmclient.backend.proton

import com.fsck.k9.backend.api.BackendStorage

private const val SESSION_KEY = "proton.session"
private const val SESSION_EXPIRED = "Proton session expired: remove and re-add the account"

/**
 * Owns one account's engine and its session. The engine is started once: from the stored
 * session, else the session handed over by account setup ([PendingSessions]), else a password
 * login. Every session the engine reports (refresh tokens rotate) is persisted in [storage].
 *
 * A failure that needs the user ([ProtonAuthException]) is remembered and rethrown without
 * contacting the server again; other failures (network) are retried on the next call.
 */
class ProtonSessionManager(
    private val storage: BackendStorage,
    private val username: String,
    private val password: String?,
    private val engineFactory: () -> ProtonEngine,
) {
    private var instance: ProtonEngine? = null
    private var started = false
    private var authFailure: ProtonAuthException? = null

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
        storage.getExtraString(SESSION_KEY)?.let { stored ->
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

    private fun persist(sessionJson: String) {
        storage.setExtraString(SESSION_KEY, sessionJson)
    }
}
