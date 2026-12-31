package com.garfiec.librechat.feature.schedules.components

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.events.EventComparison
import com.garfiec.librechat.core.model.events.EventCondition
import com.garfiec.librechat.core.model.events.EventFieldType
import com.garfiec.librechat.core.model.events.EventFields
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_compare_contains
import com.garfiec.librechat.feature.schedules.resources.event_compare_exists
import com.garfiec.librechat.feature.schedules.resources.event_compare_greater
import com.garfiec.librechat.feature.schedules.resources.event_compare_in
import com.garfiec.librechat.feature.schedules.resources.event_compare_is
import com.garfiec.librechat.feature.schedules.resources.event_compare_is_not
import com.garfiec.librechat.feature.schedules.resources.event_compare_less
import com.garfiec.librechat.feature.schedules.resources.event_compare_like
import com.garfiec.librechat.feature.schedules.resources.event_compare_missing
import com.garfiec.librechat.feature.schedules.resources.event_compare_not_contains
import com.garfiec.librechat.feature.schedules.resources.event_compare_not_in
import com.garfiec.librechat.feature.schedules.resources.event_detail_actor
import com.garfiec.librechat.feature.schedules.resources.event_detail_association
import com.garfiec.librechat.feature.schedules.resources.event_detail_base
import com.garfiec.librechat.feature.schedules.resources.event_detail_body
import com.garfiec.librechat.feature.schedules.resources.event_detail_bot
import com.garfiec.librechat.feature.schedules.resources.event_detail_bytes
import com.garfiec.librechat.feature.schedules.resources.event_detail_checks
import com.garfiec.librechat.feature.schedules.resources.event_detail_identifier
import com.garfiec.librechat.feature.schedules.resources.event_detail_labels
import com.garfiec.librechat.feature.schedules.resources.event_detail_number
import com.garfiec.librechat.feature.schedules.resources.event_detail_outcome
import com.garfiec.librechat.feature.schedules.resources.event_detail_repo
import com.garfiec.librechat.feature.schedules.resources.event_detail_review
import com.garfiec.librechat.feature.schedules.resources.event_detail_sha
import com.garfiec.librechat.feature.schedules.resources.event_detail_state
import com.garfiec.librechat.feature.schedules.resources.event_detail_team
import com.garfiec.librechat.feature.schedules.resources.event_detail_title
import com.garfiec.librechat.feature.schedules.resources.event_detail_type
import com.garfiec.librechat.feature.schedules.resources.event_detail_url
import com.garfiec.librechat.feature.schedules.resources.event_value_action_required
import com.garfiec.librechat.feature.schedules.resources.event_value_approved
import com.garfiec.librechat.feature.schedules.resources.event_value_cancelled
import com.garfiec.librechat.feature.schedules.resources.event_value_changes_requested
import com.garfiec.librechat.feature.schedules.resources.event_value_closed
import com.garfiec.librechat.feature.schedules.resources.event_value_collaborator
import com.garfiec.librechat.feature.schedules.resources.event_value_commented
import com.garfiec.librechat.feature.schedules.resources.event_value_contributor
import com.garfiec.librechat.feature.schedules.resources.event_value_dismissed
import com.garfiec.librechat.feature.schedules.resources.event_value_failure
import com.garfiec.librechat.feature.schedules.resources.event_value_first_time_contributor
import com.garfiec.librechat.feature.schedules.resources.event_value_first_timer
import com.garfiec.librechat.feature.schedules.resources.event_value_mannequin
import com.garfiec.librechat.feature.schedules.resources.event_value_member
import com.garfiec.librechat.feature.schedules.resources.event_value_merged
import com.garfiec.librechat.feature.schedules.resources.event_value_neutral
import com.garfiec.librechat.feature.schedules.resources.event_value_no
import com.garfiec.librechat.feature.schedules.resources.event_value_none
import com.garfiec.librechat.feature.schedules.resources.event_value_owner
import com.garfiec.librechat.feature.schedules.resources.event_value_skipped
import com.garfiec.librechat.feature.schedules.resources.event_value_stale
import com.garfiec.librechat.feature.schedules.resources.event_value_startup_failure
import com.garfiec.librechat.feature.schedules.resources.event_value_success
import com.garfiec.librechat.feature.schedules.resources.event_value_timed_out
import com.garfiec.librechat.feature.schedules.resources.event_value_yes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A field an event carries, by its [com.garfiec.librechat.core.model.events.EventField.name]. */
@Composable
internal fun eventDetailLabel(name: String): String = DETAIL_LABELS[name]?.let { stringResource(it) } ?: name

