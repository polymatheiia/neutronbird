package net.pmclient.backend.proton

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Parses the JSON lists the engine returns. */
object ProtonJson {
    private val json = Json { ignoreUnknownKeys = true }

    fun folders(text: String): List<ProtonFolder> {
        return json.decodeFromString<List<FolderDto>>(text).map { dto ->
            ProtonFolder(
                id = dto.id,
                name = dto.name,
                kind = when (dto.kind) {
                    "system" -> ProtonFolderKind.SYSTEM
                    "folder" -> ProtonFolderKind.FOLDER
                    "label" -> ProtonFolderKind.LABEL
                    else -> throw IllegalArgumentException("unknown folder kind '${dto.kind}'")
                },
                parentId = dto.parentId.ifEmpty { null },
            )
        }
    }

    fun messages(text: String): List<ProtonMessageMeta> {
        return json.decodeFromString<List<MessageDto>>(text).map { dto ->
            ProtonMessageMeta(
                id = dto.id,
                time = dto.time,
                unread = dto.unread,
                starred = dto.starred,
                replied = dto.replied,
            )
        }
    }

    @Serializable
    private class FolderDto(
        val id: String,
        val name: String,
        val kind: String,
        val parentId: String = "",
    )

    @Serializable
    private class MessageDto(
        val id: String,
        val time: Long,
        val unread: Boolean,
        val starred: Boolean,
        val replied: Boolean,
    )
}
