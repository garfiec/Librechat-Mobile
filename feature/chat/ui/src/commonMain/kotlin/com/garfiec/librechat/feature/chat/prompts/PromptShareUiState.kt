package com.garfiec.librechat.feature.chat.prompts

import androidx.compose.runtime.Immutable

/** Which prompts the viewer may share. Nothing is offered until the role is known. */
@Immutable
data class PromptShareUiState(
    /** The role can share prompts with someone: people, groups or everyone. */
    val roleCanShare: Boolean = false,
    val viewerId: String? = null,
    val isAdmin: Boolean = false,
    /** The prompt groups the viewer holds SHARE on; null until a read succeeds. */
    val shareableGroupIds: Set<String>? = null,
) {
    /**
     * An admin or a holder of SHARE, when the role can share at all. Being the author counts only while
     * [shareableGroupIds] is unknown: the server asks for SHARE, which an author can give up.
     */
    fun canShare(groupId: String, authorId: String): Boolean = roleCanShare &&
        (isAdmin || shareableGroupIds?.contains(groupId) ?: (viewerId != null && authorId == viewerId))
}
