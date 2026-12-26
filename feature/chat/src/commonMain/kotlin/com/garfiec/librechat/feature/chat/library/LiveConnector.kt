package com.garfiec.librechat.feature.chat.library

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.McpRepository
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.model.mcp.McpUserVar
import com.garfiec.librechat.core.model.mcp.McpUserVarFlags
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** A connection being made for a live page. [server] is the server's own name, [label] is ready to show. */
internal data class LiveConnection(
    val server: String,
    val label: String,
    /** Set while the user is asked for the values the server needs. */
    val vars: List<McpUserVar>? = null,
    /** Set when the server's sign-in is to open. */
    val signInUrl: String? = null,
)

/** Connects the user to a server a live page reads from, by the steps the chat's MCP chips take. */
internal class LiveConnector(
    private val repository: McpRepository,
    private val scope: CoroutineScope,
    /** Something may have changed for the reader the connection was for. */
    private val onEnd: (reader: String) -> Unit,
    private val onFailed: () -> Unit,
) {
    private val _connection = MutableStateFlow<LiveConnection?>(null)
    val connection: StateFlow<LiveConnection?> = _connection.asStateFlow()
    private var reader = ""

    fun connect(reader: String, server: String) {
        if (_connection.value != null) return
        this.reader = reader
        _connection.value = LiveConnection(server, isolated(server))
        scope.launch {
            val known = (repository.listServers() as? Result.Success)?.data?.firstOrNull { it.name == server }
            when {
                known == null -> fail()
                known.customUserVars.isNotEmpty() -> _connection.value = _connection.value?.copy(vars = known.customUserVars)
                else -> reconnect(server)
            }
        }
    }

    suspend fun flags(): McpUserVarFlags? {
        val server = _connection.value?.server ?: return null
        return (repository.getUserVarFlags(server) as? Result.Success)?.let { McpUserVarFlags(it.data, repository.canClearOneUserVar()) }
    }

    /** Saves [values], if there are any, and goes on to connect. */
    suspend fun save(values: Map<String, String?>): Boolean {
        val connection = _connection.value ?: return false
        if (values.isNotEmpty() && repository.saveUserVars(connection.server, values) !is Result.Success) return false
        _connection.value = connection.copy(vars = null)
        scope.launch { reconnect(connection.server) }
        return true
    }

    suspend fun removeVars(): Boolean {
        val connection = _connection.value ?: return false
        return repository.removeUserVars(connection.server) is Result.Success
    }

    /** The values' form was closed; nothing happens after a [save], which goes on by itself. */
    fun closeForm() {
        if (_connection.value?.vars != null) end()
    }

    private suspend fun reconnect(server: String) {
        when (val result = repository.reinitialize(server)) {
            is Result.Success -> {
                val url = result.data.authorizationUrl
                when {
                    url != null -> _connection.value = _connection.value?.copy(signInUrl = url)
                    result.data.success || result.data.connectionDeferred == true -> end()
                    else -> fail()
                }
            }
            is Result.Error -> {
                Logger.d(result.exception) { "Failed to connect an MCP server for a live page: ${result.message}" }
                fail()
            }
            Result.Loading -> Unit
        }
    }

    private fun fail() {
        _connection.value = null
        onFailed()
    }

    /** Also when a sign-in was closed: the server's answer to the page says how it went. */
    fun end() {
        _connection.value = null
        onEnd(reader)
    }
}
