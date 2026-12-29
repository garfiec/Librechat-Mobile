package com.garfiec.librechat.core.model.mcp

/**
 * A value the user owes an MCP server before it connects (`customUserVars` in its config), such as a
 * personal token. Saved per user on the server, which says whether it is set and, from 0.9.0-rc1, the
 * value of one marked `sensitive: false`.
 */
data class McpUserVar(
    val key: String,
    val title: String,
    /** The server's text, which may hold inline HTML links (web renders it sanitized). */
    val description: String,
    /** Upstream masks the field unless the config says `sensitive: false`. */
    val sensitive: Boolean = true,
    /** The server connects without it (0.9.0-rc1). It lists the flag only where it takes effect. */
    val optional: Boolean = false,
)

/** What this user has saved for a server's [McpUserVar]s, for the variables sheet. */
data class McpUserVarFlags(
    /** Which are set, by key. */
    val flags: Map<String, Boolean>,
    /** The server can clear one of them alone (0.9.0-rc1). */
    val canClearOne: Boolean = false,
    /** The saved values of those marked `sensitive: false` (0.9.0-rc1); older servers send none. */
    val values: Map<String, String> = emptyMap(),
    /** Whether a sign-in is stored for the server, also an expired one; null where the server doesn't say. */
    val signedIn: Boolean? = null,
) {
    /**
     * Whether [variable] can be cleared alone. A required one can't, as its server would stop
     * connecting, except on a server too old to tell the two apart ([signedIn] null).
     */
    fun canClear(variable: McpUserVar): Boolean =
        canClearOne && flags[variable.key] == true && (variable.optional || signedIn == null)

    /**
     * What a save with [typed] in the fields sends for [vars] (null clears), and the keys still owed.
     * MIRRORED from upstream `MCPConfigDialog`'s `submit` (scripts/mirrors.json).
     */
    fun changes(vars: List<McpUserVar>, typed: Map<String, String>, clearing: Set<String>): McpUserVarChanges {
        val send = mutableMapOf<String, String?>()
        val owed = mutableSetOf<String>()
        for (variable in vars) {
            val key = variable.key
            val shown = values[key]
            val text = typed[key] ?: shown.orEmpty()
            val set = flags[key] == true
            val emptied = shown != null && text.isBlank()
            when {
                set && (key in clearing || (emptied && variable.optional)) -> send[key] = null
                text.isBlank() -> if (!variable.optional && (!set || emptied)) owed += key
                text != shown -> send[key] = text
            }
        }
        return McpUserVarChanges(send, owed)
    }
}

data class McpUserVarChanges(val send: Map<String, String?>, val owed: Set<String>)
