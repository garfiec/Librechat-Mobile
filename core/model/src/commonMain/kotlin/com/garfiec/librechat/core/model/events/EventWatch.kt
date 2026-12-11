package com.garfiec.librechat.core.model.events

import kotlinx.serialization.Serializable

/**
 * A pull request a conversation follows (0.8.10-rc1, agent event subscriptions): the provider's
 * events about it continue this conversation. [label] reads like `owner/repo#123`; [url] is its page
 * when an http(s) address. [paused] is absent while events still continue it, else why they don't
 * ([PAUSE_SUBSCRIPTION_OFF], [PAUSE_WATCHING_OFF], [PAUSE_UNBOUND]).
 */
@Serializable
data class EventWatch(
    val id: String,
    val conversationId: String? = null,
    val label: String = "",
    val url: String? = null,
    val paused: String? = null,
)

@Serializable
data class EventWatchesResponse(val watches: List<EventWatch> = emptyList())

const val PAUSE_SUBSCRIPTION_OFF = "subscription_off"
const val PAUSE_WATCHING_OFF = "watching_off"
const val PAUSE_UNBOUND = "unbound"

/** 501 `{ code }` from an events route on a deployment that can't run them; nothing to show. */
const val AGENT_EVENTS_NOT_SUPPORTED = "AGENT_EVENTS_NOT_SUPPORTED"
