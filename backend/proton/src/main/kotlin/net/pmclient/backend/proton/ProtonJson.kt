package net.pmclient.backend.proton

import kotlinx.serialization.json.Json

/** Parses the JSON lists the engine returns. */
object ProtonJson {
    private val json = Json { ignoreUnknownKeys = true }

    fun folders(text: String): List<ProtonFolder> = json.decodeFromString(text)

    fun messages(text: String): List<ProtonMessageMeta> = json.decodeFromString(text)
}
