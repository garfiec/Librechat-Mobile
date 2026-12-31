package com.garfiec.librechat.feature.schedules.components

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.events.EventFields
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventManualBlock
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_agent_choose
import com.garfiec.librechat.feature.schedules.resources.event_connection_choose
import com.garfiec.librechat.feature.schedules.resources.event_error_agent
import com.garfiec.librechat.feature.schedules.resources.event_error_connection
import com.garfiec.librechat.feature.schedules.resources.event_error_generic
import com.garfiec.librechat.feature.schedules.resources.event_error_grant
import com.garfiec.librechat.feature.schedules.resources.event_error_hooks
import com.garfiec.librechat.feature.schedules.resources.event_error_hooks_need
import com.garfiec.librechat.feature.schedules.resources.event_error_hooks_target
import com.garfiec.librechat.feature.schedules.resources.event_error_invalid
import com.garfiec.librechat.feature.schedules.resources.event_error_limit
import com.garfiec.librechat.feature.schedules.resources.event_error_placeholder
import com.garfiec.librechat.feature.schedules.resources.event_error_project
import com.garfiec.librechat.feature.schedules.resources.event_error_project_not_offered
import com.garfiec.librechat.feature.schedules.resources.event_error_provider
import com.garfiec.librechat.feature.schedules.resources.event_error_unconfirmed
import com.garfiec.librechat.feature.schedules.resources.event_limit_repositories_hint
import com.garfiec.librechat.feature.schedules.resources.event_limit_states_hint
import com.garfiec.librechat.feature.schedules.resources.event_limit_teams_hint
import com.garfiec.librechat.feature.schedules.resources.event_limit_types_hint
import com.garfiec.librechat.feature.schedules.resources.event_need_organization_hooks
import com.garfiec.librechat.feature.schedules.resources.event_need_repository_hooks
import com.garfiec.librechat.feature.schedules.resources.event_need_scope
import com.garfiec.librechat.feature.schedules.resources.event_problem_condition
import com.garfiec.librechat.feature.schedules.resources.event_problem_condition_uncarried
import com.garfiec.librechat.feature.schedules.resources.event_problem_events
import com.garfiec.librechat.feature.schedules.resources.event_problem_inserted_text
import com.garfiec.librechat.feature.schedules.resources.event_problem_prompt
import com.garfiec.librechat.feature.schedules.resources.event_problem_repositories
import com.garfiec.librechat.feature.schedules.resources.event_problem_repository_format
import com.garfiec.librechat.feature.schedules.resources.event_problem_type_format
import com.garfiec.librechat.feature.schedules.resources.event_problem_wait
import com.garfiec.librechat.feature.schedules.resources.event_run_block_chats
import com.garfiec.librechat.feature.schedules.resources.event_run_block_conditions
import com.garfiec.librechat.feature.schedules.resources.event_run_block_fields
import com.garfiec.librechat.feature.schedules.resources.event_run_block_limits
import com.garfiec.librechat.feature.schedules.resources.event_run_block_off
import com.garfiec.librechat.feature.schedules.resources.event_run_block_reply
import com.garfiec.librechat.feature.schedules.resources.event_run_block_tools
import com.garfiec.librechat.feature.schedules.resources.event_run_block_watch
import com.garfiec.librechat.feature.schedules.resources.event_run_block_window
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftProblem
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorError
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The events a [provider] sends, then any [stored] one this app doesn't know, so it can still be unticked. */
internal fun offeredEvents(provider: String, stored: List<String>): List<String> =
    (EVENT_TYPE_LABELS.keys.filter { it.startsWith("$provider.") } + stored).distinct()

/** Null for a limit this app doesn't know: the editor leaves it as it is. */
internal fun eventLimitLabel(limit: String): StringResource? = LIMIT_LABELS[limit]

/** How a limit's values are written, where that isn't plain. */
internal fun eventLimitHint(limit: String): StringResource? = when (limit) {
    EventLimit.REPOSITORIES -> Res.string.event_limit_repositories_hint
    EventLimit.TYPES -> Res.string.event_limit_types_hint
    EventLimit.TEAMS -> Res.string.event_limit_teams_hint
    EventLimit.STATES -> Res.string.event_limit_states_hint
    else -> null
}

