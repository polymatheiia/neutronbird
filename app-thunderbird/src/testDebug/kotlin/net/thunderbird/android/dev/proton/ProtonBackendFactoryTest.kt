package net.thunderbird.android.dev.proton

import app.k9mail.backend.testing.InMemoryBackendStorage
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.fsck.k9.backend.api.BackendStorage
import com.fsck.k9.mail.AuthType
import com.fsck.k9.mail.ConnectionSecurity
import com.fsck.k9.mail.ServerSettings
import kotlin.test.Test
import net.pmclient.backend.proton.LoginOutcome
import net.pmclient.backend.proton.ProtonEngine
import net.pmclient.backend.proton.ProtonFolder
import net.pmclient.backend.proton.ProtonMessageMeta
import net.pmclient.backend.proton.SessionCipher
import net.pmclient.backend.proton.SessionCipherException
import net.thunderbird.backend.api.BackendStorageFactory
import net.thunderbird.components.core.logging.testing.TestLogger
import net.thunderbird.core.android.account.LegacyAccount
import net.thunderbird.core.android.account.fake.FakeLegacyAccountManager
import net.thunderbird.feature.account.AccountId
import net.thunderbird.feature.account.AccountIdFactory
import net.thunderbird.feature.account.storage.profile.AvatarDto
import net.thunderbird.feature.account.storage.profile.AvatarTypeDto
import net.thunderbird.feature.account.storage.profile.ProfileDto

class ProtonBackendFactoryTest {
    private val accountManager = FakeLegacyAccountManager()
    private val storages = mutableMapOf<AccountId, InMemoryBackendStorage>()
    private val engines = mutableListOf<RecordingEngine>()
    private val cipherAccountIds = mutableListOf<AccountId>()

    private val testSubject = ProtonBackendFactory(
        accountManager = accountManager,
        backendStorageFactory = object : BackendStorageFactory {
            override fun createBackendStorage(accountId: AccountId): BackendStorage =
                storages.getOrPut(accountId) { InMemoryBackendStorage() }
        },
        logger = TestLogger(),
        engineFactory = { RecordingEngine().also { engines += it } },
        cipherFactory = { accountId ->
            cipherAccountIds += accountId
            PrefixCipher()
        },
    )

    @Test
    fun storedPasswordRemovedWhenSessionStored() {
        val id = addAccount()
        storage(id).setExtraString("proton.session", "s1")

        testSubject.createBackend(id)

        val saved = accountManager.findById(id)!!
        assertThat(saved.incomingServerSettings.password).isNull()
        assertThat(saved.outgoingServerSettings.password).isNull()
        assertThat(saved.incomingServerSettings.authenticationType).isEqualTo(AuthType.NONE)
        assertThat(saved.outgoingServerSettings.authenticationType).isEqualTo(AuthType.NONE)
    }

    @Test
    fun passwordKeptWithoutSession() {
        val id = addAccount()

        testSubject.createBackend(id)

        val saved = accountManager.findById(id)!!
        assertThat(saved.incomingServerSettings.password).isEqualTo("secret")
        assertThat(saved.outgoingServerSettings.password).isEqualTo("secret")
    }

    @Test
    fun rebuildReusesEngine() {
        val id = addAccount()
        storage(id).setExtraString("proton.session", "s1")

        testSubject.createBackend(id).refreshFolderList()
        testSubject.createBackend(id).refreshFolderList()

        assertThat(engines.size).isEqualTo(1)
        assertThat(engines.single().resumes).containsExactly("s1")
    }

    @Test
    fun eachAccountGetsItsOwnCipherAndEngine() {
        val id1 = addAccount()
        val id2 = addAccount()
        storage(id1).setExtraString("proton.session", "s1")
        storage(id2).setExtraString("proton.session", "s2")

        testSubject.createBackend(id1).refreshFolderList()
        testSubject.createBackend(id2).refreshFolderList()

        assertThat(cipherAccountIds).containsExactly(id1, id2)
        assertThat(engines.size).isEqualTo(2)
    }

    private fun storage(id: AccountId) = storages.getOrPut(id) { InMemoryBackendStorage() }

    private fun addAccount(): AccountId {
        val id = AccountIdFactory.create()
        accountManager.createSync(createAccount(id))
        return id
    }

    private fun createAccount(id: AccountId) = LegacyAccount(
        id = id,
        name = "Proton",
        email = "user@proton.me",
        profile = ProfileDto(
            id = id,
            name = "Proton",
            color = 0,
            avatar = AvatarDto(
                accountId = id,
                avatarType = AvatarTypeDto.MONOGRAM,
                avatarMonogram = "PM",
                avatarImageUri = null,
                avatarIconName = null,
            ),
        ),
        incomingServerSettings = protonSettings(),
        outgoingServerSettings = protonSettings(),
        identities = emptyList(),
    )

    private fun protonSettings() = ServerSettings(
        type = "proton",
        host = "mail.proton.me",
        port = 443,
        connectionSecurity = ConnectionSecurity.SSL_TLS_REQUIRED,
        authenticationType = AuthType.PLAIN,
        username = "user@proton.me",
        password = "secret",
        clientCertificateAlias = null,
    )

    private class RecordingEngine : ProtonEngine {
        val resumes = mutableListOf<String>()

        override fun login(username: String, password: String): LoginOutcome = unsupported()

        override fun submitTotp(code: String): LoginOutcome = unsupported()

        override fun resume(sessionJson: String) {
            resumes += sessionJson
        }

        override fun setSessionListener(listener: (String) -> Unit) = Unit

        override fun listFolders(): List<ProtonFolder> = emptyList()

        override fun listMessages(labelId: String, limit: Int): List<ProtonMessageMeta> = unsupported()

        override fun fetchRfc822(messageId: String): ByteArray = unsupported()

        override fun setRead(ids: List<String>, read: Boolean) = unsupported()

        override fun setStarred(ids: List<String>, starred: Boolean) = unsupported()

        override fun move(ids: List<String>, fromLabelId: String, toLabelId: String) = unsupported()

        override fun delete(ids: List<String>) = unsupported()

        private fun unsupported(): Nothing = throw UnsupportedOperationException()
    }

    private class PrefixCipher : SessionCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray = PREFIX + plaintext

        override fun decrypt(ciphertext: ByteArray): ByteArray {
            if (ciphertext.size < PREFIX.size || !ciphertext.copyOfRange(0, PREFIX.size).contentEquals(PREFIX)) {
                throw SessionCipherException("fake decrypt failure")
            }
            return ciphertext.copyOfRange(PREFIX.size, ciphertext.size)
        }

        private companion object {
            val PREFIX = "enc:".encodeToByteArray()
        }
    }
}
