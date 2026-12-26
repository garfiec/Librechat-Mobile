package com.garfiec.librechat.feature.agents.viewmodel

import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.feature.agents.util.approvalModeOf
import com.garfiec.librechat.feature.agents.util.mcpToolKey
import com.garfiec.librechat.feature.agents.util.toolApprovalConstraint
import com.garfiec.librechat.feature.agents.util.withDeferDefault

/**
 * The selected MCP rows, with each tool's approval mode resolved here rather than in composition:
 * the tool id, the admin constraint (a glob scan of the policy) and the saved mode are all derived
 * from the agent and the config, which change far less often than the form recomposes.
 */
internal fun AgentEditorUiState.selectedMcpToolRows(): List<McpToolRowDisplay> {
    val byKey = mcpTools.associateBy { mcpToolKey(it.name, it.serverName) }
    val modesOn = isToolApprovalModesAvailable
    val savedOptions = loadedAgent?.toolOptions
    return selectedMcpTools.map { key ->
        val tool = byKey[key]
        val server = tool?.serverName
        val approval = if (modesOn && server != null) {
            McpToolApprovalDisplay(
                toolId = key,
                mode = toolOptions.approvalModeOf(key),
                constraint = toolApprovalConstraint(toolApprovalPolicy, key),
                canReset = isEditMode && agentId != null && savedOptions.approvalModeOf(key)?.remembers == true,
                isResetting = resettingApprovalToolId == key,
            )
        } else {
            null
        }
        McpToolRowDisplay(
            selectionKey = key,
            name = tool?.name ?: key.substringBefore(MCP_DELIMITER),
            subtitle = server?.let { mcpServerTitles[it] ?: it } ?: tool?.description,
            approval = approval,
        )
    }
}

/**
 * [key] added to or taken off the agent. An added tool starts deferred when the server says so
 * (`defaultDeferLoading`, without effect unless `deferred_tools` is on), as upstream's
 * `useDeferDefault`; one its whole server already brought is not new, so it keeps its options.
 */
internal fun AgentEditorUiState.withMcpToolToggled(key: String): AgentEditorUiState {
    if (key in selectedMcpTools) return copy(selectedMcpTools = selectedMcpTools - key)
    val agents = endpointConfigs["agents"]
    val defers = agents?.defaultDeferLoading == true && ToolConstants.DEFERRED_TOOLS in agents.capabilities.orEmpty()
    val server = mcpTools.firstOrNull { mcpToolKey(it.name, it.serverName) == key }?.serverName
    return copy(
        selectedMcpTools = selectedMcpTools + key,
        toolOptions = if (defers && server != null && server !in selectedMcpTools) toolOptions.withDeferDefault(key) else toolOptions,
    )
}

private const val MCP_DELIMITER = "_mcp_"
