package com.garfiec.librechat.core.model.request

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ConvoDeleteBody(
    val arg: ConvoDeleteArg,
)

@Serializable
data class ConvoDeleteArg(
    val conversationId: String,
    val source: String? = null,
    @SerialName("thread_id") val threadId: String? = null,
    val endpoint: String? = null,
    /** Moves the chat's files that nothing else uses to Trash; see `ConfigRepository.canTrashChatFiles`. */
    val trashFiles: Boolean? = null,
)

/** Clear all chats. Sent only to move files too: an older server takes the route without a body. */
@Serializable
data class ConvoClearBody(
    val arg: ConvoClearArg,
)

@Serializable
data class ConvoClearArg(
    val trashFiles: Boolean,
)

/** [filesPending]: files are still moving to Trash after the answer. */
@Serializable
data class ConvoDeleteResponse(
    val filesPending: Boolean = false,
)