@Composable
internal fun eventComparisonLabel(comparison: String): String =
    COMPARISON_LABELS[comparison]?.let { stringResource(it) } ?: comparison

/** A condition's [value] as people read it, where the field takes one of a few. */
@Composable
internal fun eventValueLabel(field: String, value: String): String = when (EventFields.named(field)?.type) {
    EventFieldType.YES_NO -> stringResource(if (value == true.toString()) Res.string.event_value_yes else Res.string.event_value_no)
    EventFieldType.CHOICE -> VALUE_LABELS[value]?.let { stringResource(it) } ?: value.replace('_', ' ')
    else -> value
}

/** A whole condition on one line. */
@Composable
internal fun eventConditionLabel(condition: EventCondition): String {
    val settled = condition.settled
    val values = when {
        EventComparison.takesNoValue(settled.comparison) -> emptyList()
        EventComparison.takesList(settled.comparison) -> settled.values
        else -> listOf(settled.value)
    }
    return listOf(
        eventDetailLabel(settled.field),
        eventComparisonLabel(settled.comparison),
        values.map { eventValueLabel(settled.field, it) }.joinToString(", "),
    ).filter(String::isNotEmpty).joinToString(" ")
}

/** MIRRORED from upstream `fieldLabels` (scripts/mirrors.json: event-field-labels). */
private val DETAIL_LABELS: Map<String, StringResource> = mapOf(
    "repo" to Res.string.event_detail_repo,
    "number" to Res.string.event_detail_number,
    "actor" to Res.string.event_detail_actor,
    "bot" to Res.string.event_detail_bot,
    "url" to Res.string.event_detail_url,
    "title" to Res.string.event_detail_title,
    "labels" to Res.string.event_detail_labels,
    "base" to Res.string.event_detail_base,
    "sha" to Res.string.event_detail_sha,
    "body" to Res.string.event_detail_body,
    "actor.association" to Res.string.event_detail_association,
    "review.state" to Res.string.event_detail_review,
    "check.conclusion" to Res.string.event_detail_checks,
    "outcome" to Res.string.event_detail_outcome,
    "type" to Res.string.event_detail_type,
    "bytes" to Res.string.event_detail_bytes,
    "identifier" to Res.string.event_detail_identifier,
    "state" to Res.string.event_detail_state,
    "team" to Res.string.event_detail_team,
)

/** MIRRORED from upstream `opLabels` (scripts/mirrors.json: event-comparison-labels). */
private val COMPARISON_LABELS: Map<String, StringResource> = mapOf(
    EventComparison.IS to Res.string.event_compare_is,
    EventComparison.IS_NOT to Res.string.event_compare_is_not,
    EventComparison.IN to Res.string.event_compare_in,
    EventComparison.NOT_IN to Res.string.event_compare_not_in,
    EventComparison.CONTAINS to Res.string.event_compare_contains,
    EventComparison.NOT_CONTAINS to Res.string.event_compare_not_contains,
    EventComparison.LIKE to Res.string.event_compare_like,
    EventComparison.GREATER to Res.string.event_compare_greater,
    EventComparison.LESS to Res.string.event_compare_less,
    EventComparison.EXISTS to Res.string.event_compare_exists,
    EventComparison.MISSING to Res.string.event_compare_missing,
)

/** MIRRORED from upstream `valueLabels` (scripts/mirrors.json: event-value-labels). */
private val VALUE_LABELS: Map<String, StringResource> = mapOf(
    "approved" to Res.string.event_value_approved,
    "changes_requested" to Res.string.event_value_changes_requested,
    "commented" to Res.string.event_value_commented,
    "dismissed" to Res.string.event_value_dismissed,
    "success" to Res.string.event_value_success,
    "failure" to Res.string.event_value_failure,
    "neutral" to Res.string.event_value_neutral,
    "cancelled" to Res.string.event_value_cancelled,
    "skipped" to Res.string.event_value_skipped,
    "timed_out" to Res.string.event_value_timed_out,
    "action_required" to Res.string.event_value_action_required,
    "stale" to Res.string.event_value_stale,
    "startup_failure" to Res.string.event_value_startup_failure,
    "owner" to Res.string.event_value_owner,
    "member" to Res.string.event_value_member,
    "collaborator" to Res.string.event_value_collaborator,
    "contributor" to Res.string.event_value_contributor,
    "first_time_contributor" to Res.string.event_value_first_time_contributor,
    "first_timer" to Res.string.event_value_first_timer,
    "mannequin" to Res.string.event_value_mannequin,
    "none" to Res.string.event_value_none,
    "merged" to Res.string.event_value_merged,
    "closed" to Res.string.event_value_closed,
)
