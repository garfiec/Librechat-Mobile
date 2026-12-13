package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.FileExclusionRepository
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.files.FILE_EXCLUSION_LIMIT_CODE
import com.garfiec.librechat.feature.chat.util.collectOlderFileIds
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.FileExclusionHandle
import kotlinx.coroutines.launch

/**
 * The files a chat leaves out of later turns (0.8.10-rc1, `/api/convos/:id/files/exclusion`), as
 * the failed-reply recovery card uses them: [load] reads the list once, and [retryWithoutOlderFiles]
 * leaves the earlier turns' files out, then sends the failed turn again with its own ([resend]).
 */
class FileExclusionDelegate(
    private val handle: FileExclusionHandle,
    private val repository: FileExclusionRepository,
    private val resend: (failedReplyId: String) -> Unit,
) {
    private var loadedFor: String? = null

    fun load() {
        val state = handle.state
        val cid = state.conversationId ?: return
        if (!state.gates.fileExclusionSupported || loadedFor == cid) return
        loadedFor = cid
        handle.scope.launch {
            val result = repository.get(cid)
            if (result !is Result.Success) {
                // Asked again the next time the recovery card needs it.
                if (loadedFor == cid) loadedFor = null
            } else if (handle.state.conversationId == cid) {
                handle.update { excludedFiles = result.data }
            }
        }
    }

    fun retryWithoutOlderFiles(failedReplyId: String) {
        val state = handle.state
        val cid = state.conversationId ?: return
        if (!state.gates.fileExclusionSupported || state.isStreaming || state.history.fileExclusionSaving) return
        val path = state.displayMessages.map { it.message }
        val reply = path.find { it.messageId == failedReplyId } ?: return
        val parent = path.find { it.messageId == reply.parentMessageId }?.takeIf { it.isCreatedByUser } ?: return
        val excluded = state.history.excludedFiles.orEmpty()
        val older = collectOlderFileIds(path, parent).filterNot { it in excluded }
        if (older.isEmpty()) return
        handle.update { saving = true }
        handle.scope.launch {
            when (val result = repository.set(cid, older, excluded = true)) {
                is Result.Success -> {
                    handle.update {
                        excludedFiles = result.data
                        saving = false
                    }
                    resend(failedReplyId)
                }
                is Result.Error -> {
                    val code = ServerErrorCode.generationCodeOf((result.exception as? ApiException)?.body)
                    handle.update {
                        saving = false
                        error = if (code == FILE_EXCLUSION_LIMIT_CODE) {
                            ChatNotice.FILE_EXCLUSION_LIMIT.marker()
                        } else {
                            ChatNotice.RETRY_OLDER_FILES_FAILED.marker()
                        }
                    }
                }
                is Result.Loading -> Unit
            }
        }
    }
}
