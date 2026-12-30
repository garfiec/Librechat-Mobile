package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable

/** The dialog with an artifact's title and description. */
@Immutable
data class LibraryDetailsUi(
    val title: TextFieldState,
    val description: TextFieldState,
    val saving: Boolean = false,
    val problem: LibrarySaveProblem? = null,
    /** What the texts are compared with: as the dialog opened, or as a conflict reported them. */
    val seenTitle: String = title.trimmed,
    val seenDescription: String = description.trimmed,
) {
    val isChanged: Boolean get() = title.trimmed != seenTitle || description.trimmed != seenDescription
    val canSave: Boolean
        get() = !saving && title.trimmed.isNotEmpty() && title.fits(MAX_TITLE_CHARS) && description.fits(MAX_DESCRIPTION_CHARS)
}

/** The dialog with the note of [version]. */
@Immutable
data class LibraryNoteUi(
    val version: Int,
    val text: TextFieldState,
    val saving: Boolean = false,
    val problem: LibrarySaveProblem? = null,
    val seenText: String = text.trimmed,
) {
    val isChanged: Boolean get() = text.trimmed != seenText
    val canSave: Boolean get() = !saving && text.fits(MAX_NOTE_CHARS)
}

/** The list of versions, newest first. [note] is open over it. */
@Immutable
data class LibraryVersionsUi(
    val rows: List<LibraryVersionRow> = emptyList(),
    val hasMore: Boolean = true,
    val loading: Boolean = false,
    /** The next page could not be read. */
    val failed: Boolean = false,
    val note: LibraryNoteUi? = null,
)

@Immutable
data class LibraryVersionRow(val number: Int, val note: String?, val fileCount: Int, val createdAt: String?)

/** Why a dialog is still open after saving. */
enum class LibrarySaveProblem {
    /** Someone else changed the details meanwhile; saving again builds on theirs. */
    CONFLICT,
    GONE,
    MAY_NOT_EDIT,

    /** The server's content rules. */
    BLOCKED,

    /** The artifact has as many versions with a note as the server keeps. */
    NOTE_LIMIT,
    FAILED,
}

/** The text as the server stores and counts it. */
val TextFieldState.trimmed: String get() = text.trim().toString()

internal fun TextFieldState.fits(limit: Int): Boolean = trimmed.length <= limit

/** Upstream `ARTIFACT_TITLE_MAX_LENGTH`. */
const val MAX_TITLE_CHARS = 200

/** Upstream `ARTIFACT_DESCRIPTION_MAX_LENGTH`. */
const val MAX_DESCRIPTION_CHARS = 2_000
