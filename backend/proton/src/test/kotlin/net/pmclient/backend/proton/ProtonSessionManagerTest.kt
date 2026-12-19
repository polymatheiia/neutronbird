package net.pmclient.backend.proton

import app.k9mail.backend.testing.InMemoryBackendStorage
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.messageContains
import assertk.assertions.startsWith
import com.fsck.k9.backend.api.SyncConfig
import com.fsck.k9.backend.api.SyncConfig.ExpungePolicy
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.test.runTest
import net.thunderbird.components.core.logging.testing.TestLogger
import org.junit.Test

class ProtonSessionManagerTest {
    private val storage = InMemoryBackendStorage(TestLogger())
    private val engine = FakeProtonEngine()
    private val cipher = FakeSessionCipher()
    private val pendingSessions = PendingSessions()
    private var enginesCreated = 0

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
        pendingSessions.put(USER, "p1")
        val testSubject = manager()

        testSubject.engine()

        assertThat(engine.resumedSession).isEqualTo("p1")
        assertThat(storedJson()).isEqualTo("p1")
        assertThat(pendingSessions.take(USER)).isNull()
    }

    @Test
    fun persistsRotatedSession() {
        storeEncrypted("s1")
        manager().engine()

        engine.listener!!.invoke("s2")

        assertThat(storedJson()).isEqualTo("s2")
        val restarted = FakeProtonEngine()
        ProtonSessionManager(storage, USER, cipher, pendingSessions) { restarted }.engine()
        assertThat(restarted.resumedSession).isEqualTo("s2")
    }

    @Test
    fun rotationDuringPendingResumeIsKept() {
        pendingSessions.put(USER, "p1")
        engine.rotateOnResume = "p2"

        manager().engine()

        assertThat(storedJson()).isEqualTo("p2")
    }

    @Test
    fun revokedSessionFailsSyncWithClearMessage() = runTest {
        storeEncrypted("s1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        val listener = RecordingSyncListener()
        val sync = CommandSync(storage, manager()::engine, TestLogger())

        sync.sync(INBOX, syncConfig, listener)

        assertThat(listener.failure?.first).isNotNull().contains("Proton session")
        assertThat(listener.failure?.second).isNotNull().isInstanceOf<ProtonAuthException>()
        assertThat(listener.events).doesNotContain("finished")
    }

    @Test
    fun revokedStoredSessionFailsWithoutLogin() {
        storeEncrypted("s1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        val testSubject = manager()

        assertFailure { testSubject.engine() }
            .isInstanceOf<ProtonAuthException>()
            .messageContains("Proton session")
        assertThat(engine.calls).containsExactly("resume s1")
    }

    @Test
    fun authFailureIsNotRetried() {
        storeEncrypted("s1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        val testSubject = manager()
        assertFailure { testSubject.engine() }.isInstanceOf<ProtonAuthException>()

        assertFailure { testSubject.engine() }.isInstanceOf<ProtonAuthException>()

        assertThat(engine.calls).containsExactly("resume s1")
    }

    @Test
    fun noSessionFailsWithoutContactingTheServer() {
        val testSubject = manager()

        assertFailure { testSubject.engine() }
            .isInstanceOf<ProtonAuthException>()
            .messageContains("Proton session")
        assertThat(engine.calls).isEmpty()
    }

    @Test
    fun rejectedPendingSessionFails() {
        pendingSessions.put(USER, "p1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        val testSubject = manager()

        assertFailure { testSubject.engine() }.isInstanceOf<ProtonAuthException>()
        assertThat(engine.calls).containsExactly("resume p1")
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
    fun undecryptableSessionIsKept() {
        storeEncrypted("s1")
        val before = raw()
        cipher.failDecrypt = true
        val testSubject = manager()

        assertFailure { testSubject.engine() }
            .isInstanceOf<ProtonAuthException>()
            .messageContains("Proton session")
        assertThat(raw()).isEqualTo(before)
        assertThat(engine.calls).isEmpty()
    }

    @Test
    fun corruptEncodingIsUndecryptable() {
        storage.setExtraString(SESSION_KEY, "v1:%%not base64%%")
        val testSubject = manager()

        assertFailure { testSubject.engine() }.isInstanceOf<ProtonAuthException>()
        assertThat(raw()).isEqualTo("v1:%%not base64%%")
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

    private fun manager() = ProtonSessionManager(storage, USER, cipher, pendingSessions) {
        enginesCreated++
        engine
    }

    private companion object {
        const val USER = "user@proton.me"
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
