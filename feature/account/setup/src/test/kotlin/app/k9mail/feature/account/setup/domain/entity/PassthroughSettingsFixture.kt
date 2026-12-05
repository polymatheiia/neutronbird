package app.k9mail.feature.account.setup.domain.entity

import app.k9mail.autodiscovery.api.AutoDiscoveryResult
import app.k9mail.autodiscovery.api.PassthroughServerSettings
import com.fsck.k9.mail.AuthType
import com.fsck.k9.mail.ConnectionSecurity
import com.fsck.k9.mail.ServerSettings

object PassthroughSettingsFixture : PassthroughServerSettings {
    override val serverSettings = ServerSettings(
        type = "passthrough",
        host = "mail.example.com",
        port = 443,
        connectionSecurity = ConnectionSecurity.SSL_TLS_REQUIRED,
        authenticationType = AuthType.PLAIN,
        username = "user@example.com",
        password = null,
        clientCertificateAlias = null,
    )

    val settings = AutoDiscoveryResult.Settings(
        incomingServerSettings = this,
        outgoingServerSettings = this,
        isTrusted = true,
        source = "PassthroughSettingsFixture",
    )
}
