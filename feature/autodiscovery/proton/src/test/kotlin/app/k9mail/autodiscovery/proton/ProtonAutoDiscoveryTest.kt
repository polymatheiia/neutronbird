package app.k9mail.autodiscovery.proton

import app.k9mail.autodiscovery.api.AutoDiscoveryResult
import app.k9mail.autodiscovery.api.PassthroughServerSettings
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isSameInstanceAs
import assertk.assertions.isTrue
import com.fsck.k9.mail.AuthType
import com.fsck.k9.mail.ConnectionSecurity
import com.fsck.k9.mail.ServerSettings
import java.io.IOException
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import net.thunderbird.core.common.mail.Protocols
import net.thunderbird.core.common.mail.toUserEmailAddress

class ProtonAutoDiscoveryTest {

    @Test
    fun protonDomainMatches() = runTest {
        val testSubject = ProtonAutoDiscovery(mxHosts = { error("no MX lookup expected for $it") })

        for (email in listOf("me@proton.me", "me@protonmail.com", "me@protonmail.ch", "Me@PM.me")) {
            assertProtonSettings(testSubject.discover(email), username = email)
        }
    }

    @Test
    fun customDomainWithProtonMxMatches() = runTest {
        var lookedUp: String? = null
        val testSubject = ProtonAutoDiscovery(
            mxHosts = { domain ->
                lookedUp = domain
                listOf("mail.protonmail.ch")
            },
        )

        val result = testSubject.discover("me@example.org")

        assertThat(lookedUp).isEqualTo("example.org")
        assertProtonSettings(result, username = "me@example.org")
    }

    @Test
    fun customDomainWithFullyQualifiedProtonMxMatches() = runTest {
        val testSubject = ProtonAutoDiscovery(mxHosts = { listOf("mx.other.net", "MAILSEC.ProtonMail.CH.") })

        assertProtonSettings(testSubject.discover("me@example.org"), username = "me@example.org")
    }

    @Test
    fun otherDomainNoMatch() = runTest {
        val testSubject = ProtonAutoDiscovery(
            mxHosts = { listOf("mx.example.org", "mail.notprotonmail.ch", "protonmail.ch.evil.example") },
        )

        val result = testSubject.discover("me@example.org")

        assertThat(result).isSameInstanceAs(AutoDiscoveryResult.NoUsableSettingsFound)
    }

    @Test
    fun mxLookupFailureIsNetworkError() = runTest {
        val failure = IOException("no network")
        val testSubject = ProtonAutoDiscovery(mxHosts = { throw failure })

        val result = testSubject.discover("me@example.org")

        assertThat(result).isEqualTo(AutoDiscoveryResult.NetworkError(failure))
    }

    @Test
    fun mxLookupUnexpectedErrorIsReportedNotThrown() = runTest {
        // MiniDNS throws InvalidDnsNameException (an IllegalStateException) for bad names; a throwing runnable
        // would cancel every other autodiscovery running in parallel.
        val failure = IllegalStateException("invalid DNS name")
        val testSubject = ProtonAutoDiscovery(mxHosts = { throw failure })

        val result = testSubject.discover("me@example.org")

        assertThat(result).isEqualTo(AutoDiscoveryResult.UnexpectedException(failure))
    }

    private suspend fun ProtonAutoDiscovery.discover(email: String): AutoDiscoveryResult {
        return initDiscovery(email.toUserEmailAddress()).single().run()
    }

    private fun assertProtonSettings(result: AutoDiscoveryResult, username: String) {
        val expected = ServerSettings(
            type = Protocols.PROTON,
            host = "mail.proton.me",
            port = 443,
            connectionSecurity = ConnectionSecurity.SSL_TLS_REQUIRED,
            authenticationType = AuthType.PLAIN,
            username = username,
            password = null,
            clientCertificateAlias = null,
            extra = mapOf(ServerSettings.EXTRA_STORES_PASSWORD to "false"),
        )
        assertThat(result).isInstanceOf<AutoDiscoveryResult.Settings>()
        val settings = result as AutoDiscoveryResult.Settings
        assertThat(settings.isTrusted).isTrue()
        assertThat(settings.source).isEqualTo("ProtonAutoDiscovery")
        assertThat(settings.incomingServerSettings).isSameInstanceAs(settings.outgoingServerSettings)
        val incoming = settings.incomingServerSettings as PassthroughServerSettings
        assertThat(incoming.serverSettings).isEqualTo(expected)
    }
}
