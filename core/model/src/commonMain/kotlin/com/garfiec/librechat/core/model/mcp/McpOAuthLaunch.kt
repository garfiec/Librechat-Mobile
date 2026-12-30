package com.garfiec.librechat.core.model.mcp

/**
 * How to send the user to an MCP server's OAuth provider.
 *
 * From v0.8.9-rc1 the server's callback (`GET /api/mcp/:serverName/oauth/callback`) accepts only a
 * browser that carries the `oauth_csrf` or `oauth_session` cookie, both set on the response to an
 * authenticated request. The system browser holds neither, so the flow runs in an in-app WebView
 * seeded with the cookies `POST /api/mcp/:serverName/oauth/bind` set ([InApp]). Older servers fall
 * back to a pending flow when the cookies are missing, and keep the system browser ([External]).
 */
sealed interface McpOAuthLaunch {
    val serverName: String
    val authorizationUrl: String

    data class InApp(
        override val serverName: String,
        override val authorizationUrl: String,
        /** The server the cookies belong to (the callback's origin). */
        val serverUrl: String,
        /** Each binding cookie as one `Set-Cookie` header value, attributes intact. */
        val seedCookies: List<String>,
        /** Set for a background sign-in: the web app path its callback redirects to with the result. */
        val backgroundReturnPath: String? = null,
    ) : McpOAuthLaunch

    data class External(
        override val serverName: String,
        override val authorizationUrl: String,
    ) : McpOAuthLaunch
}

/** How an in-app MCP sign-in ended. */
sealed interface McpOAuthOutcome {
    /** The callback redirected to `/oauth/success`. */
    data object Success : McpOAuthOutcome

    /** The callback redirected to `/oauth/error`; [code] is its `error` parameter, when present. */
    data class Error(val code: String?) : McpOAuthOutcome

    /** The page failed to load, or the user closed it before the callback. */
    data object Abandoned : McpOAuthOutcome
}

/** The [McpOAuthOutcome.Error] codes the app gives itself; any other is the server's. */
object McpOAuthErrorCode {
    /** A refused plain-HTTP page. */
    const val INSECURE_CONNECTION = "insecure_connection"

    /** A background sign-in the server refused: another account, or an unsuitable provider. */
    const val BACKGROUND_NOT_STORED = "background_not_stored"

    /** A background sign-in whose page did not load. */
    const val PAGE_NOT_LOADED = "page_not_loaded"
}

/**
 * The real MCP server name an OAuth prompt belongs to.
 *
 * Read first from the authorization URL's `redirect_uri` (`…/api/mcp/{name}/oauth/callback`), which
 * carries the stored name. The tool-call name (`oauth_mcp_{name}`, upstream `buildOAuthToolCallName`)
 * carries `normalizeServerName(name)`, which differs for names outside `[A-Za-z0-9_.-]`; it is the
 * fallback. Upstream `ToolCall.tsx` reads both. Plain string scanning, no regex.
 */
fun mcpOAuthServerName(toolName: String?, authorizationUrl: String?): String? =
    authorizationUrl?.let { callbackSegment(it, MCP_CALLBACK_PREFIX) } ?: toolName?.let(::serverNameFromOAuthToolName)

/**
 * The agent action an OAuth prompt belongs to, read from the authorization URL's `redirect_uri`
 * (`…/api/actions/{action_id}/oauth/callback`, upstream `ActionService`), as upstream `ToolCall.tsx` does.
 */
fun actionOAuthId(authorizationUrl: String?): String? =
    authorizationUrl?.let { callbackSegment(it, ACTION_CALLBACK_PREFIX) }

/**
 * Whether a tool call is an MCP sign-in prompt rather than a tool the model called: the server's
 * synthetic step (`oauth:` id, upstream `createMCPReauthenticationPrompt`) or its `oauth_mcp_`
 * name. Its completion ("OAuth authentication ended") retires the prompt; it is never a result.
 */
fun isMcpOAuthPromptCall(id: String?, name: String?): Boolean =
    id?.startsWith(MCP_OAUTH_PROMPT_ID_PREFIX) == true || name?.startsWith(MCP_OAUTH_TOOL_PREFIX) == true

/**
 * The id a synthetic sign-in step's `oauth:` id was built from: the model's tool call id, else its
 * step id, else the run id. Null for any other id.
 */
fun mcpOAuthPromptOwnerId(id: String?): String? =
    id?.takeIf { it.startsWith(MCP_OAUTH_PROMPT_ID_PREFIX) }
        ?.removePrefix(MCP_OAUTH_PROMPT_ID_PREFIX)
        ?.takeIf(String::isNotEmpty)

private const val MCP_OAUTH_PROMPT_ID_PREFIX = "oauth:"
private const val MCP_OAUTH_TOOL_PREFIX = "oauth_mcp_"
private const val MCP_CALLBACK_PREFIX = "/api/mcp/"
private const val ACTION_CALLBACK_PREFIX = "/api/actions/"
private const val CALLBACK_SUFFIX = "/oauth/callback"

private fun serverNameFromOAuthToolName(name: String): String? =
    name.takeIf { it.startsWith(MCP_OAUTH_TOOL_PREFIX) }
        ?.removePrefix(MCP_OAUTH_TOOL_PREFIX)
        ?.takeIf { it.isNotBlank() }

private fun callbackSegment(url: String, prefix: String): String? {
    val query = url.substringAfter('?', "").substringBefore('#')
    val raw = query.split('&')
        .firstOrNull { it.substringBefore('=') == "redirect_uri" }
        ?.substringAfter('=', "")
        ?: return null
    val redirect = percentDecode(raw, plusIsSpace = true)
    val start = redirect.indexOf(prefix)
    if (start < 0) return null
    val rest = redirect.substring(start + prefix.length)
    val end = rest.indexOf(CALLBACK_SUFFIX)
    if (end <= 0) return null
    val segment = rest.substring(0, end)
    if ('/' in segment) return null
    return percentDecode(segment, plusIsSpace = false).takeIf { it.isNotBlank() }
}

private fun percentDecode(value: String, plusIsSpace: Boolean): String {
    val bytes = ArrayList<Byte>(value.length)
    var i = 0
    while (i < value.length) {
        val c = value[i]
        if (c == '%' && i + 2 < value.length) {
            val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
            if (hex != null) {
                bytes.add(hex.toByte())
                i += 3
                continue
            }
        }
        if (c == '+' && plusIsSpace) {
            bytes.add(' '.code.toByte())
        } else {
            c.toString().encodeToByteArray().forEach(bytes::add)
        }
        i++
    }
    return bytes.toByteArray().decodeToString()
}
