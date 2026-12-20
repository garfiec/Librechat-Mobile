package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.feature.chat.viewmodel.PendingMessageDeletion

/** Where the server re-parents [removed]'s children: its parent, or the root for a self-parented row. */
private fun deletionParent(removed: Message): String =
    removed.parentMessageId?.takeIf { it.isNotBlank() && it != removed.messageId } ?: NO_PARENT

/**
 * These messages as the server holds them once [removed] is deleted (web's optimistic delete): the
 * row gone and its children moved onto its parent. Returns the same list when nothing changes.
 */
fun List<Message>.withoutDeletedMessage(removed: Message): List<Message> {
    val id = removed.messageId
    if (none { it.messageId == id || it.parentMessageId == id }) return this
    val parent = deletionParent(removed)
    return mapNotNull { row ->
        when {
            row.messageId == id -> null
            row.parentMessageId == id -> row.copy(parentMessageId = parent)
            else -> row
        }
    }
}

/** The children [withoutDeletedMessage] moves onto [removed]'s parent. */
fun List<Message>.childrenOf(removed: Message): Set<String> =
    filter { it.parentMessageId == removed.messageId && it.messageId != removed.messageId }
        .mapTo(HashSet()) { it.messageId }

/** Undoes [withoutDeletedMessage]: [pending]'s row back at its place, its children under it again. */
fun List<Message>.withDeletionUndone(pending: PendingMessageDeletion): List<Message> {
    val removed = pending.removed
    val parent = deletionParent(removed)
    val rows = map { row ->
        if (row.messageId in pending.promoted && row.parentMessageId == parent) {
            row.copy(parentMessageId = removed.messageId)
        } else {
            row
        }
    }
    if (rows.any { it.messageId == removed.messageId }) return rows
    return rows.toMutableList().apply { add(pending.index.coerceIn(0, size), removed) }
}
