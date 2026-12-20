package com.garfiec.librechat.core.notifications

import androidx.compose.ui.text.intl.Locale
import com.garfiec.librechat.core.common.datetime.DateTimeFormatPrefs
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.model.schedule.SkippedServer
import com.garfiec.librechat.core.model.schedule.SkippedServerCause
import com.garfiec.librechat.core.notifications.resources.Res
import com.garfiec.librechat.core.notifications.resources.reply_body_failed
import com.garfiec.librechat.core.notifications.resources.reply_body_finished
import com.garfiec.librechat.core.notifications.resources.reply_title_fallback
import com.garfiec.librechat.core.notifications.resources.scheduled_body_decision_failed
import com.garfiec.librechat.core.notifications.resources.scheduled_body_failed
import com.garfiec.librechat.core.notifications.resources.scheduled_body_failed_open_chat
import com.garfiec.librechat.core.notifications.resources.scheduled_body_failed_refused
import com.garfiec.librechat.core.notifications.resources.scheduled_body_finished
import com.garfiec.librechat.core.notifications.resources.scheduled_body_finished_refused
import com.garfiec.librechat.core.notifications.resources.scheduled_body_finished_without
import com.garfiec.librechat.core.notifications.resources.scheduled_body_needs_approval
import com.garfiec.librechat.core.notifications.resources.scheduled_body_paused
import com.garfiec.librechat.core.notifications.resources.scheduled_body_server_tool
import com.garfiec.librechat.core.notifications.resources.scheduled_body_server_tool_arguments
import com.garfiec.librechat.core.notifications.resources.scheduled_body_skipped_balance
import com.garfiec.librechat.core.notifications.resources.scheduled_body_skipped_balance_refills
import com.garfiec.librechat.core.notifications.resources.scheduled_body_skipped_balance_resets
import com.garfiec.librechat.core.notifications.resources.scheduled_body_tool
import com.garfiec.librechat.core.notifications.resources.scheduled_body_tool_arguments
import com.garfiec.librechat.core.notifications.resources.scheduled_body_without_administrator
import com.garfiec.librechat.core.notifications.resources.scheduled_body_without_authorization
import com.garfiec.librechat.core.notifications.resources.scheduled_body_without_configuration
import com.garfiec.librechat.core.notifications.resources.scheduled_body_without_permission
import com.garfiec.librechat.core.notifications.resources.scheduled_body_without_sign_in
import com.garfiec.librechat.core.notifications.resources.scheduled_body_without_unavailable
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_failed
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_failed_last_at
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_failed_last_at_waiting
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_failed_waiting
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_one_failed_at
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_one_failed_at_waiting
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_body_waiting
import com.garfiec.librechat.core.notifications.resources.scheduled_missed_title
import com.garfiec.librechat.core.notifications.resources.scheduled_title_fallback
import com.garfiec.librechat.core.notifications.resources.scheduled_title_needs_approval
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock
import kotlin.time.Instant

// Resolved outside composition: a notification is posted from a background job too.

suspend fun AppNotification.titleText(): String = when (this) {
    is ReplyNotification -> title?.takeIf { it.isNotBlank() } ?: getString(Res.string.reply_title_fallback)
    is ScheduledRunNotification -> when {
        outcome == ScheduledRunOutcome.Missed ->
            missed?.scheduleName ?: getString(Res.string.scheduled_missed_title)
        quickApproval != null && name.isNotBlank() -> getString(Res.string.scheduled_title_needs_approval, name)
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
            skippedServers.isNotEmpty() -> finishedWithoutBody(skippedServers, preview)
            else -> preview.ifBlank { getString(Res.string.scheduled_body_finished) }
        }
        ScheduledRunOutcome.Failed -> when {
            refusedServers.isNotEmpty() -> getString(Res.string.scheduled_body_failed_refused, refusedServers.joinToString())
            conversationId != null -> getString(Res.string.scheduled_body_failed_open_chat)
            else -> getString(Res.string.scheduled_body_failed)
        }
        ScheduledRunOutcome.NeedsApproval -> needsApprovalBody()
        ScheduledRunOutcome.SkippedForBalance -> balanceRefill?.let { refill ->
            getString(
                if (refill.reset) Res.string.scheduled_body_skipped_balance_resets else Res.string.scheduled_body_skipped_balance_refills,
                refillDateText(refill.at),
            )
        } ?: getString(Res.string.scheduled_body_skipped_balance)
        ScheduledRunOutcome.Paused -> getString(Res.string.scheduled_body_paused)
        ScheduledRunOutcome.Missed -> missedBody(missed ?: MissedRuns(0, 0, 0))
    }
}

