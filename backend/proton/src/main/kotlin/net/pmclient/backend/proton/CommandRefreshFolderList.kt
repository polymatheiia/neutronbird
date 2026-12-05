package net.pmclient.backend.proton

import com.fsck.k9.backend.api.BackendStorage
import com.fsck.k9.backend.api.updateFolders
import net.thunderbird.feature.mail.folder.api.FOLDER_DEFAULT_PATH_DELIMITER
import net.thunderbird.feature.mail.folder.api.FolderPathDelimiter

internal class CommandRefreshFolderList(
    private val backendStorage: BackendStorage,
    private val engineProvider: () -> ProtonEngine,
) {

    fun refreshFolderList(): FolderPathDelimiter {
        val remoteFolders = engineProvider().listFolders()
        val remoteById = remoteFolders.associateBy { it.id }
        val localFolderServerIds = backendStorage.getFolderServerIds().toSet()

        backendStorage.updateFolders {
            val (existing, new) = remoteFolders
                .map { it.toFolderInfo(remoteById) }
                .partition { it.serverId in localFolderServerIds }

            createFolders(new)

            // Renames on the web (and parent renames, which change child paths).
            for (folder in existing) {
                changeFolder(folder.serverId, folder.name, folder.type)
            }

            deleteFolders((localFolderServerIds - remoteById.keys).toList())
        }

        return FOLDER_DEFAULT_PATH_DELIMITER
    }
}
