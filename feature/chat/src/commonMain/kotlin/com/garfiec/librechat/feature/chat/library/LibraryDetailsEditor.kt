package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.data.repository.artifactError
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.UpdateLibraryArtifactRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The dialog that edits an artifact's title and description. */
internal class LibraryDetailsEditor(
    private val repository: ArtifactsRepository,
    private val scope: CoroutineScope,
    /** The artifact as this change, or someone else's first, left it. */
    private val onChanged: (LibraryArtifact) -> Unit,
    /** It was deleted, or is no longer the user's to see. */
    private val onGone: (artifactId: String) -> Unit = {},
) {
    private val _ui = MutableStateFlow<LibraryDetailsUi?>(null)
    val ui: StateFlow<LibraryDetailsUi?> = _ui.asStateFlow()

    /** What the text is compared with: the artifact as the dialog opened, or as a conflict reported it. */
    private var seen: LibraryArtifact? = null

    fun open(artifact: LibraryArtifact) {
        if (_ui.value != null) return
        seen = artifact
        _ui.value = LibraryDetailsUi(TextFieldState(artifact.title), TextFieldState(artifact.description.orEmpty()))
    }

    fun close() {
        if (_ui.value?.saving != true) _ui.value = null
    }

    fun save() {
        val edit = _ui.value?.takeIf { it.canSave } ?: return
        val from = seen ?: return
        val request = edit.changesTo(from) ?: return close()
        _ui.value = edit.copy(saving = true, problem = null)
        scope.launch {
            _ui.value = when (val result = repository.update(from.artifactId, request)) {
                is Result.Success -> {
                    onChanged(result.data)
                    null
                }
                is Result.Error -> refused(edit, from, result)
                Result.Loading -> edit
            }
        }
    }

    private fun refused(edit: LibraryDetailsUi, from: LibraryArtifact, result: Result.Error): LibraryDetailsUi? {
        val refusal = result.artifactError()
        val current = refusal?.current?.artifact?.takeIf { refusal.code == LibraryRefusal.REVISION_CONFLICT }
        if (current == null) {
            val problem = result.saveProblem()
            if (problem == LibrarySaveProblem.GONE) onGone(from.artifactId)
            return edit.copy(problem = problem)
        }
        // What the user left alone takes over the other change, or saving again would undo it.
        if (edit.title.trimmed == from.title) edit.title.setTextAndPlaceCursorAtEnd(current.title)
        if (edit.description.trimmed == from.description.orEmpty()) {
            edit.description.setTextAndPlaceCursorAtEnd(current.description.orEmpty())
        }
        seen = current
        onChanged(current)
        // Nothing left to change: an earlier try did arrive, and only its answer was lost.
        if (edit.changesTo(current) == null) return null
        return edit.copy(
            problem = LibrarySaveProblem.CONFLICT,
            seenTitle = current.title,
            seenDescription = current.description.orEmpty(),
        )
    }

    /** Null when nothing changed. An empty description clears it. */
    private fun LibraryDetailsUi.changesTo(artifact: LibraryArtifact): UpdateLibraryArtifactRequest? {
        val newTitle = title.trimmed.takeIf { it != artifact.title }
        val newDescription = description.trimmed.takeIf { it != artifact.description.orEmpty() }
        if (newTitle == null && newDescription == null) return null
        return UpdateLibraryArtifactRequest(artifact.revision, newTitle, newDescription)
    }
}
