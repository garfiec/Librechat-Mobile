package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import com.garfiec.librechat.feature.chat.library.LibraryEditorRefusal

/** The code of an artifact in a chat message, being changed. */
@Immutable
data class ArtifactEditorUiState(
    val content: ArtifactEditorText = ArtifactEditorText.Loading,
    /** Something would be lost, or left unknown, by closing. */
    val isChanged: Boolean = false,
    val canSave: Boolean = false,
    val saving: Boolean = false,
    val notice: ArtifactEditorNotice? = null,
    /** The device didn't store the text, so it is gone when the app closes. */
    val notKept: Boolean = false,
    /** What is typed is in this process alone, also when that is only for a moment. */
    val isUnstored: Boolean = false,
    /** Shows what a conflict is about. */
    val showsChange: Boolean = false,
    val asksDiscard: Boolean = false,
)

@Immutable
sealed interface ArtifactEditorText {
    data object Loading : ArtifactEditorText
    data object Failed : ArtifactEditorText

    /** The message, or the artifact's place in it, is gone. */
    data object Gone : ArtifactEditorText

    /** The chat's reply is still being written. */
    data object Writing : ArtifactEditorText
    data object NotEditable : ArtifactEditorText

    @Immutable
    class Text(val field: TextFieldState) : ArtifactEditorText
}

/** Why the text isn't saved, or where it comes from. It stays on screen whatever this says. */
@Immutable
sealed interface ArtifactEditorNotice {
    /** The message has [theirs] now, where the user's changes began with [before]. */
    data class Conflict(val before: String, val theirs: String) : ArtifactEditorNotice

    /** No answer came, and the message couldn't be read since. */
    data object Unclear : ArtifactEditorNotice
    data object Writing : ArtifactEditorNotice

    /** A line of the text would end the artifact. */
    data object EndsEarly : ArtifactEditorNotice

    /** The server would store a formula in the text as another one. */
    data object FormulaRewritten : ArtifactEditorNotice

    /** The text was left in the editor before, unsaved. */
    data object Restored : ArtifactEditorNotice

    /** The app was closed with unsaved text in the editor that isn't stored. */
    data object Lost : ArtifactEditorNotice
    data class Refused(val reason: LibraryEditorRefusal) : ArtifactEditorNotice
}
