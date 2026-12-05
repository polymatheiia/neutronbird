package net.pmclient.backend.proton

import java.io.IOException
import kotlinx.serialization.json.Json

private const val AUTH_PREFIX = "PMAUTH:"
private const val NETWORK_PREFIX = "PMNET:"

/**
 * The conventions of the gomobile engine (`net.pmclient.pmengine`), kept here so they can be tested without the
 * native library. The engine reports errors as plain exceptions whose message starts with "PMAUTH:" when an
 * interactive login is needed and "PMNET:" on transport failures; login results carry a state string.
 */
object EngineContract {
    /** Maps an exception thrown by the engine to the exception type [ProtonEngine] callers expect. */
    fun error(e: Exception): Exception {
        val message = e.message.orEmpty()
        return when {
            message.startsWith(AUTH_PREFIX) -> ProtonAuthException(message.removePrefix(AUTH_PREFIX).trim())
            message.startsWith(NETWORK_PREFIX) -> IOException(message.removePrefix(NETWORK_PREFIX).trim(), e)
            else -> e
        }
    }

    /** The engine takes message id lists as a JSON string array. */
    fun idsJson(ids: List<String>): String = Json.encodeToString(ids)

    fun loginOutcome(state: String, hvUrl: String, sessionJson: String): LoginOutcome {
        return when (state) {
            "OK" -> LoginOutcome.Success(sessionJson)
            "HV_REQUIRED" -> LoginOutcome.HumanVerificationRequired(hvUrl)
            "TOTP_REQUIRED" -> LoginOutcome.TotpRequired
            else -> throw IllegalStateException("Unknown engine login state '$state'")
        }
    }
}
