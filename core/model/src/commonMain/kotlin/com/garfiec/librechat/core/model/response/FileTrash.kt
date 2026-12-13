package com.garfiec.librechat.core.model.response

import com.garfiec.librechat.core.model.fileDisplayName
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One file in the Trash (`GET /api/files/trash`), purged by the server after [purgeAfter]. */
@Serializable
data class TrashedFile(
    @SerialName("file_id") val fileId: String,
    val filename: String = "",
    val originalName: String? = null,
    val bytes: Long = 0,
    val type: String = "",
    val context: String? = null,
    val trashedAt: String? = null,
    val purgeAfter: String? = null,
) {
    val displayName: String
        get() = fileDisplayName(fileId, filename, originalName, context)
}

/** One page of `GET /api/files/trash?paged=true`, newest trashed first. */
@Serializable
data class TrashPage(
    val files: List<TrashedFile> = emptyList(),
    val nextCursor: String? = null,
    val total: Int? = null,
)

/** Body of `POST /api/files/trash` and `POST /api/files/trash/actions/restore`. */
@Serializable
data class FileTrashRequest(val fileIds: List<String>)

/**
 * The batch routes' answer: [changed] moved (into or out of the Trash), [failed] did not. Both
 * answer 200 for a partial change.
 */
@Serializable
data class FileTrashResult(
    val changed: List<String> = emptyList(),
    val failed: List<String> = emptyList(),
)
