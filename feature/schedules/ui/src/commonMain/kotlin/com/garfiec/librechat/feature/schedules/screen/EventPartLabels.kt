package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.runtime.Composable
import com.garfiec.librechat.feature.schedules.components.eventActorsLabel
import com.garfiec.librechat.feature.schedules.components.eventConditionLabel
import com.garfiec.librechat.feature.schedules.components.eventGroupLabel
import com.garfiec.librechat.feature.schedules.components.eventTitle
import com.garfiec.librechat.feature.schedules.components.limits
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_bots_allowed
import com.garfiec.librechat.feature.schedules.resources.event_bots_ignored
import com.garfiec.librechat.feature.schedules.resources.event_conditions_kept
import com.garfiec.librechat.feature.schedules.resources.event_conditions_match_all
import com.garfiec.librechat.feature.schedules.resources.event_conditions_match_any
import com.garfiec.librechat.feature.schedules.resources.event_conditions_more
import com.garfiec.librechat.feature.schedules.resources.event_editor_actors
import com.garfiec.librechat.feature.schedules.resources.event_editor_bots
import com.garfiec.librechat.feature.schedules.resources.event_editor_events
import com.garfiec.librechat.feature.schedules.resources.event_editor_limits
import com.garfiec.librechat.feature.schedules.resources.event_field_chats
import com.garfiec.librechat.feature.schedules.resources.event_field_instructions
import com.garfiec.librechat.feature.schedules.resources.event_field_reply
import com.garfiec.librechat.feature.schedules.resources.event_kept_watch
import com.garfiec.librechat.feature.schedules.resources.event_kept_workspaces
import com.garfiec.librechat.feature.schedules.resources.event_limits_none
import com.garfiec.librechat.feature.schedules.resources.event_only_title
import com.garfiec.librechat.feature.schedules.resources.event_project_none
import com.garfiec.librechat.feature.schedules.resources.event_project_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_reply_off
import com.garfiec.librechat.feature.schedules.resources.event_reply_on
import com.garfiec.librechat.feature.schedules.resources.event_watch_off
import com.garfiec.librechat.feature.schedules.resources.event_watch_title
import com.garfiec.librechat.feature.schedules.resources.event_window_across
import com.garfiec.librechat.feature.schedules.resources.event_window_default
import com.garfiec.librechat.feature.schedules.resources.event_window_seconds
import com.garfiec.librechat.feature.schedules.resources.event_window_title
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_none
import com.garfiec.librechat.feature.schedules.resources.schedule_project
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraft
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftPart
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import com.garfiec.librechat.feature.schedules.viewmodel.ProjectChoice
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun eventPartLabel(part: EventDraftPart): String = stringResource(
    when (part) {
        EventDraftPart.EVENTS -> Res.string.event_editor_events
        EventDraftPart.ACTORS -> Res.string.event_editor_actors
        EventDraftPart.BOTS -> Res.string.event_editor_bots
        EventDraftPart.LIMITS -> Res.string.event_editor_limits
        EventDraftPart.CONDITIONS -> Res.string.event_conditions_more
        EventDraftPart.PROMPT -> Res.string.event_field_instructions
        EventDraftPart.CHATS -> Res.string.event_field_chats
        EventDraftPart.WINDOW -> Res.string.event_window_title
        EventDraftPart.REPLY -> Res.string.event_field_reply
        EventDraftPart.WATCH -> Res.string.event_watch_title
        EventDraftPart.PROJECT -> Res.string.schedule_project
        EventDraftPart.WORKSPACES -> Res.string.event_kept_workspaces
    },
)

/** What [draft] holds for [part], in words. [uiState] knows the names behind its ids. */
@Composable
internal fun eventPartValue(part: EventDraftPart, draft: EventDraft, uiState: EventEditorUiState): String = when (part) {
    EventDraftPart.EVENTS -> eventTitle(draft.events)
    EventDraftPart.ACTORS -> eventActorsLabel(draft.actors, uiState.provider)
    EventDraftPart.BOTS -> stringResource(if (draft.bots) Res.string.event_bots_allowed else Res.string.event_bots_ignored)
    EventDraftPart.LIMITS -> draft.limits.limits()
        .map { (label, values) -> "${stringResource(label)}: ${values.joinToString(", ")}" }
        .joinToString(" · ")
        .ifEmpty { stringResource(Res.string.event_limits_none) }
    EventDraftPart.CONDITIONS -> conditionsValue(draft)
    EventDraftPart.PROMPT -> draft.prompt
    EventDraftPart.CHATS -> listOfNotNull(
        eventGroupLabel(draft.groupBy, uiState.provider),
        stringResource(Res.string.event_only_title).takeIf { draft.onlyContinues },
    ).joinToString(" · ")
    EventDraftPart.WINDOW -> listOfNotNull(
        if (draft.wait.isEmpty()) {
            stringResource(Res.string.event_window_default)
        } else {
            stringResource(Res.string.event_window_seconds, draft.wait)
        },
        stringResource(Res.string.event_window_across).takeIf { draft.isGatheringAcross },
    ).joinToString(" · ")
    EventDraftPart.REPLY -> stringResource(if (draft.replies) Res.string.event_reply_on else Res.string.event_reply_off)
    EventDraftPart.WATCH -> stringResource(if (draft.watch) Res.string.event_kept_watch else Res.string.event_watch_off)
    EventDraftPart.PROJECT -> eventProjectLabel(draft.projectId, uiState.projects)
    EventDraftPart.WORKSPACES ->
        uiState.workspaces.labels(draft.workspaces).joinToString(", ").ifEmpty { stringResource(Res.string.event_workspaces_none) }
}

@Composable
private fun conditionsValue(draft: EventDraft): String {
    if (draft.ruleCount == 0) return stringResource(Res.string.event_limits_none)
    val match = listOfNotNull(
        stringResource(if (draft.matchesAny) Res.string.event_conditions_match_any else Res.string.event_conditions_match_all)
            .takeIf { draft.ruleCount > 1 },
    )
    val kept = listOfNotNull(
        draft.keptRules.size.takeIf { it > 0 }?.let { stringResource(Res.string.event_conditions_kept, it) },
    )
    return (match + draft.conditions.map { eventConditionLabel(it) } + kept).joinToString(" · ")
}

/** Empty while [projects] are unread. */
@Composable
internal fun eventProjectLabel(id: String?, projects: List<ProjectChoice>?): String = when {
    id == null -> stringResource(Res.string.event_project_none)
    projects == null -> ""
    else -> projects.firstOrNull { it.id == id }?.name ?: stringResource(Res.string.event_project_unavailable)
}
