package com.garfiec.librechat.feature.chat.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.ArtifactVersionRef
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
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

/** The source files of one version of a library artifact, starting with the one its page is made from. */
class LibraryArtifactCodeViewModel internal constructor(
    private val repository: ArtifactsRepository,
    artifactId: String,
    version: Int,
    private val defaultDispatcher: CoroutineDispatcher,
) : ViewModel() {
    private val ref = ArtifactVersionRef(artifactId, version)
    private val _state = MutableStateFlow(LibraryArtifactCodeUiState(version))
    val state: StateFlow<LibraryArtifactCodeUiState> = _state.asStateFlow()

    private var loading: Job? = null

    /** The file on screen, once it is read. */
    private var read: LibraryFileText? = null

    /** The text on screen as it is in the file, or null. */
    val text: String? get() = (read as? LibraryFileText.Text)?.text

    init {
        loadVersion()
    }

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
        _state.update { it.copy(content = LibraryCodeContent.Loading) }
        viewModelScope.launch {
            when (val result = repository.version(ref)) {
                is Result.Success -> {
                    val shown = result.data.version
                    val files = shown?.files.orEmpty().map { LibraryCodeFile(it.path, it.size) }
                    _state.update { it.copy(title = result.data.artifact.title.takeIf(String::isNotBlank), files = files) }
                    (files.find { it.path == shown?.entry } ?: files.firstOrNull())?.let(::open)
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
        _state.update { it.copy(file = file, content = LibraryCodeContent.Loading) }
        loading = viewModelScope.launch {
            val (result, content) = withContext(defaultDispatcher) {
                val result = repository.readText(ref, file)
                result to result.toContent(file.path)
            }
            read = result
            _state.update { it.copy(content = content) }
        }
    }

    private fun LibraryFileText.toContent(path: String): LibraryCodeContent = when (this) {
        is LibraryFileText.Text -> LibraryCodeContent.Text(codeRows(text), codeLanguage(path, text.length))
        is LibraryFileText.NotText -> LibraryCodeContent.NotText
        LibraryFileText.TooLarge -> LibraryCodeContent.TooLarge
        LibraryFileText.Gone -> LibraryCodeContent.Gone
        LibraryFileText.Failed -> LibraryCodeContent.Failed
    }
}
