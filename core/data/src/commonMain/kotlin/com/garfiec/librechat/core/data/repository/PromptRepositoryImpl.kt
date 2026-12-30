package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.Prompt
import com.garfiec.librechat.core.model.PromptGroup
import com.garfiec.librechat.core.model.request.AddPromptToGroupRequest
import com.garfiec.librechat.core.model.request.CreatePromptRequest
import com.garfiec.librechat.core.model.request.UpdatePromptGroupRequest
import com.garfiec.librechat.core.model.response.PromptRevisionChoices
import com.garfiec.librechat.core.network.api.PromptsApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PromptRepositoryImpl(
    private val promptsApi: PromptsApi,
) : PromptRepository {

    private val _revision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = _revision.asStateFlow()

    override fun invalidatePrompts() = bumpRevision()

    /** Inside `safeApiCall` and after the call, so a rejected mutation never announces a change. */
    private fun bumpRevision() {
        _revision.value += 1
    }

    override suspend fun getAllGroups(): Result<List<PromptGroup>> {
        return safeApiCall {
            promptsApi.getAllPromptGroups()
        }
    }

    override suspend fun getLibraryGroups(): Result<List<PromptGroup>> = safeApiCall {
        val first = promptsApi.getPromptGroupsPage(cursor = null)
        // No has_more: a server without cursor paging, which would answer this page forever.
        if (first.hasMore == null) return@safeApiCall promptsApi.getAllPromptGroups()
        val groups = first.promptGroups.toMutableList()
        var page = first
        var cursor: String? = null
        // Follow has_more/after only: a page can be empty or short with more to come.
        while (page.hasMore == true && page.after != null && page.after != cursor) {
            cursor = page.after
            page = promptsApi.getPromptGroupsPage(cursor)
            groups += page.promptGroups
        }
        groups
    }

    override suspend fun getGroup(groupId: String): Result<PromptGroup?> {
        return safeApiCall {
            promptsApi.getPromptGroup(groupId)
        }
    }

    override suspend fun create(request: CreatePromptRequest): Result<PromptGroup> {
        return safeApiCall {
            promptsApi.createPrompt(request).also { bumpRevision() }
        }
    }

    override suspend fun update(groupId: String, request: UpdatePromptGroupRequest): Result<PromptGroup> {
        return safeApiCall {
            promptsApi.updatePromptGroup(groupId, request).also { bumpRevision() }
        }
    }

    override suspend fun delete(groupId: String): Result<Unit> {
        return safeApiCall {
            promptsApi.deletePromptGroup(groupId)
            bumpRevision()
        }
    }

    override suspend fun addPromptToGroup(groupId: String, request: AddPromptToGroupRequest): Result<Prompt> {
        return safeApiCall {
            promptsApi.addPromptToGroup(groupId, request).also { bumpRevision() }
        }
    }

    override suspend fun updatePromptProductionTag(promptId: String): Result<Unit> {
        return safeApiCall {
            promptsApi.updatePromptProductionTag(promptId)
            bumpRevision()
        }
    }

    override suspend fun getPromptsByGroupId(groupId: String): Result<List<Prompt>> {
        return safeApiCall {
            promptsApi.getPromptsByGroupId(groupId)
        }
    }

    override suspend fun getRevisionChoices(groupId: String): Result<PromptRevisionChoices> =
        safeApiCall { promptsApi.getPromptGroupRevisions(groupId) }

    override suspend fun withResolvedText(group: PromptGroup): Result<PromptGroup> {
        val id = group.id
        if (!group.isExternal || id == null) return Result.Success(group)
        return safeApiCall { group.withResolvedText(promptsApi.resolvePromptGroup(id).prompt) }
    }

    override suspend fun recordPromptGroupUse(groupId: String): Result<Unit> {
        return safeApiCall {
            promptsApi.recordPromptGroupUse(groupId)
            Unit
        }
    }
}
