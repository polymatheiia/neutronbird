package net.thunderbird.android.dev.proton

import app.k9mail.backend.testing.InMemoryBackendStorage
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import com.fsck.k9.backend.api.BackendStorage
import com.fsck.k9.mail.AuthType
import com.fsck.k9.mail.ConnectionSecurity
import com.fsck.k9.mail.ServerSettings
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import net.pmclient.backend.proton.LoginOutcome
import net.pmclient.backend.proton.PendingSessions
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
                storages.getOrPut(accountId) { InMemoryBackendStorage(TestLogger()) }
        },
        logger = TestLogger(),
        pendingSessions = PendingSessions(),
        engineFactory = { RecordingEngine().also { engines += it } },
        cipherFactory = { accountId ->
            cipherAccountIds += accountId
            PrefixCipher()
        },
    )

    @Test
    fun rebuildReusesEngine() {
        val id = addAccount()
        storeSession(id, "s1")

        testSubject.createBackend(id).refreshFolderList()
        testSubject.createBackend(id).refreshFolderList()

        assertThat(engines.size).isEqualTo(1)
        assertThat(engines.single().resumes).containsExactly("s1")
    }

    @Test
    fun eachAccountGetsItsOwnCipherAndEngine() {
        val id1 = addAccount()
        val id2 = addAccount()
        storeSession(id1, "s1")
        storeSession(id2, "s2")

        testSubject.createBackend(id1).refreshFolderList()
        testSubject.createBackend(id2).refreshFolderList()

        assertThat(cipherAccountIds).containsExactly(id1, id2)
        assertThat(engines.size).isEqualTo(2)
    }

    private fun storage(id: AccountId) = storages.getOrPut(id) { InMemoryBackendStorage(TestLogger()) }

    @OptIn(ExperimentalEncodingApi::class)
    private fun storeSession(id: AccountId, json: String) {
        val encrypted = PrefixCipher().encrypt(json.encodeToByteArray())
        storage(id).setExtraString("proton.session", "v1:" + Base64.Default.encode(encrypted))
    }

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
