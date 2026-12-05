package app.k9mail.feature.account.setup

import android.content.Context
import app.k9mail.autodiscovery.api.AutoDiscovery
import app.k9mail.autodiscovery.api.AutoDiscoveryRegistry
import app.k9mail.autodiscovery.api.AutoDiscoveryRunnable
import app.k9mail.feature.account.common.AccountCommonExternalContract
import app.k9mail.feature.account.common.domain.entity.AccountState
import app.k9mail.feature.account.common.domain.entity.InteractionMode
import app.k9mail.feature.account.oauth.ui.AccountOAuthContract
import app.k9mail.feature.account.server.certificate.ui.ServerCertificateErrorContract
import app.k9mail.feature.account.server.validation.ui.ServerValidationContract
import app.k9mail.feature.account.setup.ui.autodiscovery.AccountAutoDiscoveryContract
import app.k9mail.feature.account.setup.ui.createaccount.CreateAccountContract
import app.k9mail.feature.account.setup.ui.options.display.DisplayOptionsContract
import app.k9mail.feature.account.setup.ui.options.sync.SyncOptionsContract
import app.k9mail.feature.account.setup.ui.specialfolders.SpecialFoldersContract
import assertk.assertThat
import assertk.assertions.isGreaterThan
import assertk.assertions.isSameInstanceAs
import com.fsck.k9.mail.oauth.AuthStateStorage
import net.thunderbird.components.core.logging.Logger
import net.thunderbird.components.core.logging.testing.TestLogger
import net.thunderbird.core.common.mail.EmailAddress
import net.thunderbird.feature.account.server.settings.ui.incoming.IncomingServerSettingsContract
import net.thunderbird.feature.account.server.settings.ui.outgoing.OutgoingServerSettingsContract
import org.junit.Test
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.test.KoinTest
import org.koin.test.verify.verify

class FeatureAccountSetupDiModuleTest : KoinTest {

    @OptIn(KoinExperimentalAPI::class)
    @Test
    fun `should have a valid di module`() {
        featureAccountSetupDiModule.verify(
            extraTypes = listOf(
                AccountCommonExternalContract.AccountStateLoader::class,
                AccountAutoDiscoveryContract.State::class,
                AccountOAuthContract.State::class,
                ServerValidationContract.State::class,
                IncomingServerSettingsContract.State::class,
                OutgoingServerSettingsContract.State::class,
                DisplayOptionsContract.State::class,
                SyncOptionsContract.State::class,
                AccountState::class,
                ServerCertificateErrorContract.State::class,
                AuthStateStorage::class,
                Context::class,
                Boolean::class,
                Class.forName("net.openid.appauth.AppAuthConfiguration").kotlin,
                InteractionMode::class,
                SpecialFoldersContract.State::class,
                Logger::class,
                CreateAccountContract.State::class,
                AccountSetupExternalContract.AccountOwnerNameProvider::class,
            ),
        )
    }

    @Test
    fun `extra autodiscoveries take precedence over the default ones`() {
        // The default provider autoconfig knows Proton domains (Bridge on localhost); PriorityParallelRunner
        // returns the first Settings in list order, so extra autodiscoveries must come first.
        val extra = object : AutoDiscovery {
            override fun initDiscovery(email: EmailAddress): List<AutoDiscoveryRunnable> = emptyList()
        }
        val koin = koinApplication {
            modules(
                featureAccountSetupDiModule,
                module {
                    single<Logger> { TestLogger() }
                    single<List<AutoDiscovery>>(named("extraAutoDiscoveries")) { listOf(extra) }
                },
            )
        }.koin

        val testSubject = koin.get<AutoDiscoveryRegistry>().getAutoDiscoveries()

        assertThat(testSubject.first()).isSameInstanceAs(extra)
        assertThat(testSubject.size).isGreaterThan(1)
    }
}
