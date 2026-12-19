package net.pmclient.backend.proton

import java.util.concurrent.ConcurrentHashMap

/**
 * Hands the session created while validating a new account to that account's first backend
 * start, so setup does not log in twice. Held in memory only; [take] removes the entry.
 *
 * One instance is shared by the [ProtonServerSettingsValidator] that fills it and the session
 * managers that drain it.
 */
class PendingSessions {
    private val sessions = ConcurrentHashMap<String, String>()

    fun put(username: String, sessionJson: String) {
        sessions[username] = sessionJson
    }

    fun contains(username: String): Boolean = sessions.containsKey(username)

    fun take(username: String): String? = sessions.remove(username)
}
