package com.garfiec.librechat.feature.schedules.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Webhook
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.garfiec.librechat.core.model.events.EventActivity
import com.garfiec.librechat.core.model.events.EventActors
import com.garfiec.librechat.core.model.events.EventGroup
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventOutcome
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventReply
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.MANUAL_EVENT
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.ui.components.pullrequest.PullRequestGlyphs
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_access_active
import com.garfiec.librechat.feature.schedules.resources.event_access_nothing
import com.garfiec.librechat.feature.schedules.resources.event_actors_any
import com.garfiec.librechat.feature.schedules.resources.event_actors_linked
import com.garfiec.librechat.feature.schedules.resources.event_actors_members
import com.garfiec.librechat.feature.schedules.resources.event_actors_undecided
import com.garfiec.librechat.feature.schedules.resources.event_actors_write
import com.garfiec.librechat.feature.schedules.resources.event_allow_again
import com.garfiec.librechat.feature.schedules.resources.event_allow_tools
import com.garfiec.librechat.feature.schedules.resources.event_connection_gone
import com.garfiec.librechat.feature.schedules.resources.event_group_event
import com.garfiec.librechat.feature.schedules.resources.event_group_item
import com.garfiec.librechat.feature.schedules.resources.event_group_item_linear
import com.garfiec.librechat.feature.schedules.resources.event_group_repository
import com.garfiec.librechat.feature.schedules.resources.event_group_single
import com.garfiec.librechat.feature.schedules.resources.event_group_team
import com.garfiec.librechat.feature.schedules.resources.event_limit_branches
import com.garfiec.librechat.feature.schedules.resources.event_limit_labels
import com.garfiec.librechat.feature.schedules.resources.event_limit_repositories
import com.garfiec.librechat.feature.schedules.resources.event_limit_states
import com.garfiec.librechat.feature.schedules.resources.event_limit_teams
import com.garfiec.librechat.feature.schedules.resources.event_limit_types
import com.garfiec.librechat.feature.schedules.resources.event_outcome_duplicate
import com.garfiec.librechat.feature.schedules.resources.event_outcome_failed
import com.garfiec.librechat.feature.schedules.resources.event_outcome_pending
import com.garfiec.librechat.feature.schedules.resources.event_outcome_queued
import com.garfiec.librechat.feature.schedules.resources.event_outcome_skipped
import com.garfiec.librechat.feature.schedules.resources.event_outcome_unconfirmed
import com.garfiec.librechat.feature.schedules.resources.event_paused_failures
import com.garfiec.librechat.feature.schedules.resources.event_provider_webhook
import com.garfiec.librechat.feature.schedules.resources.event_reason_approval_expired
import com.garfiec.librechat.feature.schedules.resources.event_reason_changed
import com.garfiec.librechat.feature.schedules.resources.event_reason_connection
import com.garfiec.librechat.feature.schedules.resources.event_reason_error_response
import com.garfiec.librechat.feature.schedules.resources.event_reason_no_access
import com.garfiec.librechat.feature.schedules.resources.event_reason_project
import com.garfiec.librechat.feature.schedules.resources.event_reason_step_limit
import com.garfiec.librechat.feature.schedules.resources.event_reason_stopped
import com.garfiec.librechat.feature.schedules.resources.event_reason_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_reply_empty
import com.garfiec.librechat.feature.schedules.resources.event_reply_failed
import com.garfiec.librechat.feature.schedules.resources.event_reply_forbidden
import com.garfiec.librechat.feature.schedules.resources.event_reply_limited
import com.garfiec.librechat.feature.schedules.resources.event_reply_missing
import com.garfiec.librechat.feature.schedules.resources.event_reply_run_failed
import com.garfiec.librechat.feature.schedules.resources.event_reply_sending
import com.garfiec.librechat.feature.schedules.resources.event_reply_sent
import com.garfiec.librechat.feature.schedules.resources.event_reply_stopped
import com.garfiec.librechat.feature.schedules.resources.event_reply_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_run_without_tools
import com.garfiec.librechat.feature.schedules.resources.event_skip_actor
import com.garfiec.librechat.feature.schedules.resources.event_skip_bot
import com.garfiec.librechat.feature.schedules.resources.event_skip_branch
import com.garfiec.librechat.feature.schedules.resources.event_skip_condition
import com.garfiec.librechat.feature.schedules.resources.event_skip_connection
import com.garfiec.librechat.feature.schedules.resources.event_skip_event
import com.garfiec.librechat.feature.schedules.resources.event_skip_installation
import com.garfiec.librechat.feature.schedules.resources.event_skip_label
import com.garfiec.librechat.feature.schedules.resources.event_skip_linked
import com.garfiec.librechat.feature.schedules.resources.event_skip_off
import com.garfiec.librechat.feature.schedules.resources.event_skip_other
import com.garfiec.librechat.feature.schedules.resources.event_skip_repository
import com.garfiec.librechat.feature.schedules.resources.event_skip_state
import com.garfiec.librechat.feature.schedules.resources.event_skip_target
import com.garfiec.librechat.feature.schedules.resources.event_skip_team
import com.garfiec.librechat.feature.schedules.resources.event_skip_type
import com.garfiec.librechat.feature.schedules.resources.event_skip_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_skip_unknown
import com.garfiec.librechat.feature.schedules.resources.event_skip_watch
import com.garfiec.librechat.feature.schedules.resources.event_tools_changed
import com.garfiec.librechat.feature.schedules.resources.event_tools_expired
import com.garfiec.librechat.feature.schedules.resources.event_tools_not_allowed
import com.garfiec.librechat.feature.schedules.resources.event_type_checks
import com.garfiec.librechat.feature.schedules.resources.event_type_github_issue_opened
import com.garfiec.librechat.feature.schedules.resources.event_type_github_issue_reopened
import com.garfiec.librechat.feature.schedules.resources.event_type_issue_comment
import com.garfiec.librechat.feature.schedules.resources.event_type_issue_created
import com.garfiec.librechat.feature.schedules.resources.event_type_issue_updated
import com.garfiec.librechat.feature.schedules.resources.event_type_manual
import com.garfiec.librechat.feature.schedules.resources.event_type_pull_closed
import com.garfiec.librechat.feature.schedules.resources.event_type_pull_comment
import com.garfiec.librechat.feature.schedules.resources.event_type_review
import com.garfiec.librechat.feature.schedules.resources.event_type_review_comment
import com.garfiec.librechat.feature.schedules.resources.event_type_session_created
import com.garfiec.librechat.feature.schedules.resources.event_type_session_prompted
import com.garfiec.librechat.feature.schedules.resources.event_type_webhook
import com.garfiec.librechat.feature.schedules.resources.event_withheld_changed
import com.garfiec.librechat.feature.schedules.resources.event_withheld_no_access
import com.garfiec.librechat.feature.schedules.resources.event_withheld_not_allowed
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_unknown
import com.garfiec.librechat.feature.schedules.resources.schedule_tool_access
import com.garfiec.librechat.feature.schedules.resources.schedule_turn_on
import com.garfiec.librechat.feature.schedules.viewmodel.EventActivityRow
import com.garfiec.librechat.feature.schedules.viewmodel.EventAttention
import com.garfiec.librechat.feature.schedules.viewmodel.RunResultFilter
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The events that start it, which is the only name an automation has (web `subscriptionTitle`). */
@Composable
internal fun eventAutomationTitle(automation: EventSubscription): String = eventTitle(automation.events).ifEmpty { automation.id }

