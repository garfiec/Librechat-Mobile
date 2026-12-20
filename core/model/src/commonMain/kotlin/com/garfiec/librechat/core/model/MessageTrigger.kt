package com.garfiec.librechat.core.model

import kotlinx.serialization.Serializable

/**
 * What started a turn no person sent (0.8.10-rc1): a background task's completion, a schedule, an
 * API key or an event subscription. The server writes it from the run it verified; later servers
 * may add fields but rename or remove none.
 */
@Serializable
data class MessageTrigger(
    val event: TriggerEvent? = null,
    /** The schedule, API key or subscription the run acts for (`kind` `subscription` for an event). */
    val subject: TriggerSubject? = null,
    /** On a turn an event subscription started: what the event was about. */
    val detail: TriggerDetail? = null,
    /** On a turn an event about no item started (a webhook delivery): what was posted. */
    val notice: TriggerNotice? = null,
)

@Serializable
data class TriggerEvent(
    /** Such as `subagent.completion` or `github.pull_request_review.submitted`. */
    val type: String? = null,
    /** ISO 8601. */
    val occurredAt: String? = null,
)

@Serializable
data class TriggerSubject(val kind: String? = null, val id: String? = null)

@Serializable
data class TriggerDetail(
    /** `owner/name`; with [number], the event is about a pull request or a GitHub issue. */
    val repo: String? = null,
    val number: Int? = null,
    /** `issue` on an event about a GitHub issue; absent on one about a pull request. */
    val kind: String? = null,
    /** Another provider's item as it spells it, such as `ENG-123`. Display text only. */
    val item: String? = null,
    /** The account that caused the event. */
    val actor: String? = null,
    val url: String? = null,
    /** The other events a batched turn answers, oldest first. */
    val more: List<TriggerDetailEvent>? = null,
)

@Serializable
data class TriggerDetailEvent(val number: Int? = null, val item: String? = null)

@Serializable
data class TriggerNotice(
    /** The sender's own name for the event, such as `invoice.paid`. */
    val kind: String? = null,
)
