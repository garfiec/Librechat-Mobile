package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.notifications.resources.Res
import com.garfiec.librechat.core.notifications.resources.reply_body_failed
import com.garfiec.librechat.core.notifications.resources.reply_body_finished
import com.garfiec.librechat.core.notifications.resources.reply_title_fallback
import com.garfiec.librechat.core.notifications.resources.scheduled_body_failed
import com.garfiec.librechat.core.notifications.resources.scheduled_body_failed_refused
import com.garfiec.librechat.core.notifications.resources.scheduled_body_finished
import com.garfiec.librechat.core.notifications.resources.scheduled_body_finished_refused
import com.garfiec.librechat.core.notifications.resources.scheduled_body_finished_without
import com.garfiec.librechat.core.notifications.resources.scheduled_body_finished_without_preview
import com.garfiec.librechat.core.notifications.resources.scheduled_body_needs_approval
import com.garfiec.librechat.core.notifications.resources.scheduled_body_paused
import com.garfiec.librechat.core.notifications.resources.scheduled_body_skipped_balance
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_failed
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_failed_waiting
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_waiting
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_title
import com.garfiec.librechat.core.notifications.resources.scheduled_title_fallback
import org.jetbrains.compose.resources.getString

// Resolved outside composition: a notification is posted from a background job too.

suspend fun AppNotification.titleText(): String = when (this) {
    is ReplyNotification -> title?.takeIf { it.isNotBlank() } ?: getString(Res.string.reply_title_fallback)
    is ScheduledRunNotification -> when {
        outcome == ScheduledRunOutcome.Missed -> getString(Res.string.scheduled_missed_title)
        else -> name.takeIf { it.isNotBlank() } ?: getString(Res.string.scheduled_title_fallback)
    }
}

suspend fun AppNotification.bodyText(): String = when (this) {
    is ReplyNotification -> when {
        failed -> getString(Res.string.reply_body_failed)
        preview.isNotBlank() -> preview
        else -> getString(Res.string.reply_body_finished)
    }
    is ScheduledRunNotification -> when (outcome) {
        ScheduledRunOutcome.Finished -> when {
            refusedServers.isNotEmpty() -> getString(Res.string.scheduled_body_finished_refused, refusedServers.joinToString())
            skippedServers.isNotEmpty() && preview.isBlank() ->
                getString(Res.string.scheduled_body_finished_without, skippedServers.joinToString())
            skippedServers.isNotEmpty() ->
                getString(Res.string.scheduled_body_finished_without_preview, skippedServers.joinToString(), preview)
            else -> preview.ifBlank { getString(Res.string.scheduled_body_finished) }
        }
        ScheduledRunOutcome.Failed -> if (refusedServers.isNotEmpty()) {
            getString(Res.string.scheduled_body_failed_refused, refusedServers.joinToString())
        } else {
            getString(Res.string.scheduled_body_failed)
        }
        ScheduledRunOutcome.NeedsApproval -> getString(Res.string.scheduled_body_needs_approval)
        ScheduledRunOutcome.SkippedForBalance -> getString(Res.string.scheduled_body_skipped_balance)
        ScheduledRunOutcome.Paused -> getString(Res.string.scheduled_body_paused)
        ScheduledRunOutcome.Missed -> missedBody(missed ?: MissedRuns(0, 0, 0))
    }
}

private suspend fun missedBody(missed: MissedRuns): String = when {
    missed.failed > 0 && missed.waiting > 0 ->
        getString(Res.string.scheduled_missed_body_failed_waiting, missed.count, missed.failed, missed.waiting)
    missed.failed > 0 -> getString(Res.string.scheduled_missed_body_failed, missed.count, missed.failed)
    missed.waiting > 0 -> getString(Res.string.scheduled_missed_body_waiting, missed.count, missed.waiting)
    else -> getString(Res.string.scheduled_missed_body, missed.count)
}

/**
 * Replaces the notification for the same chat, or for the same schedule when there is no chat. A
 * newer catch-up replaces the last one. A review is keyed apart from its chat, so opening the chat
 * (which can't decide it) doesn't take it away.
 */
val ScheduledRunNotification.key: String
    get() = when {
        outcome == ScheduledRunOutcome.Missed -> MISSED_RUNS_KEY
        reviewsFixedRun && conversationId != null -> "$REVIEW_KEY_PREFIX$conversationId"
        else -> conversationId ?: scheduleId
    }

private const val REVIEW_KEY_PREFIX = "review-"

private const val MISSED_RUNS_KEY = "missed-runs"
