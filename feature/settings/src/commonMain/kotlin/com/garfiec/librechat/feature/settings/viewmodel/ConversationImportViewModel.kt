package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.ToolCallPreviewImportException
import com.garfiec.librechat.core.model.ConversationImportActions
import com.garfiec.librechat.core.model.ConversationImportStates
import com.garfiec.librechat.feature.settings.screen.PickedExport
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Imports a conversation export. From 0.8.10-rc1 the server inspects the
 * file in the background into a preview the user confirms, and imports it while the app polls; on
 * older servers the legacy route writes it at once and answers with counts. The server owns the
 * job, so the page reads it again when it opens.
 */
class ConversationImportViewModel(
    private val conversationRepository: ConversationRepository,
    private val configRepository: ConfigRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConversationImportUiState())
    val uiState: StateFlow<ConversationImportUiState> = _uiState.asStateFlow()

    private var polling: Job? = null

    private val usesJobs: Boolean
        get() = BackendVersion.supportsFeature(configRepository.detectedBackend.value, JOBS_MIN_VERSION, JOBS_LANDED)

    /** Reads the job on opening the page: an import started earlier, here or on the web, shows. */
    fun refresh() {
        if (!usesJobs || polling?.isActive == true) return
        poll()
    }

    fun onPicked(export: PickedExport) {
        if (_uiState.value.uploading) return
        val bytes = export.bytes ?: return fail(ConversationImportError.READ_FAILED)
        _uiState.update { it.copy(uploading = true) }
        viewModelScope.launch {
            if (usesJobs) startJob(bytes, export) else importLegacy(bytes, export)
        }
    }

    private suspend fun startJob(bytes: ByteArray, export: PickedExport) {
        when (val result = conversationRepository.startImportJob(bytes, export.name, export.mimeType)) {
            is Result.Success -> {
                _uiState.update { it.copy(uploading = false, job = result.data) }
                poll()
            }
            is Result.Error -> {
                _uiState.update { it.copy(uploading = false) }
                fail(result.importError())
            }
            Result.Loading -> Unit
        }
    }

    private suspend fun importLegacy(bytes: ByteArray, export: PickedExport) {
        val result = conversationRepository.importConversations(bytes, export.name, export.mimeType)
        _uiState.update { it.copy(uploading = false) }
        when (result) {
            is Result.Success -> _uiState.update {
                it.copy(notice = ConversationImportNotice.Imported(result.data.imported ?: 0, result.data.failed ?: 0))
            }
            is Result.Error -> fail(result.importError())
            Result.Loading -> Unit
        }
    }

    fun confirm() = act(ConversationImportActions.CONFIRM)

    /** Cancels a preview or a running import. */
    fun cancel() = act(ConversationImportActions.CANCEL)

    /** Clears a settled job, the web's Done / Dismiss; the server takes one job per user. */
    fun dismiss() = act(ConversationImportActions.DISMISS)

    private fun act(action: String) {
        val job = _uiState.value.job ?: return
        if (_uiState.value.updating) return
        _uiState.update { it.copy(updating = true) }
        viewModelScope.launch {
            when (val result = conversationRepository.updateImportJob(job.id, action)) {
                is Result.Success -> _uiState.update { it.copy(job = result.data) }
                // A lost answer may still have been applied: the next read tells.
                is Result.Error -> fail(ConversationImportError.UPDATE_FAILED)
                Result.Loading -> Unit
            }
            _uiState.update { it.copy(updating = false) }
            poll()
        }
    }

    fun consumeNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    /** Polls while the server works (web: 800 ms running, 3 s on a preview, which can expire). */
    private fun poll() {
        polling?.cancel()
        polling = viewModelScope.launch {
            while (true) {
                val job = when (val result = conversationRepository.getImportJob()) {
                    is Result.Success -> result.data
                    else -> return@launch
                }
                _uiState.update { it.copy(job = job) }
                delay(
                    when {
                        job?.isRunning == true -> RUNNING_POLL_MS
                        job?.state == ConversationImportStates.READY -> READY_POLL_MS
                        else -> return@launch
                    },
                )
            }
        }
    }

    private fun fail(error: ConversationImportError) {
        _uiState.update { it.copy(notice = ConversationImportNotice.Failed(error)) }
    }

    private companion object {
        const val JOBS_MIN_VERSION = "0.8.10-rc1"
        const val JOBS_LANDED = "2026-12-21"
        const val RUNNING_POLL_MS = 800L
        const val READY_POLL_MS = 3_000L
        const val HTTP_CONFLICT = 409
        const val HTTP_TOO_LARGE = 413
        const val HTTP_BAD_REQUEST = 400

        fun Result.Error.importError(): ConversationImportError = when {
            exception is ToolCallPreviewImportException -> ConversationImportError.PREVIEWS
            else -> when ((exception as? ApiException)?.statusCode) {
                HTTP_CONFLICT -> ConversationImportError.BUSY
                HTTP_TOO_LARGE -> ConversationImportError.LIMIT
                HTTP_BAD_REQUEST -> ConversationImportError.INVALID
                else -> ConversationImportError.FAILED
            }
        }
    }
}
