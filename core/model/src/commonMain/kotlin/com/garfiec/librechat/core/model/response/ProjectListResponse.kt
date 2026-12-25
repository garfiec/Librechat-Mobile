package com.garfiec.librechat.core.model.response

import com.garfiec.librechat.core.model.ChatProject
import kotlinx.serialization.Serializable

@Serializable
data class ProjectListResponse(
    val projects: List<ChatProject> = emptyList(),
    val nextCursor: String? = null,
    /** The projects others share with the caller, all at once on the first page, each with its [ChatProject.owner]. */
    val shared: List<ChatProject> = emptyList(),
    /** The server cut [shared] at `projects.maxSharedProjects`; a search finds the rest. */
    val moreShared: Boolean = false,
)
