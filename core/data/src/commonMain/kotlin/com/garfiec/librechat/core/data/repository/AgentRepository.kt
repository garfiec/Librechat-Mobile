package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.A2aAgentSummary
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.AgentAction
import com.garfiec.librechat.core.model.AgentCategory
import com.garfiec.librechat.core.model.AgentTool
import com.garfiec.librechat.core.model.PaginatedAgents
import com.garfiec.librechat.core.model.handoff.HandoffTarget
import com.garfiec.librechat.core.model.request.CreateActionRequest
import com.garfiec.librechat.core.model.request.CreateAgentRequest
import com.garfiec.librechat.core.model.request.RevertAgentRequest
import com.garfiec.librechat.core.model.request.UpdateAgentRequest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement

@Suppress("TooManyFunctions") // debt: 20 functions
interface AgentRepository {

    /**
     * Bumped every time the agent cache is invalidated — i.e. after any agent mutation made through
     * this repository.
     *
     * Consumers that memoize per-agent data must re-read on a change. Without it an agent edited in
     * the agent editor keeps serving its pre-edit values to a chat screen that is still alive, and
     * nothing anywhere reports the staleness.
     */
    val revision: StateFlow<Long>

    // Agent CRUD
    suspend fun getAgents(category: String? = null): Result<List<Agent>>

    /**
     * One page of the agent list. [cursor] is the previous page's [PaginatedAgents.nextCursor]
     * (null for the first page); [promoted] narrows to Top picks; [sort] and [mine] are v0.8.9-rc1.
     * See `AgentsApi.getAgentsPaginated`, and [isCursorOrderingMismatch] for the 409 a stale
     * cursor gets under a changed order.
     */
    suspend fun getAgentsPaginated(
        limit: Int,
        cursor: String? = null,
        search: String? = null,
        category: String? = null,
        promoted: Boolean = false,
        requiredPermission: Int? = null,
        sort: String? = null,
        mine: Boolean = false,
    ): Result<PaginatedAgents>
    suspend fun getAgent(id: String): Result<Agent>

    /**
     * The LIST route's own EDIT answer (`isEditable`) for one agent, or null when this account has
     * no list answer for it.
     *
     * The field is stamped by `getListAgents` alone; neither `GET /api/agents/:id` nor `/expanded`
     * reports it, so a screen holding a single agent cannot read it off that agent. Remembered as
     * list rows arrive and dropped whenever an agent mutation invalidates the cache.
     *
     * **Null means unknown, not permitted** ([Agent.isEditable]): use it only to NARROW a verdict
     * reached some other way.
     */
    suspend fun listedEditVerdict(id: String): Boolean?

    /**
     * The agent from `GET /api/agents/:id` (VIEW permission), never from the list cache.
     *
     * Unlike [getAgent], whose warm cache serves the list projection, this carries the agent's own
     * `model`, `provider`, `isPublic`, `updatedAt` and contacts. The route sends no `category` or
     * `is_promoted`, so those are the ones the last LIST row for [id] carried: null category and
     * not promoted when this account has listed no such agent, never the decoded defaults. It has
     * no `tools` either.
     */
    suspend fun getAgentForViewing(id: String): Result<Agent>

    /**
     * The full agent from `GET /api/agents/:id/expanded`, which requires EDIT permission: everything
     * [getAgentForViewing] carries plus instructions, tools, category and the full
     * model_parameters. Fails for a user who can only view the agent. Never served from cache.
     */
    suspend fun getAgentForEditing(id: String): Result<Agent>
    suspend fun createAgent(request: CreateAgentRequest): Result<Agent>
    suspend fun updateAgent(id: String, request: UpdateAgentRequest): Result<Agent>
    suspend fun deleteAgent(id: String): Result<Unit>

    /**
     * Drops the cached agent list and bumps [revision], for a change made outside this repository:
     * an agent the server reports gone (deleted or unshared elsewhere), or its public access.
     */
    suspend fun invalidateAgents()
    suspend fun duplicateAgent(id: String): Result<Agent>
    suspend fun revertAgent(id: String, request: RevertAgentRequest): Result<Agent>

    /**
     * Agent edit history, fetched on demand (v0.8.8 line, #13977).
     *
     * Snapshots stay raw JSON: each is the agent as its schema was at that save point, so
     * narrowing to today's [Agent] shape would quietly drop whatever the editor wants to show
     * from an older revision.
     */
    suspend fun getAgentVersions(id: String): Result<List<JsonElement>>
    suspend fun getAgentCategories(): Result<List<AgentCategory>>

    /** The model specs offered as handoff targets (0.9.0-rc1, `GET /api/agents/handoff-targets`). */
    suspend fun getHandoffTargets(): Result<List<HandoffTarget>>

    /** What a remote A2A agent the user may pick says about itself (0.9.0-rc1, `GET /api/agents/a2a/:id`). */
    suspend fun getA2aAgent(id: String): Result<A2aAgentSummary>

    // Avatar
    suspend fun uploadAgentAvatar(id: String, imageBytes: ByteArray, mimeType: String): Result<Agent>

    /**
     * Reset the agent's avatar to the default. Upstream signals this by PATCHing
     * the agent with explicit `"avatar": null`.
     */
    suspend fun resetAgentAvatar(id: String): Result<Agent>

    // Actions
    suspend fun getAgentActions(): Result<List<AgentAction>>
    suspend fun addOrUpdateAction(agentId: String, request: CreateActionRequest): Result<Pair<Agent, AgentAction>>
    suspend fun deleteAction(agentId: String, actionId: String): Result<Unit>

    /** Has the server set the binding cookies an action's OAuth callback checks (see `AgentsApi.bindActionOAuth`). */
    suspend fun bindActionOAuth(actionId: String): Result<List<String>>

    // Tools
    suspend fun getAvailableTools(): Result<List<AgentTool>>

    /**
     * Forgets the caller's remembered tool approvals for [agentId], or only for [toolName] (the
     * full MCP id) when given (v0.8.9-rc1). Touches no agent data, so no cache is invalidated.
     */
    suspend fun resetToolApprovals(agentId: String, toolName: String? = null): Result<Unit>
}
