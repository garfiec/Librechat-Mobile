package com.garfiec.librechat.feature.chat.viewmodel

import androidx.compose.runtime.Immutable

/**
 * One ordered block of the in-flight assistant reply, preserving the relative order of streamed
 * text, tool calls, and injected steering messages until `Final` replaces the live reply with
 * the persisted `Message.content` list.
 */
@Immutable
sealed interface LiveReplySegment {
    val key: String

    @Immutable
    data class Text(override val key: String, val text: String) : LiveReplySegment

    @Immutable
    data class ToolCall(override val key: String, val toolCallId: String) : LiveReplySegment

    @Immutable
    data class Steer(override val key: String, val text: String) : LiveReplySegment
}
