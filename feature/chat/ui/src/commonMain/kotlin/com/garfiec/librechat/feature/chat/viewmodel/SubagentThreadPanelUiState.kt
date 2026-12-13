package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.ui.media.MediaPreviewState
import com.garfiec.librechat.feature.chat.util.MessageNode

/** Why a child thread's newest page did not load. */
enum class SubagentThreadPanelError {
    /** The thread is gone, not the caller's, or not this parent's: asking again won't change it. */
    NOT_FOUND,
    FAILED,
}

/** A child thread read whole, oldest row first, a page at a time (v0.8.10-rc1). Read-only. */
@Immutable
data class SubagentThreadPanelUiState(
    val displayMessages: List<MessageNode> = emptyList(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    /** A page before the oldest loaded one exists. */
    val canLoadEarlier: Boolean = false,
    val isLoadingEarlier: Boolean = false,
    val earlierFailed: Boolean = false,
    val error: SubagentThreadPanelError? = null,
    val baseUrl: String = "",
    val mediaPreview: MediaPreviewState? = null,
)
