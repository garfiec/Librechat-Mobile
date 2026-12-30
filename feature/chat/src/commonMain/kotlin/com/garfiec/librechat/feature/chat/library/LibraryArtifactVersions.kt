package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.TextFieldState
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The list of an artifact's versions while it is open, read page by page, and the notes on them. */
internal class LibraryArtifactVersions(
    private val repository: ArtifactsRepository,
    private val artifactId: String,
    private val scope: CoroutineScope,
) {
    private val _ui = MutableStateFlow<LibraryVersionsUi?>(null)
    val ui: StateFlow<LibraryVersionsUi?> = _ui.asStateFlow()

    private var load: Job? = null
    private var before: Int? = null

    fun open() {
        if (_ui.value != null) return
        before = null
        _ui.value = LibraryVersionsUi()
        loadMore()
    }

    fun close() {
        load?.cancel()
        _ui.value = null
    }

    fun loadMore() {
        val state = _ui.value ?: return
        if (!state.hasMore || state.loading || state.failed) return
        _ui.value = state.copy(loading = true)
        load = scope.launch {
            when (val result = repository.versions(artifactId, before)) {
                is Result.Success -> {
                    before = result.data.nextBefore
                    val page = result.data.data.map { it.toRow() }
                    _ui.update { it?.copy(rows = it.rows + page, hasMore = before != null, loading = false) }
                }
                is Result.Error -> _ui.update { it?.copy(loading = false, failed = true) }
                Result.Loading -> Unit
            }
        }
    }

    fun retry() {
        _ui.update { it?.copy(failed = false) }
        loadMore()
    }

    fun editNote(version: Int) = _ui.update { state ->
        val row = state?.rows?.firstOrNull { it.number == version }
        if (row == null || state.note != null) state else state.copy(note = LibraryNoteUi(version, TextFieldState(row.note.orEmpty())))
    }

    fun closeNote() = _ui.update { if (it?.note?.saving == true) it else it?.copy(note = null) }

    fun saveNote() {
        val state = _ui.value ?: return
        val edit = state.note?.takeIf { it.canSave } ?: return
        val note = edit.text.trimmed.ifEmpty { null }
        // After a failure the server may have the new note all the same, so the old one is sent too.
        val isUnchanged = note == state.rows.firstOrNull { it.number == edit.version }?.note
        if (isUnchanged && edit.problem != LibrarySaveProblem.FAILED) return closeNote()
        _ui.value = state.copy(note = edit.copy(saving = true, problem = null))
        scope.launch {
            when (val result = repository.setNote(ArtifactVersionRef(artifactId, edit.version), note)) {
                is Result.Success -> _ui.update { now ->
                    now?.copy(
                        rows = now.rows.map { if (it.number == edit.version) it.copy(note = result.data.label) else it },
                        note = null,
                    )
                }
                is Result.Error -> _ui.update { it?.copy(note = edit.copy(problem = result.saveProblem())) }
                Result.Loading -> Unit
            }
        }
    }

    private fun LibraryArtifactVersion.toRow() = LibraryVersionRow(number, label, fileCount, createdAt)
}
