package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.EventWatchRepository
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.events.AGENT_EVENTS_NOT_SUPPORTED
import com.garfiec.librechat.core.model.events.EventWatch
import com.garfiec.librechat.core.model.events.PAUSE_SUBSCRIPTION_OFF
import com.garfiec.librechat.core.model.events.PAUSE_UNBOUND
import com.garfiec.librechat.core.model.events.PAUSE_WATCHING_OFF
import com.garfiec.librechat.feature.chat.viewmodel.EventWatchView
import com.garfiec.librechat.feature.chat.viewmodel.EventWatchesHandle
import com.garfiec.librechat.feature.chat.viewmodel.EventWatchesUiState
import com.garfiec.librechat.feature.chat.viewmodel.WatchPause
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The pull requests the open chat follows (web's `Chat/Watching.tsx`, 0.8.10-rc1). Asked only with
 * `agentEventsEnabled` and AGENT_EVENTS USE, for a saved chat: nothing is requested otherwise. The
 * list is read on open, when a run ends (a turn is what starts or stops a watch) and on return to
 * the app. A deployment that can't run events (`AGENT_EVENTS_NOT_SUPPORTED`) shows nothing.
 */
class EventWatchesDelegate(
    private val handle: EventWatchesHandle,
    private val repository: EventWatchRepository,
) {
    private var unsupported = false

    /** The chat to ask about: saved, its first turn done, and allowed. */
    private fun target(): String? {
        val state = handle.state
        if (!state.gates.eventWatchesEnabled || state.isFirstTurnStreaming || unsupported) return null
        return state.conversationId
    }

    fun start() {
        // Asks on a new target, and again when a run on it ends.
        handle.scope.launch {
            var previous: Pair<String?, Boolean>? = null
            handle.stateFlow
                .map { target() to it.isStreaming }
                .distinctUntilChanged()
                .collect { current ->
                    val (id, streaming) = current
                    val runEnded = previous?.let { (lastId, wasStreaming) -> lastId == id && wasStreaming && !streaming } == true
                    val newTarget = previous?.first != id
                    previous = current
                    when {
                        id == null -> handle.update { watches = EventWatchesUiState() }
                        newTarget || runEnded -> refresh(id)
                    }
                }
        }
        // The banner follows what the session knows of this chat, a Stop included.
        handle.scope.launch {
            combine(handle.stateFlow.map { target() }.distinctUntilChanged(), repository.watches) { id, known ->
                id?.let { known[it] }
            }.distinctUntilChanged().collect { known ->
                if (known != null) handle.update { watches = watches.copy(watches = known.map(::viewOf), loadFailed = false) }
            }
        }
    }

    fun onForeground() {
        target()?.let { id -> handle.scope.launch { refresh(id) } }
    }

    fun retry() = onForeground()

    fun stop(watchId: String) {
        val id = target() ?: return
        if (watchId in handle.state.history.watches.stopping) return
        handle.update { watches = watches.copy(stopping = watches.stopping + watchId, stopFailed = false) }
        handle.scope.launch {
            val result = repository.stop(id, watchId)
            handle.update {
                watches = watches.copy(stopping = watches.stopping - watchId, stopFailed = result is Result.Error)
            }
        }
    }

    private suspend fun refresh(id: String) {
        val result = repository.refresh(id)
        if (result !is Result.Error || target() != id) return
        if (ServerErrorCode.generationCodeOf((result.exception as? ApiException)?.body) == AGENT_EVENTS_NOT_SUPPORTED) {
            unsupported = true
            handle.update { watches = EventWatchesUiState() }
            return
        }
        // A chat that follows pull requests must not look like one that follows none.
        handle.update { if (watches.watches.isEmpty()) watches = watches.copy(loadFailed = true) }
    }
}

internal fun viewOf(watch: EventWatch) = EventWatchView(
    id = watch.id,
    label = watch.label.ifBlank { watch.id },
    url = watch.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
    pause = when (watch.paused) {
        null -> null
        PAUSE_SUBSCRIPTION_OFF -> WatchPause.SUBSCRIPTION_OFF
        PAUSE_WATCHING_OFF -> WatchPause.WATCHING_OFF
        PAUSE_UNBOUND -> WatchPause.UNBOUND
        else -> WatchPause.UNBOUND
    },
)
