package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The live reply's one activity row, and what it hands to the saved message that replaces it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveActivityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var thinking by mutableStateOf("")
    private var answer by mutableStateOf("")
    private var calls by mutableStateOf(emptyList<ActiveToolCall>())
    private var saved by mutableStateOf<Message?>(null)

    @Test
    fun theRowSaysWhatIsHappeningThenWhatHappened() {
        showReply()
        step {
            thinking = THOUGHT
            calls = listOf(run("c1", done = false))
        }
        composeRule.onNodeWithText("Running code").assertExists()
        composeRule.onAllNodesWithText(THOUGHT).assertCountEquals(0)

        step { calls = listOf(run("c1"), run("c2")) }
        composeRule.onNodeWithText("Thinking").assertExists()

        step { answer = ANSWER }
        composeRule.onNodeWithText("Ran code ×2").assertExists()

        step { saved = savedReply() }
        composeRule.onNodeWithText("Ran code ×2").assertExists()
        composeRule.onAllNodesWithText(THOUGHT).assertCountEquals(0)
    }

    @Test
    fun aThoughtBeingReadStaysOpenAsTheReplyDoesMoreAndWhenItIsSaved() {
        showReply()
        step { thinking = THOUGHT }
        composeRule.onNodeWithText("Weighing the options.").performClick()
        step()
        composeRule.onNodeWithText(SECOND_LINE, substring = true).assertExists()

        step { calls = listOf(run("c1", done = false)) }
        composeRule.onNodeWithText("Running code").assertExists()
        composeRule.onNodeWithText(SECOND_LINE, substring = true).assertExists()

        step {
            calls = listOf(run("c1"))
            answer = ANSWER
        }
        step { saved = savedReply(listOf("c1")) }
        composeRule.onNodeWithText("Ran code").assertExists()
        composeRule.onNodeWithText(SECOND_LINE, substring = true).assertExists()
    }

    @Test
    fun aSearchBeingReadStaysOpenWhenTheReplyDoesMore() {
        showReply()
        step { calls = listOf(search("c1")) }
        // A finished search reads "Reading results" until the reply moves past it.
        step { answer = ANSWER }
        composeRule.onNodeWithText("Searched the web").performClick()
        step()
        composeRule.onNodeWithText(QUERY, substring = true).assertExists()

        step { calls = listOf(search("c1"), run("c2", done = false)) }
        composeRule.onNodeWithText("Running code").assertExists()
        composeRule.onAllNodesWithText(QUERY, substring = true).onFirst().assertExists()
    }

    @Test
    fun onlyALoneArtifactCallLeavesTheWaitingIndicatorToTheReply() {
        val artifact = run("c", done = false).copy(name = "create_artifact")
        assertThat(liveActivityIsBusy(hasThinking = false, listOf(run("c", done = false)), answering = false)).isTrue()
        assertThat(liveActivityIsBusy(hasThinking = false, listOf(artifact), answering = false)).isFalse()
        assertThat(liveActivityIsBusy(hasThinking = true, listOf(artifact), answering = false)).isTrue()
    }

    @Test
    fun theRowAndTheArtifactCallInItAgreeOnHowItEnded() {
        val artifact = artifactCall()
        showReply()
        step { calls = listOf(run("c1"), artifact) }
        composeRule.onAllNodesWithText("1 cancelled").assertCountEquals(0)
        composeRule.onNodeWithText("Create Artifact").performClick()
        step()
        composeRule.onNodeWithText("Creating Harbour guide").assertExists()

        step { calls = listOf(run("c1"), artifact.copy(isComplete = true, closedStatus = RunStepStatus.CANCELLED)) }
        composeRule.onNodeWithText("1 cancelled").assertExists()
        composeRule.onNodeWithText("Harbour guide").assertExists()
        composeRule.onNodeWithText("Stopped").assertExists()

        step { saved = savedArtifactReply(output = null) }
        composeRule.onNodeWithText("1 cancelled").assertExists()
        composeRule.onNodeWithText("Stopped").assertExists()
    }

    @Test
    fun aFoldedArtifactCallSaysHowItEndedInTheRowAlone() {
        saved = savedArtifactReply(output = """{"saved":false,"error":{"code":"build_failed"}}""")
        showReply()
        step()

        composeRule.onNodeWithText("1/2 failed").assertExists()
        composeRule.onAllNodesWithText("Harbour guide").assertCountEquals(0)
    }

    @Test
    fun anArtifactCallShowsHowItEndedWhenActionsAreOpenByDefault() {
        saved = savedArtifactReply(output = """{"saved":false,"error":{"code":"build_failed"}}""")
        showReply(actionsOpen = true)
        step()

        composeRule.onNodeWithText("1/2 failed").assertExists()
        composeRule.onNodeWithText("Harbour guide").assertExists()
        composeRule.onNodeWithText("not saved, it does not build").assertExists()
    }

    @Test
    fun aCallThatWaitsOnTheUserOrIsAResultNeverFolds() {
        assertThat(run("c").foldsWhileLive()).isTrue()
        assertThat(run("c", done = false).copy(authUrl = "https://idp.example.com").foldsWhileLive()).isFalse()
        listOf("subagent", "ask_user_question", "image_gen_oai", "lc_transfer_to_agent_1").forEach { name ->
            assertThat(run("c").copy(name = name).foldsWhileLive()).isFalse()
        }
    }

    /** The clock is stepped by hand: the reply's progress indicators never let Compose go idle. */
    private fun step(change: () -> Unit = {}) {
        composeRule.runOnUiThread(change)
        composeRule.mainClock.advanceTimeBy(STEP_MS)
    }

    private fun run(id: String, done: Boolean = true) = ActiveToolCall(
        id = id,
        name = "execute_code",
        isComplete = done,
        input = if (done) """{"lang":"py","code":"print(1)"}""" else null,
        output = if (done) "1" else null,
    )

    private fun search(id: String) = ActiveToolCall(
        id = id,
        name = "web_search",
        isComplete = true,
        input = """{"query":"$QUERY"}""",
        output = "results",
    )

    private fun artifactCall() =
        ActiveToolCall(id = "c2", name = "create_artifact", input = """{"title":"Harbour guide"}""")

    private fun savedArtifactReply(output: String?) = savedReply().copy(
        content = listOf(
            AgentToolCall(id = "c1", name = "execute_code", output = "1"),
            AgentToolCall(
                id = "c2",
                name = "create_artifact",
                args = JsonPrimitive("""{"title":"Harbour guide"}"""),
                output = output,
            ),
        ).map { MessageContentPart(type = ContentType.TOOL_CALL, toolCall = it) },
    )

    private fun savedReply(callIds: List<String> = listOf("c1", "c2")) = Message(
        messageId = "m2",
        conversationId = "c",
        parentMessageId = "server-m1",
        text = "",
        isCreatedByUser = false,
        sender = "TestBot",
        content = listOf(MessageContentPart(type = ContentType.THINK, think = THOUGHT)) +
            callIds.map {
                MessageContentPart(
                    type = ContentType.TOOL_CALL,
                    toolCall = AgentToolCall(id = it, name = "execute_code", output = "1"),
                )
            } + MessageContentPart(type = ContentType.TEXT, text = ANSWER),
    )

    private fun showReply(actionsOpen: Boolean = false) {
        val sent =
            Message(messageId = "m1", conversationId = "c", text = "Hi", isCreatedByUser = true, sender = "User")
        // The server gives a sent message an id of its own, which arrives with the saved reply.
        val question by derivedStateOf { if (saved == null) sent else sent.copy(messageId = "server-m1") }
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalParsedMarkdownCache provides remember { ParsedMarkdownCache() },
                LocalExpansionStates provides rememberExpansionStates(),
                LocalActionsOpenByDefault provides actionsOpen,
            ) {
                LibreChatTheme {
                    MessageList(
                        displayMessages = buildActiveMessagePath(listOfNotNull(question, saved)),
                        isStreaming = saved == null,
                        streamingContent = { answer },
                        streamingThinking = { thinking },
                        activeToolCalls = calls,
                        onSiblingNavigation = { _, _ -> },
                        onEditMessage = {},
                        onRegenerateMessage = {},
                        onCopyMessage = {},
                        bottomContentPadding = 0.dp,
                        onEditTextChange = {},
                        onEditSave = {},
                        onEditRerun = {},
                        onEditCancel = {},
                    )
                }
            }
        }
    }

    private companion object {
        const val STEP_MS = 1_000L
        const val SECOND_LINE = "The cheaper route is also the faster one."
        const val THOUGHT = "Weighing the options.\n\n$SECOND_LINE"
        const val QUERY = "night trains to Vienna"
        const val ANSWER = "Take the train."
    }
}
