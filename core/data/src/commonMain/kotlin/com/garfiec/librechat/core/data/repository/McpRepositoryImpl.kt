package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.SupportContact
import com.garfiec.librechat.core.model.mcp.McpApiKeyConfig
import com.garfiec.librechat.core.model.mcp.McpOAuthConfig
import com.garfiec.librechat.core.model.mcp.McpOboConfig
import com.garfiec.librechat.core.model.mcp.McpReinitializeResponse
import com.garfiec.librechat.core.model.mcp.McpServer
import com.garfiec.librechat.core.model.mcp.McpServerStatus
import com.garfiec.librechat.core.model.mcp.McpServerType
import com.garfiec.librechat.core.model.mcp.McpToolCatalog
import com.garfiec.librechat.core.model.mcp.McpUserVarFlags
import com.garfiec.librechat.core.network.api.McpApi

class McpRepositoryImpl(
    private val mcpApi: McpApi,
    private val configRepository: ConfigRepository,
) : McpRepository {

    override suspend fun listServers(): Result<List<McpServer>> =
        safeApiCall { mcpApi.listServers() }

    override suspend fun createServer(
        name: String,
        description: String?,
        url: String,
        type: McpServerType,
        apiKey: McpApiKeyConfig?,
        oauth: McpOAuthConfig?,
        iconPath: String?,
        obo: McpOboConfig?,
    ): Result<McpServer> =
        safeApiCall { mcpApi.createServer(name, description, url, type, apiKey, oauth, iconPath, obo) }

    override suspend fun updateServer(
        serverName: String,
        name: String,
        description: String?,
        url: String,
        type: McpServerType,
        apiKey: McpApiKeyConfig?,
        oauth: McpOAuthConfig?,
        iconPath: String?,
        obo: McpOboConfig?,
        supportContact: SupportContact?,
    ): Result<McpServer> =
        safeApiCall { mcpApi.updateServer(serverName, name, description, url, type, apiKey, oauth, iconPath, obo, supportContact) }

    override suspend fun deleteServer(serverName: String): Result<Unit> =
        safeApiCall { mcpApi.deleteServer(serverName) }

    override suspend fun reinitialize(serverName: String): Result<McpReinitializeResponse> =
        safeApiCall { mcpApi.reinitialize(serverName) }

    override suspend fun bindOAuth(serverName: String): Result<List<String>> =
        safeApiCall { mcpApi.bindOAuth(serverName) }

    override suspend fun cancelOAuth(serverName: String): Result<Unit> =
        safeApiCall { mcpApi.cancelOAuth(serverName) }

    override suspend fun getTools(): Result<McpToolCatalog> =
        safeApiCall { mcpApi.getTools() }

    override suspend fun getConnectionStatus(): Result<Map<String, McpServerStatus>> =
        safeApiCall { mcpApi.getConnectionStatus() }

    override suspend fun getUserVarFlags(serverName: String): Result<McpUserVarFlags> =
        safeApiCall { mcpApi.getUserVarFlags(serverName).copy(canClearOne = canClearOneUserVar()) }

    override suspend fun saveUserVars(serverName: String, values: Map<String, String?>): Result<Unit> {
        val clears = canClearOneUserVar()
        val sent = values.filterValues { if (it == null) clears else it.isNotBlank() }
        return safeApiCall { mcpApi.saveUserVars(serverName, sent) }
    }

    /** The server clears a single saved variable sent as null; before, only Remove clears. */
    private fun canClearOneUserVar(): Boolean =
        BackendVersion.supportsFeature(configRepository.detectedBackend.value, CLEAR_ONE_MIN_VERSION, CLEAR_ONE_LANDED)

    override suspend fun removeUserVars(serverName: String): Result<Unit> =
        safeApiCall { mcpApi.removeUserVars(serverName) }
}

/** First release where a null variable clears that one value (`landingCommit` c9041870f7e6). */
private const val CLEAR_ONE_MIN_VERSION = "0.9.0-rc1"
private const val CLEAR_ONE_LANDED = "2026-12-08"
