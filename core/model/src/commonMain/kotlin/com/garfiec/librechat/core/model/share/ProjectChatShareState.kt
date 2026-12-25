package com.garfiec.librechat.core.model.share

/** The share sheet's "Share with project" part: a chat shared read-only with the project it is in. */
sealed interface ProjectChatShareState {
    /** Nothing to show: an older server, no project, a temporary chat, or no right to share. */
    data object Hidden : ProjectChatShareState

    data object Loading : ProjectChatShareState

    data object Failed : ProjectChatShareState

    data class Ready(
        /** The project's name; null reads "the project". */
        val projectName: String?,
        /** Shared already: when ([sharedAt]) and how many [newer] messages it lacks. */
        val shared: Boolean,
        val sharedAt: String?,
        val newer: Int,
        /** Shared with a project its author can no longer open. */
        val detached: Boolean,
        /** Not shared yet: nobody else can open the project. */
        val ownerOnly: Boolean,
        val messages: Int,
        val tools: List<String>,
        /** The files switch's count; 0 hides it. */
        val files: Int,
        val includeFiles: Boolean,
        /** Share or Update may be pressed: the role may share chats and the chat isn't detached. */
        val canSubmit: Boolean,
        val busy: Boolean = false,
        val error: ProjectChatShareError? = null,
        val notice: ProjectChatShareNotice? = null,
    ) : ProjectChatShareState
}

enum class ProjectChatShareError { FAILED, TEMPORARY, NOT_SAVED, NO_MESSAGES, STOP_FAILED }

enum class ProjectChatShareNotice { SHARED, UPDATED, STOPPED }
