package com.garfiec.librechat.core.network.api

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.model.A2aAgentSummary
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.AgentAction
import com.garfiec.librechat.core.model.AgentCategory
import com.garfiec.librechat.core.model.AgentTool
import com.garfiec.librechat.core.model.code.CodeRunRequest
import com.garfiec.librechat.core.model.code.CodeRunResponse
import com.garfiec.librechat.core.model.code.ToolCallRecord
import com.garfiec.librechat.core.model.handoff.HandoffTarget
import com.garfiec.librechat.core.model.request.CreateActionRequest
import com.garfiec.librechat.core.model.request.CreateAgentRequest
import com.garfiec.librechat.core.model.request.ResetToolApprovalsRequest
import com.garfiec.librechat.core.model.request.RevertAgentRequest
import com.garfiec.librechat.core.model.request.UpdateAgentRequest
import com.garfiec.librechat.core.model.response.AgentListResponse
import com.garfiec.librechat.core.model.response.DuplicateAgentResponse
import com.garfiec.librechat.core.network.client.CookieHelper
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.appendPathSegments
import io.ktor.http.path
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

class AgentsApi constructor(
    private val client: HttpClient,
) {

    // --- Agent CRUD ---

    /** Every page of `GET /api/agents`, merged: the route answers 100 per page when no `limit` is sent. */
    suspend fun getAgents(category: String? = null): AgentListResponse {
        val agents = mutableListOf<Agent>()
        var cursor: String? = null
        do {
            val page = getAgentsPaginated(limit = WALK_PAGE_SIZE, cursor = cursor, category = category)
            agents += page.data
            cursor = page.after
        } while (cursor != null)
        return AgentListResponse(objectType = "list", data = agents)
    }

    /**
     * One page of `GET /api/agents` (upstream `getListAgentsHandler`).
     *
     * The route reads `limit` and `cursor` (the previous page's `after`); it has no page numbers.
     * [promoted] narrows to Top picks and is sent as `promoted=1`, the only "on" value the route
     * matches. [requiredPermission] is the permission bit the caller needs on each agent; omitted,
     * the server uses VIEW.
     *
     * [sort] (`newest` | `oldest` | `popular` | `author`) and [mine] (`mine=1`, agents the caller
     * authored) are v0.8.9-rc1; an older server ignores both. A cursor read under one sort and sent
     * with another answers 409 `{ error: "cursor_ordering_mismatch" }`.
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
    ): AgentListResponse =
        client.get {
            url { path("api/agents") }
            parameter("limit", limit)
            if (cursor != null) parameter("cursor", cursor)
            if (search != null) parameter("search", search)
            if (category != null) parameter("category", category)
            if (promoted) parameter("promoted", "1")
            if (requiredPermission != null) parameter("requiredPermission", requiredPermission)
            if (sort != null) parameter("sort", sort)
            if (mine) parameter("mine", "1")
        }.body()

    suspend fun getAgent(agentId: String): Agent {
        Logger.d("AgentsApi") { "getAgent($agentId) - using VIEW endpoint" }
        return client.get {
            url { path("api/agents/$agentId") }
        }.body()
    }

    /**
     * Fetches the full agent document from `GET /api/agents/:id/expanded`, which requires EDIT
     * permission on the agent and returns every field, including instructions, tools, category,
     * and the full model_parameters.
     *
     * [getAgent] uses `GET /api/agents/:id`, which requires only VIEW and returns id, name,
     * description, conversation_starters, avatar, provider, model, a safe subset of
     * model_parameters, isPublic, version, createdAt, updatedAt, support_contact and
     * owner_contact (author only to the agent's author). It has no instructions, category or
     * is_promoted. From 0.9.0-rc1 its `tools` holds only `file_search`/`execute_code`, and its
     * model_parameters the scalar chat settings (`useResponsesApi`, `web_search`, `thinking`, the
     * reasoning keys, `maxContextTokens`); before that, `useResponsesApi` alone and no `tools`.
     */
    suspend fun getAgentForEditing(agentId: String): Agent {
        Logger.d("AgentsApi") { "getAgentForEditing($agentId) - using EXPANDED endpoint" }
        return client.get {
            url { path("api/agents/$agentId/expanded") }
        }.body()
    }

    suspend fun createAgent(request: CreateAgentRequest): Agent =
        client.post {
            url { path("api/agents") }
            setBody(request)
        }.body()

    suspend fun updateAgent(agentId: String, request: UpdateAgentRequest): Agent =
        client.patch {
            url { path("api/agents/$agentId") }
            setBody(request)
        }.body()

    suspend fun deleteAgent(agentId: String) {
        client.delete {
            url { path("api/agents/$agentId") }
        }
    }

    suspend fun duplicateAgent(agentId: String): DuplicateAgentResponse =
        client.post {
            url { path("api/agents/$agentId/duplicate") }
        }.body()

    suspend fun revertAgent(agentId: String, request: RevertAgentRequest): Agent =
        client.post {
            url { path("api/agents/$agentId/revert") }
            setBody(request)
        }.body()

    /**
     * Agent edit history, one full snapshot per revision (v0.8.8 line, #13977).
     *
     * Split out of the agent document itself: `/expanded` used to inline the whole `versions[]`
     * array and now returns only a `version` count, so on those servers the history has to be
     * asked for. Returned verbatim as JSON because a snapshot is whatever the agent schema was
     * at that save point — the editor drills into fields the current [Agent] shape may not have.
     *
     * Requires EDIT permission, same as `/expanded`.
     */
    suspend fun getAgentVersions(agentId: String): List<JsonElement> =
        client.get {
            url { path("api/agents/$agentId/versions") }
        }.body()

    suspend fun getAgentCategories(): List<AgentCategory> =
        client.get {
            url { path("api/agents/categories") }
        }.body()

    /**
     * The model specs offered as handoff targets (0.9.0-rc1): `model_spec__<hash>` ids with the
     * spec's label, endpoint, model and icon. Private preset fields never come with them.
     */
    suspend fun getHandoffTargets(): List<HandoffTarget> =
        client.get {
            url { path("api/agents/handoff-targets") }
        }.body()

    /**
     * What the remote A2A agent [id] says about itself (0.9.0-rc1), read by the server when asked.
     * 404 when it isn't one this role may pick, 503 when the server can't reach it.
     */
    suspend fun getA2aAgent(id: String): A2aAgentSummary =
        client.get {
            url {
                path("api/agents/a2a")
                appendPathSegments(id, encodeSlash = true)
            }
        }.body()

    // --- Agent Actions ---

    suspend fun getAgentActions(): List<AgentAction> =
        client.get {
            url { path("api/agents/actions") }
        }.body()

    suspend fun addOrUpdateAction(agentId: String, request: CreateActionRequest): JsonArray =
        client.post {
            url { path("api/agents/actions/$agentId") }
            setBody(request)
        }.body()

    suspend fun deleteAction(agentId: String, actionId: String) {
        client.delete {
            url { path("api/agents/actions/$agentId/$actionId") }
        }
    }

    /**
     * POST /api/actions/:action_id/oauth/bind — sets `oauth_csrf` (Path `/api/actions`) and
     * `oauth_session`, which the action's OAuth callback requires. Returned as `Set-Cookie` values
     * for the in-app sign-in WebView to seed; empty when the server set none.
     */
    suspend fun bindActionOAuth(actionId: String): List<String> {
        val response = client.post {
            url { appendPathSegments("api", "actions", actionId, "oauth", "bind") }
        }
        return CookieHelper.setCookieValues(response.headers, MCP_OAUTH_BINDING_COOKIES)
    }

    // --- Agent Avatar ---

    /**
     * Reset the agent's avatar to the default. Upstream's wire format is a
     * PATCH with explicit `"avatar": null` — we build the body as a raw
     * [JsonObject] so the network module's `explicitNulls = false` config
     * doesn't drop the null.
     */
    suspend fun resetAgentAvatar(agentId: String): Agent =
        client.patch {
            url { path("api/agents/$agentId") }
            setBody(JsonObject(mapOf("avatar" to JsonNull)))
        }.body()

    suspend fun uploadAgentAvatar(
        agentId: String,
        imageBytes: ByteArray,
        mimeType: String,
    ): Agent =
        client.submitFormWithBinaryData(
            formData = formData {
                append("file", imageBytes, Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"avatar.${mimeType.substringAfter("/")}\"")
                    append(HttpHeaders.ContentType, mimeType)
                })
            },
        ) {
            url { path("api/files/images/agents/$agentId/avatar") }
        }.body()

    // --- Agent Tools ---

    suspend fun getAvailableTools(): List<AgentTool> =
        client.get {
            url { path("api/agents/tools") }
        }.body()

    /**
     * Forgets the caller's remembered tool approvals for an agent (v0.8.9-rc1), answering
     * `{ reset: true }`. VIEW access is enough. 403 `APPROVAL_RESET_FORBIDDEN` when the agent is
     * gone or unviewable, or for a per-tool reset whose SAVED mode is not chat/always; 503
     * `APPROVAL_RESET_FAILED`; rate-limited by the tool-call limiter.
     */
    suspend fun resetToolApprovals(request: ResetToolApprovalsRequest) {
        client.post {
            url { path("api/agents/tools/approvals/reset") }
            setBody(request)
        }
    }

    /**
     * Runs a fenced code block of a saved reply (web `RunCode.tsx`). `404` the message is not the
     * caller's or has expired, `403` no RUN_CODE.USE, `429` the tool-call limiter, `500` the sandbox
     * failed. A POST, so the shared retry never replays it.
     */
    suspend fun runCode(request: CodeRunRequest): CodeRunResponse =
        client.post {
            url { path("api/agents/tools/execute_code/call") }
            setBody(request)
        }.body()

    /** Every stored code run of [conversationId] (`GET /api/agents/tools/calls`), oldest first. */
    suspend fun getToolCalls(conversationId: String): List<ToolCallRecord> =
        client.get {
            url { path("api/agents/tools/calls") }
            parameter("conversationId", conversationId)
        }.body()

    private companion object {
        /** The page size web's `fetchAllAgentPages` asks for; the data layer caps `limit` at 1000. */
        const val WALK_PAGE_SIZE = 1000
    }
}
