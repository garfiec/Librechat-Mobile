package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.preferences.InlineArtifactPrefs
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.artifact.LocalInlineArtifactPrefs
import com.garfiec.librechat.feature.chat.components.artifact.LocalMermaidRenderCache
import com.garfiec.librechat.feature.chat.components.artifact.LocalOpenArtifact
import com.garfiec.librechat.feature.chat.components.artifact.MermaidRenderCache
import com.garfiec.librechat.feature.chat.components.artifact.mermaidCacheKey
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageBubbleTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aTapOnAMessageDismissesTheKeyboard() {
        focusComposerOver(THREAD)

        composeRule.onNodeWithText(LAST_TEXT).performClick()

        composeRule.onNodeWithTag(COMPOSER).assertIsNotFocused()
    }

    /** The thinking card's header toggles it, consuming the tap before the bubble row sees it. */
    @Test
    fun aTapOnAThinkingHeaderDismissesTheKeyboard() {
        focusComposerOver(THREAD_WITH_THINKING)

        composeRule.onNodeWithText("Thinking").performClick()

        composeRule.onNodeWithTag(COMPOSER).assertIsNotFocused()
    }

    @Test
    fun aReplySavedWithAKeyErrorReadsAsTheKeyErrorWithAnAddKeyAction() {
        var opened: String? = null
        showThread(KEY_ERROR_THREAD, UserKeyErrors(OPENAI_USER_PROVIDED, emptyList()) { opened = it })

        composeRule.onNodeWithText("No key found for OpenAI. Please provide a key and try again.").assertExists()
        composeRule.onAllNodesWithText(KEY_ERROR_JSON).assertCountEquals(0)
        composeRule.onNodeWithText("Add key").performClick()
        assertThat(opened).isEqualTo("openAI")
    }

    /** The shared-chat viewer: someone else's key, nothing to add. */
    @Test
    fun aKeyErrorWithNoKeyHostReadsGenericallyWithNoAction() {
        showThread(KEY_ERROR_THREAD, userKeyErrors = null)

        composeRule.onNodeWithText("No key found. Please provide a key and try again.").assertExists()
        composeRule.onAllNodesWithText("Add key").assertCountEquals(0)
    }

    @Test
    fun aHandoffToAnUnlistedAgentReadsAgentNeverTheId() {
        showThread(HANDOFF_THREAD, userKeyErrors = null)

        composeRule.onAllNodesWithText(HANDOFF_TARGET, substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(HANDOFF_TARGET, substring = true).assertCountEquals(0)
        composeRule.onNodeWithText("Agent").assertExists()
    }

    @Test
    fun aHandoffCardNamesTheTargetAgent() {
        showThread(HANDOFF_THREAD, userKeyErrors = null, agentNames = mapOf(HANDOFF_TARGET to "Booking Agent"))

        composeRule.onNodeWithText("Booking Agent").assertExists()
        composeRule.onNodeWithContentDescription("Agent handoff from unknown to Booking Agent").assertExists()
        composeRule.onAllNodesWithText(HANDOFF_TARGET, substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(HANDOFF_TARGET, substring = true).assertCountEquals(0)
    }

    @Test
    fun anExecuteNamedMcpToolKeepsTheGenericCardWithItsNameAndArgs() {
        showThread(SQL_TOOL_THREAD, userKeyErrors = null)

        composeRule.onNodeWithContentDescription("Expand tool call $SQL_TOOL").performClick()
        composeRule.onNodeWithText("Input:").assertExists()
        composeRule.onNodeWithText("SELECT count(*) FROM users", substring = true).assertExists()
    }

    @Test
    fun aLogNamedToolKeepsTheGenericCardWithItsArgsAndFailure() {
        showThread(BLOG_TOOL_THREAD, userKeyErrors = null)

        composeRule.onNodeWithContentDescription("Failed").assertExists()
        composeRule.onNodeWithContentDescription("Expand tool call $BLOG_TOOL").performClick()
        composeRule.onNodeWithText("Input:").assertExists()
    }

    @Test
    fun aSavedAgentToolCallShowsItsInput() {
        showThread(LOOKUP_TOOL_THREAD, userKeyErrors = null)

        composeRule.onNodeWithContentDescription("Expand tool call lookup").performClick()
        composeRule.onNodeWithText("Input:").assertExists()
    }

    /** The web view of an inline preview takes its own taps, so only a card beside it opens the artifact. */
    @Test
    fun anInlineArtifactKeepsACardThatOpensIt() {
        var opened: String? = null
        val drawn = InlineArtifactRenderer(drawsWebGl = true) { _, _, _, _, header, _ -> header?.invoke() }
        composeRule.setContent {
            CompositionLocalProvider(
                LocalInlineArtifactPrefs provides InlineArtifactPrefs(html = true),
                LocalChatContentRenderers provides ChatContentRenderers(inlineArtifact = drawn),
                LocalOpenArtifact provides { artifact, _ -> opened = artifact.title },
            ) {
                LibreChatTheme {
                    TextContentPart(":::artifact{identifier=\"a\" type=\"text/html\" title=\"Chart page\"}\n<p>x</p>\n:::")
                }
            }
        }

        composeRule.onNodeWithText("Chart page").performClick()
        assertThat(opened).isEqualTo("Chart page")
    }

    private fun showThread(
        thread: List<Message>,
        userKeyErrors: UserKeyErrors?,
        agentNames: Map<String, String> = emptyMap(),
    ) {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalParsedMarkdownCache provides remember { ParsedMarkdownCache() },
                LocalUserKeyErrors provides userKeyErrors,
                LocalAgentNames provides agentNames,
            ) {
                LibreChatTheme {
                    MessageList(
                        displayMessages = buildActiveMessagePath(thread),
                        isStreaming = false,
                        streamingContent = { "" },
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

    /** Under the app root's `clearFocusOnTap`, as in the app, which never sees a tap the thread consumes. */
    private fun focusComposerOver(thread: List<Message>) {
        composeRule.setContent {
            CompositionLocalProvider(LocalParsedMarkdownCache provides remember { ParsedMarkdownCache() }) {
                LibreChatTheme {
                    Column(Modifier.fillMaxSize().clearFocusOnTap()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            MessageList(
                                displayMessages = buildActiveMessagePath(thread),
                                isStreaming = false,
                                streamingContent = { "" },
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
                        TextField(value = "", onValueChange = {}, modifier = Modifier.testTag(COMPOSER))
                    }
                }
            }
        }
        composeRule.onNodeWithTag(COMPOSER).performClick()
        composeRule.onNodeWithTag(COMPOSER).assertIsFocused()
    }

    private companion object {
        const val COMPOSER = "composer"
        const val LAST_TEXT = "The second turn of the conversation."

        /** Chained by parent: the list keys items by tree parent, so a flat thread repeats a key. */
        val THREAD = listOf(
            Message(
                messageId = "m1",
                conversationId = "c",
                text = "The first turn of the conversation.",
                isCreatedByUser = true,
                sender = "User",
            ),
            Message(
                messageId = "m2",
                conversationId = "c",
                parentMessageId = "m1",
                text = LAST_TEXT,
                isCreatedByUser = false,
                sender = "TestBot",
            ),
        )

        const val KEY_ERROR_JSON = """{"type":"no_user_key"}"""
        val OPENAI_USER_PROVIDED = mapOf("openAI" to EndpointConfig(userProvide = true))

        /** As the server saves a send its key check refused: `error`, no content, the payload as text. */
        val KEY_ERROR_THREAD = THREAD.take(1) + THREAD[1].copy(
            text = KEY_ERROR_JSON,
            error = true,
            endpoint = "openAI",
            model = "gpt-4o-mini",
        )

        const val HANDOFF_TARGET = "agent_B1"

        val HANDOFF_THREAD = THREAD.take(1) + THREAD[1].copy(
            content = listOf(
                MessageContentPart(
                    type = ContentType.TOOL_CALL,
                    toolCall = AgentToolCall(id = "call_1", name = "lc_transfer_to_$HANDOFF_TARGET"),
                ),
                MessageContentPart(type = ContentType.TEXT, text = LAST_TEXT),
            ),
        )

        const val SQL_TOOL = "execute_sql_mcp_postgres"
        const val BLOG_TOOL = "getBlogPosts_action_blog---example---com"

        fun toolThread(call: AgentToolCall) = THREAD.take(1) + THREAD[1].copy(
            content = listOf(
                MessageContentPart(type = ContentType.TOOL_CALL, toolCall = call),
                MessageContentPart(type = ContentType.TEXT, text = LAST_TEXT),
            ),
        )

        val SQL_TOOL_THREAD = toolThread(
            AgentToolCall(
                id = "call_sql",
                name = SQL_TOOL,
                args = JsonPrimitive("""{"sql":"SELECT count(*) FROM users"}"""),
                output = "42",
                runStepStatus = RunStepStatus.COMPLETED,
            ),
        )

        val BLOG_TOOL_THREAD = toolThread(
            AgentToolCall(
                id = "call_blog",
                name = BLOG_TOOL,
                args = JsonPrimitive("""{"limit":5}"""),
                output = "Error: 500 upstream",
                runStepStatus = RunStepStatus.FAILED,
            ),
        )

        val LOOKUP_TOOL_THREAD = toolThread(
            AgentToolCall(id = "call_lookup", name = "lookup", args = JsonPrimitive("""{"q":"oauth"}"""), output = "found"),
        )

        val THREAD_WITH_THINKING = THREAD.take(1) + THREAD[1].copy(
            content = listOf(
                MessageContentPart(type = ContentType.THINK, think = "Weighing the options."),
                MessageContentPart(type = ContentType.TEXT, text = LAST_TEXT),
            ),
        )
    }

    @Test
    fun aDrawnFlowchartKeepsItsCard() {
        var opened: String? = null
        val source = "graph TD\nA-->B"
        val cache = MermaidRenderCache().apply {
            listOf(true, false).forEach { put(mermaidCacheKey(source, it), "<svg viewBox=\"0 0 10 10\"/>") }
        }
        composeRule.setContent {
            CompositionLocalProvider(
                LocalInlineArtifactPrefs provides InlineArtifactPrefs(mermaid = true),
                LocalMermaidRenderCache provides cache,
                LocalOpenArtifact provides { artifact, _ -> opened = artifact.title },
            ) {
                LibreChatTheme {
                    TextContentPart(":::artifact{identifier=\"a\" type=\"application/vnd.mermaid\" title=\"Flow\"}\n$source\n:::")
                }
            }
        }

        composeRule.onNodeWithText("Flow").performClick()
        assertThat(opened).isEqualTo("Flow")
    }

    /** A group's own calls have the card that opens beside the group; a subagent's have no other. */
    @Test
    fun anArtifactMadeInASubagentsActivityOpensFromItsCard() {
        val opened = mutableListOf<String>()
        fun call(id: String, title: String) = MessageContentPart(
            type = ContentType.TOOL_CALL,
            toolCall = AgentToolCall(
                id = id,
                name = "create_artifact",
                output = """{"artifact_id":"$id","version":1,"kind":"html","title":"$title"}""",
            ),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalOpenLibraryArtifact provides { id, _ -> opened += id }) {
                LibreChatTheme {
                    Column {
                        ContentPartDispatcher(part = call("grouped", "Plan"), hideAttachments = true)
                        ContentPartDispatcher(part = call("nested", "Map"), hideAttachments = true, allowSubagentCard = false)
                    }
                }
            }
        }

        composeRule.onNodeWithText("Plan", substring = true).performClick()
        composeRule.onNodeWithText("Map", substring = true).performClick()
        assertThat(opened).containsExactly("nested")
    }
}
