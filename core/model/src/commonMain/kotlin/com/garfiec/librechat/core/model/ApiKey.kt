package com.garfiec.librechat.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ApiKey(
    val id: String? = null,
    val name: String,
    @SerialName("key") val keyValue: String? = null,
    val keyPrefix: String? = null,
    val createdAt: String? = null,
    val expiresAt: String? = null,
    val lastUsedAt: String? = null,
    /** The key reaches only the chats it received an answer in, up to that answer (0.9.0-rc1). */
    val ownChatsOnly: Boolean = false,
)

@Serializable
data class ApiKeysResponse(
    val keys: List<ApiKey> = emptyList(),
    /**
     * A run started with one of these keys may use an agent's MCP tools only as the owner granted
     * them per agent (`remoteIntegrations` delegated mode, 0.9.0-rc1); absent otherwise.
     */
    val grants: Boolean = false,
)

/** `GET /api/api-keys/agents` (0.9.0-rc1): the agents a key's run may name, sorted by name. */
@Serializable
data class ApiKeyAgentsResponse(val agents: List<ApiKeyAgent> = emptyList())

@Serializable
data class ApiKeyAgent(val id: String, val name: String? = null)
