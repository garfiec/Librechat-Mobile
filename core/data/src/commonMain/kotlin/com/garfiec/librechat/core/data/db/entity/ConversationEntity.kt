package com.garfiec.librechat.core.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "conversations",
    indices = [
        Index(value = ["isArchived", "updatedAt"]),
        Index(value = ["isArchived", "archivedAt"]),
    ],
)
data class ConversationEntity(
    @PrimaryKey
    val conversationId: String,
    val title: String,
    val user: String,
    val endpoint: String?,
    val endpointType: String?,
    val model: String?,
    val agentId: String?,
    val isArchived: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val pinned: Boolean = false,
    /** Folder/project assignment (v0.8.7). Nullable: most conversations belong to no project. */
    val chatProjectId: String? = null,
    val tags: String,
    val iconURL: String?,
    val greeting: String?,
    val modelParams: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val lastSyncedAt: Long = 0,
    /**
     * Row-tenancy owner (account-isolation). Nullable: rows written
     * before the 4→5 migration are NULL until the one-time claim stamps them for the resolved
     * account. Reads filter on this; writes stamp it from the active session's immutable id.
     */
    val accountId: String? = null,
    val spec: String? = null,
    /**
     * Read state (v0.8.9-rc1), epoch millis; the unseen-reply watermark is `0`. Null on older
     * servers and on rows cached before it existed, which read as seen.
     */
    val lastResponseAt: Long? = null,
    val lastResponseMessageId: String? = null,
    val lastResponseIsManual: Boolean? = null,
    val isMarkedUnread: Boolean? = null,
    val lastSeenAt: Long? = null,
    /**
     * Whether the chat ran against an attached code workspace, so the drawer may ask for its pull
     * request (v0.8.9-rc1): set by a full single-conversation read, or false from a list row the
     * server stamped `codeDecisionListed`. Null = not known, which the drawer asks about.
     */
    val isCodeConversation: Boolean? = null,
    /**
     * When the chat was archived (v0.8.8-rc2), epoch millis; orders the archived list from rc2. Null on
     * chats archived before then, which sort after stamped rows by `createdAt`, as the server pages them.
     */
    val archivedAt: Long? = null,
)
