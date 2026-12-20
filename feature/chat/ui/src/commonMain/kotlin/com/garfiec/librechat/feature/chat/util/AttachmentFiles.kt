package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.request.NO_PARENT
import kotlinx.serialization.json.JsonArray

/*
 * The files a branch carries, for "Retry without older files" (0.8.10-rc1). MIRRORED from upstream
 * beside `AttachmentRecovery.kt`: `isCountLimitError`, `collectOlderFileIds`
 * (`packages/chat/src/core/errors/attachments.ts`) and `messageFileIds`
 * (`packages/data-provider/src/messages.ts`).
 */

/**
 * A failure over the attachment count limit: every file the turn sends counts, its own included, so
 * leaving the conversation's earlier files out doesn't help.
 */
fun isCountLimitError(text: String): Boolean = COUNT_LIMIT.containsMatchIn(text)

private val COUNT_LIMIT = Regex("attachment count limit", RegexOption.IGNORE_CASE)

/** Every stored file id [message] references, in upstream `messageFileIds`' order (repeats kept). */
fun messageFileIds(message: Message): List<String> {
    val ids = mutableListOf<String>()
    fun take(id: String?) {
        if (!id.isNullOrEmpty()) ids += id
    }
    message.files?.forEach { take(it.fileId) }
    message.attachments?.forEach { take(it.fileId) }
    message.content?.forEach { part ->
        take(part.imageFile?.fileId)
        take(part.file.fileIdOrNull())
        take(part.fileId)
        (part.files as? JsonArray)?.forEach { take(it.fileIdOrNull()) }
    }
    return ids
}

/**
 * Upstream `collectOlderFileIds`: the files of the turns before [parent] on [path], without any
 * [parent] carries itself (those it would still send). Walked on the tap that needs them.
 */
fun collectOlderFileIds(path: List<Message>, parent: Message): List<String> {
    val byId = path.associateBy { it.messageId }
    val own = messageFileIds(parent).toSet()
    val older = LinkedHashSet<String>()
    val visited = mutableSetOf(parent.messageId)
    var currentId = parent.parentMessageId
    while (currentId != null && currentId != NO_PARENT && visited.add(currentId)) {
        val ancestor = byId[currentId] ?: break
        messageFileIds(ancestor).filterTo(older) { it !in own }
        currentId = ancestor.parentMessageId
    }
    return older.toList()
}
