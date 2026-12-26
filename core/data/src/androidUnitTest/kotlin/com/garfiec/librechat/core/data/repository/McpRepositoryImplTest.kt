package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.mcp.McpServer
import com.garfiec.librechat.core.model.mcp.McpUserVar
import com.garfiec.librechat.core.model.mcp.McpUserVarFlags
import com.garfiec.librechat.core.network.api.McpApi
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class McpRepositoryImplTest {

    private val api = mockk<McpApi>(relaxUnitFun = true)
    private val backend = MutableStateFlow<DetectedBackend?>(null)
    private val repository = McpRepositoryImpl(
        api,
        mockk<ConfigRepository> { every { detectedBackend } returns backend },
    )

    @Test
    fun `a blank field is not sent, so it keeps the saved value`() = runTest {
        repository.saveUserVars("gh", mapOf("TOKEN" to "secret", "USER" to " "))

        coVerify { api.saveUserVars("gh", mapOf("TOKEN" to "secret")) }
    }

    @Test
    fun `a variable is cleared alone only on a server that can`() = runTest {
        coEvery { api.getUserVarFlags("gh") } returns McpUserVarFlags(mapOf("TOKEN" to true))
        repository.saveUserVars("gh", mapOf("TOKEN" to null, "USER" to "ada"))
        coVerify { api.saveUserVars("gh", mapOf("USER" to "ada")) }
        assertThat((repository.getUserVarFlags("gh") as Result.Success).data.canClearOne).isFalse()

        backend.value = DetectedBackend("0.9.0-rc1", BackendBuildClass.RC)
        repository.saveUserVars("gh", mapOf("TOKEN" to null, "USER" to "ada"))
        coVerify { api.saveUserVars("gh", mapOf("TOKEN" to null, "USER" to "ada")) }
        assertThat((repository.getUserVarFlags("gh") as Result.Success).data.canClearOne).isTrue()
    }

    @Test
    fun `a server is owed variables while a required one is unset, and an unread one isn't counted`() = runTest {
        val vars = listOf(
            McpUserVar("TOKEN", "Token", ""),
            McpUserVar("USER", "User", ""),
            McpUserVar("ORG", "Org", "", optional = true),
        )
        val mcp = mockk<McpRepository>()
        coEvery { mcp.getUserVarFlags("partial") } returns Result.Success(McpUserVarFlags(mapOf("TOKEN" to true, "USER" to false)))
        coEvery { mcp.getUserVarFlags("done") } returns
            Result.Success(McpUserVarFlags(mapOf("TOKEN" to true, "USER" to true, "ORG" to false)))
        coEvery { mcp.getUserVarFlags("unread") } returns Result.Error(message = "boom")

        val missing = mcp.serversMissingUserVars(
            listOf(
                McpServer("partial", customUserVars = vars),
                McpServer("done", customUserVars = vars),
                McpServer("unread", customUserVars = vars),
                McpServer("plain"),
                McpServer("optional", customUserVars = vars.filter { it.optional }),
            ),
        )

        assertThat(missing).containsExactly("partial")
    }
}
