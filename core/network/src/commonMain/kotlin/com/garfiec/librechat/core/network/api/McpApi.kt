package com.garfiec.librechat.core.network.api

import com.garfiec.librechat.core.model.SupportContact
import com.garfiec.librechat.core.model.mcp.McpApiKeyConfig
import com.garfiec.librechat.core.model.mcp.McpApiKeySource
import com.garfiec.librechat.core.model.mcp.McpAuthorizationType
import com.garfiec.librechat.core.model.mcp.McpConnectionStatusResponse
import com.garfiec.librechat.core.model.mcp.McpOAuthConfig
import com.garfiec.librechat.core.model.mcp.McpOboConfig
import com.garfiec.librechat.core.model.mcp.McpReinitializeResponse
import com.garfiec.librechat.core.model.mcp.McpServer
import com.garfiec.librechat.core.model.mcp.McpServerDiscovery
import com.garfiec.librechat.core.model.mcp.McpServerStatus
import com.garfiec.librechat.core.model.mcp.McpServerType
import com.garfiec.librechat.core.model.mcp.McpTool
import com.garfiec.librechat.core.model.mcp.McpToolCatalog
import com.garfiec.librechat.core.model.mcp.McpUserVar
import com.garfiec.librechat.core.model.mcp.McpUserVarFlags
import com.garfiec.librechat.core.network.api.dto.UpdateUserPluginAuthRequest
import com.garfiec.librechat.core.network.client.CookieHelper
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.appendPathSegments
import io.ktor.http.path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class McpApi constructor(
    private val client: HttpClient,
    private val json: Json,
) {

    /**
     * GET /api/mcp/tools returns { servers: Record<string, MCPServer> }
     * where each MCPServer has: name, icon, authenticated, authorizationState?,
     * authorizationGeneration?, authConfig, tools[]
     * tools[] items have: name, pluginKey, description, serverToolName?
     *
     * The per-server fields are kept rather than flattened away: passive discovery reports a
     * lapsed OAuth authorization HERE, before the connection-status route notices — see
     * [applyDiscoveryAuthorizationState]. A server with no tools still contributes its verdict,
     * so the loop cannot `continue` past one for want of a tools array.
     */
    suspend fun getTools(): McpToolCatalog {
        val response: JsonObject = client.get {
            url { path("api/mcp/tools") }
        }.body()
        val servers = response["servers"]?.jsonObject ?: return McpToolCatalog()
        val tools = mutableListOf<McpTool>()
        val discovery = mutableMapOf<String, McpServerDiscovery>()
        for ((serverName, serverJson) in servers) {
            val serverObj = serverJson.jsonObject
            discovery[serverName] = McpServerDiscovery(
                authenticated = serverObj["authenticated"]?.jsonPrimitive?.booleanOrNull ?: true,
                authorizationState = serverObj["authorizationState"]?.jsonPrimitive?.contentOrNull,
                authorizationGeneration = serverObj["authorizationGeneration"]?.jsonPrimitive?.contentOrNull,
            )
            val serverTools = serverObj["tools"]?.jsonArray ?: continue
            for (toolJson in serverTools) {
                val toolObj = toolJson.jsonObject
                tools.add(
                    McpTool(
                        name = toolObj["name"]?.jsonPrimitive?.contentOrNull ?: continue,
                        description = toolObj["description"]?.jsonPrimitive?.contentOrNull,
                        serverName = serverName,
                        serverToolName = toolObj["serverToolName"]?.jsonPrimitive?.contentOrNull,
                    ),
                )
            }
        }
        return McpToolCatalog(tools = tools, servers = discovery)
    }

    suspend fun reinitialize(serverName: String): McpReinitializeResponse {
        val response = client.post {
            url { path("api/mcp/$serverName/reinitialize") }
        }
        val text = response.bodyAsText()
        if (text.trimStart().startsWith("<")) {
            return McpReinitializeResponse(success = false, message = "Server returned unexpected response")
        }
        return json.decodeFromString(text)
    }

    /**
     * POST /api/mcp/:serverName/oauth/bind — sets the cookies the OAuth callback checks: `oauth_csrf`
     * (bound to this user's flow for [serverName], 10 min, Path `/api/mcp`) and `oauth_session`
     * (bound to the user, 24 h, Path `/api`). This client keeps no cookie jar, so they come back as
     * `Set-Cookie` values for the in-app sign-in WebView to seed. Empty when the server set none.
     */
    suspend fun bindOAuth(serverName: String): List<String> {
        val response = client.post {
            url { appendPathSegments("api", "mcp", serverName, "oauth", "bind") }
        }
        return CookieHelper.setCookieValues(response.headers, MCP_OAUTH_BINDING_COOKIES)
    }

    /**
     * POST /api/mcp/oauth/cancel/:serverName — fails this user's pending `mcp_oauth` flow for
     * [serverName], so the status route stops reading it as connecting (web's
     * `useCancelMCPOAuthMutation`). Answers success when there is no flow to cancel too.
     */
    suspend fun cancelOAuth(serverName: String) {
        client.post {
            url { appendPathSegments("api", "mcp", "oauth", "cancel", serverName) }
        }
    }

    suspend fun getConnectionStatus(): Map<String, McpServerStatus> {
        val response: McpConnectionStatusResponse = client.get {
            url { path("api/mcp/connection/status") }
        }.body()
        return response.connectionStatus
    }

    /**
     * GET /api/mcp/servers returns Record<string, ParsedServerConfig>
     * where ParsedServerConfig has: type, url, title, description, etc.
     * The key in the map is the server name.
     */
    suspend fun listServers(): List<McpServer> {
        val response: JsonObject = client.get {
            url { path("api/mcp/servers") }
        }.body()
        return response.entries.map { (serverName, configJson) ->
            val config = configJson.jsonObject
            McpServer(
                name = serverName,
                url = config["url"]?.jsonPrimitive?.contentOrNull ?: "",
                type = parseServerType(config["type"]?.jsonPrimitive?.contentOrNull),
                title = config["title"]?.jsonPrimitive?.contentOrNull,
                description = config["description"]?.jsonPrimitive?.contentOrNull,
                apiKey = config["apiKey"]?.jsonObject?.let { parseApiKeyConfig(it) },
                oauth = config["oauth"]?.jsonObject?.let { parseOAuthConfig(it) },
                iconPath = (config["iconPath"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                obo = ((config["obo"] as? JsonObject)?.get("scopes") as? JsonPrimitive)?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?.let(::McpOboConfig),
                dbId = (config["dbId"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
                consumeOnly = (config["consumeOnly"] as? JsonPrimitive)?.booleanOrNull ?: false,
                chatMenu = (config["chatMenu"] as? JsonPrimitive)?.booleanOrNull ?: true,
                requestScoped = (config["requestScoped"] as? JsonPrimitive)?.booleanOrNull ?: false,
                customUserVars = (config["customUserVars"] as? JsonObject)?.let(::parseUserVars).orEmpty(),
                supportContact = (config["support_contact"] as? JsonObject)?.let(::parseSupportContact),
                ownerContactName = ((config["owner_contact"] as? JsonObject)?.get("name") as? JsonPrimitive)
                    ?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
    }

    private fun parseSupportContact(obj: JsonObject): SupportContact? {
        val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val email = (obj["email"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return if (name == null && email == null) null else SupportContact(name = name, email = email)
    }

    /**
     * GET /api/mcp/:serverName/auth-values — which of the server's `customUserVars` this user has
     * saved. From 0.9.0-rc1 also the values of those marked `sensitive: false` and whether a sign-in is
     * stored, and a failed read answers 500 where older servers answered every variable as unset.
     */
    suspend fun getUserVarFlags(serverName: String): McpUserVarFlags {
        val response: JsonObject = client.get {
            url { appendPathSegments("api", "mcp", serverName, "auth-values") }
        }.body()
        return McpUserVarFlags(
            flags = (response["authValueFlags"] as? JsonObject).orEmpty()
                .mapValues { (_, value) -> (value as? JsonPrimitive)?.booleanOrNull == true },
            values = (response["authValues"] as? JsonObject).orEmpty()
                .mapNotNull { (key, value) -> (value as? JsonPrimitive)?.contentOrNull?.let { key to it } }.toMap(),
            signedIn = (response["signedIn"] as? JsonPrimitive)?.booleanOrNull,
        )
    }

    /**
     * Saves this user's variables for [serverName] through web's plugin-auth route
     * (`POST /api/user/plugins`, not `arg`-wrapped). A value replaces the saved one and, from
     * 0.9.0-rc1, null clears it; an empty one keeps it there, but older servers overwrite it, so
     * callers send only what the user typed or cleared. The server drops the user's connection, so a
     * reconnect follows.
     */
    suspend fun saveUserVars(serverName: String, values: Map<String, String?>) {
        client.post {
            url { path("api/user/plugins") }
            setBody(UpdateUserPluginAuthRequest(pluginKey = MCP_PLUGIN_PREFIX + serverName, action = "install", auth = values))
        }
    }

    /** Deletes every saved variable for [serverName]; the server also revokes its OAuth tokens. */
    suspend fun removeUserVars(serverName: String) {
        client.post {
            url { path("api/user/plugins") }
            setBody(UpdateUserPluginAuthRequest(pluginKey = MCP_PLUGIN_PREFIX + serverName, action = "uninstall", auth = emptyMap()))
        }
    }

    suspend fun createServer(
        name: String,
        description: String? = null,
        url: String,
        type: McpServerType,
        apiKey: McpApiKeyConfig? = null,
        oauth: McpOAuthConfig? = null,
        iconPath: String? = null,
        obo: McpOboConfig? = null,
    ): McpServer {
        val response: JsonObject = client.post {
            url { path("api/mcp/servers") }
            setBody(serverWriteBody(name, description, url, type, apiKey, oauth, iconPath, obo))
        }.body()
        // The create route generates the identifier and answers with it; the caller's `name` is
        // only the title it asked for.
        val serverName = response["serverName"]?.jsonPrimitive?.contentOrNull ?: name
        return McpServer(
            name = serverName,
            url = response["url"]?.jsonPrimitive?.contentOrNull ?: url,
            type = type,
            title = response["title"]?.jsonPrimitive?.contentOrNull,
            description = description,
            apiKey = apiKey,
            oauth = oauth,
            iconPath = iconPath,
            obo = obo,
        )
    }

    /**
     * Edits an existing DB-backed server — `PATCH /api/mcp/servers/:serverName`.
     *
     * Same `{config}` body as the create route and the same validation, but a different server-side
     * path: only this one compares the submitted OAuth endpoints against the stored client secret,
     * which is what raises `MCP_OAUTH_SECRET_REENTRY_REQUIRED`. Sending an edit as a create instead
     * skips that check entirely and asks the server to add a second server under a name it already
     * holds.
     *
     * [serverName] is the stored identifier, not the title: it addresses the record and cannot be
     * changed here, so a renamed title rides in the body while the path stays put.
     */
    suspend fun updateServer(
        serverName: String,
        name: String,
        description: String? = null,
        url: String,
        type: McpServerType,
        apiKey: McpApiKeyConfig? = null,
        oauth: McpOAuthConfig? = null,
        iconPath: String? = null,
        obo: McpOboConfig? = null,
        supportContact: SupportContact? = null,
    ): McpServer {
        val response: JsonObject = client.patch {
            url { path("api/mcp/servers/$serverName") }
            setBody(serverWriteBody(name, description, url, type, apiKey, oauth, iconPath, obo, supportContact))
        }.body()
        // The update route answers with the parsed config alone — the name is the one in the path.
        return McpServer(
            name = serverName,
            url = response["url"]?.jsonPrimitive?.contentOrNull ?: url,
            type = type,
            title = response["title"]?.jsonPrimitive?.contentOrNull,
            description = description,
            apiKey = apiKey,
            oauth = oauth,
            iconPath = iconPath,
            obo = obo,
            supportContact = supportContact,
        )
    }

    /**
     * `{ config: {...} }`, the body both write routes validate against the same schema.
     *
     * Built as a [JsonObject], never a `Map<String, Any>`: Ktor picks a serializer for a map from
     * its values, and one that nests the `apiKey` or `oauth` object beside strings mixes element
     * types, so serialization throws before a request is sent.
     */
    @Suppress("LongParameterList") // debt: wide parameter list
    private fun serverWriteBody(
        name: String,
        description: String?,
        url: String,
        type: McpServerType,
        apiKey: McpApiKeyConfig?,
        oauth: McpOAuthConfig?,
        iconPath: String?,
        obo: McpOboConfig?,
        supportContact: SupportContact? = null,
    ): JsonObject = buildJsonObject {
        putJsonObject("config") {
            put("url", url)
            put("type", type.serialName)
            put("title", name)
            if (!description.isNullOrBlank()) put("description", description)
            // Both are resent as stored, never edited here — the route replaces the config, and
            // on an OBO server a caller without CONFIGURE_OBO is refused with 403 for any change
            // to obo. Same shape upstream's form sends.
            if (!iconPath.isNullOrBlank()) put("iconPath", iconPath)
            if (obo != null) putJsonObject("obo") { put("scopes", obo.scopes) }
            if (supportContact != null) {
                putJsonObject("support_contact") {
                    supportContact.name?.let { put("name", it) }
                    supportContact.email?.let { put("email", it) }
                }
            }
            if (apiKey != null) {
                putJsonObject("apiKey") {
                    put("source", apiKey.source.serialName)
                    put("authorization_type", apiKey.authorizationType.serialName)
                    if (!apiKey.key.isNullOrBlank()) put("key", apiKey.key)
                    if (!apiKey.customHeader.isNullOrBlank()) put("custom_header", apiKey.customHeader)
                }
            }
            if (oauth != null) {
                putJsonObject("oauth") {
                    if (!oauth.authorizationUrl.isNullOrBlank()) put("authorization_url", oauth.authorizationUrl)
                    if (!oauth.tokenUrl.isNullOrBlank()) put("token_url", oauth.tokenUrl)
                    if (!oauth.clientId.isNullOrBlank()) put("client_id", oauth.clientId)
                    if (!oauth.clientSecret.isNullOrBlank()) put("client_secret", oauth.clientSecret)
                    if (!oauth.scope.isNullOrBlank()) put("scope", oauth.scope)
                    if (!oauth.tokenExchangeMethod.isNullOrBlank()) put("token_exchange_method", oauth.tokenExchangeMethod)
                }
            }
        }
    }

    suspend fun deleteServer(serverName: String) {
        client.delete {
            url { path("api/mcp/servers/$serverName") }
        }
    }

    private fun parseUserVars(vars: JsonObject): List<McpUserVar> = vars.mapNotNull { (key, value) ->
        val obj = value as? JsonObject ?: return@mapNotNull null
        McpUserVar(
            key = key,
            title = (obj["title"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: key,
            description = (obj["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            sensitive = (obj["sensitive"] as? JsonPrimitive)?.booleanOrNull ?: true,
            optional = (obj["optional"] as? JsonPrimitive)?.booleanOrNull ?: false,
        )
    }

    private fun parseServerType(type: String?): McpServerType = when (type) {
        "sse" -> McpServerType.SSE
        "streamable-http", "http" -> McpServerType.STREAMABLE_HTTP
        "stdio" -> McpServerType.STDIO
        "websocket" -> McpServerType.WEBSOCKET
        else -> McpServerType.SSE
    }

    private fun parseApiKeyConfig(obj: JsonObject): McpApiKeyConfig = McpApiKeyConfig(
        // Upstream's form reads `source || 'admin'`, so only an explicit "user" is per-user. The
        // edit dialog resends this value, and resending the wrong one rewrites the server.
        source = when (obj["source"]?.jsonPrimitive?.contentOrNull) {
            "user" -> McpApiKeySource.USER
            else -> McpApiKeySource.ADMIN
        },
        authorizationType = when (obj["authorization_type"]?.jsonPrimitive?.contentOrNull) {
            "basic" -> McpAuthorizationType.BASIC
            "custom" -> McpAuthorizationType.CUSTOM
            else -> McpAuthorizationType.BEARER
        },
        key = obj["key"]?.jsonPrimitive?.contentOrNull,
        customHeader = obj["custom_header"]?.jsonPrimitive?.contentOrNull,
    )

    private fun parseOAuthConfig(obj: JsonObject): McpOAuthConfig = McpOAuthConfig(
        authorizationUrl = obj["authorization_url"]?.jsonPrimitive?.contentOrNull,
        tokenUrl = obj["token_url"]?.jsonPrimitive?.contentOrNull,
        clientId = obj["client_id"]?.jsonPrimitive?.contentOrNull,
        clientSecret = obj["client_secret"]?.jsonPrimitive?.contentOrNull,
        scope = obj["scope"]?.jsonPrimitive?.contentOrNull,
        tokenExchangeMethod = obj["token_exchange_method"]?.jsonPrimitive?.contentOrNull,
    )
}

private val McpServerType.serialName: String
    get() = when (this) {
        McpServerType.SSE -> "sse"
        McpServerType.STREAMABLE_HTTP -> "streamable-http"
        McpServerType.HTTP -> "http"
        McpServerType.STDIO -> "stdio"
        McpServerType.WEBSOCKET -> "websocket"
    }

private val McpApiKeySource.serialName: String
    get() = when (this) {
        McpApiKeySource.ADMIN -> "admin"
        McpApiKeySource.USER -> "user"
    }

/**
 * Upstream `OAUTH_CSRF_COOKIE` / `OAUTH_SESSION_COOKIE` (`packages/api/src/oauth/csrf.ts`), the two
 * cookies the MCP OAuth callback accepts as proof the browser belongs to the flow's user.
 */
internal val MCP_OAUTH_BINDING_COOKIES: Set<String> = setOf("oauth_csrf", "oauth_session")

/** Upstream `Constants.mcp_prefix`: the plugin-auth key a server's user variables are saved under. */
internal const val MCP_PLUGIN_PREFIX = "mcp_"

private val McpAuthorizationType.serialName: String
    get() = when (this) {
        McpAuthorizationType.BEARER -> "bearer"
        McpAuthorizationType.BASIC -> "basic"
        McpAuthorizationType.CUSTOM -> "custom"
    }
