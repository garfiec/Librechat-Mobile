package com.garfiec.librechat.core.model.code

import com.garfiec.librechat.core.model.Agent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The agent-level halves of web's machine routing, ported from upstream
 * `packages/chat/src/core/code/routing.ts` (`getCodeEnvironmentChoiceIds`,
 * `findExecutionEnvironment`, `findCodeWorkspaceDiscoveryEnvironment`, `collectReachableAgents`,
 * `resolveReachableCodeWorkspaceInheritance`). Registered in `scripts/mirrors.json`.
 *
 * Every agent read here must come from the LIST route (`GET /api/agents`): it is the only one that
 * projects `tools`, `stateful_code_sessions`, `code_environment_id(s)`, `code_workspace_id`,
 * `agent_ids`, `edges` and the `subagents` ids.
 */
object CodeWorkspaceAgents {
    const val EXECUTE_CODE = "execute_code"

    /** Runs code on a stateful machine. */
    fun routesCode(agent: Agent): Boolean =
        agent.statefulCodeSessions == true && agent.tools?.contains(EXECUTE_CODE) == true

    private fun defaultEnvironment(agent: Agent, environments: List<PublicCodeEnvironment>?): PublicCodeEnvironment? =
        if (!agent.codeEnvironmentId.isNullOrEmpty()) {
            environments?.firstOrNull { it.id == agent.codeEnvironmentId }
        } else {
            environments?.firstOrNull { it.default == true }
        }

    /** The agent's effective default machine id: its own, or the deployment default. */
    fun defaultEnvironmentId(agent: Agent, environments: List<PublicCodeEnvironment>?): String? =
        agent.codeEnvironmentId?.takeIf { it.isNotEmpty() } ?: environments?.firstOrNull { it.default == true }?.id

    /**
     * The machines a chat may pick for this agent, or null when per-chat choice does not apply to
     * it. Strict `allowEnvironmentSelection == true`, as the hook reads it.
     */
    fun choiceIds(
        agent: Agent,
        environments: List<PublicCodeEnvironment>?,
        allowEnvironmentSelection: Boolean?,
    ): List<String>? {
        val default = defaultEnvironment(agent, environments)
        if (allowEnvironmentSelection != true ||
            agent.codeEnvironmentIds.isNullOrEmpty() ||
            !(default?.isAttached == true || (default == null && !agent.codeEnvironmentId.isNullOrEmpty()))
        ) {
            return null
        }
        return (listOf(agent.codeEnvironmentId?.takeIf { it.isNotEmpty() } ?: default?.id) + agent.codeEnvironmentIds)
            .filterNotNull()
            .distinct()
    }

    fun findExecutionEnvironment(
        agent: Agent,
        environments: List<PublicCodeEnvironment>?,
        allowEnvironmentSelection: Boolean? = null,
        selections: List<CodeWorkspaceSelection>? = null,
        inheritedEnvironmentId: String? = null,
    ): PublicCodeEnvironment? {
        val default = defaultEnvironment(agent, environments)
        val allowSelection = choiceIds(agent, environments, allowEnvironmentSelection) != null
        val effectiveSelections = if (inheritedEnvironmentId != null &&
            selections?.any { it.environmentId == inheritedEnvironmentId } != true
        ) {
            selections.orEmpty() + CodeWorkspaceSelection(inheritedEnvironmentId, DRAFT_WORKSPACE)
        } else {
            selections
        }
        val selection = CodeWorkspaceRouting.resolveCodeEnvironmentSelection(
            agentId = agent.id,
            environmentId = agent.codeEnvironmentId?.takeIf { it.isNotEmpty() } ?: default?.id,
            environmentIds = agent.codeEnvironmentIds,
            allowSelection = allowSelection,
            selections = effectiveSelections,
            inheritedEnvironmentId = inheritedEnvironmentId,
        ) as? CodeWorkspaceRouting.Resolution.Valid ?: return null
        val resolved = if (!selection.environmentId.isNullOrEmpty()) {
            environments?.firstOrNull { it.id == selection.environmentId }
        } else {
            default
        }
        return if (allowSelection && resolved?.isAttached != true) null else resolved
    }