@Composable
internal fun eventTitle(events: List<String>): String = events.map { eventTypeLabel(it) }.joinToString(" · ")

@Composable
internal fun eventProviderName(provider: String): String = when (provider) {
    EventProviders.GITHUB -> "GitHub"
    EventProviders.LINEAR -> "Linear"
    EventProviders.WEBHOOK -> stringResource(Res.string.event_provider_webhook)
    else -> provider
}

@Composable
internal fun eventTypeLabel(type: String): String = EVENT_TYPE_LABELS[type]?.let { stringResource(it) } ?: type

/** MIRRORED from upstream `eventLabels` (scripts/mirrors.json: event-type-labels). */
internal val EVENT_TYPE_LABELS: Map<String, StringResource> = mapOf(
    "github.pull_request_review.submitted" to Res.string.event_type_review,
    "github.pull_request_review_comment.created" to Res.string.event_type_review_comment,
    "github.issue_comment.created" to Res.string.event_type_pull_comment,
    "github.check_suite.completed" to Res.string.event_type_checks,
    "github.pull_request.closed" to Res.string.event_type_pull_closed,
    "github.issues.opened" to Res.string.event_type_github_issue_opened,
    "github.issues.reopened" to Res.string.event_type_github_issue_reopened,
    "github.issues.commented" to Res.string.event_type_issue_comment,
    "webhook.received" to Res.string.event_type_webhook,
    MANUAL_EVENT to Res.string.event_type_manual,
    "linear.issue.create" to Res.string.event_type_issue_created,
    "linear.issue.update" to Res.string.event_type_issue_updated,
    "linear.comment.create" to Res.string.event_type_issue_comment,
    "linear.agent_session.created" to Res.string.event_type_session_created,
    "linear.agent_session.prompted" to Res.string.event_type_session_prompted,
)

