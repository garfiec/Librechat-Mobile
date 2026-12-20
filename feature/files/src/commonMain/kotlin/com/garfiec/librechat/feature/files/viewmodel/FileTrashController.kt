package com.garfiec.librechat.feature.files.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.response.TrashedFile
import com.garfiec.librechat.core.ui.platform.formatFileSize
import com.garfiec.librechat.feature.files.TrashedFileDisplayData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The File Trash (v0.8.10-rc1). [moveToTrash] takes files off the [listed] files at once (the
 * server hides a trashed file from `GET /api/files`) and offers them back through [pendingUndo].
 * The Trash page (`GET /api/files/trash`) loads when first shown and again after a change made
 * elsewhere ([markStale]), with restore and permanent delete per row. A row past its purge time is
 * left out, as the server no longer lists it once its sweep runs.
 */
internal class FileTrashController(
    private val scope: CoroutineScope,
    private val fileRepository: FileRepository,
    private val listed: MutableStateFlow<List<FileObject>>,
    private val onNotice: (FilesNotice) -> Unit,
    /** A file came back out of the Trash: the files list must show it again. */
    private val onRestored: () -> Unit,
    private val clock: Clock = Clock.System,
) {
    private val _state = MutableStateFlow(TrashUiState())
    val state: StateFlow<TrashUiState> = _state.asStateFlow()

    private val _pendingUndo = MutableStateFlow<TrashUndo?>(null)
    val pendingUndo: StateFlow<TrashUndo?> = _pendingUndo.asStateFlow()

    /** What the move behind [pendingUndo] took, for its Undo to bring back. */
    private var undoFiles: List<FileObject> = emptyList()

    private var nextCursor: String? = null
    private var stale = true
    private var visible = false
    private var loadJob: Job? = null

    /** Any of [fileIds] the server could not move come back to the list, flagged on the Undo. */
    fun moveToTrash(fileIds: List<String>) {
        val ids = fileIds.toSet()
        val removed = listed.value.filter { it.fileId in ids }
        if (removed.isEmpty()) {
            onNotice(FilesNotice.TRASH_FAILED)
            return
        }
        listed.update { files -> files.filter { it.fileId !in ids } }
        scope.launch {
            val changed = when (val result = fileRepository.moveFilesToTrash(removed.map { it.fileId })) {
                is Result.Success -> result.data.changed.toSet()
                else -> emptySet()
            }
            val (moved, kept) = removed.partition { it.fileId in changed }
            putBack(kept)
            if (moved.isEmpty()) {
                onNotice(FilesNotice.TRASH_FAILED)
                return@launch
            }
            undoFiles = moved
            adjustTotal(moved.size)
            _pendingUndo.value = TrashUndo((_pendingUndo.value?.id ?: 0L) + 1, moved.size, someKept = kept.isNotEmpty())
            markStale()
        }
    }

    /** The snackbar's Undo for [undoId]: restores what that move took and lists it again. */
    fun undo(undoId: Long) {
        if (_pendingUndo.value?.id != undoId) return
        val files = undoFiles
        dropUndo(undoId)
        scope.launch {
            val result = fileRepository.restoreFiles(files.map { it.fileId })
            val changed = (result as? Result.Success)?.data?.changed?.toSet().orEmpty()
            putBack(files.filter { it.fileId in changed })
            adjustTotal(-changed.size)
            if (changed.size < files.size) onNotice(FilesNotice.RESTORE_FAILED)
            markStale()
        }
    }

    /** The snackbar for [undoId] closed without Undo. */
    fun dropUndo(undoId: Long) {
        if (_pendingUndo.value?.id != undoId) return
        _pendingUndo.value = null
        undoFiles = emptyList()
    }

    private fun putBack(files: List<FileObject>) {
        if (files.isEmpty()) return
        listed.update { current ->
            val known = current.mapTo(HashSet()) { it.fileId }
            current + files.filter { it.fileId !in known }
        }
    }

    /** Loads the first page for the Trash tab's count, unless it is already loaded. */
    fun loadCount() {
        if (stale) load()
    }

    private fun adjustTotal(delta: Int) {
        _state.update { it.copy(total = it.total?.let { total -> (total + delta).coerceAtLeast(0) }) }
    }

    /** The pager settled on the Trash page ([shown]) or left it. */
    fun setVisible(shown: Boolean) {
        visible = shown
        if (shown && stale) load()
    }

    /** The Trash changed outside this page; reloads now if it is in view, else when it next is. */
    fun markStale() {
        stale = true
        if (visible) load()
    }

    fun load() {
        loadJob?.cancel()
        stale = false
        _state.update { it.copy(isLoading = it.files.isEmpty(), loadFailed = false, isLoadingMore = false) }
        loadJob = scope.launch {
            when (val result = fileRepository.getTrashPage(cursor = null)) {
                is Result.Success -> {
                    nextCursor = result.data.nextCursor
                    _state.update {
                        it.copy(
                            files = result.data.files.toRows(),
                            total = result.data.total ?: result.data.files.size.takeIf { nextCursor == null },
                            isLoading = false,
                            canLoadMore = nextCursor != null,
                        )
                    }
                }
                is Result.Error -> {
                    stale = true
                    _state.update { it.copy(isLoading = false, loadFailed = true, canLoadMore = false) }
                }
                is Result.Loading -> Unit
            }
        }
    }

    fun loadMore() {
        val cursor = nextCursor ?: return
        val current = _state.value
        if (current.isLoading || current.isLoadingMore) return
        _state.update { it.copy(isLoadingMore = true) }
        loadJob = scope.launch {
            when (val result = fileRepository.getTrashPage(cursor)) {
                is Result.Success -> {
                    nextCursor = result.data.nextCursor
                    _state.update { state ->
                        val known = state.files.mapTo(HashSet()) { it.fileId }
                        state.copy(
                            files = state.files + result.data.files.toRows().filter { it.fileId !in known },
                            isLoadingMore = false,
                            canLoadMore = nextCursor != null,
                        )
                    }
                }
                // Paging stops until the next load; the rows already shown stay.
                is Result.Error -> _state.update { it.copy(isLoadingMore = false, canLoadMore = false) }
                is Result.Loading -> Unit
            }
        }
    }

    fun restore(fileId: String) {
        if (!markBusy(fileId)) return
        scope.launch {
            val result = fileRepository.restoreFiles(listOf(fileId))
            val restored = result is Result.Success && fileId in result.data.changed
            finish(fileId, removeRow = restored)
            if (restored) onRestored() else onNotice(FilesNotice.RESTORE_FAILED)
        }
    }

    fun purge(fileId: String) {
        if (!markBusy(fileId)) return
        scope.launch {
            val result = fileRepository.purgeFile(fileId)
            // A 404 means it already left the Trash (a sweep or another device).
            val gone = result is Result.Success ||
                ((result as? Result.Error)?.exception as? ApiException)?.statusCode == HTTP_NOT_FOUND
            finish(fileId, removeRow = gone)
            if (!gone) onNotice(FilesNotice.PURGE_FAILED)
        }
    }

    private fun markBusy(fileId: String): Boolean {
        if (fileId in _state.value.busyFileIds) return false
        _state.update { it.copy(busyFileIds = it.busyFileIds + fileId) }
        return true
    }

    private fun finish(fileId: String, removeRow: Boolean) {
        _state.update { state ->
            state.copy(
                files = if (removeRow) state.files.filter { it.fileId != fileId } else state.files,
                total = if (removeRow) state.total?.let { (it - 1).coerceAtLeast(0) } else state.total,
                busyFileIds = state.busyFileIds - fileId,
            )
        }
    }

    private fun List<TrashedFile>.toRows(): List<TrashedFileDisplayData> {
        val now = clock.now()
        return filter { file -> file.purgeAfter?.let(::parseInstant)?.let { it > now } ?: true }
            .map { file ->
                TrashedFileDisplayData(
                    fileId = file.fileId,
                    filename = file.displayName,
                    type = file.type,
                    formattedSize = formatFileSize(file.bytes),
                    purgeAfter = file.purgeAfter,
                )
            }
    }

    private fun parseInstant(value: String): Instant? = runCatching { Instant.parse(value) }.getOrNull()

    private companion object {
        const val HTTP_NOT_FOUND = 404
    }
}
