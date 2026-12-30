package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable

/** Changes to the files of a library artifact, one of them on screen. */
@Immutable
data class LibraryArtifactEditorUiState(
    /** The version being changed. Null until it is known. */
    val version: Int? = null,
    val files: List<LibraryCodeFile> = emptyList(),
    val file: LibraryCodeFile? = null,
    val content: LibraryEditorContent = LibraryEditorContent.Loading,
    /** Paths of the changed files. */
    val changed: Set<String> = emptySet(),
    val publishing: Boolean = false,
    val notice: LibraryEditorNotice? = null,
    /** Where a build failed, until that file is changed. */
    val mark: LibraryEditorMark? = null,
    val question: LibraryEditorQuestion? = null,
    /** The device won't store the text, which is lost if the app closes. */
    val notKept: Boolean = false,
)

@Immutable
sealed interface LibraryEditorContent {
    data object Loading : LibraryEditorContent
    data object Failed : LibraryEditorContent

    /** The artifact, or the user's access to it, is gone. */
    data object Gone : LibraryEditorContent
    data object NotText : LibraryEditorContent
    data object TooLarge : LibraryEditorContent
    data object MixedLineEndings : LibraryEditorContent

    @Immutable
    class Text(val field: TextFieldState) : LibraryEditorContent
}

@Immutable
data class LibraryEditorMark(val path: String, val line: Int)

/** What is asked over the editor. */
@Immutable
sealed interface LibraryEditorQuestion {
    /** Changes to [paths] of [version] were left unpublished. */
    data class Resume(val version: Int, val paths: List<String>) : LibraryEditorQuestion
    data object Discard : LibraryEditorQuestion

    /** [version] is the one the user's changes are to follow. */
    data class Publish(val version: Int, val paths: List<String>, val note: TextFieldState) : LibraryEditorQuestion

    /** Someone else changed [paths] in [version]. */
    data class Replace(val version: Int, val paths: List<String>) : LibraryEditorQuestion
}

/** Why the changes are not published, or what became of them. The text stays on screen whatever it says. */
@Immutable
sealed interface LibraryEditorNotice {
    /** [version] appeared meanwhile and changed [paths] among the user's files. */
    data class Conflict(val version: Int, val paths: List<String>) : LibraryEditorNotice
    data class BuildFailed(val problems: List<LibraryBuildProblem>) : LibraryEditorNotice

    /** [limit] in bytes. */
    data class FileTooLarge(val path: String, val limit: Long?) : LibraryEditorNotice

    /** No answer came, and nothing could be found out since. */
    data object Unclear : LibraryEditorNotice

    /** No answer came, and [version] is still the newest. */
    data class NotYet(val version: Int) : LibraryEditorNotice

    /** Something in what was sent isn't in [version], the newest, and never gets out by itself. */
    data class NotMade(val version: Int) : LibraryEditorNotice

    /** What was sent before the app went away did arrive. */
    data class Arrived(val version: Int) : LibraryEditorNotice
    data class Refused(val reason: LibraryEditorRefusal) : LibraryEditorNotice
}

@Immutable
data class LibraryBuildProblem(val message: String, val path: String? = null, val line: Int? = null, val column: Int? = null)

enum class LibraryEditorRefusal {
    OFFLINE,
    SIGNED_OUT,
    GONE,

    /** The user may still open the artifact. */
    MAY_NOT_EDIT,
    BUILD_UNAVAILABLE,

    /** The server's content rules. */
    BLOCKED,
    VERSION_TOO_LARGE,

    /** Too much to send at once. */
    REQUEST_TOO_LARGE,

    /** The artifact has as many versions with a note as the server keeps. */
    NOTE_LIMIT,
    TOO_OFTEN,
    OTHER,
}