/** What kind of thing the automation reacts to: a provider's events are about more than one. */
internal fun eventIcon(type: String?): ImageVector = when {
    type == null -> Icons.Outlined.Bolt
    type.startsWith("webhook.") -> Icons.Outlined.Webhook
    type.startsWith("github.issues.") || type.startsWith("linear.") -> Icons.Outlined.TaskAlt
    type.startsWith("github.") -> PullRequestGlyphs.Open
    else -> Icons.Outlined.Bolt
}

/** Each limit that is set, with its values. */
internal fun Map<String, List<String>>.limits(): List<Pair<StringResource, List<String>>> =
    LIMIT_LABELS.mapNotNull { (limit, label) -> this[limit]?.takeIf { it.isNotEmpty() }?.let { label to it } }

internal val LIMIT_LABELS: Map<String, StringResource> = mapOf(
    EventLimit.REPOSITORIES to Res.string.event_limit_repositories,
    EventLimit.BRANCHES to Res.string.event_limit_branches,
    EventLimit.LABELS to Res.string.event_limit_labels,
    EventLimit.TYPES to Res.string.event_limit_types,
    EventLimit.TEAMS to Res.string.event_limit_teams,
    EventLimit.STATES to Res.string.event_limit_states,
)

/** On Linear, write access is being a full member of the workspace. */
@Composable
internal fun eventActorsLabel(actors: String, provider: String?): String = when (actors) {
    EventActors.LINKED -> stringResource(Res.string.event_actors_linked)
    EventActors.WRITE ->
        stringResource(if (provider == EventProviders.LINEAR) Res.string.event_actors_members else Res.string.event_actors_write)
    EventActors.ANY -> stringResource(Res.string.event_actors_any)
    else -> actors
}

/** Which chat a run lands in, by [EventGroup.by]. An issue tracker's repository is its team. */
@Composable
internal fun eventGroupLabel(by: String?, provider: String?): String = stringResource(
    when (by) {
        EventGroup.ITEM -> if (provider == EventProviders.LINEAR) Res.string.event_group_item_linear else Res.string.event_group_item
        EventGroup.REPOSITORY -> if (provider == EventProviders.LINEAR) Res.string.event_group_team else Res.string.event_group_repository
        EventGroup.SINGLE -> Res.string.event_group_single
        else -> Res.string.event_group_event
    },
)

