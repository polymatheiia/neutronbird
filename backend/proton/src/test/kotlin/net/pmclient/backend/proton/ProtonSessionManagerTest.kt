package net.pmclient.backend.proton

import app.k9mail.backend.testing.InMemoryBackendStorage
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.isTrue
import assertk.assertions.messageContains
import assertk.assertions.startsWith
import com.fsck.k9.backend.api.SyncConfig
import com.fsck.k9.backend.api.SyncConfig.ExpungePolicy
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.test.runTest
import net.thunderbird.components.core.logging.testing.TestLogger
import org.junit.After
import org.junit.Test

class ProtonSessionManagerTest {
    private val storage = InMemoryBackendStorage(TestLogger())
    private val engine = FakeProtonEngine()
    private val cipher = FakeSessionCipher()
    private var enginesCreated = 0

    @After
    fun tearDown() {
        PendingSessions.take(USER)
    }

    @Test
    fun resumesFromStoredSession() {
        storeEncrypted("s1")
        val testSubject = manager()

        testSubject.engine()

        assertThat(engine.resumedSession).isEqualTo("s1")
        assertThat(engine.calls).containsExactly("resume s1")
    }

    @Test
    fun usesPendingSessionAndPersistsIt() {
        PendingSessions.put(USER, "p1")
        val testSubject = manager()

        testSubject.engine()

        assertThat(engine.resumedSession).isEqualTo("p1")
        assertThat(storedJson()).isEqualTo("p1")
        assertThat(PendingSessions.take(USER)).isNull()
    }

    @Test
    fun persistsRotatedSession() {
        storeEncrypted("s1")
        manager().engine()

        engine.listener!!.invoke("s2")

        assertThat(storedJson()).isEqualTo("s2")
        val restarted = FakeProtonEngine()
        ProtonSessionManager(storage, USER, PASSWORD, cipher) { restarted }.engine()
        assertThat(restarted.resumedSession).isEqualTo("s2")
    }

    @Test
    fun rotationDuringPendingResumeIsKept() {
        PendingSessions.put(USER, "p1")
        engine.rotateOnResume = "p2"

        manager().engine()

        assertThat(storedJson()).isEqualTo("p2")
    }

