package net.thunderbird.android.dev

import app.k9mail.autodiscovery.api.AutoDiscovery
import app.k9mail.autodiscovery.demo.DemoAutoDiscovery
import app.k9mail.autodiscovery.proton.ProtonAutoDiscovery
import com.fsck.k9.mail.server.ServerSettingsValidator
import net.pmclient.backend.proton.PendingSessions
import net.pmclient.backend.proton.ProtonServerSettingsValidator
import net.thunderbird.android.dev.proton.GoProtonEngine
import net.thunderbird.android.dev.proton.KeystoreSessionCipher
import net.thunderbird.android.dev.proton.ProtonBackendFactory
import net.thunderbird.backend.api.BackendFactory
import net.thunderbird.core.common.mail.Protocols
import net.thunderbird.core.featureflag.inject.qualifier.InjectQualifier
import net.thunderbird.core.featureflag.provider.CatalogFeatureFlagProvider
import net.thunderbird.core.featureflag.provider.RuntimeDebugOverrideFeatureFlagProvider
import org.koin.core.module.Module
import org.koin.core.qualifier.named

fun Module.developmentModuleAdditions() {
    // Shared by the validator that stores the session during setup and the backends that take it.
    single { PendingSessions() }
    single {
        DemoBackendFactory(
            backendStorageFactory = get(),
            logger = get(),
        )
    }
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
    single<Map<String, BackendFactory>>(named("developmentBackends")) {
        mapOf(
            "demo" to get<DemoBackendFactory>(),
            Protocols.PROTON to get<ProtonBackendFactory>(),
        )
    }
    single<List<AutoDiscovery>>(named("extraAutoDiscoveries")) {
        listOf(ProtonAutoDiscovery(), DemoAutoDiscovery())
    }
    // A single: the validator keeps the login engine between human-verification retries.
    single<Map<String, ServerSettingsValidator>>(named("extraValidators")) {
        mapOf(Protocols.PROTON to ProtonServerSettingsValidator(get()) { GoProtonEngine() })
    }
    single {
        RuntimeDebugOverrideFeatureFlagProvider(
            configStore = get(),
            logger = get(),
        )
    }
    single<CatalogFeatureFlagProvider>(named(InjectQualifier.InMemory)) {
        get<RuntimeDebugOverrideFeatureFlagProvider>()
    }
}
