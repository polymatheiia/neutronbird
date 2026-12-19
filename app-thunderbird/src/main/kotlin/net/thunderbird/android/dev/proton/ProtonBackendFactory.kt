package net.thunderbird.android.dev.proton

import com.fsck.k9.backend.api.Backend
import net.pmclient.backend.proton.PendingSessions
import net.pmclient.backend.proton.ProtonBackend
import net.pmclient.backend.proton.ProtonEngine
import net.pmclient.backend.proton.ProtonSessionManager
import net.pmclient.backend.proton.SessionCipher
import net.thunderbird.backend.api.BackendFactory
import net.thunderbird.backend.api.BackendStorageFactory
import net.thunderbird.components.core.logging.Logger
import net.thunderbird.core.android.account.LegacyAccountManager
import net.thunderbird.feature.account.AccountId

/**
 * Creates [ProtonBackend]s. There is one [ProtonSessionManager] per account for the life of the
 * process: a rebuilt backend (settings changed) reuses it, so two engines never share one rotating
 * session.
 */
class ProtonBackendFactory(
    private val accountManager: LegacyAccountManager,
    private val backendStorageFactory: BackendStorageFactory,
    private val logger: Logger,
    private val pendingSessions: PendingSessions,
    private val engineFactory: () -> ProtonEngine,
    private val cipherFactory: (AccountId) -> SessionCipher,
) : BackendFactory {
    private val sessionManagers = mutableMapOf<AccountId, ProtonSessionManager>()

    override fun createBackend(accountId: AccountId): Backend {
        val account = accountManager.findById(accountId) ?: error("Account not found: $accountId")
        val backendStorage = backendStorageFactory.createBackendStorage(accountId)
        val sessions = synchronized(sessionManagers) {
            sessionManagers.getOrPut(accountId) {
                ProtonSessionManager(
                    storage = backendStorage,
                    username = account.incomingServerSettings.username,
                    cipher = cipherFactory(accountId),
                    pendingSessions = pendingSessions,
                    engineFactory = engineFactory,
                )
            }
        }

        return ProtonBackend(backendStorage = backendStorage, sessions = sessions, logger = logger)
    }
}
