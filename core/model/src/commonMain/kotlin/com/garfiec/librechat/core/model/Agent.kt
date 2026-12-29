package com.garfiec.librechat.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class Agent(
    val id: String,
    @SerialName("_id") val mongoId: String? = null,
    val name: String? = null,
    val description: String? = null,
    val instructions: String? = null,
    val avatar: JsonElement? = null,
    val provider: String? = null,
    val model: String? = null,
    @SerialName("model_parameters") val modelParameters: JsonElement? = null,
    /** False when a chat may not change the agent's parameters for a turn (0.9.0-rc1); absent allows it. */
    @SerialName("allow_parameter_overrides") val allowParameterOverrides: Boolean? = null,
    /** False when a chat or API request may not add its own instructions (0.9.0-rc1); absent allows it. */
    @SerialName("allow_caller_instructions") val allowCallerInstructions: Boolean? = null,
    val artifacts: String? = null,
    @SerialName("access_level") val accessLevel: Int? = null,
    @SerialName("recursion_limit") val recursionLimit: Int? = null,
    @SerialName("hide_sequential_outputs") val hideSequentialOutputs: Boolean? = null,
    @SerialName("end_after_tools") val endAfterTools: Boolean? = null,
    /**
     * The agent's model can't read images: the server gives it a short note in place of each one.
     * Only `/expanded` carries it; off or absent leaves the decision to the server's config.
     */
    @SerialName("text_only") val textOnly: Boolean? = null,
    val category: String? = "general",
    val author: String? = null,
    val authorName: String? = null,
    @SerialName("is_promoted") val isPromoted: Boolean = false,
    val isPublic: Boolean? = null,
    @SerialName("conversation_starters") val conversationStarters: List<String> = emptyList(),
    val tools: List<String>? = null,
    val actions: List<String>? = null,
    @SerialName("agent_ids") val agentIds: List<String>? = null,
    val edges: List<JsonElement>? = null,
    val isCollaborative: Boolean? = null,
    @SerialName("projectIds") val projectIds: List<String> = emptyList(),
    val updatedAt: String? = null,
    val createdAt: String? = null,
    /**
     * Full per-version snapshots of the agent. Each entry is a serialized agent
     * state (name/description/instructions/artifacts/capabilities/tools/...) plus
     * createdAt/updatedAt for that revision. Indexed positionally — index N in
     * this list is the [version_index] used by POST /api/agents/:id/revert.
     */
    val versions: List<JsonElement>? = null,
    @SerialName("support_contact") val supportContact: JsonElement? = null,
    /**
     * The agent owner's contact, projected onto the view-only agent GET alongside
     * [supportContact] (v0.8.8 line).
     *
     * Read-only: it comes from the owner's account, not from the agent editor, and is the
     * fallback shown when an agent declares no support contact of its own.
     *
     * **No longer carries `email`** (validated security advisory): any authenticated user with
     * VIEW access to a shared agent could read the owner's private account address. The server
     * now resolves a display name only, and discards any candidate containing `@`. Nothing here
     * breaks — `toContact()` already returns name-only when the address is absent — but a mailto
     * affordance on the OWNER fallback is dead against a current server. An agent's own declared
     * [supportContact] is unaffected.
     */
    @SerialName("owner_contact") val ownerContact: JsonElement? = null,
    /**
     * Whether the caller may edit this agent, stamped per row by the LIST endpoint from an
     * EDIT-scoped accessible-id set resolved alongside the VIEW set.
     *
     * **Absent means UNKNOWN, and unknown must not grant edit.** An older server sends nothing
     * here, so an edit affordance shown on absence would appear for every agent in the list on
     * every server that predates the field — including agents the caller cannot touch, whose
     * edit attempt then 403s. The per-agent probe that `AgentDetailViewModel.canEdit` performs
     * stays the authority; this only lets the LIST avoid it where the server has already answered.
     */
    val isEditable: Boolean? = null,
    @SerialName("tool_options") val toolOptions: JsonObject? = null,
    /**
     * Runtime-supplied extra instructions appended to the agent system prompt.
     * Set by admin tooling or the agent runtime, not the editor UI.
     *
     * NOTE: as of the upstream LibreChat backend pinned by `UPSTREAM_VERSION`,
     * `agentBaseSchema` (`packages/api/src/agents/validation.ts`) does not
     * include this field and Zod's default `strip` mode discards it on
     * `agentUpdateSchema.parse()` — so sending it has no server effect today.
     * The field is plumbed so future backend versions that admit it (or
     * server forks that already do) will round-trip correctly without a
     * mobile change. Treat the value as informational; do not assume the
     * backend persists what we send.
     */
    @SerialName("additional_instructions") val additionalInstructions: String? = null,
    /**
     * The prompt group whose text the agent runs as its instructions (v0.8.9-rc1):
     * `{ source, groupId, selection }`, or `{ source, restricted: true }` for an editor without
     * VIEW on the group. Raw, parsed by the agent editor; an update that omits the field leaves
     * the link as it is.
     */
    val instructionsPrompt: JsonElement? = null,
    /**
     * Runtime-supplied per-tool kwargs. The upstream Mongoose schema
     * (`packages/data-schemas/src/schema/agent.ts:47-49`) declares this as
     * `[{ type: Mixed }]` (an array of mixed values), so consumers must
     * branch on the [JsonElement] shape (`jsonArray` vs `jsonObject`) rather
     * than assuming a map.
     *
     * NOTE: stripped by the upstream `agentBaseSchema` (same situation as
     * [additionalInstructions]) — round-tripped for forward compatibility,
     * no server-side persistence effect today.
     */
    @SerialName("tool_kwargs") val toolKwargs: JsonElement? = null,
    val mcpServerNames: List<String>? = null,
    /**
     * Per-capability file attachments. Shape: `{ execute_code: { file_ids: [...] },
     * file_search: { file_ids: [...] }, context: { file_ids: [...] }, ocr: { file_ids: [...] } }`.
     * The backend writes these when a file is uploaded with `agent_id` + `tool_resource`;
     * mobile parses `file_ids` to surface per-capability chips in the agent editor.
     */
    @SerialName("tool_resources") val toolResources: JsonObject? = null,
    /**
     * Optional allowlist of skill ObjectIds. Only applies when [skillsEnabled] is true.
     * Forward-compat (v0.8.6): mobile has no Skills editor yet, so this is round-tripped
     * untouched. Kept nullable so `explicitNulls=false` omits it when the editor didn't set it.
     */
    val skills: List<String>? = null,
    /**
     * Master toggle for skill use on this agent. `true` = active (full catalog unless
     * [skills] narrows it); `false`/null = inactive. Forward-compat (v0.8.6).
     */
    @SerialName("skills_enabled") val skillsEnabled: Boolean? = null,
    /** Subagent spawning configuration — isolated-context child agents. Forward-compat (v0.8.6). */
    val subagents: AgentSubagentsConfig? = null,
    /**
     * Commit author identity the agent's Git commands use on an attached machine (v0.8.8-rc2).
     * The editor's Code section writes it only when the user changed it (an explicit `null`
     * UNSETS it), so an identity set on the web survives a save that never touched it.
     */
    @SerialName("git_identity") val gitIdentity: AgentGitIdentity? = null,
    /** The default workspace new chats use on the agent's machine; `""` = the last one used (v0.8.8-rc2). */
    @SerialName("code_workspace_id") val codeWorkspaceId: String? = null,
    /** More roots on [codeEnvironmentId] a new chat attaches beside [codeWorkspaceId]. Read-only here. */
    @SerialName("code_additional_workspace_ids") val codeAdditionalWorkspaceIds: List<String>? = null,
    /**
     * The machine this agent runs code on; absent means the deployment's default. Served by the
     * LIST route and `/expanded`, not by `GET /api/agents/:id`. The editor writes it only when the
     * user changed it: the update route changes it only when the key is present.
     */
    @SerialName("code_environment_id") val codeEnvironmentId: String? = null,
    /**
     * Machines the agent's author allows a chat to pick instead of [codeEnvironmentId] (v0.8.9-rc1).
     * LIST route and `/expanded` only, written like [codeEnvironmentId].
     */
    @SerialName("code_environment_ids") val codeEnvironmentIds: List<String>? = null,
    /**
     * Which skills the agent is exposed to while skills are enabled (v0.8.8-rc2). A missing value
     * preserves the legacy semantics server-side, which is exactly why this is a raw String and
     * not an enum: an unrecognized value would throw at decode and fail the whole agent.
     */
    @SerialName("skills_scope") val skillsScope: String? = null,
    /**
     * Runs code on the stateful Code API (a persistent workspace, or an attached machine) instead
     * of the stateless sandbox. Gated by the `stateful_code_sessions` agent capability; edited in
     * the editor's Code section.
     */
    @SerialName("stateful_code_sessions") val statefulCodeSessions: Boolean? = null,
    /** Who shares the stateful workspace: `user`, `agent-user` or `conversation` ([StatefulCodeScope]). */
    @SerialName("stateful_code_environment") val statefulCodeEnvironment: String? = null,
    /** Whether the workspace's AGENTS.md / CLAUDE.md is loaded: `prefer`, `defer` or `off`. */
    val repositoryInstructions: String? = null,
    /**
     * Memory partition for this agent: `"agent"` isolates memories per (user, agent),
     * `"user"`/null uses the shared personal pool.
     */
    @SerialName("memory_scope") val memoryScope: String? = null,
    /**
     * `read` or `none` (0.9.0-rc1); null when the owner chose nothing. Writing is the `memory` entry in
     * [tools], not a value here. A raw String, so a value this client doesn't know can't fail the decode.
     */
    @SerialName("memory_access") val memoryAccess: String? = null,
    /** What the agent runs on when not a model set up here. Only `/expanded` carries it. */
    @SerialName("sdk_runtime") val sdkRuntime: AgentRuntimeBinding? = null,
    /** A list row's stand-in for [sdkRuntime]: [RUNTIME_A2A] or `other`; absent for a model set up here. */
    val runtime: String? = null,
) {
    val avatarUrl: String?
        get() = try {
            when (avatar) {
                is JsonObject -> avatar.jsonObject["filepath"]?.jsonPrimitive?.content
                else -> avatar?.jsonPrimitive?.content?.takeIf { it.startsWith("http") }
            }
        } catch (_: Exception) { null }

    /** The agent runs on a remote A2A server: its own model, instructions and tools are not used. */
    val isRemote: Boolean
        get() = runtime == RUNTIME_A2A || (sdkRuntime != null && runtime == null)

    companion object {
        const val RUNTIME_A2A = "a2a"
    }
}
