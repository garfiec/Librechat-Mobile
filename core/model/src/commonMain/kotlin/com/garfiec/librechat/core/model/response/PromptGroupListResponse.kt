package com.garfiec.librechat.core.model.response

import com.garfiec.librechat.core.model.PromptGroup
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One page of `GET /api/prompts/groups`. [after] is the cursor for the next page when [hasMore] is
 * true. [hasMore] is null on a server without cursor paging (before v0.8.0), which ignores the
 * cursor and answers the same first page every time.
 */
@Serializable
data class PromptGroupListResponse(
    val promptGroups: List<PromptGroup> = emptyList(),
    @SerialName("has_more") val hasMore: Boolean? = null,
    val after: String? = null,
)
