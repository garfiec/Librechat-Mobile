package com.garfiec.librechat.feature.chat.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.PermissionBits
import com.garfiec.librechat.feature.chat.components.AttachmentDownload
import com.garfiec.librechat.feature.chat.components.codeLanguage
import com.garfiec.librechat.feature.chat.components.codeRows
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The source files of one version of a library artifact, starting with the one its page is made from. The
 * newest version gives way to each newer one, once that is read; an older one that was asked for stays.
 */
class LibraryArtifactCodeViewModel internal constructor(
    private val repository: ArtifactsRepository,
    private val artifactId: String,
    version: Int,
    private val defaultDispatcher: CoroutineDispatcher,
    /** The file to start with; null or missing is the version's main one. */
    private var path: String? = null,
) : ViewModel() {
    private var ref = ArtifactVersionRef(artifactId, version)
    private val _state = MutableStateFlow(LibraryArtifactCodeUiState(version))
    val state: StateFlow<LibraryArtifactCodeUiState> = _state.asStateFlow()

    private var loading: Job? = null

    /** Reads the version that is to take the place of the one on screen. */
    private var following: Job? = null

    /** The newest version to take that place. Still newer than the one on screen when it was missed. */
    private var awaited = 0

    /** The newest version was on screen, so what is newer takes its place. */
    private var followsNewest = false

    /** The user may change files, and the version is the newest. */
    private var mayEdit = false

    /** The file on screen, once it is read. */
    private var read: LibraryFileText? = null

    /** The text on screen as it is in the file, or null. */
    val text: String? get() = (read as? LibraryFileText.Text)?.text

    init {
        loadVersion()
        viewModelScope.launch {
            repository.published.collect { if (it.artifactId == artifactId && it.version > ref.version && followsNewest) follow(it) }
        }
    }

    private fun follow(published: ArtifactVersionRef) {
        if (read.isShown) return readBehind(published)
        following?.cancel()
        ref = published
        path = _state.value.file?.path ?: path
        _state.update { it.copy(version = published.version, file = null, canEdit = false) }
        loadVersion()
    }

    /** Reads [published], or what is newer still, while the text on screen stays. It also stays when that fails. */
    private fun readBehind(published: ArtifactVersionRef) {
        if (following?.isActive == true && published.version <= awaited) return
        awaited = published.version
        following?.cancel()
        following = viewModelScope.launch {
            var detail = repository.version(published).getOrNull() ?: return@launch
            if (detail.artifact.currentVersion > published.version) {
                detail = repository.version(published.copy(version = detail.artifact.currentVersion)).getOrNull() ?: return@launch
            }
            val shown = detail.version ?: return@launch
            val next = published.copy(version = shown.number)
            val isNewest = shown.number == detail.artifact.currentVersion
            val mayEditNext = isNewest && PermissionBits.has(detail.artifact.permissions, PermissionBits.EDIT)
            val files = shown.files.map { LibraryCodeFile(it.path, it.size) }
            // Again when another file was chosen meanwhile.
            do {
                val wanted = _state.value.file?.path
                val file = files.fileAt(wanted, shown.entry) ?: return@launch
                val opened = readFile(next, file, mayEditNext)
                if (!opened.result.isShown) return@launch
                val isWanted = wanted == _state.value.file?.path
                if (isWanted) {
                    loading?.cancel()
                    ref = next
                    awaited = detail.artifact.currentVersion
                    mayEdit = mayEditNext
                    read = opened.result
                    _state.value = LibraryArtifactCodeUiState(
                        version = next.version,
                        title = detail.artifact.title.takeIf(String::isNotBlank),
                        files = files,
                        file = file,
                        content = opened.content,
                        canEdit = opened.canEdit,
                        updatedTo = next.version,
                    )
                }
            } while (!isWanted)
        }
    }

    /** Tries a version again that couldn't be read when it was made. */
    fun catchUp() {
        if (followsNewest && awaited > ref.version) follow(ref.copy(version = awaited))
    }

    fun endUpdate(version: Int) = _state.update { if (it.updatedTo == version) it.copy(updatedTo = null) else it }

    fun retry() {
        _state.value.file?.let(::open) ?: loadVersion()
    }

    fun choose(file: LibraryCodeFile) {
        if (file != _state.value.file) open(file)
    }

    /** The bytes of [file], read again unless it is on screen. */
    internal suspend fun download(file: LibraryCodeFile): AttachmentDownload {
        val held = if (file == _state.value.file) read else null
        val bytes = (held as? LibraryFileText.Text)?.bytes
            ?: (held as? LibraryFileText.NotText)?.bytes
            ?: repository.file(ref, file.path).getOrNull()
        return if (bytes == null) AttachmentDownload.Failed else AttachmentDownload.Bytes(bytes)
    }

    private fun loadVersion() {
        loading?.cancel()
        read = null
        _state.update { it.copy(content = LibraryCodeContent.Loading) }
        loading = viewModelScope.launch {
            when (val result = repository.version(ref)) {
                is Result.Success -> {
                    val shown = result.data.version
                    val artifact = result.data.artifact
                    val isNewest = shown?.number == artifact.currentVersion
                    // The one the user published may have been followed by a colleague's.
                    if (followsNewest && artifact.currentVersion > ref.version) {
                        return@launch follow(ref.copy(version = artifact.currentVersion))
                    }
                    followsNewest = isNewest
                    mayEdit = isNewest && PermissionBits.has(artifact.permissions, PermissionBits.EDIT)
                    val files = shown?.files.orEmpty().map { LibraryCodeFile(it.path, it.size) }
                    _state.update { it.copy(title = artifact.title.takeIf(String::isNotBlank), files = files) }
                    files.fileAt(path, shown?.entry)?.let(::open)
                        ?: _state.update { it.copy(content = LibraryCodeContent.Failed) }
                }
                is Result.Error -> _state.update {
                    it.copy(content = if (result.isGone) LibraryCodeContent.Gone else LibraryCodeContent.Failed)
                }
                Result.Loading -> Unit
            }
        }
    }

    private fun open(file: LibraryCodeFile) {
        loading?.cancel()
        read = null
        _state.update { it.copy(file = file, content = LibraryCodeContent.Loading, canEdit = false) }
        loading = viewModelScope.launch {
            val opened = readFile(ref, file, mayEdit)
            read = opened.result
            _state.update { it.copy(content = opened.content, canEdit = opened.canEdit) }
        }
    }

    private class OpenedFile(val result: LibraryFileText, val content: LibraryCodeContent, val canEdit: Boolean)

    private suspend fun readFile(ref: ArtifactVersionRef, file: LibraryCodeFile, mayEdit: Boolean) = withContext(defaultDispatcher) {
        val result = repository.readText(ref, file)
        // One too large for the editor says so there.
        val canEdit = mayEdit && result is LibraryFileText.Text && result.editable(file.path) != null
        OpenedFile(result, result.toContent(file.path), canEdit)
    }

    private fun List<LibraryCodeFile>.fileAt(path: String?, entry: String?): LibraryCodeFile? =
        find { it.path == path } ?: find { it.path == entry } ?: firstOrNull()

    /** There is something of the file to see, so not a failure. */
    private val LibraryFileText?.isShown: Boolean
        get() = this != null && this != LibraryFileText.Failed && this != LibraryFileText.Gone

    private fun LibraryFileText.toContent(path: String): LibraryCodeContent = when (this) {
        is LibraryFileText.Text -> LibraryCodeContent.Text(codeRows(text), codeLanguage(path, text.length))
        is LibraryFileText.NotText -> LibraryCodeContent.NotText
        LibraryFileText.TooLarge -> LibraryCodeContent.TooLarge
        LibraryFileText.Gone -> LibraryCodeContent.Gone
        LibraryFileText.Failed -> LibraryCodeContent.Failed
    }
}
