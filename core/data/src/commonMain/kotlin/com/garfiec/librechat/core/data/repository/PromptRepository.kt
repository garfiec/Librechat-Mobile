package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.Prompt
import com.garfiec.librechat.core.model.PromptGroup
import com.garfiec.librechat.core.model.request.AddPromptToGroupRequest
import com.garfiec.librechat.core.model.request.CreatePromptRequest
import com.garfiec.librechat.core.model.request.UpdatePromptGroupRequest
import com.garfiec.librechat.core.model.response.PromptRevisionChoices
import kotlinx.coroutines.flow.StateFlow

interface PromptRepository {

    /**
     * Bumped after any prompt mutation this repository accepted — create, group update, delete,
     * a new version added to a group, or a production-tag change.
     *
     * Prompts are network-direct with no Room cache, so a screen that fetched them once has no
     * observable to re-read from and nothing else reports the staleness: the composer's `/` picker
     * keeps offering a deleted prompt and inserting a superseded body. Every prompt mutation in the
     * app goes through the methods below, so a mutation added there must bump here too; access changes
     * don't, and their caller uses [invalidatePrompts]. Mirrors [AgentRepository.revision]; the consumer side is in `feature/chat/CLAUDE.md`.
     */
    val revision: StateFlow<Long>

    /** Bumps [revision] for a change made elsewhere: the viewer's own access to a prompt. */
    fun invalidatePrompts()

    /**
     * Every usable prompt group in one call, for the reuse surfaces (the `/` picker, agent
     * instructions). Omits groups the content filter blocks; the library reads [getLibraryGroups].
     */
    suspend fun getAllGroups(): Result<List<PromptGroup>>

    /**
     * Every prompt group the user can see, for the library: every page, including groups whose
     * production body the content filter blocks (redacted, marked `contentFilterBlocked`). A failed
     * page fails the whole call.
     */
    suspend fun getLibraryGroups(): Result<List<PromptGroup>>

    /**
     * Success with a null group means the server withheld it behind a content filter — a state,
     * not a failure, so callers must render it as unavailable rather than as an error.
     */
    suspend fun getGroup(groupId: String): Result<PromptGroup?>
    suspend fun create(request: CreatePromptRequest): Result<PromptGroup>
    suspend fun update(groupId: String, request: UpdatePromptGroupRequest): Result<PromptGroup>
    suspend fun delete(groupId: String): Result<Unit>

    /**
     * Adds a version to a group, answering the version created. A new version is not live until
     * [updatePromptProductionTag] promotes it.
     */
    suspend fun addPromptToGroup(groupId: String, request: AddPromptToGroupRequest): Result<Prompt>

    /** Promotes a version to its group's production prompt — the body every surface reads. */
    suspend fun updatePromptProductionTag(promptId: String): Result<Unit>

    suspend fun getPromptsByGroupId(groupId: String): Result<List<Prompt>>

    /**
     * Records that a prompt group was used (v0.8.5+ server-side analytics).
     * Fire-and-forget — failures are swallowed since this is telemetry only.
     */
    suspend fun recordPromptGroupUse(groupId: String): Result<Unit>

    /**
     * [group] ready to use: a native group as it is, an externally managed one (v0.8.9-rc1) with
     * its live text read from `GET /api/prompts/groups/:groupId/resolve`, since it stores none.
     */
    suspend fun withResolvedText(group: PromptGroup): Result<PromptGroup>

    /** The revisions an agent's linked instructions may pin (v0.8.9); not cached, a Langfuse list changes live. */
    suspend fun getRevisionChoices(groupId: String): Result<PromptRevisionChoices>
}
