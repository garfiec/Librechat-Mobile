package com.garfiec.librechat.core.model

import kotlinx.serialization.Serializable

/** A chat shared read-only with its project, as its author sees it (upstream `TProjectChat`). */
@Serializable
data class ProjectChat(
    val chatId: String,
    val projectId: String,
    val title: String? = null,
    /** Whether its files went along. */
    val files: Boolean = false,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    /** The chat left the project because its author can no longer open it. */
    val detached: Boolean = false,
    /** Status route only: the messages added since it was shared. */
    val newer: Int = 0,
)

/**
 * How a chat of one's own is shared with its project, and what sharing it now would include
 * (`GET /api/projects/conversations/:conversationId/share`).
 */
@Serializable
data class ProjectChatStatus(
    val projectId: String? = null,
    val temporary: Boolean = false,
    val messages: Int = 0,
    val files: Int = 0,
    val tools: List<String> = emptyList(),
    /** The deployment lets files go along. */
    val canIncludeFiles: Boolean = false,
    val shared: ProjectChat? = null,
)

/** A row of `GET /api/projects/:id/chats`. */
@Serializable
data class ProjectChatListItem(
    val chatId: String,
    val title: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    /** The author's name, empty when it cannot be read. */
    val author: String = "",
    val mine: Boolean = false,
)

@Serializable
data class ProjectChatListResponse(
    val chats: List<ProjectChatListItem> = emptyList(),
    val nextCursor: String? = null,
)

/** `PUT /api/projects/:id/chats`. Without [targetMessageId] the whole chat is shared. */
@Serializable
data class ShareProjectChatRequest(
    val conversationId: String,
    val targetMessageId: String? = null,
    val files: Boolean? = null,
)
