package com.garfiec.librechat.core.model

/** The outside service whose event started a chat, for the glyph and label on its chat-list row. */
enum class EventChatSource {
    GITHUB,
    LINEAR,
    WEBHOOK,
    OTHER,
    ;

    companion object {
        /** The source of a turn an event subscription started, or null for any other [trigger]. */
        fun of(trigger: MessageTrigger): EventChatSource? {
            if (trigger.subject?.kind != SUBSCRIPTION) return null
            val type = trigger.event?.type ?: return null
            return when {
                type.startsWith(GITHUB_PREFIX) -> GITHUB
                type.startsWith(LINEAR_PREFIX) -> LINEAR
                type == WEBHOOK_TYPE || (trigger.detail == null && trigger.notice != null) -> WEBHOOK
                else -> OTHER
            }
        }

        private const val SUBSCRIPTION = "subscription"
        private const val GITHUB_PREFIX = "github."
        private const val LINEAR_PREFIX = "linear."
        private const val WEBHOOK_TYPE = "webhook.received"
    }
}
