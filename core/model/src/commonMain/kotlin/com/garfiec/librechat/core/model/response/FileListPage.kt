package com.garfiec.librechat.core.model.response

import com.garfiec.librechat.core.model.FileObject
import kotlinx.serialization.Serializable

/**
 * One page of `GET /api/files?paged=true`. A server that ignores `paged` answers the bare array,
 * which the API reads as a single page with no [nextCursor].
 */
@Serializable
data class FileListPage(
    val files: List<FileObject> = emptyList(),
    val nextCursor: String? = null,
    val total: Int? = null,
)

/** `sortBy` values `GET /api/files?paged=true` accepts; anything else answers 400. */
enum class FileListSortBy(val wire: String) {
    UPDATED_AT("updatedAt"),
    FILENAME("filename"),
    BYTES("bytes"),
}
