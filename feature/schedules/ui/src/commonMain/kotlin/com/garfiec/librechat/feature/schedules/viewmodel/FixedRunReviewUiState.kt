package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.feature.chat.util.ToolDecisionDraft

/** Where a fixed-chat run's review stands. */
enum class FixedRunReviewPhase {
    Loading,

    /** The pause is shown and can be decided. */
    Ready,

    /** The decision went out; the run goes on in its chat. */
    Submitted,

    /** Gone, decided elsewhere, expired, or not this user's to see. */
    Unavailable,

    /** A read failed for another reason; Retry. */
    Failed,
}

/** How a live follow of a generating run ended, as web's `FixedStreamState`; null while it goes on. */
enum class FixedRunLiveEnd { Complete, Reconcile, Interrupted }

/** The run's reply as it streams, while the run generates with nothing to decide (web `LiveRun`). */
@Immutable
data class FixedRunLive(val output: String = "", val end: FixedRunLiveEnd? = null)

/** Stop's state, as web's `Halt`. */
enum class FixedRunStop { None, Available, Stopping, Stopped, Failed }

@Immutable
data class FixedRunReviewUiState(
    val phase: FixedRunReviewPhase = FixedRunReviewPhase.Loading,
    /** The schedule's name, once read; the title falls back to a generic one. */
    val scheduleName: String? = null,
    /** The title of the chat the run posts into, once read. */
    val chatTitle: String? = null,
    /** ISO-8601 of the occurrence under review. */
    val scheduledFor: String? = null,
    val pendingAction: PendingAction? = null,
    val drafts: Map<String, ToolDecisionDraft> = emptyMap(),
    val activeCallId: String? = null,
    val collapsed: Boolean = false,
    val isSubmitting: Boolean = false,
    /** The run is generating rather than waiting: nothing to decide, only Stop. */
    val running: Boolean = false,
    val stop: FixedRunStop = FixedRunStop.None,
    /** Following the generating run's private stream; null when not attached. */
    val live: FixedRunLive? = null,
) {
    val showsApproval: Boolean
        get() = phase == FixedRunReviewPhase.Ready && pendingAction?.isToolApproval == true && stop != FixedRunStop.Stopped

    val showsQuestion: Boolean
        get() = phase == FixedRunReviewPhase.Ready && pendingAction?.isAskUserQuestion == true && stop != FixedRunStop.Stopped

    /** "Check this run" re-reads the pause and the stop target. */
    val offersCheck: Boolean
        get() = phase == FixedRunReviewPhase.Unavailable || phase == FixedRunReviewPhase.Submitted ||
            stop == FixedRunStop.Failed
}
