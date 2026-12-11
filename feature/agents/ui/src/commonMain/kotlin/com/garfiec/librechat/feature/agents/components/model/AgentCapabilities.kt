package com.garfiec.librechat.feature.agents.components.model

import com.garfiec.librechat.core.model.ArtifactsMode

data class AgentCapabilities(
    val artifactsMode: ArtifactsMode? = null,
    val endAfterTools: Boolean = false,
    val hideSequentialOutputs: Boolean = false,
    val recursionLimit: Int = 25,
    /** The agent's model can't read images (`text_only`). */
    val textOnly: Boolean = false,
)
