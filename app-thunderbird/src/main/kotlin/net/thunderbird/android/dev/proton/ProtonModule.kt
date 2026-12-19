package net.thunderbird.android.dev.proton

import com.fsck.k9.mail.server.ServerSettingsValidator
import net.pmclient.backend.proton.PendingSessions
import net.pmclient.backend.proton.ProtonServerSettingsValidator
import net.thunderbird.core.common.mail.Protocols
import org.koin.core.module.Module
import org.koin.core.qualifier.named

/**
 * Registers the Proton backend and its server settings validator. Shared by the debug and release build types.
 */
fun Module.protonModuleAdditions() {
    // Shared by the validator that stores the session during setup and the backends that take it.
    single { PendingSessions() }
    single {
        ProtonBackendFactory(
            accountManager = get(),
            backendStorageFactory = get(),
            logger = get(),
            pendingSessions = get(),
            engineFactory = { GoProtonEngine() },
            cipherFactory = { id -> KeystoreSessionCipher(id.value.toString().encodeToByteArray()) },
        )
    }
    // A single: the validator keeps the login engine between human-verification retries.
    single<Map<String, ServerSettingsValidator>>(named("extraValidators")) {
        mapOf(Protocols.PROTON to ProtonServerSettingsValidator(get()) { GoProtonEngine() })
    }
}
