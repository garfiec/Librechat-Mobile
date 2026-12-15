package com.garfiec.librechat.feature.conversations.components

import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.EventChatSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Which listed chats an event started, read from their cached messages (the server's chat list
 * doesn't say). A chat found stays found; one not found is asked again at most once a [RECHECK],
 * since its messages may be cached later (the prefetcher, or the user opening it).
 */
internal class EventChatSourceLookup(
    private val messageRepository: MessageRepository,
    private val scope: CoroutineScope,
) {
    private val _sources = MutableStateFlow<Map<String, EventChatSource>>(emptyMap())
    val sources: StateFlow<Map<String, EventChatSource>> = _sources.asStateFlow()

    private val askedAt = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()

    fun request(conversations: List<Conversation>) {
        val known = _sources.value
        val ids = conversations.mapNotNull { conversation ->
            conversation.conversationId?.takeIf { id ->
                id.isNotEmpty() && id !in known && askedAt[id]?.let { it.elapsedNow() < RECHECK } != true
            }
        }.distinct()
        if (ids.isEmpty()) return
        val now = TimeSource.Monotonic.markNow()
        ids.forEach { askedAt[it] = now }
        scope.launch {
            val found = messageRepository.eventChatSources(ids)
            if (found.isNotEmpty()) _sources.update { it + found }
        }
    }

    fun clear() {
        askedAt.clear()
        _sources.value = emptyMap()
    }

    private companion object {
        val RECHECK = 1.minutes
    }
}
