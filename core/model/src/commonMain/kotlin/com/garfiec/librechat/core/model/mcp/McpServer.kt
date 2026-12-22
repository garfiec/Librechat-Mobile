package com.garfiec.librechat.core.model.mcp

import com.garfiec.librechat.core.model.SupportContact

/**
 * Represents an MCP server as shown in the UI.
 * The backend returns a map of server name -> config from GET /api/mcp/servers.
 * This model is constructed from that map in the API layer.
 */
data class McpServer(
    val name: String,
    val url: String = "",
    val type: McpServerType = McpServerType.SSE,
    val title: String? = null,
    val description: String? = null,
    val tools: List<McpTool> = emptyList(),
    val isConnected: Boolean = false,
    val error: String? = null,
    val apiKey: McpApiKeyConfig? = null,
    val oauth: McpOAuthConfig? = null,
    /**
     * Set on the web, never edited here. Kept only to be resent: the update route replaces the
     * stored config, so an edit that omits it deletes it.
     */
    val iconPath: String? = null,
    /** On-behalf-of token exchange, configured on the web; resent unchanged on an edit. */
    val obo: McpOboConfig? = null,
    /**
     * The stored record's id, and the key its permissions are listed under. Null for a server
     * defined in the server's YAML: there is no record, so it can't be edited or deleted.
     */
    val dbId: String? = null,
    /** Reachable only through an agent that uses it, not shared with the user directly. */
    val consumeOnly: Boolean = false,
    /** False: the operator keeps it out of the chat's MCP picker (YAML `chatMenu: false`). */
    val chatMenu: Boolean = true,
    /**
     * Connects only inside a chat request (its config reads request placeholders), so it is
     * legitimately disconnected the rest of the time.
     */
    val requestScoped: Boolean = false,
    /** What each user must enter before it connects, in the server's declared order. */
    val customUserVars: List<McpUserVar> = emptyList(),
    /**
     * Who to ask for help with it. Resent unchanged on an edit: the update route replaces the stored
     * config, so an edit that omits it deletes it.
     */
    val supportContact: SupportContact? = null,
    /** The first owner's name, which the server lists when [supportContact] names no one. */
    val ownerContactName: String? = null,
)
