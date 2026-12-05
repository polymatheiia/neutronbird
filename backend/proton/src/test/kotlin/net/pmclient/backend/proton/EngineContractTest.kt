package net.pmclient.backend.proton

import assertk.assertFailure
import assertk.assertThat
import assertk.assertions.hasMessage
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import assertk.assertions.isSameInstanceAs
import java.io.IOException
import kotlin.test.Test

class EngineContractTest {

    @Test
    fun authErrorBecomesProtonAuthExceptionWithoutPrefix() {
        val result = EngineContract.error(Exception("PMAUTH: Proton session expired: 401"))

        assertThat(result).isInstanceOf<ProtonAuthException>().hasMessage("Proton session expired: 401")
    }

    @Test
    fun networkErrorBecomesIOExceptionKeepingCause() {
        val original = Exception("PMNET: dial tcp: no route to host")

        val result = EngineContract.error(original)

        assertThat(result).isInstanceOf<IOException>().hasMessage("dial tcp: no route to host")
        assertThat(result.cause).isSameInstanceAs(original)
    }

    @Test
    fun otherErrorIsReturnedUnchanged() {
        val original = Exception("message id list is not a JSON string array")

        assertThat(EngineContract.error(original)).isSameInstanceAs(original)
    }

    @Test
    fun errorWithoutMessageIsReturnedUnchanged() {
        val original = Exception()

        assertThat(EngineContract.error(original)).isSameInstanceAs(original)
    }

    @Test
    fun loginStates() {
        assertThat(EngineContract.loginOutcome("OK", hvUrl = "", sessionJson = "{s}"))
            .isEqualTo(LoginOutcome.Success("{s}"))
        assertThat(EngineContract.loginOutcome("HV_REQUIRED", hvUrl = "https://verify", sessionJson = ""))
            .isEqualTo(LoginOutcome.HumanVerificationRequired("https://verify"))
        assertThat(EngineContract.loginOutcome("TOTP_REQUIRED", hvUrl = "", sessionJson = ""))
            .isEqualTo(LoginOutcome.TotpRequired)
    }

    @Test
    fun idsAreEncodedAsJsonStringArray() {
        assertThat(EngineContract.idsJson(listOf("a1==", "b\"2")))
            .isEqualTo("""["a1==","b\"2"]""")
        assertThat(EngineContract.idsJson(emptyList())).isEqualTo("[]")
    }

    @Test
    fun unknownLoginStateFails() {
        assertFailure { EngineContract.loginOutcome("FIDO_REQUIRED", hvUrl = "", sessionJson = "") }
            .isInstanceOf<IllegalStateException>()
    }
}
