package com.fsck.k9.mail

/**
 * Container for incoming or outgoing server settings
 */
data class ServerSettings @JvmOverloads constructor(
    @JvmField val type: String,
    @JvmField val host: String,
    @JvmField val port: Int,
    @JvmField val connectionSecurity: ConnectionSecurity,
    @JvmField val authenticationType: AuthType,
    @JvmField val username: String,
    @JvmField val password: String?,
    @JvmField val clientCertificateAlias: String?,
    val extra: Map<String, String?> = emptyMap(),
) {
    val isMissingCredentials: Boolean = when (authenticationType) {
        AuthType.NONE -> false
        AuthType.EXTERNAL -> clientCertificateAlias == null
        AuthType.XOAUTH2 -> username.isBlank()
        else -> username.isBlank() || password.isNullOrBlank()
    }

    init {
        require(type == type.lowercase()) { "type must be all lower case" }
        require(username.contains(LINE_BREAK).not()) { "username must not contain line break" }
        require(password?.contains(LINE_BREAK) != true) { "password must not contain line break" }
    }

    /**
     * False for accounts that authenticate without a password (e.g. with an encrypted session): account creation must
     * not keep the password that setup collected for validation.
     */
    val storesPassword: Boolean
        get() = extra[EXTRA_STORES_PASSWORD] != "false"

    fun newPassword(newPassword: String?): ServerSettings {
        return this.copy(password = newPassword)
    }

    fun newAuthenticationType(authType: AuthType): ServerSettings {
        return this.copy(authenticationType = authType)
    }

    override fun toString(): String {
        return "ServerSettings(type=$type, host=$host, port=$port, " +
            "connectionSecurity=$connectionSecurity, authenticationType=$authenticationType)"
    }

    companion object {
        const val EXTRA_STORES_PASSWORD = "storesPassword"

        private val LINE_BREAK = "[\\r\\n]".toRegex()
    }
}
