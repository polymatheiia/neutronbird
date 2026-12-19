package net.thunderbird.android.dev.proton

import net.pmclient.backend.proton.EngineContract
import net.pmclient.backend.proton.LoginOutcome
import net.pmclient.backend.proton.ProtonEngine
import net.pmclient.backend.proton.ProtonFolder
import net.pmclient.backend.proton.ProtonJson
import net.pmclient.backend.proton.ProtonMessageMeta
import net.pmclient.pmengine.LoginResult
import net.pmclient.pmengine.Pmengine

/**
 * [ProtonEngine] on top of the gomobile engine (`libs/pmengine.aar`). Engine errors are mapped by [EngineContract]:
 * "PMAUTH:" → ProtonAuthException, "PMNET:" → IOException.
 */
@Suppress("TooManyFunctions") // One method per engine call, mirroring the ProtonEngine interface.
class GoProtonEngine : ProtonEngine {
    private val engine = Pmengine.newEngine(Pmengine.DefaultAPIURL, Pmengine.DefaultAppVersion)

    override fun login(username: String, password: String): LoginOutcome {
        return call { engine.login(username, password).toOutcome() }
    }

    override fun submitTotp(code: String): LoginOutcome {
        return call { engine.submitTOTP(code).toOutcome() }
    }

    override fun resume(sessionJson: String) {
        call { engine.resume(sessionJson) }
    }

    override fun setSessionListener(listener: (String) -> Unit) {
        engine.setSessionListener { sessionJson -> listener(sessionJson) }
    }

    override fun listFolders(): List<ProtonFolder> {
        return call { ProtonJson.folders(engine.listFolders()) }
    }

    override fun listMessages(labelId: String, limit: Int): List<ProtonMessageMeta> {
        return call { ProtonJson.messages(engine.listMessages(labelId, limit.toLong())) }
    }

    override fun fetchRfc822(messageId: String): ByteArray {
        return call { engine.fetchRFC822(messageId) }
    }

    override fun setRead(ids: List<String>, read: Boolean) {
        call { engine.setRead(EngineContract.idsJson(ids), read) }
    }

    override fun setStarred(ids: List<String>, starred: Boolean) {
        call { engine.setStarred(EngineContract.idsJson(ids), starred) }
    }

    override fun move(ids: List<String>, fromLabelId: String, toLabelId: String) {
        call { engine.move(EngineContract.idsJson(ids), fromLabelId, toLabelId) }
    }

    override fun delete(ids: List<String>) {
        call { engine.delete(EngineContract.idsJson(ids)) }
    }

    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> call(block: () -> T): T {
        return try {
            block()
        } catch (e: Exception) {
            throw EngineContract.error(e)
        }
    }

    private fun LoginResult.toOutcome(): LoginOutcome {
        return EngineContract.loginOutcome(state = state, hvUrl = hvurl, sessionJson = sessionJSON)
    }
}
