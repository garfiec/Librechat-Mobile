package com.garfiec.librechat.core.model.mcp

/**
 * What an MCP server's connection means to the user, folded from [McpServerStatus] and the server's
 * own flags. MIRRORED from upstream `MCPStatusBadge` / `getStatusDotColor`
 * (`client/src/components/SidePanel/MCPBuilder/MCPStatusBadge.tsx`), split further where upstream
 * paints different situations one colour: a request-scoped server idle between chats, and one
 * waiting on per-user variables, are neither faults nor plain disconnects.
 */
enum class McpDisplayStatus {
    CONNECTED,
    CONNECTING,

    /** The user has to authorize it with the provider. Reconnecting starts that. */
    NEEDS_SIGN_IN,

    /** Waiting on per-user variables ([McpServer.customUserVars]) the user hasn't saved. */
    NEEDS_SETUP,

    /** Connects inside a chat request only; disconnected the rest of the time by design. */
    ON_DEMAND,

    DISCONNECTED,
    FAILED,

    /** No status has been reported for it yet, or the server can't tell (unobserved, unavailable). */
    UNKNOWN,
    ;

    /** A state the user can fix from the list, which therefore sorts first. */
    val needsAttention: Boolean get() = this == NEEDS_SIGN_IN || this == FAILED || this == NEEDS_SETUP
}

/**
 * [status] is the entry from the connection-status map after `applyDiscoveryAuthorizationState`,
 * so a lapsed authorization noticed by tool discovery already reads as needing sign-in.
 * [isReinitializing] is a reconnect the user started from this screen. [userVarsMissing]: some of
 * [McpServer.customUserVars] aren't saved (`auth-values`); the status route can't say so itself.
 */
fun mcpDisplayStatus(
    server: McpServer,
    status: McpServerStatus?,
    isReinitializing: Boolean,
    userVarsMissing: Boolean = false,
): McpDisplayStatus {
    if (isReinitializing) return McpDisplayStatus.CONNECTING
    if (status == null) return if (server.requestScoped) McpDisplayStatus.ON_DEMAND else McpDisplayStatus.UNKNOWN
    val authorization = status.authorizationState
    val source = status.connectionStateSource
    return when {
        status.connectionState == "connecting" || authorization == McpAuthorizationStates.AUTHORIZING ->
            McpDisplayStatus.CONNECTING
        status.isConnected -> McpDisplayStatus.CONNECTED
        // Ahead of sign-in: reinitialize refuses a server owed variables before it starts OAuth.
        userVarsMissing -> McpDisplayStatus.NEEDS_SETUP
        status.unreadable() -> McpDisplayStatus.UNKNOWN
        // Upstream reads requiresOAuth only while disconnected and observed: an errored OAuth server
        // is a failure, an unobserved one unknown.
        (status.requiresOAuth && status.connectionState != "error" && source != McpConnectionStateSources.UNOBSERVED) ||
            authorization == McpAuthorizationStates.NEEDS_AUTHORIZATION -> McpDisplayStatus.NEEDS_SIGN_IN
        status.configurationState == McpConfigurationStates.NEEDS_CONFIGURATION -> McpDisplayStatus.NEEDS_SETUP
        status.connectionState == "error" || authorization == McpAuthorizationStates.ERROR -> McpDisplayStatus.FAILED
        status.requestScoped == true || server.requestScoped -> McpDisplayStatus.ON_DEMAND
        source == McpConnectionStateSources.UNOBSERVED -> McpDisplayStatus.UNKNOWN
        !status.error.isNullOrBlank() || !server.error.isNullOrBlank() -> McpDisplayStatus.FAILED
        else -> McpDisplayStatus.DISCONNECTED
    }
}

/**
 * The status read failed (`unavailable`) and says nothing upstream reads ahead of that: a sign-in or
 * setup it needs, or an authorization error.
 */
private fun McpServerStatus.unreadable(): Boolean =
    connectionStateSource == McpConnectionStateSources.UNAVAILABLE &&
        authorizationState != McpAuthorizationStates.NEEDS_AUTHORIZATION &&
        authorizationState != McpAuthorizationStates.ERROR &&
        configurationState != McpConfigurationStates.NEEDS_CONFIGURATION
