package com.garfiec.librechat.feature.chat.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ToolCallRoutingTest {

    @Test
    fun `code interpreter and execute names route to code card`() {
        assertThat(isCodeExecutionToolCall("code_interpreter")).isTrue()
        assertThat(isCodeExecutionToolCall("execute_code")).isTrue()
    }

    @Test
    fun `bash and programmatic tool names route to code card`() {
        assertThat(isCodeExecutionToolCall("bash_tool")).isTrue()
        assertThat(isCodeExecutionToolCall("run_tools_with_bash")).isTrue()
        assertThat(isCodeExecutionToolCall("run_tools_with_code")).isTrue()
    }

    @Test
    fun `bash names are recognized as bash tool calls`() {
        assertThat(isBashToolCall("bash_tool")).isTrue()
        assertThat(isBashToolCall("run_tools_with_bash")).isTrue()
        assertThat(isBashToolCall("run_tools_with_code")).isFalse()
        assertThat(isBashToolCall("code_interpreter")).isFalse()
    }

    @Test
    fun `non-code tools do not route to code card`() {
        assertThat(isCodeExecutionToolCall("web_search")).isFalse()
        assertThat(isCodeExecutionToolCall("file_search")).isFalse()
        assertThat(isCodeExecutionToolCall("lc_transfer_to_agent")).isFalse()
    }

    @Test
    fun `tools whose names only contain execute or code_interpreter do not route to code card`() {
        assertThat(isCodeExecutionToolCall("execute_sql_mcp_postgres")).isFalse()
        assertThat(isCodeExecutionToolCall("execute_command_mcp_desktop-commander")).isFalse()
        assertThat(isCodeExecutionToolCall("run_python_execute")).isFalse()
        assertThat(isCodeExecutionToolCall("code_interpreter_mcp_x")).isFalse()
    }

    @Test
    fun `a handoff names a listed agent and nothing else`() {
        val names = mapOf("agent_B1" to "Booking Agent")
        assertThat(handoffTargetName("lc_transfer_to_agent_B1", names)).isEqualTo("Booking Agent")
        assertThat(handoffTargetName("lc_transfer_to_agent_X9", names)).isNull()
        assertThat(handoffTargetName("lc_transfer_to_", names)).isNull()
    }
}
