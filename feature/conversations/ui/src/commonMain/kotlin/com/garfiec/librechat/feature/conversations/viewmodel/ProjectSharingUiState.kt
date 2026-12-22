package com.garfiec.librechat.feature.conversations.viewmodel

import androidx.compose.runtime.Immutable

/** A chat a member shared with the project, read-only. [author] is empty when unreadable. */
@Immutable
data class ProjectSharedChatRow(
    val chatId: String,
    val title: String?,
    val author: String,
    val mine: Boolean,
    val updatedAt: String?,
    /** Its author or the project's owner may stop sharing it. */
    val canStop: Boolean,
)

/** The project page's "Shared chats" section (v0.8.10-rc1). */
@Immutable
data class ProjectSharedChatsUi(
    /** False hides the section: an older server, or nothing to show to a project nobody shares. */
    val visible: Boolean = false,
    val rows: List<ProjectSharedChatRow> = emptyList(),
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val hasMore: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** A stop was refused; the screen says so once. */
    val stopFailed: Boolean = false,
)

/** What the project page's sharing parts report. */
class ProjectSharingActions(
    val onOpenChat: (chatId: String) -> Unit,
    val onStopChat: (chatId: String) -> Unit,
    val onLoadMore: () -> Unit,
    val onRetry: () -> Unit,
    val onShareProject: () -> Unit,
)
