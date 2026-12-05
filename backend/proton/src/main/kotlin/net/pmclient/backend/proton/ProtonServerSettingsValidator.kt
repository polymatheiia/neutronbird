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
 * One engine is kept per username until the login succeeds or ends in an unsupported state, so a retry after human
 * verification is sent by the engine that holds the verification token.
 */
class ProtonServerSettingsValidator(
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
        return if (PendingSessions.contains(username)) {
            ServerSettingsValidationResult.Success
        } else {
            login(username, password)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun login(username: String, password: String): ServerSettingsValidationResult {
        val engine = engines.getOrPut(username, engineFactory)
        return try {
            when (val outcome = engine.login(username, password)) {
                is LoginOutcome.Success -> {
                    PendingSessions.put(username, outcome.sessionJson)
                    engines.remove(username)
                    ServerSettingsValidationResult.Success
                }

                is LoginOutcome.HumanVerificationRequired -> {
                    ServerSettingsValidationResult.HumanVerificationRequired(outcome.url)
                }

                LoginOutcome.TotpRequired -> {
                    engines.remove(username)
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
