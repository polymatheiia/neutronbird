package net.pmclient.backend.proton

import com.fsck.k9.mail.ServerSettings
import com.fsck.k9.mail.oauth.AuthStateStorage
import com.fsck.k9.mail.server.ServerSettingsValidationResult
import com.fsck.k9.mail.server.ServerSettingsValidator
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Validates Proton settings by logging in. A successful login's session is handed to the account's first backend
 * start via [PendingSessions].
 *
 * One engine is kept per username only while a human verification is pending, so the retry is sent by the engine that
 * holds the verification token. Every other outcome discards it.
 */
class ProtonServerSettingsValidator(
    private val pendingSessions: PendingSessions,
    private val engineFactory: () -> ProtonEngine,
) : ServerSettingsValidator {
    private val engines = ConcurrentHashMap<String, ProtonEngine>()

    override fun checkServerSettings(
        serverSettings: ServerSettings,
        authStateStorage: AuthStateStorage?,
    ): ServerSettingsValidationResult {
        val username = serverSettings.username
        val password = serverSettings.password
            ?: return ServerSettingsValidationResult.AuthenticationError("Password required")

        // Setup validates the incoming and the outgoing settings; both describe the same Proton account, and a
        // second login would orphan the first session.
        return if (pendingSessions.contains(username)) {
            ServerSettingsValidationResult.Success
        } else {
            login(username, password)
        }
    }

    private fun login(username: String, password: String): ServerSettingsValidationResult {
        val engine = engines.getOrPut(username, engineFactory)
        val result = attemptLogin(engine, username, password)

        if (result !is ServerSettingsValidationResult.HumanVerificationRequired) {
            engines.remove(username)
        }

        return result
    }

    @Suppress("TooGenericExceptionCaught")
    private fun attemptLogin(engine: ProtonEngine, username: String, password: String): ServerSettingsValidationResult {
        return try {
            when (val outcome = engine.login(username, password)) {
                is LoginOutcome.Success -> {
                    pendingSessions.put(username, outcome.sessionJson)
                    ServerSettingsValidationResult.Success
                }

                is LoginOutcome.HumanVerificationRequired -> {
                    ServerSettingsValidationResult.HumanVerificationRequired(outcome.url)
                }

                LoginOutcome.TotpRequired -> {
                    ServerSettingsValidationResult.AuthenticationError("Two-factor accounts are not supported yet")
                }
            }
        } catch (e: ProtonAuthException) {
            ServerSettingsValidationResult.AuthenticationError(e.message)
        } catch (e: IOException) {
            ServerSettingsValidationResult.NetworkError(e)
        } catch (e: Exception) {
            ServerSettingsValidationResult.UnknownError(e)
        }
    }
}
