package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.garfiec.librechat.feature.chat.viewmodel.SubagentTrace
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A create or update says it is under way only while it is; after that it says how it ended. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryArtifactCallCardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val args = """{"title":"Harbour guide"}"""
    private val answered = """{"artifact_id":"a1","version":3,"kind":"html","title":"Harbour guide"}"""

    private fun show(content: @Composable () -> Unit) =
        composeRule.setContent { LibreChatTheme { Column { content() } } }

    private fun part(
        name: String = "create_artifact",
        input: String? = args,
        output: String? = null,
        status: RunStepStatus? = null,
        id: String = "c1",
    ) = MessageContentPart(
        type = ContentType.TOOL_CALL,
        toolCall = AgentToolCall(id = id, name = name, args = input?.let(::JsonPrimitive), output = output, runStepStatus = status),
    )

    private fun saved(vararg parts: MessageContentPart) = show { parts.forEach { ContentPartDispatcher(part = it) } }

    private fun live(status: RunStepStatus? = null, output: String? = null, name: String = "create_artifact") = show {
        StreamingToolCallCard(
            ActiveToolCall(
                id = "c1",
                name = name,
                input = args,
                output = output,
                isComplete = status != null || output != null,
                closedStatus = status,
            ),
        )
    }

    private fun assertShows(vararg texts: String) = texts.forEach { composeRule.onNodeWithText(it).assertExists() }

    private fun assertNothingUnderWay() {
        composeRule.onAllNodesWithText("Creating", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("Updating", substring = true).assertCountEquals(0)
    }

    @Test
    fun `a running call keeps its progress`() {
        live()

        assertShows("Creating Harbour guide")
        composeRule.onNodeWithText("Stopped").assertDoesNotExist()
    }

    @Test
    fun `a call stopped while streaming says so`() {
        live(RunStepStatus.CANCELLED)

        assertShows("Harbour guide", "Stopped")
        assertNothingUnderWay()
    }

    @Test
    fun `a live update that failed says so`() {
        live(RunStepStatus.FAILED, name = "update_artifact")

        assertShows("Harbour guide", "Failed")
        assertNothingUnderWay()
    }

    @Test
    fun `a saved call with neither a status nor an output was stopped`() {
        saved(part())

        assertShows("Harbour guide", "Stopped")
        assertNothingUnderWay()
    }

    @Test
    fun `a call that answered keeps its result whatever its status`() {
        saved(part(output = answered, status = RunStepStatus.CANCELLED))

        assertShows("Created Harbour guide", "Version 3")
        composeRule.onNodeWithText("Stopped").assertDoesNotExist()
    }

    @Test
    fun `an error output without a status failed`() {
        saved(part(output = "Error: tool call failed: timeout"))

        assertShows("Harbour guide", "Failed")
    }

    @Test
    fun `a refused save keeps its reason and is not under way`() {
        saved(part(output = """{"saved":false,"error":{"code":"build_failed"}}"""))

        assertShows("Harbour guide", "not saved, it does not build")
        assertNothingUnderWay()
    }

    @Test
    fun `a read the server refused failed`() {
        saved(
            part(
                name = "read_artifact",
                input = """{"artifact_id":"a1"}""",
                output = """{"error":{"code":"not_found"}}""",
                status = RunStepStatus.COMPLETED,
            ),
        )

        assertShows("Read Artifact", "Failed")
    }

    @Test
    fun `an update without a title is named by what it was for`() {
        saved(part(name = "update_artifact", input = """{"artifact_id":"a1"}"""))

        assertShows("Update Artifact", "Stopped")
    }

    @Test
    fun `each call of a message says how it ended itself`() {
        saved(
            part(id = "c1", output = answered),
            part(id = "c2", input = """{"title":"Tide table"}""", status = RunStepStatus.FAILED),
            part(id = "c3", input = """{"title":"Ferry prices"}""", name = "update_artifact"),
        )

        assertShows("Created Harbour guide", "Tide table", "Failed", "Ferry prices", "Stopped")
        assertNothingUnderWay()
    }

    @Test
    fun `a step of a group says how it ended`() {
        show {
            ContentPartDispatcher(part = part(id = "c1", output = answered), hideAttachments = true)
            ContentPartDispatcher(part = part(id = "c2", input = """{"title":"Tide table"}"""), hideAttachments = true)
            ContentPartDispatcher(
                part = part(id = "c3", input = """{"title":"Ferry prices"}""", status = RunStepStatus.FAILED),
                hideAttachments = true,
            )
        }

        assertShows("Created Harbour guide", "Version 3", "Tide table", "Stopped", "Ferry prices", "Failed")
        assertNothingUnderWay()
    }

    @Test
    fun `in a shared chat a stopped call says so`() {
        saved(part(input = "{}", output = """{"shared":false,"outcome":"stopped","note":"n"}"""))

        assertShows("Create Artifact", "Stopped")
        composeRule.onNodeWithText("Not shared with this chat").assertDoesNotExist()
    }

    @Test
    fun `in a shared chat a call that failed without an output reads as in the owner's chat`() {
        saved(part(input = "{}", output = """{"shared":false,"outcome":"stopped","note":"n"}""", status = RunStepStatus.FAILED))

        assertShows("Create Artifact", "Failed")
        composeRule.onNodeWithText("Stopped").assertDoesNotExist()
    }

    @Test
    fun `in a shared chat a call stopped with an error text reads as in the owner's chat`() {
        saved(part(input = "{}", output = """{"shared":false,"outcome":"unknown","note":"n"}""", status = RunStepStatus.CANCELLED))

        assertShows("Create Artifact", "Stopped")
        composeRule.onNodeWithText("Failed").assertDoesNotExist()
    }

    @Test
    fun `a call in a subagent that still works keeps its progress`() {
        show {
            SubagentTraceCard(
                persistedParts = null,
                liveTrace = SubagentTrace(parentToolCallId = "p1", parts = listOf(part())),
            )
        }
        composeRule.onNodeWithContentDescription("Expand", substring = true, useUnmergedTree = false).performClick()

        assertShows("Creating Harbour guide")
    }
}
