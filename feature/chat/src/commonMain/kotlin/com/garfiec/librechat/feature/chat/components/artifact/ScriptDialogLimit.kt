package com.garfiec.librechat.feature.chat.components.artifact

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** When a page's script dialogs, which block the app while up, come with an offer to stop them. */
internal class ScriptDialogLimit(private val timeSource: TimeSource = TimeSource.Monotonic) {
    private var inARow = 0
    private var lastClosed: TimeMark? = null

    var stopped = false

    /** Counts a dialog about to show; true when it should carry the offer. */
    fun onShow(): Boolean {
        val straightAway = lastClosed?.let { it.elapsedNow() < TIME_TO_ACT } ?: false
        inARow = if (straightAway) inARow + 1 else 1
        return inARow > FREE_DIALOGS
    }

    fun onClosed() {
        lastClosed = timeSource.markNow()
    }

    fun onPageLoaded() {
        inARow = 0
        lastClosed = null
        stopped = false
    }

    private companion object {
        const val FREE_DIALOGS = 3

        /** A gap long enough to close the viewer in. */
        val TIME_TO_ACT = 1.seconds
    }
}
