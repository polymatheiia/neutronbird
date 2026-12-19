package net.pmclient.backend.proton

import com.fsck.k9.backend.api.FolderInfo
import com.fsck.k9.mail.FolderType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.thunderbird.feature.mail.folder.api.FOLDER_DEFAULT_PATH_DELIMITER

@Serializable
data class ProtonFolder(
    val id: String,
    val name: String,
    val kind: ProtonFolderKind,
    val parentId: String? = null,
)

@Serializable
enum class ProtonFolderKind {
    @SerialName("system")
    SYSTEM,

    @SerialName("folder")
    FOLDER,

    @SerialName("label")
    LABEL,
}

@Serializable
data class ProtonMessageMeta(
    val id: String,
    val time: Long,
    val unread: Boolean,
    val starred: Boolean,
    val replied: Boolean,
)

private const val LABELS_ROOT = "Labels"

private val systemFolderTypes = mapOf(
    "0" to FolderType.INBOX,
    "8" to FolderType.DRAFTS,
    "7" to FolderType.SENT,
    "3" to FolderType.TRASH,
    "4" to FolderType.SPAM,
    "6" to FolderType.ARCHIVE,
)

/**
 * Maps a Proton label to a Thunderbird folder: system labels keep their name, folders are
 * shown as `Parent/Child`, labels under `Labels/`. [all] (id → folder) resolves parents.
 */
fun ProtonFolder.toFolderInfo(all: Map<String, ProtonFolder>): FolderInfo {
    val displayName = when (kind) {
        ProtonFolderKind.SYSTEM -> name
        ProtonFolderKind.FOLDER -> path(all)
        ProtonFolderKind.LABEL -> LABELS_ROOT + FOLDER_DEFAULT_PATH_DELIMITER + path(all)
    }

    return FolderInfo(
        serverId = id,
        name = displayName,
        type = systemFolderTypes[id] ?: FolderType.REGULAR,
        folderPathDelimiter = FOLDER_DEFAULT_PATH_DELIMITER,
    )
}

private fun ProtonFolder.path(all: Map<String, ProtonFolder>): String {
    val names = ArrayDeque<String>()
    val seen = mutableSetOf<String>()
    var current: ProtonFolder? = this

    // `seen` stops a parent cycle; a parent missing from `all` ends the path there.
    while (current != null && seen.add(current.id)) {
        names.addFirst(current.name)
        current = current.parentId?.let(all::get)
    }

    return names.joinToString(FOLDER_DEFAULT_PATH_DELIMITER)
}
