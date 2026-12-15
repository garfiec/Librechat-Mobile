package com.garfiec.librechat.feature.chat.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.FileExclusionRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.files.FILE_EXCLUSION_LIMIT_CODE
import com.garfiec.librechat.core.ui.media.MediaItem
import com.garfiec.librechat.core.ui.media.MediaPreviewState
import com.garfiec.librechat.feature.chat.components.AttachmentDownload
import com.garfiec.librechat.feature.chat.components.artifact.Artifact
import com.garfiec.librechat.feature.chat.util.ConversationFile
import com.garfiec.librechat.feature.chat.util.ConversationLink
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.util.extractConversationArtifacts
import com.garfiec.librechat.feature.chat.util.extractConversationFiles
import com.garfiec.librechat.feature.chat.util.extractConversationLinks
import com.garfiec.librechat.feature.chat.util.extractConversationMedia
import com.garfiec.librechat.feature.chat.util.toAttachmentDownload
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Backs the "Show all media" gallery for a single conversation. Loads the full (unpaginated)
 * message list once, then derives the Media / Files / Links / Artifacts tabs for the current
 * [MediaScope]. Pure read — never writes Room or mutates branch state.
 */
class ConversationMediaViewModel(
    private val conversationId: String,
    private val messageRepository: MessageRepository,
    private val fileRepository: FileRepository,
    private val userRepository: UserRepository,
    private val serverDataStore: ServerDataStore,
    private val defaultDispatcher: CoroutineDispatcher,
    private val fileExclusionRepository: FileExclusionRepository,
    private val configRepository: ConfigRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConversationMediaUiState())
    val uiState: StateFlow<ConversationMediaUiState> = _uiState.asStateFlow()

    private var allMessages: List<Message> = emptyList()
    private var baseUrl: String = ""

    // Cached so tapping several files doesn't re-fetch the user on each download.
    private var cachedUserId: String? = null

    init {
        load()
    }

    /** `/api/convos/:id/files/exclusion` (0.8.10-rc1): the Files tab can leave files out of later turns. */
    private val exclusionSupported: Boolean
        get() = BackendVersion.supportsFeature(configRepository.detectedBackend.value, "0.8.10-rc1", landedDate = "2026-11-20")

    private fun load() {
        loadExclusion()
        viewModelScope.launch {
            baseUrl = serverDataStore.awaitBaseUrl()
            when (val result = messageRepository.getMessages(conversationId, toolPreviews = true)) {
                is Result.Success -> {
                    allMessages = result.data
                    recompute()
                }
                is Result.Error -> {
                    Logger.e(result.exception) { "Failed to load conversation media: ${result.message}" }
                    _uiState.update { it.copy(isLoading = false, error = result.message) }
                }
                is Result.Loading -> Unit
            }
        }
    }

    fun setScope(scope: MediaScope) {
        if (scope == _uiState.value.scope) return
        _uiState.update { it.copy(scope = scope) }
        viewModelScope.launch { recompute() }
    }

    // Extraction runs the active-branch tree-build plus four regex/scan passes over the full message
    // text, so it stays off the main thread to keep load and scope toggles from hitching the UI.
    private suspend fun recompute() {
        val scope = _uiState.value.scope
        val derived = withContext(defaultDispatcher) {
            val messages = when (scope) {
                MediaScope.ENTIRE -> allMessages
                MediaScope.ACTIVE_BRANCH -> buildActiveMessagePath(allMessages).map { it.message }
            }
            DerivedTabs(
                media = extractConversationMedia(messages, baseUrl),
                files = extractConversationFiles(messages, includeImages = exclusionSupported),
                links = extractConversationLinks(messages),
                artifacts = extractConversationArtifacts(messages),
            )
        }
        _uiState.update {
            it.copy(
                isLoading = false,
                media = derived.media,
                files = derived.files,
                links = derived.links,
                artifacts = derived.artifacts,
            )
        }
    }

    private data class DerivedTabs(
        val media: List<MediaItem>,
        val files: List<ConversationFile>,
        val links: List<ConversationLink>,
        val artifacts: List<List<Artifact>>,
    )

    /**
     * Opens the full-screen pager at [url], swiping over the whole Media tab (the current scope's
     * image set) — same viewer as the in-chat one. Falls back to index 0 if [url] isn't found.
     */
    fun openMedia(url: String) {
        if (url.isBlank()) return
        val items = _uiState.value.media
        if (items.isEmpty()) return
        val index = items.indexOfFirst { it.url == url }.takeIf { it >= 0 } ?: 0
        _uiState.update { it.copy(mediaPreview = MediaPreviewState(items = items, initialIndex = index)) }
    }

    /** Reads the left-out list again after it failed. */
    fun retryExclusion() = loadExclusion()

    private fun loadExclusion() {
        if (!exclusionSupported) return
        _uiState.update { it.copy(exclusion = (it.exclusion ?: FileExclusionView()).copy(loadFailed = false)) }
        viewModelScope.launch {
            val result = fileExclusionRepository.get(conversationId)
            _uiState.update { state ->
                val view = state.exclusion ?: FileExclusionView()
                state.copy(
                    exclusion = when (result) {
                        is Result.Success -> view.copy(excluded = result.data)
                        else -> view.copy(loadFailed = true)
                    },
                )
            }
        }
    }

    /**
     * A file's include switch: the list changes at once, and only this change is undone if the
     * server refuses. A response carries the whole list; it replaces the local one only when no
     * other change is still out, so an earlier answer can't undo a later switch.
     */
    fun setFileIncluded(fileId: String, included: Boolean) {
        val view = _uiState.value.exclusion ?: return
        val excluded = view.excluded ?: return
        if (fileId in view.pending || (fileId !in excluded) == included) return
        _uiState.update {
            it.copy(
                exclusion = view.copy(
                    excluded = if (included) excluded - fileId else excluded + fileId,
                    pending = view.pending + fileId,
                ),
            )
        }
        viewModelScope.launch {
            val result = fileExclusionRepository.set(conversationId, listOf(fileId), excluded = !included)
            _uiState.update { state ->
                val current = state.exclusion ?: return@update state
                val pending = current.pending - fileId
                val next = when (result) {
                    is Result.Success -> current.copy(
                        excluded = if (pending.isEmpty()) result.data else current.excluded,
                        pending = pending,
                    )
                    else -> {
                        val code = ((result as? Result.Error)?.exception as? ApiException)?.body
                            ?.let(ServerErrorCode::generationCodeOf)
                        val listed = current.excluded.orEmpty()
                        current.copy(
                            excluded = if (included) listed + fileId else listed - fileId,
                            pending = pending,
                            notice = if (code == FILE_EXCLUSION_LIMIT_CODE) FileExclusionNotice.LIMIT else FileExclusionNotice.FAILED,
                        )
                    }
                }
                state.copy(exclusion = next)
            }
        }
    }

    fun clearExclusionNotice() {
        _uiState.update { state -> state.copy(exclusion = state.exclusion?.copy(notice = null)) }
    }

    fun closeMedia() {
        _uiState.update { it.copy(mediaPreview = null) }
    }

    /** Downloads a file's bytes (authenticated) for the Files-tab share action; null on failure. */
    suspend fun downloadFileBytes(attachment: Attachment): AttachmentDownload {
        val userId = cachedUserId ?: resolveUserId()
        val result = fileRepository.downloadAttachment(attachment, userId)
        if (result is Result.Error) {
            Logger.e(result.exception) {
                "Failed to download file ${attachment.fileId ?: attachment.filename}: ${result.message}"
            }
        }
        return result.toAttachmentDownload(attachment)
    }

    private suspend fun resolveUserId(): String? {
        val id = (userRepository.getUser() as? Result.Success)?.data?.id
        cachedUserId = id
        return id
    }
}
