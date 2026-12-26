package com.garfiec.librechat.core.model.request

import com.garfiec.librechat.core.model.AgentGitIdentity
import com.garfiec.librechat.core.model.AgentRuntimeBinding
import com.garfiec.librechat.core.model.AgentSubagentsConfig
import com.garfiec.librechat.core.model.SupportContact
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class CreateAgentRequest(
    val name: String,
    val description: String? = null,
    val instructions: String? = null,
    /** The linked-prompt instructions (v0.8.9); see [UpdateAgentRequest.instructionsPrompt]. */
    val instructionsPrompt: JsonElement? = null,
    val model: String? = null,
    val provider: String? = null,
    @SerialName("model_parameters") val modelParameters: JsonObject? = null,
    val artifacts: String? = null,
    @SerialName("recursion_limit") val recursionLimit: Int? = null,
    @SerialName("hide_sequential_outputs") val hideSequentialOutputs: Boolean? = null,
    @SerialName("end_after_tools") val endAfterTools: Boolean? = null,
    @SerialName("text_only") val textOnly: Boolean? = null,
    val category: String? = null,
    val tools: List<String>? = null,
    @SerialName("conversation_starters") val conversationStarters: List<String>? = null,
    val isPublic: Boolean? = null,
    val isCollaborative: Boolean? = null,
    @SerialName("projectIds") val projectIds: List<String>? = null,
    @SerialName("support_contact") val supportContact: SupportContact? = null,
    @SerialName("tool_options") val toolOptions: JsonObject? = null,
    @SerialName("agent_ids") val agentIds: List<String>? = null,
    val edges: List<JsonElement>? = null,
    @SerialName("tool_kwargs") val toolKwargs: JsonElement? = null,
    @SerialName("additional_instructions") val additionalInstructions: String? = null,
    @SerialName("code_files") val codeFiles: List<String>? = null,
    @SerialName("knowledge_files") val knowledgeFiles: List<String>? = null,
    @SerialName("context_files") val contextFiles: List<String>? = null,
    // Forward-compat (v0.8.6) Skills/Subagents. Nullable so explicitNulls=false omits them
    // when the editor doesn't set them, leaving any server-side values untouched.
    val skills: List<String>? = null,
    @SerialName("skills_enabled") val skillsEnabled: Boolean? = null,
    val subagents: AgentSubagentsConfig? = null,
    /** The Code section's fields, sent when set (see [UpdateAgentRequest]). */
    @SerialName("git_identity") val gitIdentity: AgentGitIdentity? = null,
    @SerialName("code_workspace_id") val codeWorkspaceId: String? = null,
    @SerialName("stateful_code_sessions") val statefulCodeSessions: Boolean? = null,
    @SerialName("stateful_code_environment") val statefulCodeEnvironment: String? = null,
    @SerialName("code_environment_id") val codeEnvironmentId: String? = null,
    @SerialName("code_environment_ids") val codeEnvironmentIds: List<String>? = null,
    val repositoryInstructions: String? = null,
    @SerialName("skills_scope") val skillsScope: String? = null,
    @SerialName("skill_authoring_enabled") val skillAuthoringEnabled: Boolean? = null,
    @SerialName("sdk_runtime") val sdkRuntime: AgentRuntimeBinding? = null,
    @SerialName("allow_parameter_overrides") val allowParameterOverrides: Boolean? = null,
    @SerialName("allow_caller_instructions") val allowCallerInstructions: Boolean? = null,
    @SerialName("memory_access") val memoryAccess: String? = null,
    @SerialName("memory_scope") val memoryScope: String? = null,
)