/** Why the run went without [skipped] and what fixes it (when they share one cause), then the reply's [preview]. */
private suspend fun finishedWithoutBody(skipped: List<SkippedServer>, preview: String): String =
    withoutReason(skipped).let { reason -> if (preview.isBlank()) reason else "$reason\n$preview" }

private suspend fun withoutReason(skipped: List<SkippedServer>): String {
    val names = skipped.joinToString { it.server }
    val cause = skipped.map { it.cause }.distinct().singleOrNull()
        ?: return getString(Res.string.scheduled_body_finished_without, names)
    val reason = when (cause) {
        SkippedServerCause.ADMINISTRATOR -> Res.string.scheduled_body_without_administrator
        SkippedServerCause.AUTHORIZATION -> Res.string.scheduled_body_without_authorization
        SkippedServerCause.SIGN_IN -> Res.string.scheduled_body_without_sign_in
        SkippedServerCause.CONFIGURATION -> Res.string.scheduled_body_without_configuration
        SkippedServerCause.PERMISSION -> Res.string.scheduled_body_without_permission
        SkippedServerCause.UNAVAILABLE -> Res.string.scheduled_body_without_unavailable
    }
    return getString(reason, names)
}

private suspend fun ScheduledRunNotification.needsApprovalBody(): String = when {
    decisionFailed -> getString(Res.string.scheduled_body_decision_failed)
    else -> quickApproval?.let { quickApprovalBody(it) } ?: getString(Res.string.scheduled_body_needs_approval)
}

private suspend fun quickApprovalBody(offer: QuickApproval): String {
    val server = offer.server
    val arguments = offer.arguments.takeIf { it.isNotBlank() }
    return when {
        server != null && arguments != null ->
            getString(Res.string.scheduled_body_server_tool_arguments, server, offer.tool, arguments)
        server != null -> getString(Res.string.scheduled_body_server_tool, server, offer.tool)
        arguments != null -> getString(Res.string.scheduled_body_tool_arguments, offer.tool, arguments)
        else -> getString(Res.string.scheduled_body_tool, offer.tool)
    }
}

private suspend fun missedBody(missed: MissedRuns): String {
    val failedAt = missed.lastFailedAt?.let(::runTimeText)
    return when {
        failedAt != null && missed.failed == 1 && missed.waiting > 0 ->
            getString(Res.string.scheduled_missed_body_one_failed_at_waiting, missed.count, failedAt, missed.waiting)
        failedAt != null && missed.failed > 1 && missed.waiting > 0 ->
            getString(Res.string.scheduled_missed_body_failed_last_at_waiting, missed.count, missed.failed, failedAt, missed.waiting)
        failedAt != null && missed.failed == 1 -> getString(Res.string.scheduled_missed_body_one_failed_at, missed.count, failedAt)
        failedAt != null && missed.failed > 1 ->
            getString(Res.string.scheduled_missed_body_failed_last_at, missed.count, missed.failed, failedAt)
        else -> missedBodyWithoutTime(missed)
    }
}

private suspend fun missedBodyWithoutTime(missed: MissedRuns): String = when {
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
        reviewsFixedRun && conversationId != null -> reviewNotificationKey(conversationId)
        else -> conversationId ?: scheduleId
    }

internal fun reviewNotificationKey(conversationId: String): String = "$REVIEW_KEY_PREFIX$conversationId"

private const val REVIEW_KEY_PREFIX = "review-"

private const val MISSED_RUNS_KEY = "missed-runs"

/**
 * When a run fired, as the device's clock writes it: the time for one today, else weekday and time.
 */
private fun runTimeText(at: Instant): String {
    val format = ResolvedDateTimeFormat.resolve(
        prefs = DateTimeFormatPrefs(),
        systemIs24Hour = systemUses24HourClock(),
        localeTag = Locale.current.toLanguageTag(),
    )
    val zone = TimeZone.currentSystemDefault()
    val today = Clock.System.now().toLocalDateTime(zone).date == at.toLocalDateTime(zone).date
    return format.format(at, if (today) format.patterns.time else format.patterns.weekdayTime, zone)
}

/** The device's 12/24-hour setting, read outside composition. */
internal expect fun systemUses24HourClock(): Boolean

/**
 * [at] as a date in the current locale. The date alone: the device's 12/24-hour setting is read in
 * composition, which a background notice never has.
 */
private fun refillDateText(at: Instant): String {
    val format = ResolvedDateTimeFormat.resolve(
        prefs = DateTimeFormatPrefs(),
        systemIs24Hour = false,
        localeTag = Locale.current.toLanguageTag(),
    )
    return format.format(at, format.patterns.dateWithYear)
}
