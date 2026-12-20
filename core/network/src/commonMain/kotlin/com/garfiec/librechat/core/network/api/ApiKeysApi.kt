package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.ApiKey
import com.garfiec.librechat.core.model.ApiKeyAgentsResponse
import com.garfiec.librechat.core.model.ApiKeysResponse
import com.garfiec.librechat.core.model.request.CreateApiKeyRequest
import com.garfiec.librechat.core.model.schedule.RevokeScheduleMcpConsentRequest
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class ApiKeysApi constructor(
    private val client: HttpClient,
) {
    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun createApiKey(request: CreateApiKeyRequest): ApiKey {
        val response = client.post {
            url { path("api/api-keys") }
            setBody(request)
        }
        val text = response.bodyAsText()
        if (text.trimStart().startsWith("<")) {
            throw IllegalStateException("API keys feature is not available on this server")
        }
        return lenientJson.decodeFromString(text)
    }

    suspend fun listApiKeys(): ApiKeysResponse {
        val response = client.get {
            url { path("api/api-keys") }
        }
        val text = response.bodyAsText()
        if (text.trimStart().startsWith("<")) {
            return ApiKeysResponse()
        }
        return lenientJson.decodeFromString<ApiKeysResponse>(text)
    }

    suspend fun deleteApiKey(id: String) {
        val response = client.delete {
            url { path("api/api-keys/$id") }
        }
        val text = response.bodyAsText()
        if (text.trimStart().startsWith("<")) {
            throw IllegalStateException("API keys feature is not available on this server")
        }
    }

    /** The agents a key can be granted MCP access for (0.8.10-rc1). */
    suspend fun listGrantAgents(): ApiKeyAgentsResponse =
        client.get { url { path("api/api-keys/agents") } }.body()

    /**
     * The run grant of key [keyId] for [agentId] (0.8.10-rc1): the same view as a schedule's consent.
     * Errors carry a `code` (`consent_not_found` 404, `consent_invalid` 400, …).
     */
    suspend fun getMcpGrant(keyId: String, agentId: String): ScheduleMcpConsentView =
        client.get { url { path(grantPath(keyId, agentId)) } }.body()

    /** [body] from `confirmRunGrantBody`: the route's strict schema needs `expectedRevision`, null included. */
    suspend fun confirmMcpGrant(keyId: String, agentId: String, body: JsonObject): ScheduleMcpConsentView =
        client.post {
            url { path(grantPath(keyId, agentId)) }
            setBody(body)
        }.body()

    /** Answers 204. */
    suspend fun revokeMcpGrant(keyId: String, agentId: String, request: RevokeScheduleMcpConsentRequest) {
        client.delete {
            url { path(grantPath(keyId, agentId)) }
            setBody(request)
        }
    }

    // `path` percent-encodes what it is given, so the ids go in raw.
    private fun grantPath(keyId: String, agentId: String) = "api/api-keys/$keyId/agents/$agentId/mcp-consent"
}
