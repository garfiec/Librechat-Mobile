package com.garfiec.librechat.core.model

import com.garfiec.librechat.core.model.request.NO_PARENT

/**
 * Children grouped under the key the chat's branch walk and its `activeBranches` use: the parent id,
 * with a missing, blank or [NO_PARENT] parent mapped to [NO_PARENT], and orphans (a parent not in the
 * list, e.g. a system root the API didn't return) moved under [NO_PARENT] too. Siblings keep input
 * order.
 */
fun childrenByTreeParent(messages: List<Message>): Map<String, List<Message>> {
    val messageIds = messages.mapTo(HashSet()) { it.messageId }
    val childrenByParent = mutableMapOf<String, MutableList<Message>>()
    for (message in messages) {
        val parentId = message.parentMessageId
            ?.takeIf { it != NO_PARENT && it.isNotBlank() }
            ?: NO_PARENT
        childrenByParent.getOrPut(parentId) { mutableListOf() }.add(message)
    }
    val orphanParents = childrenByParent.keys.filter { it != NO_PARENT && it !in messageIds }
    if (orphanParents.isNotEmpty()) {
        val roots = childrenByParent.getOrPut(NO_PARENT) { mutableListOf() }
        for (orphanParentId in orphanParents) {
            childrenByParent.remove(orphanParentId)?.let { roots.addAll(it) }
        }
    }
    return childrenByParent
}

/** The thread reopening the chat shows: from the root, the last (newest) child at every fork. */
fun List<Message>.newestBranch(): List<Message> {
    val childrenByParent = childrenByTreeParent(this)
    val path = mutableListOf<Message>()
    var parentId = NO_PARENT
    while (true) {
        val newest = childrenByParent[parentId]?.lastOrNull() ?: break
        path.add(newest)
        parentId = newest.messageId
    }
    return path
}
