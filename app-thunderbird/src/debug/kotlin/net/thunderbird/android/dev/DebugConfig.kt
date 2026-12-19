package net.thunderbird.android.dev

import app.k9mail.autodiscovery.api.AutoDiscovery
import app.k9mail.autodiscovery.demo.DemoAutoDiscovery
import app.k9mail.autodiscovery.proton.ProtonAutoDiscovery
import net.thunderbird.android.dev.proton.ProtonBackendFactory
import net.thunderbird.android.dev.proton.protonModuleAdditions
import net.thunderbird.backend.api.BackendFactory
import net.thunderbird.core.common.mail.Protocols
import net.thunderbird.core.featureflag.inject.qualifier.InjectQualifier
import net.thunderbird.core.featureflag.provider.CatalogFeatureFlagProvider
import net.thunderbird.core.featureflag.provider.RuntimeDebugOverrideFeatureFlagProvider
import org.koin.core.module.Module
import org.koin.core.qualifier.named

fun Module.developmentModuleAdditions() {
    protonModuleAdditions()
    single {
        DemoBackendFactory(
            backendStorageFactory = get(),
            logger = get(),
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
