package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.artifactErrorCode
import com.garfiec.librechat.core.model.files.FileKind
import com.garfiec.librechat.core.model.files.fileKindOf
import com.garfiec.librechat.feature.chat.components.artifact.artifactDownloadName
import com.garfiec.librechat.feature.chat.components.artifact.artifactFileMime

/** What became of reading a file of an artifact for its text. */
internal sealed interface LibraryFileText {
    /** [text] is the file without its byte order mark, [bytes] the file as it is. */
    class Text(val text: String, val bytes: ByteArray) : LibraryFileText
    class NotText(val bytes: ByteArray) : LibraryFileText
    data object TooLarge : LibraryFileText

    /** The artifact, its version or the user's access to it is gone. */
    data object Gone : LibraryFileText
    data object Failed : LibraryFileText
}

/**
 * Reads [file] of [ref], unless its size already says that it is too large to show. Whether it is text is
 * told from its bytes, as the web does.
 */
internal suspend fun ArtifactsRepository.readText(ref: ArtifactVersionRef, file: LibraryCodeFile): LibraryFileText {
    if (file.size > MAX_SHOWN_BYTES) return LibraryFileText.TooLarge
    return when (val result = file(ref, file.path)) {
        is Result.Success -> textOf(result.data)
        is Result.Error -> if (result.isGone) LibraryFileText.Gone else LibraryFileText.Failed
        Result.Loading -> LibraryFileText.Failed
    }
}

private fun textOf(bytes: ByteArray): LibraryFileText {
    if (bytes.size > MAX_SHOWN_BYTES) return LibraryFileText.TooLarge
    if (0 in bytes) return LibraryFileText.NotText(bytes)
    return try {
        LibraryFileText.Text(bytes.decodeToString(throwOnInvalidSequence = true).removePrefix(BYTE_ORDER_MARK), bytes)
    } catch (_: CharacterCodingException) {
        LibraryFileText.NotText(bytes)
    }
}

/** The name a file of an artifact is saved, opened and shared under: the last part of [path], as one plain file name. */
internal fun libraryFileName(path: String): String = artifactDownloadName(path.substringAfterLast('/'), mime = null)

/**
 * The type another app gets the file [name] as. One too large to look into goes by its name alone. Null when
 * nothing tells: it goes out as plain bytes.
 */
internal fun libraryFileMime(name: String, content: LibraryCodeContent): String? {
    val extension = name.substringAfterLast('.', "").lowercase()
    return when {
        extension.isEmpty() -> null
        content is LibraryCodeContent.Text -> artifactFileMime(name.lowercase())
        content == LibraryCodeContent.TooLarge && isNamedAsText(name, extension) -> artifactFileMime(name.lowercase())
        else -> BINARY_TYPES[extension]
    }
}

private fun isNamedAsText(name: String, extension: String): Boolean =
    extension in TEXT_DATA || fileKindOf(name, mimeType = null).let { it == FileKind.TEXT || it == FileKind.CODE }

/** The artifact, its version or the user's access to it is gone. */
internal val Result.Error.isGone: Boolean get() = artifactErrorCode() in GONE_CODES

private val GONE_CODES = setOf(LibraryRefusal.NOT_FOUND, LibraryRefusal.VERSION_NOT_FOUND, LibraryRefusal.FORBIDDEN)

/** Upstream `SHOWN_SIZE` (`client/src/components/Exhibit/Code.tsx`). */
private const val MAX_SHOWN_BYTES = 1_048_576
private const val BYTE_ORDER_MARK = "\uFEFF"

/** Text that [fileKindOf] counts among data, tables or images, which are not all text. */
private val TEXT_DATA =
    setOf("json", "jsonl", "ndjson", "geojson", "xml", "yaml", "yml", "toml", "ini", "sql", "csv", "tsv", "svg", "mmd")

private val BINARY_TYPES = mapOf(
    "png" to "image/png",
    "jpg" to "image/jpeg",
    "jpeg" to "image/jpeg",
    "gif" to "image/gif",
    "webp" to "image/webp",
    "avif" to "image/avif",
    "pdf" to "application/pdf",
)
