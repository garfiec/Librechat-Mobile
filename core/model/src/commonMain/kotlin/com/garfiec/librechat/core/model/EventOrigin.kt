package com.garfiec.librechat.core.model

/**
 * The event a turn an event subscription started came from, drawn as the event instead of as a
 * message the reader sent (upstream `parseEventOrigin` / `parsePostedOrigin`). Only the server
 * writes the record, so a message someone sent, or one a schedule, API key or wake-up started,
 * never has one.
 */
sealed interface EventOrigin {
    /** The event's type id, such as `github.pull_request_review.submitted`. */
    val type: String

    /** When the event happened (ISO 8601). */
    val at: String?

    /** The event automation that started the turn. */
    val automationId: String?

    /** An event about an item: a pull request's or issue's `owner/name#123`, or another provider's item. */
    data class Item(
        override val type: String,
        override val at: String?,
        val item: String,
        /** The item is a pull request. */
        val pull: Boolean,
        val actor: String?,
        /** Only an http(s) address; anything else is not linked. */
        val url: String?,
        /** How many events the turn answers, when it gathered more than one. */
        val count: Int?,
        /** The turn covers more than the root event's item. */
        val mixed: Boolean,
        override val automationId: String? = null,
    ) : EventOrigin

    /** An event about no item, such as a webhook delivery; [kind] is the sender's name for it. */
    data class Posted(
        override val type: String,
        override val at: String?,
        val kind: String?,
        override val automationId: String? = null,
    ) : EventOrigin

    companion object {
        @Suppress("ReturnCount")
        fun of(message: Message): EventOrigin? {
            if (!message.isCreatedByUser || message.isUserSubmitted == true) return null
            val trigger = message.trigger ?: return null
            if (trigger.subject?.kind != SUBSCRIPTION) return null
            val type = trigger.event?.type ?: return null
            val at = trigger.event.occurredAt
            val automationId = trigger.subject.id?.takeIf { it.isNotEmpty() }
            val detail = trigger.detail
            if (detail == null) {
                trigger.notice ?: return null
                return Posted(type, at, trigger.notice.kind?.takeIf { it.isNotEmpty() }, automationId)
            }
            val numbered = detail.repo != null && detail.number != null
            val item = if (numbered) "${detail.repo}#${detail.number}" else detail.item ?: return null
            val more = detail.more.orEmpty()
            return Item(
                type = type,
                at = at,
                item = item,
                pull = numbered && detail.kind != "issue",
                actor = detail.actor,
                url = detail.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
                count = if (more.isEmpty()) null else more.size + 1,
                mixed = more.any { it.number != null || it.item != null },
                automationId = automationId,
            )
        }

        private const val SUBSCRIPTION = "subscription"
    }
}