/** Why an automation needs its owner, on its card and its page. */
@Composable
internal fun eventAttentionLabel(attention: EventAttention, automation: EventSubscription): String = when (attention) {
    EventAttention.FAILURES -> stringResource(Res.string.event_paused_failures, automation.suspended?.failures ?: 0)
    EventAttention.CONNECTION_GONE -> stringResource(Res.string.event_connection_gone)
    EventAttention.ACTORS_UNDECIDED -> stringResource(Res.string.event_actors_undecided)
    EventAttention.TOOLS_NOT_ALLOWED -> stringResource(Res.string.event_tools_not_allowed)
    EventAttention.TOOLS_EXPIRED -> stringResource(Res.string.event_tools_expired)
    EventAttention.TOOLS_CHANGED -> stringResource(Res.string.event_tools_changed)
}

/** One tap that fixes [attention]; null where the fix is an edit, which is made on the web. */
internal fun eventAttentionAction(attention: EventAttention): StringResource? = when (attention) {
    EventAttention.FAILURES -> Res.string.schedule_turn_on
    EventAttention.TOOLS_NOT_ALLOWED -> Res.string.event_allow_tools
    EventAttention.TOOLS_EXPIRED, EventAttention.TOOLS_CHANGED -> Res.string.event_allow_again
    EventAttention.CONNECTION_GONE, EventAttention.ACTORS_UNDECIDED -> null
}

/** Tool access on an automation's page, by [ScheduleMcpConsentState]. */
@Composable
internal fun eventToolAccessLabel(state: String): String = stringResource(
    when (state) {
        ScheduleMcpConsentState.ACTIVE -> Res.string.event_access_active
        ScheduleMcpConsentState.EXPIRED -> Res.string.event_tools_expired
        ScheduleMcpConsentState.CHANGED -> Res.string.event_tools_changed
        ScheduleMcpConsentState.UNSUPPORTED -> Res.string.event_access_nothing
        else -> Res.string.event_tools_not_allowed
    },
)

/** What the button that opens the tool access sheet is for, by [ScheduleMcpConsentState]. */
internal fun eventToolAccessAction(state: String?): StringResource = when (state) {
    ScheduleMcpConsentState.MISSING, ScheduleMcpConsentState.REVOKED -> Res.string.event_allow_tools
    ScheduleMcpConsentState.EXPIRED, ScheduleMcpConsentState.CHANGED -> Res.string.event_allow_again
    else -> Res.string.schedule_tool_access
}

/** A run's result; one that finished without tools its agent has never reads as one that just ran. */
@Composable
internal fun eventRunLabel(run: EventRun): String =
    if (run.ranWithoutTools) {
        stringResource(Res.string.event_run_without_tools)
    } else {
        runStatusLabel(run.status)
    }

/** Why a run ended as it did, where the server's code has words (upstream `reasonLabels`, `withheldLabels`). */
internal fun eventRunReason(run: EventRun): StringResource? = when (run.reason) {
    "binding_mismatch" -> Res.string.event_reason_changed
    "project_unavailable" -> Res.string.event_reason_project
    "provider_missing" -> Res.string.event_reason_connection
    "rbac_denied" -> Res.string.event_reason_no_access
    "dependency_unavailable" -> Res.string.event_reason_unavailable
    "approval_expired" -> Res.string.event_reason_approval_expired
    "stopped" -> Res.string.event_reason_stopped
    "step_limit" -> Res.string.event_reason_step_limit
    "error_response" -> Res.string.event_reason_error_response
    else -> when (run.withheld) {
        "consent_missing", "consent_revoked" -> Res.string.event_withheld_not_allowed
        "consent_expired" -> Res.string.event_tools_expired
        "binding_mismatch" -> Res.string.event_withheld_changed
        "rbac_denied" -> Res.string.event_withheld_no_access
        else -> null
    }
}

