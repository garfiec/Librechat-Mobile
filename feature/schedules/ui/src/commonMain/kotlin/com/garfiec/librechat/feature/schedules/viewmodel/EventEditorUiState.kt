package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.code.CodeWorkspaceSelection
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventFields
import com.garfiec.librechat.core.model.events.EventShape
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.schedule.RunGrantRenewal
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState
import com.garfiec.librechat.feature.chat.viewmodel.CodeMachineChoice
import com.garfiec.librechat.feature.chat.viewmodel.CodeMachineSection

/**
 * How the editor was opened: on [automationId], or for a new automation on one of [provider]'s
 * connections, with [agentId] already picked when it was opened from that agent.
 */
data class EventEditorOpening(val automationId: String? = null, val provider: String = "", val agentId: String? = null)

@Immutable
data class EventEditorUiState(
    val isEditing: Boolean = false,
    /** One of [com.garfiec.librechat.core.model.events.EventProviders]. */
    val provider: String = "",
    val draft: EventDraft = EventDraft(),
    /** The draft as it was loaded: the automation, or a new one with its defaults. */
    val loadedDraft: EventDraft = EventDraft(),
    /** The automation as last read; a save is fenced by its revision. Null for a new one. */
    val stored: EventSubscription? = null,
    /** The connections to choose from; only the automation's own when editing. */
    val connections: List<EventConnection> = emptyList(),
    val agents: List<AgentChoice> = emptyList(),
    /** The rules for who may start a run that the deployment can check; null when it doesn't say. */
    val decidedActors: List<String>? = null,
    /** The server fills in the fields that instructions insert, so they can be offered. */
    val insertsFields: Boolean = false,
    /** Most conditions the server takes. */
    val conditionLimit: Int = EventFields.RULES_DEFAULT,
    /** The projects new chats can go to; null while unread. */
    val projects: List<ProjectChoice>? = null,
    /** The role may use projects. */
    val canUseProjects: Boolean = false,
    val workspaces: EventWorkspaces = EventWorkspaces(),
    /** An edited automation's tool access; null when it couldn't be read. */
    val grant: ScheduleMcpConsentView? = null,
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    /** The automation being edited was deleted. */
    val isGone: Boolean = false,
    val isSaving: Boolean = false,
    /** Moves with each save the draft's problems stopped, which brings the first into view. 0 shows none. */
    val refusedSaves: Int = 0,
    val error: EventEditorError? = null,
    /** Set while both sides changed the same part differently and the user has yet to choose. */
    val merge: EventMerge? = null,
    val notice: EventEditorNotice? = null,
    /** Tool access, asked for once the automation is saved. */
    val consent: RunGrantSheetState? = null,
    /** Saved: nothing here can be edited any more. */
    val savedId: String? = null,
    /** Saved, and nothing is left to ask: the screen closes. */
    val isDone: Boolean = false,
    val showDiscardConfirm: Boolean = false,
    val exitRequested: Boolean = false,
) {
    val connection: EventConnection? get() = connections.firstOrNull { it.id == draft.connectionId }

    val shape: EventShape get() = connection?.shape ?: EventShape()

    /** The rules to choose from: what can be checked, and the stored one even where it can't. */
    val actorChoices: List<String>
        get() = (acceptedActors(shape, decidedActors) + listOfNotNull(stored?.actors)).distinct()

    val hasUnsavedChanges: Boolean get() = !isLoading && savedId == null && draft.settled != loadedDraft.settled

    val problems: List<EventDraftProblem> get() = draft.problems(connection, loadedDraft, insertsFields)

    /** A server that no longer takes a project still lets a stored one be taken off. */
    val offersProject: Boolean get() = canPickProject || loadedDraft.projectId != null

    val canPickProject: Boolean get() = shape.projectSelection && canUseProjects

    /** Nothing to pick from, or the automation's own connection is out of reach. */
    val connectionMissing: Boolean get() = !isLoading && connections.isEmpty()

    val canEdit: Boolean
        get() = !isLoading && !loadFailed && !isGone && !isSaving && savedId == null && !connectionMissing

    val canSave: Boolean get() = canEdit && (!isEditing || hasUnsavedChanges)

    /** What saving does to the tools an edited automation may use; null when it has none to lose. */
    val access: EventAccessOnSave?
        get() {
            if (!isEditing) return null
            val view = grant ?: return EventAccessOnSave.Unknown
            val renewal = view.renewal
            val active = view.state == ScheduleMcpConsentState.ACTIVE
            return when {
                // The server also renews access that has ended, which would bring it back unasked.
                // It takes no renewal together with other workspaces either.
                active && renewal != null && !draft.letsMoreInThan(loadedDraft) && draft.workspaces == loadedDraft.workspaces ->
                    EventAccessOnSave.Kept(renewal, view.tools.servers)
                active || renewal != null -> EventAccessOnSave.AsksAgain
                else -> null
            }
        }
}

@Immutable
data class ProjectChoice(val id: String, val name: String)

/** The code workspaces new chats start with. */
@Immutable
data class EventWorkspaces(
    /** Its agent runs code on machines with workspaces to pick, or some are already picked. */
    val isOffered: Boolean = false,
    /** Workspace names by [key], for the machines read so far. */
    val names: Map<String, String> = emptyMap(),
    /** The open picker. */
    val sheet: EventWorkspacesSheet? = null,
) {
    /** Every workspace [selections] holds, by name where it is known. */
    fun labels(selections: List<CodeWorkspaceSelection>): List<String> = selections.flatMap { selection ->
        (listOf(selection.workspaceId) + selection.additionalWorkspaceIds.orEmpty())
            .map { names[key(selection.environmentId, it)] ?: it }
    }

    companion object {
        fun key(environmentId: String, workspaceId: String) = "$environmentId/$workspaceId"
    }
}

@Immutable
data class EventWorkspacesSheet(
    /** The machines to choose between; empty where the agent has no choice. */
    val machines: List<CodeMachineChoice> = emptyList(),
    val sections: List<EventWorkspaceSection> = emptyList(),
    /** Every machine has its workspace. */
    val canApply: Boolean = false,
)

@Immutable
data class EventWorkspaceSection(val machine: CodeMachineSection, val additional: List<EventAdditionalWorkspace> = emptyList())

/** Another workspace on a machine that the agent may also work in. */
@Immutable
data class EventAdditionalWorkspace(val id: String, val name: String, val isOn: Boolean, val canChange: Boolean = true)

sealed interface EventAccessOnSave {
    /** The save renews them. [servers] tells an MCP tool's name from its server's. */
    data class Kept(val renewal: RunGrantRenewal, val servers: List<String>) : EventAccessOnSave

    /** The save ends them, and the editor asks for them again. */
    data object AsksAgain : EventAccessOnSave

    /** They couldn't be read, so the save can't renew them. */
    data object Unknown : EventAccessOnSave
}

/** Why a save was refused. [target] and [need] say where a token may not manage webhooks, and what it lacks. */
@Immutable
data class EventEditorError(val reason: Reason, val target: String? = null, val need: String? = null) {
    enum class Reason {
        INVALID,
        PLACEHOLDER,
        LIMIT,
        AGENT,
        CONNECTION,
        REPOSITORIES,
        HOOKS,
        PROVIDER_UNREACHABLE,
        PROJECT,

        /** The server doesn't take a project for event automations. */
        PROJECT_NOT_OFFERED,
        GRANT_CHANGED,

        /** No answer to a create, which may have gone through. */
        UNCONFIRMED,
        FAILED,
    }
}

enum class EventEditorNotice {
    /** My edits are back on the newer version, waiting for another Save. */
    MERGED,
}
