package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.subagent.SubagentSummary
import com.garfiec.librechat.core.model.subagent.SubagentThreadView

@Immutable
data class SubagentThreadsUiState(
    val children: List<SubagentSummary> = emptyList(),
    val childrenTruncated: Boolean = false,
    val isLoadingIndex: Boolean = false,
    /** The child being viewed, or null while the list is showing. */
    val openThread: SubagentThreadView? = null,
    val openThreadId: String? = null,
    val isLoadingThread: Boolean = false,
    val isLoadingOlder: Boolean = false,
    /**
     * The conversation has no child view — it has no children, it is not the caller's, or it is
     * itself a subagent thread. One 404 covers all three, and none of them is a verdict about the
     * server, so this never turns the feature off anywhere else.
     */
    val hasNoChildView: Boolean = false,
    val error: String? = null,
    /** A child to open in the screen's panel; the sheet hands it over and closes. */
    val followed: FollowedSubagentThread? = null,
) {
    val isShowingThread: Boolean get() = openThreadId != null

    /** Older history exists and can still be asked for. */
    val canLoadOlder: Boolean
        get() = openThread?.nextCursor != null && openThread.historyUnavailable != true

    /**
     * Older history is gone and no cursor will bring it back — the retained chain vanished between
     * requests. Rendering a load-more here would spin forever on nothing.
     */
    val olderHistoryUnavailable: Boolean
        get() = openThread?.historyUnavailable == true || (openThread?.historyTruncated == true && !canLoadOlder)
}

/** A child thread shown whole, in the panel beside or over the chat (v0.8.10-rc1). */
@Immutable
data class FollowedSubagentThread(
    val parentConversationId: String,
    /** Null when the parent's whole index no longer lists the card's child: the panel says it is gone. */
    val threadId: String?,
    /** The index's title for the child, else its type; empty when the index did not list it. */
    val title: String,
    /** Who wrote every child reply (web's one `childAuthor`); null leaves each row's stored sender. */
    val authorName: String? = null,
    /** [authorName]'s avatar as an absolute URL; null draws the agents mark. */
    val authorAvatar: String? = null,
)