/** What came of an event: its run's result, or why there was none (web `classifyEvent`). */
@Composable
internal fun eventActivityLabel(event: EventActivity): String {
    val run = event.run
    return when {
        run != null -> eventRunLabel(run)
        event.reason == START_UNCONFIRMED -> stringResource(Res.string.event_outcome_unconfirmed)
        else -> stringResource(
            when (event.outcome) {
                EventOutcome.PENDING -> Res.string.event_outcome_pending
                EventOutcome.QUEUED -> Res.string.event_outcome_queued
                EventOutcome.DUPLICATE -> Res.string.event_outcome_duplicate
                EventOutcome.SKIPPED -> Res.string.event_outcome_skipped
                EventOutcome.FAILED -> Res.string.event_outcome_failed
                else -> Res.string.schedule_run_status_unknown
            },
        )
    }
}

@Composable
internal fun eventActivityColor(row: EventActivityRow): Color {
    val run = row.event.run
    val colors = statusColors()
    return when {
        run?.ranWithoutTools == true -> colors.warning
        run != null -> runStatusColor(run.status)
        row.result == RunResultFilter.FAILED -> colors.error
        row.result == RunResultFilter.SKIPPED -> colors.warning
        else -> colors.neutral
    }
}

/** Why an event started nothing, or why its run ended as it did. */
@Composable
internal fun eventActivityReason(event: EventActivity): String? {
    val code = event.reason
    val rule = event.rule
    return when {
        code == START_UNCONFIRMED -> null
        code == "condition" && rule != null -> stringResource(Res.string.event_skip_condition, rule + 1)
        code != null -> eventSkipLabel(code)
        else -> event.run?.let { eventRunReason(it) }?.let { stringResource(it) }
    }
}

@Composable
internal fun eventSkipLabel(code: String): String =
    EVENT_SKIP_LABELS[code]?.let { stringResource(it) } ?: stringResource(Res.string.event_skip_other, code)

private const val START_UNCONFIRMED = "manual_unconfirmed"

/** MIRRORED from upstream `skipLabels` (scripts/mirrors.json: event-skip-labels). */
private val EVENT_SKIP_LABELS: Map<String, StringResource> = mapOf(
    "off" to Res.string.event_skip_off,
    "event" to Res.string.event_skip_event,
    "connection" to Res.string.event_skip_connection,
    "target" to Res.string.event_skip_target,
    "repository" to Res.string.event_skip_repository,
    "branch" to Res.string.event_skip_branch,
    "label" to Res.string.event_skip_label,
    "type" to Res.string.event_skip_type,
    "team" to Res.string.event_skip_team,
    "state" to Res.string.event_skip_state,
    "bot" to Res.string.event_skip_bot,
    "linked" to Res.string.event_skip_linked,
    "actor" to Res.string.event_skip_actor,
    "unknown" to Res.string.event_skip_unknown,
    "installation" to Res.string.event_skip_installation,
    "watch" to Res.string.event_skip_watch,
    "unavailable" to Res.string.event_skip_unavailable,
)

/** How posting the answer back went. MIRRORED from upstream `replyLabel` (scripts/mirrors.json: event-reply-label). */
internal fun eventReplyLabel(reply: EventReply): StringResource = when {
    reply.code == "stopped" -> Res.string.event_reply_stopped
    reply.status == "sent" -> Res.string.event_reply_sent
    reply.status == "sending" -> Res.string.event_reply_sending
    else -> when (reply.code) {
        "reply_forbidden" -> Res.string.event_reply_forbidden
        "reply_missing" -> Res.string.event_reply_missing
        "reply_limited" -> Res.string.event_reply_limited
        "reply_unavailable" -> Res.string.event_reply_unavailable
        "reply_empty" -> Res.string.event_reply_empty
        "run_failed" -> Res.string.event_reply_run_failed
        else -> Res.string.event_reply_failed
    }
}
