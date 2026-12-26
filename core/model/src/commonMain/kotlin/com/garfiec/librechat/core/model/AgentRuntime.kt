package com.garfiec.librechat.core.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** `sdk_runtime`: the runtime the operator registered under [id] (upstream `SdkRuntimeBinding`). */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AgentRuntimeBinding(
    val id: String,
    // The server refuses a binding without it, and the wire Json drops defaults.
    @EncodeDefault val protocolVersion: Int = 1,
)

/** A remote A2A agent this user may pick (`/api/endpoints` `agents.a2aAgents`). */
@Serializable
data class A2aAgentOption(
    val id: String,
    val label: String,
)

/** What a remote A2A agent says about itself (`GET /api/agents/a2a/:id`). */
@Serializable
data class A2aAgentSummary(
    val name: String? = null,
    val description: String? = null,
    val host: String? = null,
)
