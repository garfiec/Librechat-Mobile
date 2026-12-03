package com.garfiec.librechat.feature.agents.screen

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.agents.AgentHandoffDisplayData
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorUiState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgentEditorFormTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val chained = AgentEditorUiState(
        chainAgentIds = listOf("agent_t", "agent_gone"),
        allAgents = listOf(AgentHandoffDisplayData("agent_t", "Chain target")),
    )

    private fun render(state: AgentEditorUiState, actions: AgentEditorActions = AgentEditorActions()) {
        composeRule.setContent {
            LibreChatTheme {
                AgentEditorForm(
                    uiState = state,
                    codeSection = null,
                    instructionsPromptView = null,
                    mcpRows = emptyList(),
                    actions = actions,
                    avatarPicker = { _, _ -> },
                    aclSection = {},
                )
            }
        }
    }

    @Test
    fun `a saved chain shows on a server without the chain capability`() {
        render(chained)

        composeRule.onNodeWithText("Chain Agents (2)").assertExists()
    }

    @Test
    fun `a saved chain is read-only with the deprecation note and a single Remove chain`() {
        var removes = 0
        render(chained, AgentEditorActions(onRemoveChain = { removes++ }))

        composeRule.onNodeWithText("Chain Agents (2)").performScrollTo().performClick()

        composeRule.onNodeWithText("1. Chain target").assertExists()
        composeRule.onNodeWithText("2. agent_gone").assertExists()
        composeRule.onNodeWithText("Agent chains are deprecated. Existing chains still run.").assertExists()
        composeRule.onNodeWithText("Add Chain Agent").assertDoesNotExist()
        composeRule.onNodeWithText("Remove chain").performScrollTo().performClick()
        assertThat(removes).isEqualTo(1)
    }

    @Test
    fun `an agent without a chain shows no chain section`() {
        render(AgentEditorUiState())

        composeRule.onNodeWithText("Chain Agents", substring = true).assertDoesNotExist()
    }
}
