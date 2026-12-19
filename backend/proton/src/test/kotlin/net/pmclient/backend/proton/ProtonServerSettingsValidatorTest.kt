package net.pmclient.backend.proton

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import com.fsck.k9.mail.AuthType
import com.fsck.k9.mail.ConnectionSecurity
import com.fsck.k9.mail.ServerSettings
import com.fsck.k9.mail.server.ServerSettingsValidationResult
import java.io.IOException
import kotlin.test.Test

class ProtonServerSettingsValidatorTest {
    private val engine = FakeProtonEngine()
    private var enginesCreated = 0
    private val pendingSessions = PendingSessions()
    private val testSubject = ProtonServerSettingsValidator(
        pendingSessions = pendingSessions,
        engineFactory = {
            enginesCreated++
            engine
        },
    )

    @Test
    fun successStoresPendingSession() {
        engine.loginOutcome = LoginOutcome.Success("session-1")

        val result = testSubject.checkServerSettings(SETTINGS, null)

        assertThat(result).isEqualTo(ServerSettingsValidationResult.Success)
        assertThat(engine.calls).containsExactly("login $USERNAME")
        assertThat(engine.lastPassword).isEqualTo(PASSWORD)
        assertThat(pendingSessions.take(USERNAME)).isEqualTo("session-1")
    }

    @Test
    fun hvThenRetrySucceedsWithSameEngine() {
        engine.loginOutcome = LoginOutcome.HumanVerificationRequired(HV_URL)

        val first = testSubject.checkServerSettings(SETTINGS, null)
        engine.loginOutcome = LoginOutcome.Success("session-2")
        val second = testSubject.checkServerSettings(SETTINGS, null)

        assertThat(first).isEqualTo(ServerSettingsValidationResult.HumanVerificationRequired(HV_URL))
        assertThat(second).isEqualTo(ServerSettingsValidationResult.Success)
        assertThat(enginesCreated).isEqualTo(1)
        assertThat(engine.calls).containsExactly("login $USERNAME", "login $USERNAME")
        assertThat(pendingSessions.take(USERNAME)).isEqualTo("session-2")
    }

    @Test
    fun secondCheckWithPendingSessionDoesNotLogInAgain() {
        // Setup validates incoming and outgoing settings; both are the same Proton account.
        engine.loginOutcome = LoginOutcome.Success("session-1")

        val first = testSubject.checkServerSettings(SETTINGS, null)
        engine.loginOutcome = LoginOutcome.Success("session-2")
        val second = testSubject.checkServerSettings(SETTINGS, null)

        assertThat(first).isEqualTo(ServerSettingsValidationResult.Success)
        assertThat(second).isEqualTo(ServerSettingsValidationResult.Success)
        assertThat(enginesCreated).isEqualTo(1)
        assertThat(engine.calls).containsExactly("login $USERNAME")
        assertThat(pendingSessions.take(USERNAME)).isEqualTo("session-1")
    }

    @Test
    fun totpReportsUnsupported() {
        engine.loginOutcome = LoginOutcome.TotpRequired

        val result = testSubject.checkServerSettings(SETTINGS, null)

        assertThat(result).isEqualTo(
            ServerSettingsValidationResult.AuthenticationError("Two-factor accounts are not supported yet"),
        )
        assertThat(pendingSessions.take(USERNAME)).isNull()
    }

    @Test
    fun authExceptionIsAuthenticationError() {
        engine.loginError = ProtonAuthException("Incorrect login credentials")

        val result = testSubject.checkServerSettings(SETTINGS, null)

        assertThat(result).isEqualTo(
            ServerSettingsValidationResult.AuthenticationError("Incorrect login credentials"),
        )
    }

    @Test
    fun ioExceptionIsNetworkError() {
        val failure = IOException("offline")
        engine.loginError = failure

        val result = testSubject.checkServerSettings(SETTINGS, null)

        assertThat(result).isEqualTo(ServerSettingsValidationResult.NetworkError(failure))
    }

    @Test
    fun unexpectedExceptionIsUnknownError() {
        val failure = IllegalStateException("engine bug")
        engine.loginError = failure

        val result = testSubject.checkServerSettings(SETTINGS, null)

        assertThat(result).isEqualTo(ServerSettingsValidationResult.UnknownError(failure))
    }

    @Test
    fun missingPasswordFailsWithoutLogin() {
        val result = testSubject.checkServerSettings(SETTINGS.copy(password = null), null)

        assertThat(result).isEqualTo(ServerSettingsValidationResult.AuthenticationError("Password required"))
        assertThat(engine.calls).isEmpty()
    }

    @Test
    fun failedLoginReleasesEngine() {
        engine.loginError = ProtonAuthException("Incorrect login credentials")
        testSubject.checkServerSettings(SETTINGS, null)
        engine.loginError = IOException("offline")
        testSubject.checkServerSettings(SETTINGS, null)

        assertThat(enginesCreated).isEqualTo(2)
    }

    @Test
    fun successReleasesEngine() {
        testSubject.checkServerSettings(SETTINGS, null)
        pendingSessions.take(USERNAME)

        testSubject.checkServerSettings(SETTINGS, null)

        assertThat(enginesCreated).isEqualTo(2)
    }

    private companion object {
        const val USERNAME = "validator-test@proton.me"
        const val PASSWORD = "secret"
        const val HV_URL = "https://verify.proton.me/?token=abc"

        val SETTINGS = ServerSettings(
            type = "proton",
            host = "mail.proton.me",
            port = 443,
            connectionSecurity = ConnectionSecurity.SSL_TLS_REQUIRED,
            authenticationType = AuthType.PLAIN,
            username = USERNAME,
            password = PASSWORD,
            clientCertificateAlias = null,
        )
    }
}
