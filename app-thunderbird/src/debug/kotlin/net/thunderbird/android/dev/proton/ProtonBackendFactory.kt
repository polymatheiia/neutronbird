package net.thunderbird.android.dev.proton

import com.fsck.k9.backend.api.Backend
import net.pmclient.backend.proton.ProtonBackend
import net.pmclient.backend.proton.ProtonSessionManager
import net.thunderbird.backend.api.BackendFactory
import net.thunderbird.backend.api.BackendStorageFactory
import net.thunderbird.components.core.logging.Logger
import net.thunderbird.core.android.account.LegacyAccountManager
import net.thunderbird.feature.account.AccountId

class ProtonBackendFactory(
    private val accountManager: LegacyAccountManager,
    private val backendStorageFactory: BackendStorageFactory,
    private val logger: Logger,
) : BackendFactory {
    override fun createBackend(accountId: AccountId): Backend {
        val account = accountManager.findById(accountId) ?: error("Account not found: $accountId")
        val serverSettings = account.incomingServerSettings
        val backendStorage = backendStorageFactory.createBackendStorage(accountId)
        val sessions = ProtonSessionManager(
            storage = backendStorage,
            username = serverSettings.username,
            password = serverSettings.password,
            engineFactory = { GoProtonEngine() },
        )
        return ProtonBackend(backendStorage = backendStorage, sessions = sessions, logger = logger)
    }
}