    @Test
    fun revokedSessionFailsSyncWithClearMessage() = runTest {
        storeEncrypted("s1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        engine.loginOutcome = LoginOutcome.HumanVerificationRequired("https://verify.proton.me")
        val listener = RecordingSyncListener()
        val sync = CommandSync(storage, manager()::engine, TestLogger())

        sync.sync(INBOX, syncConfig, listener)

        assertThat(listener.failure?.first).isNotNull().contains("Proton session")
        assertThat(listener.failure?.second).isNotNull().isInstanceOf<ProtonAuthException>()
        assertThat(listener.events).doesNotContain("finished")
    }

    @Test
    fun logsInWithPasswordWhenStoredSessionRevoked() {
        storeEncrypted("s1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        engine.loginOutcome = LoginOutcome.Success("s9")

        manager().engine()

        assertThat(engine.calls).containsExactly("resume s1", "login $USER")
        assertThat(storedJson()).isEqualTo("s9")
    }

    @Test
    fun totpRequiredFails() {
        engine.loginOutcome = LoginOutcome.TotpRequired
        val testSubject = manager()

        assertFailure { testSubject.engine() }
            .isInstanceOf<ProtonAuthException>()
            .messageContains("Proton session")
    }

    @Test
    fun missingPasswordFailsWithoutLogin() {
        storeEncrypted("s1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        val testSubject = manager(password = null)

        assertFailure { testSubject.engine() }
            .isInstanceOf<ProtonAuthException>()
            .messageContains("Proton session")
        assertThat(engine.calls).containsExactly("resume s1")
    }

    @Test
    fun authFailureIsNotRetried() {
        engine.loginOutcome = LoginOutcome.HumanVerificationRequired("https://verify.proton.me")
        val testSubject = manager()
        assertFailure { testSubject.engine() }

        assertFailure { testSubject.engine() }.isInstanceOf<ProtonAuthException>()

        assertThat(engine.calls).containsExactly("login $USER")
    }

    @Test
    fun networkErrorOnResumeDoesNotLogInAndIsRetried() {
        storeEncrypted("s1")
        engine.resumeError = IOException("PMNET: offline")
        val testSubject = manager()
        assertFailure { testSubject.engine() }.isInstanceOf<IOException>()
        assertThat(engine.calls).containsExactly("resume s1")

        engine.resumeError = null
        testSubject.engine()

        assertThat(engine.resumedSession).isEqualTo("s1")
    }

    @Test
    fun engineCreatedAndStartedOnce() {
        storeEncrypted("s1")
        val testSubject = manager()

        val first = testSubject.engine()
        val second = testSubject.engine()

        assertThat(second).isSameInstanceAs(first)
        assertThat(enginesCreated).isEqualTo(1)
        assertThat(engine.calls).containsExactly("resume s1")
    }

    @Test
    fun rotatedSessionIsStoredEncrypted() {
        storeEncrypted("s1")
        manager().engine()

        engine.listener!!.invoke("s2")

        assertThat(raw()).isNotNull().startsWith("v1:")
        assertThat(raw()).isNotNull().doesNotContain("s2")
        assertThat(storedJson()).isEqualTo("s2")
    }

    @Test
    fun plaintextSessionIsResumedAndReEncrypted() {
        storage.setExtraString(SESSION_KEY, "s1")

        manager().engine()

        assertThat(engine.calls).containsExactly("resume s1")
        assertThat(storedJson()).isEqualTo("s1")
    }

    @Test
    fun plaintextRemovedWhenResumeRejected() {
        storage.setExtraString(SESSION_KEY, "s1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        val testSubject = manager(password = null)

        assertFailure { testSubject.engine() }
            .isInstanceOf<ProtonAuthException>()
            .messageContains("Proton session")
        assertThat(storedJson()).isEqualTo("s1")
    }

    @Test
    fun plaintextEncryptedBeforeNetworkError() {
        storage.setExtraString(SESSION_KEY, "s1")
        engine.resumeError = IOException("PMNET: offline")
        val testSubject = manager()

        assertFailure { testSubject.engine() }.isInstanceOf<IOException>()
        assertThat(storedJson()).isEqualTo("s1")

        engine.resumeError = null
        testSubject.engine()
        assertThat(engine.resumedSession).isEqualTo("s1")
    }

    @Test
    fun undecryptableSessionIsKept() {
        storeEncrypted("s1")
        val before = raw()
        cipher.failDecrypt = true
        val testSubject = manager(password = null)

        assertFailure { testSubject.engine() }
            .isInstanceOf<ProtonAuthException>()
            .messageContains("Proton session")
        assertThat(raw()).isEqualTo(before)
        assertThat(engine.calls).isEmpty()
    }

    @Test
    fun corruptEncodingIsUndecryptable() {
        storage.setExtraString(SESSION_KEY, "v1:%%not base64%%")
        val testSubject = manager(password = null)

        assertFailure { testSubject.engine() }.isInstanceOf<ProtonAuthException>()
        assertThat(raw()).isEqualTo("v1:%%not base64%%")
    }

    @Test
    fun hasStoredSession() {
        assertThat(manager().hasStoredSession()).isFalse()

        storeEncrypted("s1")
        assertThat(manager().hasStoredSession()).isTrue()

        storage.setExtraString(SESSION_KEY, "v1:%%")
        assertThat(manager().hasStoredSession()).isTrue()
    }

    private fun raw(): String? = storage.getExtraString(SESSION_KEY)

    @OptIn(ExperimentalEncodingApi::class)
    private fun storeEncrypted(json: String) {
        storage.setExtraString(SESSION_KEY, "v1:" + Base64.Default.encode(cipher.encrypt(json.encodeToByteArray())))
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun storedJson(): String {
        val value = raw()
        assertThat(value).isNotNull().startsWith("v1:")
        return cipher.decrypt(Base64.Default.decode(value!!.removePrefix("v1:"))).decodeToString()
    }

    private fun manager(password: String? = PASSWORD) = ProtonSessionManager(storage, USER, password, cipher) {
        enginesCreated++
        engine
    }

    private companion object {
        const val USER = "user@proton.me"
        const val PASSWORD = "secret"
        const val SESSION_KEY = "proton.session"
        const val INBOX = "0"

        val syncConfig = SyncConfig(
            expungePolicy = ExpungePolicy.MANUALLY,
            earliestPollDate = null,
            syncRemoteDeletions = true,
            maximumAutoDownloadMessageSize = 0,
            defaultVisibleLimit = 25,
            syncFlags = emptySet(),
        )
    }
}
