package app.k9mail.autodiscovery.proton

import app.k9mail.autodiscovery.api.AutoDiscovery
import app.k9mail.autodiscovery.api.AutoDiscoveryResult
import app.k9mail.autodiscovery.api.AutoDiscoveryRunnable
import app.k9mail.autodiscovery.api.PassthroughServerSettings
import com.fsck.k9.mail.AuthType
import com.fsck.k9.mail.ConnectionSecurity
import com.fsck.k9.mail.ServerSettings
import java.io.IOException
import net.thunderbird.core.common.mail.EmailAddress
import net.thunderbird.core.common.mail.Protocols
import org.minidns.hla.DnssecResolverApi
import org.minidns.record.MX

private val PROTON_DOMAINS = setOf("proton.me", "protonmail.com", "protonmail.ch", "pm.me")
private const val PROTON_MX_SUFFIX = ".protonmail.ch"

/**
 * Recognizes Proton addresses: Proton's own domains, and custom domains whose MX points at Proton.
 *
 * @param mxHosts returns the MX host names of a domain; may throw [IOException].
 */
class ProtonAutoDiscovery(
    private val mxHosts: (String) -> List<String> = ::miniDnsMx,
) : AutoDiscovery {
    override fun initDiscovery(email: EmailAddress): List<AutoDiscoveryRunnable> {
        return listOf(AutoDiscoveryRunnable { discover(email) })
    }

    @Suppress("TooGenericExceptionCaught")
    private fun discover(email: EmailAddress): AutoDiscoveryResult {
        return try {
            if (email.domain.normalized in PROTON_DOMAINS || hasProtonMx(email.domain.value)) {
                protonSettings(email.address)
            } else {
                AutoDiscoveryResult.NoUsableSettingsFound
            }
        } catch (e: IOException) {
            AutoDiscoveryResult.NetworkError(e)
        } catch (e: RuntimeException) {
            AutoDiscoveryResult.UnexpectedException(e)
        }
    }

    private fun hasProtonMx(domain: String): Boolean {
        return mxHosts(domain).any { host -> host.trimEnd('.').lowercase().endsWith(PROTON_MX_SUFFIX) }
    }

    private fun protonSettings(username: String): AutoDiscoveryResult.Settings {
        val settings = ProtonServerSettings(
            ServerSettings(
                type = Protocols.PROTON,
                host = "mail.proton.me",
                port = 443,
                connectionSecurity = ConnectionSecurity.SSL_TLS_REQUIRED,
                authenticationType = AuthType.PLAIN,
                username = username,
                password = null,
                clientCertificateAlias = null,
                extra = mapOf(ServerSettings.EXTRA_STORES_PASSWORD to "false"),
            ),
        )

        return AutoDiscoveryResult.Settings(
            incomingServerSettings = settings,
            outgoingServerSettings = settings,
            isTrusted = true,
            source = "ProtonAutoDiscovery",
        )
    }
}

private class ProtonServerSettings(override val serverSettings: ServerSettings) : PassthroughServerSettings

private fun miniDnsMx(domain: String): List<String> {
    return DnssecResolverApi.INSTANCE.resolve(domain, MX::class.java)
        .answersOrEmptySet
        .map { it.target.toString() }
}
