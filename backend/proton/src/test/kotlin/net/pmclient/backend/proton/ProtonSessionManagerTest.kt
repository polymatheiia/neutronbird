package net.pmclient.backend.proton

import app.k9mail.backend.testing.InMemoryBackendStorage
import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import assertk.assertions.isSameInstanceAs
import assertk.assertions.messageContains
import com.fsck.k9.backend.api.SyncConfig
import com.fsck.k9.backend.api.SyncConfig.ExpungePolicy
import java.io.IOException
import kotlinx.coroutines.test.runTest
import net.thunderbird.components.core.logging.testing.TestLogger
import org.junit.After
import org.junit.Test

class ProtonSessionManagerTest {
    private val storage = InMemoryBackendStorage()
    private val engine = FakeProtonEngine()
    private var enginesCreated = 0

    @After
    fun tearDown() {
        PendingSessions.take(USER)
    }

    @Test
    fun resumesFromStoredSession() {
        storage.setExtraString(SESSION_KEY, "s1")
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
        assertThat(storage.getExtraString(SESSION_KEY)).isEqualTo("p1")
        assertThat(PendingSessions.take(USER)).isNull()
    }

    @Test
    fun persistsRotatedSession() {
        storage.setExtraString(SESSION_KEY, "s1")
        manager().engine()

        engine.listener!!.invoke("s2")

        assertThat(storage.getExtraString(SESSION_KEY)).isEqualTo("s2")
        val restarted = FakeProtonEngine()
        ProtonSessionManager(storage, USER, PASSWORD) { restarted }.engine()
        assertThat(restarted.resumedSession).isEqualTo("s2")
    }

    @Test
    fun rotationDuringPendingResumeIsKept() {
        PendingSessions.put(USER, "p1")
        engine.rotateOnResume = "p2"

        manager().engine()

        assertThat(storage.getExtraString(SESSION_KEY)).isEqualTo("p2")
    }

    @Test
    fun revokedSessionFailsSyncWithClearMessage() = runTest {
        storage.setExtraString(SESSION_KEY, "s1")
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
        storage.setExtraString(SESSION_KEY, "s1")
        engine.resumeError = ProtonAuthException("PMAUTH: refresh rejected")
        engine.loginOutcome = LoginOutcome.Success("s9")

        manager().engine()

        assertThat(engine.calls).containsExactly("resume s1", "login $USER")
        assertThat(storage.getExtraString(SESSION_KEY)).isEqualTo("s9")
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
        storage.setExtraString(SESSION_KEY, "s1")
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
        storage.setExtraString(SESSION_KEY, "s1")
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
        storage.setExtraString(SESSION_KEY, "s1")
        val testSubject = manager()

        val first = testSubject.engine()
        val second = testSubject.engine()

        assertThat(second).isSameInstanceAs(first)
        assertThat(enginesCreated).isEqualTo(1)
        assertThat(engine.calls).containsExactly("resume s1")
    }

    private fun manager(password: String? = PASSWORD) = ProtonSessionManager(storage, USER, password) {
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
