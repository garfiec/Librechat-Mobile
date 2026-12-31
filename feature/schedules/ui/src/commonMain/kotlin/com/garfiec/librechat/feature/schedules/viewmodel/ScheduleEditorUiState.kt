package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleLimits
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.cadenceToCron
import com.garfiec.librechat.core.ui.grant.GrantChoice

@Immutable
data class AgentChoice(val id: String, val name: String)

/** A refused save the editor words itself rather than showing the server's prose. */
enum class ScheduleEditorNotice {
    /** `409 fixed_schedule_target_immutable`: a fixed-chat schedule keeps its agent and project. */
    FIXED_TARGET,

    /** A `consent_` code: what could be allowed moved under the choice, which is read again. */
    AUTHORIZATION_CHANGED,

    /** `501 SCHEDULES_NOT_SUPPORTED`: a clustered server writes no schedule. */
    CLUSTERED,

    /** `fixed_schedule_target_unavailable` or `fixed_schedule_disabled`: the chat can't take this schedule. */
    TARGET_UNAVAILABLE,

    /** `skipped: sign_in_required`: a schedule that needs every tool server ready, with no background sign-in. */
    SIGN_IN_REQUIRED,
}

/**
 * How the editor was opened: [inConversationId] creates a schedule that posts into that chat, and
 * [agentId] is the agent a new one starts on.
 */
data class ScheduleEditorOpening(val scheduleId: String?, val inConversationId: String? = null, val agentId: String? = null)

/** The chat a new schedule was opened from ("Schedule in this chat"). */
@Immutable
data class InConversationTarget(
    val title: String?,
    /** The chat can take a schedule, on a server that lets this user make one. False holds Save. */
    val available: Boolean,
)

/**
 * What the schedule may use while its owner is away, chosen in the same save that creates or edits
 * it (0.9.0-rc1, web `Authorize`): where consent is on, an edit ends the grant the schedule had.
 */
@Immutable
data class EditorAuthorization(
    val agentId: String,
    /** The offer is the stored schedule's own (same agent), so the choice names the grant it replaces. */
    val forStoredSchedule: Boolean,
    val view: ScheduleMcpConsentView? = null,
    val choice: GrantChoice? = null,
    val isLoading: Boolean = true,
    /** The offer couldn't be read: the schedule saves without a choice and is authorized afterwards. */
    val loadFailed: Boolean = false,
    /** As typed; null shows the longest lifetime the offer allows. */
    val hoursText: String? = null,
) {
    val maxLifetimeHours: Int? get() = view?.offer?.maxLifetimeHours

    val hoursShown: String get() = hoursText ?: maxLifetimeHours?.toString().orEmpty()

    val validHours: Int?
        get() {
            val max = maxLifetimeHours ?: return null
            return hoursShown.trim().toIntOrNull()?.takeIf { it in 1..max }
        }

    /** There is something to allow, and nothing allowed yet: saving now would only refuse its tools. */
    val holdsSave: Boolean
        get() = isLoading || (view?.offer != null && (choice?.allowsSomething != true || validHours == null))

    /** The choice to send, when the offer was read and something is chosen. */
    fun request(): ScheduleAuthorization? {
        val view = view ?: return null
        val offer = view.offer ?: return null
        val choice = choice?.takeIf { it.allowsSomething } ?: return null
        val hours = validHours ?: return null
        return choice.applyTo(
            ScheduleAuthorization(
                offerDigest = offer.digest,
                workspaceDigest = offer.workspaceDigest,
                expectedRevision = view.revision.takeIf { forStoredSchedule },
                lifetimeHours = hours,
                allow = emptyMap(),
            ),
        )
    }

    /** The choice isn't the grant in force, so a save stores something even with no field edited. */
    val unsaved: Boolean
        get() = view?.state != ScheduleMcpConsentState.ACTIVE || choice?.isWhereItStarts(view) == false || hoursText != null
}

@Immutable
data class ScheduleEditorUiState(
    val draft: ScheduleDraft = ScheduleDraft(),
    val limits: ScheduleLimits = ScheduleLimits(),
    val agents: List<AgentChoice> = emptyList(),
    val projects: List<ChatProject> = emptyList(),
    /** The role has PROJECTS USE. */
    val canUseProjects: Boolean = true,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val error: String? = null,
    val savedScheduleId: String? = null,
    /** Set when the server reports a concurrent edit; the form must be reloaded, never retried. */
    val hasConflict: Boolean = false,
    val isEditing: Boolean = false,
    /** The schedule appends to one existing chat: its agent and project are locked. */
    val isFixedTarget: Boolean = false,
    /** Set when the editor creates a schedule in a chat it was opened from. */
    val inConversation: InConversationTarget? = null,
    val notice: ScheduleEditorNotice? = null,
    /** The server takes `mcpStrict` (0.9.0-rc1): the editor offers the switch. */
    val offersMcpStrict: Boolean = false,
    /** Null where the deployment asks for no consent, or the server predates the choice. */
    val authorization: EditorAuthorization? = null,
    /**
     * The row being edited could not be read.
     *
     * Load-bearing rather than cosmetic: without it a failed read leaves the editor in Edit mode
     * over a BLANK draft, and Save takes the create branch — a second recurring schedule firing
     * alongside the one the user meant to change. The 409 path is the worse door, since a conflict
     * proves the row exists.
     */
    val loadFailed: Boolean = false,
    /**
     * The draft as [load] left it — the user's schedule, or for create the blank form with its
     * defaults filled in (local timezone, first agent). Taken in the same write as the draft, so
     * neither those defaults nor the agents, projects and limits landing alongside count as edits.
     */
    val loadedDraft: ScheduleDraft? = null,
    val showDiscardConfirm: Boolean = false,
    val exitRequested: Boolean = false,
) {
    val hasUnsavedChanges: Boolean get() = !isLoading && loadedDraft != null && draft != loadedDraft

    /** The cron line the engine would fire from, for the structured picker's preview. */
    val cadencePreview: String get() = cadenceToCron(draft.cadence)

    val problem: ScheduleDraftProblem?
        get() = draft.firstProblem(limits, hasNoAgents = !isLoading && agents.isEmpty())

    /** A role without Chat Projects gets no project choice; a pinned or required project is the operator's. */
    val showsProjectField: Boolean get() = canUseProjects || isProjectPinned || limits.requireProject

    /** A pinned deployment supplies the destination itself, so no picker is offered. */
    val isProjectPinned: Boolean get() = limits.projectId != null

    /** `requireProject` with nothing to choose: the save can never succeed until one exists. */
    val needsAProjectToExist: Boolean
        get() = limits.requireProject && !isProjectPinned && projects.isEmpty()

    val canSave: Boolean
        get() = !isSaving && !hasConflict && !loadFailed && problem == null && authorization?.holdsSave != true &&
            inConversation?.available != false
}