@Composable
internal fun eventProblemLabel(problem: EventDraftProblem, uiState: EventEditorUiState): String = when (problem) {
    EventDraftProblem.INSERTED_TEXT -> stringResource(
        Res.string.event_problem_inserted_text,
        EventFields.refusedIn(uiState.draft.prompt, uiState.provider).map { eventDetailLabel(it) }.joinToString(", "),
    )
    EventDraftProblem.CONDITION_UNCARRIED -> stringResource(
        Res.string.event_problem_condition_uncarried,
        uiState.draft.run { conditions.zip(conditionProblems()) }
            .filter { it.second == problem }
            .map { eventDetailLabel(it.first.field) }
            .distinct()
            .joinToString(", "),
    )
    else -> stringResource(problem.label)
}

private val EventDraftProblem.label: StringResource
    get() = when (this) {
        EventDraftProblem.CONNECTION -> Res.string.event_connection_choose
        EventDraftProblem.EVENTS -> Res.string.event_problem_events
        EventDraftProblem.REPOSITORIES_MISSING -> Res.string.event_problem_repositories
        EventDraftProblem.REPOSITORY_FORMAT -> Res.string.event_problem_repository_format
        EventDraftProblem.TYPE_FORMAT -> Res.string.event_problem_type_format
        EventDraftProblem.AGENT -> Res.string.event_agent_choose
        EventDraftProblem.PROMPT -> Res.string.event_problem_prompt
        EventDraftProblem.CONDITION_UNFINISHED -> Res.string.event_problem_condition
        EventDraftProblem.CONDITION_UNCARRIED -> Res.string.event_problem_condition_uncarried
        EventDraftProblem.INSERTED_TEXT -> Res.string.event_error_placeholder
        EventDraftProblem.WAIT -> Res.string.event_problem_wait
    }

@Composable
internal fun eventEditorErrorLabel(error: EventEditorError): String = when (error.reason) {
    EventEditorError.Reason.INVALID -> stringResource(Res.string.event_error_invalid)
    EventEditorError.Reason.PLACEHOLDER -> stringResource(Res.string.event_error_placeholder)
    EventEditorError.Reason.LIMIT -> stringResource(Res.string.event_error_limit)
    EventEditorError.Reason.AGENT -> stringResource(Res.string.event_error_agent)
    EventEditorError.Reason.CONNECTION -> stringResource(Res.string.event_error_connection)
    EventEditorError.Reason.REPOSITORIES -> stringResource(Res.string.event_problem_repositories)
    EventEditorError.Reason.HOOKS -> hooksErrorLabel(error.target, error.need)
    EventEditorError.Reason.PROVIDER_UNREACHABLE -> stringResource(Res.string.event_error_provider)
    EventEditorError.Reason.PROJECT -> stringResource(Res.string.event_error_project)
    EventEditorError.Reason.PROJECT_NOT_OFFERED -> stringResource(Res.string.event_error_project_not_offered)
    EventEditorError.Reason.GRANT_CHANGED -> stringResource(Res.string.event_error_grant)
    EventEditorError.Reason.UNCONFIRMED -> stringResource(Res.string.event_error_unconfirmed)
    EventEditorError.Reason.FAILED -> stringResource(Res.string.event_error_generic)
}

@Composable
private fun hooksErrorLabel(target: String?, need: String?): String = when {
    target == null -> stringResource(Res.string.event_error_hooks)
    need == null -> stringResource(Res.string.event_error_hooks_target, target)
    else -> stringResource(Res.string.event_error_hooks_need, target, eventNeedLabel(need))
}

/** Upstream `ConnectionHookNeed`: a fine-grained token's permission, or a classic token's scope by its name. */
@Composable
internal fun eventNeedLabel(need: String): String = when (need) {
    "repository_hooks" -> stringResource(Res.string.event_need_repository_hooks)
    "organization_hooks" -> stringResource(Res.string.event_need_organization_hooks)
    else -> stringResource(Res.string.event_need_scope, need)
}

internal fun eventManualBlockLabel(block: EventManualBlock): StringResource = when (block) {
    EventManualBlock.OFF -> Res.string.event_run_block_off
    EventManualBlock.LIMITED -> Res.string.event_run_block_limits
    EventManualBlock.CONDITIONS -> Res.string.event_run_block_conditions
    EventManualBlock.GROUPED -> Res.string.event_run_block_chats
    EventManualBlock.REPLIES -> Res.string.event_run_block_reply
    EventManualBlock.FOLLOWS -> Res.string.event_run_block_watch
    EventManualBlock.GATHERS -> Res.string.event_run_block_window
    EventManualBlock.FIELDS -> Res.string.event_run_block_fields
    EventManualBlock.TOOLS -> Res.string.event_run_block_tools
}
