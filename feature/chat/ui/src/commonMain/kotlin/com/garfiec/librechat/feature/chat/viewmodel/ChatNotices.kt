package com.garfiec.librechat.feature.chat.viewmodel

/** The notice written last: the end of the queue, or the head when nothing waits behind it. */
val ChatUiState.latestNotice: String? get() = queuedNotices.lastOrNull() ?: error

/** Whether [notice] is on screen or waiting. */
fun ChatUiState.hasNotice(notice: String): Boolean = error == notice || notice in queuedNotices

/** Shows [notice] now if nothing is showing, else queues it; one already showing or waiting isn't added twice. */
fun ChatUiState.withNotice(notice: String): ChatUiState = when {
    error == null -> copy(error = notice)
    hasNotice(notice) -> this
    else -> copy(queuedNotices = queuedNotices + notice)
}

/** Drops [notice]; dropping the head shows the next queued one. */
fun ChatUiState.withoutNotice(notice: String): ChatUiState = when {
    error == notice -> copy(error = queuedNotices.firstOrNull(), queuedNotices = queuedNotices.drop(1))
    notice in queuedNotices -> copy(queuedNotices = queuedNotices - notice)
    else -> this
}

/**
 * Reads a state change's write of `error`, relative to [before], as a queue operation: unchanged
 * keeps the queue, null clears every notice, and a new notice is queued behind those already there.
 */
fun ChatUiState.reconcileNotices(before: ChatUiState): ChatUiState = when (val written = error) {
    before.error -> this
    null -> copy(queuedNotices = emptyList())
    else -> copy(error = before.error, queuedNotices = before.queuedNotices).withNotice(written)
}
