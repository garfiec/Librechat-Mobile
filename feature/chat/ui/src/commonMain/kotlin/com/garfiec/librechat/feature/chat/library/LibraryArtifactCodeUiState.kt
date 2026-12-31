package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.feature.chat.components.CodeRows

@Immutable
data class LibraryCodeFile(val path: String, val size: Long)

/** The source files of one version of a library artifact, one of them on screen. */
@Immutable
data class LibraryArtifactCodeUiState(
    val version: Int,
    val title: String? = null,
    val files: List<LibraryCodeFile> = emptyList(),
    /** The file on screen. Null while the files are being read, or couldn't be. */
    val file: LibraryCodeFile? = null,
    val content: LibraryCodeContent = LibraryCodeContent.Loading,
    /** The user may change [file], and publish it as the version after this one. */
    val canEdit: Boolean = false,
    /** A newer version that has just taken the place of the one on screen, to be said once. */
    val updatedTo: Int? = null,
)

@Immutable
sealed interface LibraryCodeContent {
    data object Loading : LibraryCodeContent
    data object Failed : LibraryCodeContent

    /** The artifact, its version or the user's access to it is gone. */
    data object Gone : LibraryCodeContent
    data object NotText : LibraryCodeContent
    data object TooLarge : LibraryCodeContent

    @Immutable
    class Text(val rows: CodeRows, val language: String?) : LibraryCodeContent
}
