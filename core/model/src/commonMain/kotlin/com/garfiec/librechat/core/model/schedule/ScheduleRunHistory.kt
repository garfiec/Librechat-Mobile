package com.garfiec.librechat.core.model.schedule

import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.model.PendingActionPayload
import kotlinx.serialization.Serializable

/**
 * One fired run in `GET /api/schedules/runs` (0.8.10-rc1), across every schedule of the caller.
 * The run's stored `error` is never sent: [status] is all there is to say about it.
 */
@Serializable
data class ScheduleRunEntry(
    val id: String,
    val scheduleId: String = "",
    val scheduledFor: String? = null,
    val firedAt: String? = null,
    /** Raw; see [ScheduleRunStatus]. */
    val status: String = "",
    val conversationId: String? = null,
    val durationMs: Long? = null,
) {
    /** When the run fired, else when it was due. */
    val at: String? get() = firedAt ?: scheduledFor

    /** The chat a tap opens: only a run that began has one worth opening. */
    val chatId: String? get() = conversationId?.takeIf { status in ScheduleRunStatus.CHAT_RUNS }
}

/** A page of run history, newest first (`firedAt`, then id); [next] asks for the page after it. */
@Serializable
data class ScheduleRunHistory(
    val runs: List<ScheduleRunEntry> = emptyList(),
    val next: String? = null,
)

/**
 * `GET /api/schedules/runs/:runId/pause`: a fixed-chat run's pause, with fresh single-purpose
 * references. [approvalRef] goes with the resume as `x-librechat-fixed-approval-token`; the pause is
 * never reachable through `/chat/status`.
 */
@Serializable
data class FixedSchedulePause(
    val conversationId: String,
    val scheduledFor: String? = null,
    val agentId: String = "",
    val generationCreatedAt: Long,
    val actionId: String,
    /** Epoch millis after which the server no longer takes a decision. */
    val expiresAt: Long,
    val payload: PendingActionPayload? = null,
    val approvalRef: String,
    val streamRef: String? = null,
) {
    /** The pause as the approval panel reads it. */
    fun asPendingAction(): PendingAction = PendingAction(
        actionId = actionId,
        conversationId = conversationId,
        payload = payload,
        createdAt = generationCreatedAt,
        expiresAt = expiresAt,
    )
}

/** `GET /api/schedules/runs/:runId/stop`: what a Stop of this fixed-chat run sends. */
@Serializable
data class FixedScheduleStop(
    val conversationId: String,
    /** Sent as `x-librechat-fixed-stop-token`. */
    val stopRef: String,
    /** Epoch millis after which [stopRef] is refused. */
    val expiresAt: Long,
    /** False while the run is generating, true while it waits on a decision. */
    val paused: Boolean = false,
)

/** Body of `POST /api/schedules/runs/:runId/stop`. */
@Serializable
data class FixedScheduleStopRequest(val conversationId: String)

/** `GET /api/schedules/runs` (921880cce980): `supportsFeature(detected, this, SCHEDULE_RUN_HISTORY_LANDED)`. */
const val SCHEDULE_RUN_HISTORY_MIN_VERSION = "0.8.10-rc1"
const val SCHEDULE_RUN_HISTORY_LANDED = "2026-12-01"
