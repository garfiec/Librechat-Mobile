package com.garfiec.librechat.feature.agents.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.A2aAgentOption

/** The "Runs on" picker: a model set up here, or a remote A2A agent the operator offers this user. */
@Immutable
data class AgentRuntimeView(
    val options: List<A2aAgentOption> = emptyList(),
    /** The remote agent the form has picked; null for a model set up here, or for [unlistedId]. */
    val picked: A2aAgentOption? = null,
    /** What the agent runs on when it is none of [options]. Kept until the user picks something else. */
    val unlistedId: String? = null,
    /** [picked]'s own description of itself. */
    val summary: RemoteAgentSummary? = null,
    /** Save would switch the agent to [picked], which removes [conflicts]. */
    val isSwitching: Boolean = false,
    /** Settings a remote agent can't run with: removed by a switch, refused on one already stored. */
    val conflicts: List<RemoteConflict> = emptyList(),
    /** False while a remote agent makes the tools, delegation and caller settings useless. */
    val showsLocalSettings: Boolean = true,
)

sealed interface RemoteAgentSummary {
    data object Loading : RemoteAgentSummary
    data object Failed : RemoteAgentSummary
    data class Loaded(val name: String?, val description: String?, val host: String?) : RemoteAgentSummary
}

enum class RemoteConflict { TOOLS, SKILLS, ARTIFACTS, SUBAGENTS, HANDOFFS, CHAIN }