    /** Discovery may name an authorized recovery machine after a default disappears. */
    fun findDiscoveryEnvironment(
        agent: Agent,
        environments: List<PublicCodeEnvironment>?,
        allowEnvironmentSelection: Boolean?,
        selections: List<CodeWorkspaceSelection>?,
        inheritedEnvironmentId: String?,
    ): PublicCodeEnvironment? =
        findExecutionEnvironment(agent, environments, allowEnvironmentSelection, selections, inheritedEnvironmentId)
            ?: findExecutionEnvironment(agent, environments)
            ?: choiceIds(agent, environments, allowEnvironmentSelection)?.let { ids ->
                environments?.firstOrNull { it.isAttached && it.id in ids }
            }

    /** `edges[].from/to` (a string or a list): the agents a root hands off to. */
    fun linkedAgentIds(agent: Agent): List<String> =
        agent.edges.orEmpty().flatMap { edge ->
            val obj = edge as? JsonObject ?: return@flatMap emptyList()
            idsOf(obj["from"]) + idsOf(obj["to"])
        }

    private fun idsOf(element: JsonElement?): List<String> = when (element) {
        is JsonPrimitive -> listOfNotNull(element.contentOrNull?.takeIf { element.isString })
        is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }
        else -> emptyList()
    }

    /**
     * Upstream `resolveSubagents` (`packages/data-provider/src/subagentGraphs.ts`): the explicit
     * subagents and the graph teams' member lists the deployment lets this agent spawn. A null
     * [capabilities] (agents config not loaded) gates nothing.
     */
    private fun spawnableIds(agent: Agent, capabilities: List<String>?): Pair<List<String>, List<List<String>>> {
        val config = agent.subagents ?: return emptyList<String>() to emptyList()
        val singles = config.enabled == true && (capabilities == null || SUBAGENTS in capabilities)
        // A record saved before graphsEnabled existed follows `enabled` and the ordinary capability.
        val graphCapability = if (config.graphsEnabled == null) SUBAGENTS else SUBAGENT_GRAPHS
        val graphs = (config.graphsEnabled ?: (config.enabled == true)) &&
            (capabilities == null || graphCapability in capabilities)
        val agentIds = if (singles) config.agentIds.orEmpty() else emptyList()
        val graphIds = if (graphs) {
            (config.graphs as? JsonArray).orEmpty().map { graph -> idsOf((graph as? JsonObject)?.get("agent_ids")) }
        } else {
            emptyList()
        }
        return agentIds to graphIds
    }

    data class Reachable(val agents: List<Agent>, val complete: Boolean)

    private class Traversal(
        val agents: List<Agent>,
        val complete: Boolean,
        val spawns: Map<String, List<String>>,
        val rootIds: Set<String>,
    )

    /**
     * Upstream `collectAgentTraversal`. Roots are the conversation agents, every agent their edges
     * reach, and the first root's `agent_ids`. Explicit subagents expand in turn; graph members run
     * without nested orchestration, so theirs are not followed unless an ordinary path reaches them.
     */
    @Suppress("CyclomaticComplexMethod")
    private fun traverse(
        roots: List<Agent?>,
        agentsById: Map<String, Agent>,
        expectedRootIds: List<String?>,
        isEphemeralAgentId: (String?) -> Boolean,
        capabilities: List<String>?,
    ): Traversal {
        val rootMap = LinkedHashMap<String, Agent>()
        roots.filterNotNull().forEach { rootMap[it.id] = it }
        val pending = ArrayList<Pair<Agent, Boolean>>()
        val requested = HashMap<String, Boolean>()
        val expanded = HashSet<String>()
        val spawns = LinkedHashMap<String, List<String>>()
        val seen = HashSet<String>()
        val rootIds = LinkedHashSet(rootMap.keys)
        val agents = ArrayList<Agent>()
        var complete = expectedRootIds.all { id -> isEphemeralAgentId(id) || (id != null && id in rootMap) }
        fun add(id: String, expand: Boolean) {
            val prior = requested[id]
            if (prior != null && (!expand || prior)) return
            requested[id] = expand
            val agent = rootMap[id] ?: agentsById[id]
            if (agent != null) pending.add(agent to expand) else complete = false
        }
        val rootAgents = ArrayList(rootMap.values)
        var rootIndex = 0
        while (rootIndex < rootAgents.size) {
            for (id in linkedAgentIds(rootAgents[rootIndex++])) {
                if (id.isEmpty() || !rootIds.add(id)) continue
                val linked = rootMap[id] ?: agentsById[id]
                if (linked != null) rootAgents.add(linked) else complete = false
            }
        }
        roots.firstOrNull()?.agentIds.orEmpty().filter { it.isNotEmpty() }.forEach(rootIds::add)
        for (id in rootIds.toList()) add(id, expand = true)
        var index = 0
        while (index < pending.size) {
            val (agent, expand) = pending[index++]
            if (seen.add(agent.id)) agents.add(agent)
            if (!expand || !expanded.add(agent.id)) continue
            val (agentIds, graphs) = spawnableIds(agent, capabilities)
            val ids = LinkedHashSet<String>()
            for (id in agentIds) {
                if (id.isEmpty() || id == agent.id) continue
                ids.add(id)
                add(id, expand = true)
            }
            for (id in graphs.flatten()) {
                if (id.isEmpty() || id == agent.id) continue
                ids.add(id)
                add(id, expand = false)
            }
            spawns[agent.id] = ids.toList()
        }
        return Traversal(agents, complete, spawns, rootIds)
    }

    /**
     * The conversation agents plus every agent they hand off to or spawn, transitively. [complete]
     * is false when a linked id is not among the loaded agents. [capabilities] is the agents
     * endpoint's `capabilities`, which decides whether subagents and graph teams spawn at all.
     */
    fun collectReachableAgents(
        roots: List<Agent?>,
        agentsById: Map<String, Agent>,
        expectedRootIds: List<String?>,
        capabilities: List<String>? = null,
        isEphemeralAgentId: (String?) -> Boolean = { it == null },
    ): Reachable {
        val traversal = traverse(roots, agentsById, expectedRootIds, isEphemeralAgentId, capabilities)
        return Reachable(traversal.agents, traversal.complete)
    }

    private fun toRoutingAgent(
        agent: Agent,
        environments: List<PublicCodeEnvironment>?,
        allowEnvironmentSelection: Boolean?,
        subagentIds: List<String>?,
    ) = CodeWorkspaceRouting.RoutingAgent(
        id = agent.id,
        routesCode = routesCode(agent),
        environmentId = defaultEnvironmentId(agent, environments),
        environmentIds = agent.codeEnvironmentIds,
        allowSelection = choiceIds(agent, environments, allowEnvironmentSelection) != null,
        subagentIds = subagentIds,
    )

    /**
     * Mirrors the server's subagent machine inheritance for the composer. Conversation agents and
     * the agents they hand off to are roots. [draft]: the chat has not decided yet, so the
     * submission will also select each root's machine.
     */
    @Suppress("LongParameterList")
    fun resolveReachableInheritance(
        roots: List<Agent?>,
        agentsById: Map<String, Agent>,
        environments: List<PublicCodeEnvironment>?,
        allowEnvironmentSelection: Boolean?,
        selections: List<CodeWorkspaceSelection>?,
        draft: Boolean = false,
        capabilities: List<String>? = null,
    ): Map<String, String> {
        if (!draft && selections.isNullOrEmpty()) return emptyMap()
        val traversal = traverse(roots, agentsById, emptyList(), { it == null }, capabilities)
        val lookup = traversal.agents.associateBy { it.id }
        val agents = LinkedHashMap<String, CodeWorkspaceRouting.RoutingAgent>()
        for (agent in traversal.agents) {
            agents[agent.id] = toRoutingAgent(agent, environments, allowEnvironmentSelection, traversal.spawns[agent.id])
        }
        val rootIds = traversal.rootIds.filter { it in agents }
        val prospective = if (draft) {
            rootIds.fold(selections.orEmpty()) { planned, id ->
                val root = lookup[id]
                val environment = if (root != null && agents[id]?.routesCode == true) {
                    findExecutionEnvironment(root, environments, allowEnvironmentSelection, selections)
                } else {
                    null
                }
                if (environment?.isAttached == true && planned.none { it.environmentId == environment.id }) {
                    planned + CodeWorkspaceSelection(environment.id, DRAFT_WORKSPACE)
                } else {
                    planned
                }
            }
        } else {
            selections
        }
        return CodeWorkspaceRouting.resolveCodeWorkspaceInheritance(
            selections = prospective,
            rootIds = rootIds,
            agents = agents,
            isAttachedEnvironment = { id -> environments?.any { it.id == id && it.isAttached } == true },
        )
    }

    private const val SUBAGENTS = "subagents"
    private const val SUBAGENT_GRAPHS = "subagent_graphs"

    /** Placeholder workspace for a machine a draft will select before the reader picks one. */
    private const val DRAFT_WORKSPACE = "draft"
}
