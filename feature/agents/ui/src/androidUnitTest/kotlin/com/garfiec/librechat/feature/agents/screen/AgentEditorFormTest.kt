package com.garfiec.librechat.feature.agents.screen

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.garfiec.librechat.core.model.A2aAgentOption
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.agents.AgentHandoffDisplayData
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorUiState
import com.garfiec.librechat.feature.agents.viewmodel.AgentRuntimeView
import com.garfiec.librechat.feature.agents.viewmodel.PendingAgentRevert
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

    private fun render(state: AgentEditorUiState, actions: AgentEditorActions = AgentEditorActions(), runtime: AgentRuntimeView? = null) {
        composeRule.setContent {
            LibreChatTheme {
                AgentEditorForm(
                    uiState = state,
                    codeSection = null,
                    instructionsPromptView = null,
                    runtimeView = runtime,
                    mcpRows = emptyList(),
                    actions = actions,
                    avatarPicker = { _, _ -> },
                    aclSection = {},
                    automationsSection = {},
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

    private fun revertDialog(losesEdits: Boolean, actions: AgentEditorActions = AgentEditorActions()) = composeRule.setContent {
        LibreChatTheme {
            AgentEditorDialogs(
                uiState = AgentEditorUiState(pendingRevert = PendingAgentRevert(0, displayNumber = 3, losesEdits = losesEdits)),
                toolCatalog = emptyList(),
                selectedToolKeys = emptySet(),
                actions = actions,
            )
        }
    }

    @Test
    fun `reverting names the version and what it changes`() {
        val taps = mutableListOf<String>()
        revertDialog(losesEdits = false, AgentEditorActions(onConfirmRevert = { taps += "revert" }, onDismissRevert = { taps += "cancel" }))

        composeRule.onNodeWithText("Revert to version 3?").assertExists()
        composeRule.onNodeWithText("The agent changes for everyone who uses it.").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("Revert").performClick()
        assertThat(taps).containsExactly("cancel", "revert").inOrder()
    }

    @Test
    fun `reverting over unsaved edits says they will be lost`() {
        revertDialog(losesEdits = true)

        composeRule.onNodeWithText("The agent changes for everyone who uses it. Your unsaved edits will be lost.").assertExists()
    }

    @Test
    fun `an agent without a chain shows no chain section`() {
        render(AgentEditorUiState())

        composeRule.onNodeWithText("Chain Agents", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a remote agent hides the model, tools and caller settings`() {
        val travel = A2aAgentOption("travel", "Travel desk")
        render(
            chained.copy(isCallerSettingsSupported = true),
            runtime = AgentRuntimeView(options = listOf(travel), picked = travel, showsLocalSettings = false),
        )

        composeRule.onNodeWithText("Travel desk").assertExists()
        composeRule.onNodeWithText("Tools & Actions").assertDoesNotExist()
        composeRule.onNodeWithText("Chain Agents (2)").assertDoesNotExist()
        composeRule.onNodeWithText("People who use this agent may").assertDoesNotExist()
    }

    @Test
    fun `the memory choice replaces the raw memory tool row`() {
        render(AgentEditorUiState(isMemoryOffered = true, selectedTools = listOf("memory")))

        composeRule.onNodeWithText("Read and update").assertIsSelected()
        composeRule.onNodeWithText("memory").assertDoesNotExist()
    }
}
