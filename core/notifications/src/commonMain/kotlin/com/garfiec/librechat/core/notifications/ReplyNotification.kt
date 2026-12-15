package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.model.schedule.SkippedServer
import kotlin.time.Instant

/** Something the app tells the user about: a reply they left, or a scheduled chat's run. */
sealed interface AppNotification {
    val accountId: AccountId

    /** The chat a tap opens, when there is one. */
    val conversationId: String?
}

/** A reply the user wasn't watching has ended, on [conversationId] of [accountId]. */
data class ReplyNotification(
    override val accountId: AccountId,
    override val conversationId: String,
    /** The conversation's title; null shows a generic one. */
    val title: String?,
    /** Built by [notificationPreviewOf]; blank shows a generic body. */
    val preview: String,
    /** The reply ended in an error. */
    val failed: Boolean,
) : AppNotification

/**
 * What a scheduled chat's run, or the server, did to [scheduleId]. [Missed] is several runs since
 * the app last looked, told in one notification ([ScheduledRunNotification.missed]).
 */
enum class ScheduledRunOutcome { Finished, Failed, NeedsApproval, SkippedForBalance, Paused, Missed }

/**
 * Runs that ended while the app wasn't looking: [count] in all, of which [failed] failed and [waiting]
 * wait on the owner. [scheduleName] when every one is the same schedule's; [lastFailedAt] is when the
 * newest failed one fired.
 */
data class MissedRuns(
    val count: Int,
    val failed: Int,
    val waiting: Int,
    val scheduleName: String? = null,
    val lastFailedAt: Instant? = null,
)

data class ScheduledRunNotification(
    override val accountId: AccountId,
    val scheduleId: String,
    /** The schedule's name; blank shows a generic one. */
    val name: String,
    /** The run's chat, whenever the run has one; null opens the Schedules list. */
    override val conversationId: String?,
    val outcome: ScheduledRunOutcome,
    /** Built by [notificationPreviewOf] for [ScheduledRunOutcome.Finished]; blank otherwise. */
    val preview: String = "",
    /** MCP servers the run went without because they were not ready, each with why. */
    val skippedServers: List<SkippedServer> = emptyList(),
    /** MCP servers whose tools the server refused this run. */
    val refusedServers: List<String> = emptyList(),
    /**
     * A fixed-chat run waiting on the owner: its pause can't be decided in the chat, so a tap opens
     * the run's review instead.
     */
    val reviewsFixedRun: Boolean = false,
    /** Set for [ScheduledRunOutcome.Missed] only; a tap opens the run history. */
    val missed: MissedRuns? = null,
    /** For [ScheduledRunOutcome.SkippedForBalance]: when the balance next refills, if it does. */
    val balanceRefill: BalanceRefill? = null,
    /** A fixed-chat run's pause short and safe enough for Approve and Reject on the notification. */
    val quickApproval: QuickApproval? = null,
    /** A decision sent from this notification didn't go through: it says so and opens the review. */
    val decisionFailed: Boolean = false,
) : AppNotification {
    /** What the notification's Approve and Reject act on; null when it offers none. */
    val quickDecisionTarget: QuickDecisionTarget?
        get() {
            val offer = quickApproval?.takeIf { reviewsFixedRun && !decisionFailed } ?: return null
            return QuickDecisionTarget(accountId, scheduleId, name, conversationId ?: return null, offer.runId, offer.toolCallId)
        }
}

/** When the balance next refills; [reset] when the allowance replaces it rather than topping it up. */
data class BalanceRefill(val at: Instant, val reset: Boolean)

/** Where an [AppNotification] goes. */
enum class ReplyDelivery { System, InApp, Drop }

/** What [deliveryOf] decides from, read at the moment the reply or run ends. */
data class ReplyDeliveryContext(
    val activeAccountId: AccountId?,
    val foreground: Boolean,
    val openConversationId: String?,
    /** The user's toggle for this kind (Replies, or Scheduled chats). */
    val enabled: Boolean,
    /** The server's `interface.replyNotifications.desktop`; false until its config has loaded. */
    val serverAllows: Boolean,
    /** The OS will show a notification (permission granted, channel not blocked). */
    val systemAllows: Boolean,
)

/** A fixed-chat run's pause can't be decided in its chat, so having the chat open doesn't cover it. */
private val AppNotification.opensReview: Boolean
    get() = this is ScheduledRunNotification && reviewsFixedRun

/**
 * Never another account's (it would open under the wrong account), nothing for the chat on screen,
 * a snackbar while the app is in front, and a system notification only from the background.
 */
fun deliveryOf(notification: AppNotification, context: ReplyDeliveryContext): ReplyDelivery = when {
    notification.accountId != context.activeAccountId -> ReplyDelivery.Drop
    !context.enabled || !context.serverAllows -> ReplyDelivery.Drop
    context.foreground && notification.conversationId != null && !notification.opensReview &&
        context.openConversationId == notification.conversationId -> ReplyDelivery.Drop
    context.foreground -> ReplyDelivery.InApp
    context.systemAllows -> ReplyDelivery.System
    else -> ReplyDelivery.Drop
}
