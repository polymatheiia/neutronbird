package app.k9mail.autodiscovery.api

import com.fsck.k9.mail.ServerSettings

/**
 * Settings that are used as-is for both incoming and outgoing server, skipping the IMAP/SMTP specific setup steps.
 *
 * Account setup only asks for the password and copies it into [serverSettings].
 */
interface PassthroughServerSettings : IncomingServerSettings, OutgoingServerSettings {
    val serverSettings: ServerSettings
}
