package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.util.ContentGroup
import com.garfiec.librechat.feature.chat.util.IndexedContentPart
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivityGroupRenderTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun tool(
        id: String,
        name: String,
        output: String = "ok",
        status: RunStepStatus? = null,
    ) = MessageContentPart(
        type = ContentType.TOOL_CALL,
        toolCall = AgentToolCall(id = id, name = name, output = output, runStepStatus = status),
    )

    private fun think(text: String) = MessageContentPart(type = ContentType.THINK, think = text)

    private fun group(parts: List<MessageContentPart>, completed: Boolean = true) = ContentGroup.Activity(
        key = "g",
        entries = parts.mapIndexed { index, part -> IndexedContentPart(index, part) },
        labelText = "",
        labelFailed = false,
        labelPartial = false,
        toolCount = parts.count { it.type == ContentType.TOOL_CALL },
        completed = completed,
    )

    @Test
    fun aCompletedGroupStartsCollapsedAndOpensOnTap() {
        val group = group(listOf(tool("c1", "execute_code"), tool("c2", "execute_code")))
        composeRule.setContent { Show(group) }

        composeRule.onNodeWithText("Ran 2 actions").assertExists()
        composeRule.onNodeWithText("Steps").assertDoesNotExist()

        composeRule.onNodeWithText("Ran 2 actions").performClick()
        composeRule.onNodeWithText("Steps").assertExists()
    }

    @Test
    fun turningOffCollapseActionsStartsTheGroupExpanded() {
        val group = group(listOf(tool("c1", "execute_code"), tool("c2", "execute_code")))
        composeRule.setContent { Show(group, collapseActions = false) }

        composeRule.onNodeWithText("Steps").assertExists()
    }

    @Test
    fun aReasoningOnlyGroupUsesTheThinkingHeader() {
        composeRule.setContent { Show(group(listOf(think("Planning")))) }

        composeRule.onNodeWithText("Thinking").assertExists()
        composeRule.onNodeWithText("Steps").assertDoesNotExist()
    }

    @Test
    fun aSettledGroupWithEmptyOutputUsesPastTenseHeader() {
        val group = group(
            listOf(tool("c1", "execute_code", output = ""), tool("c2", "execute_code")),
            completed = false,
        )
        composeRule.setContent { Show(group, settled = true) }

        composeRule.onNodeWithText("Ran 2 actions").assertExists()
    }

    @Test
    fun codeGroupHeadersFollowOutcome() {
        val failed = group(
            listOf(tool("c1", "execute_code", output = "Error: boom", status = RunStepStatus.FAILED)),
            completed = false,
        )
        val done = group(listOf(tool("c2", "execute_code")))
        composeRule.setContent {
            LibreChatTheme {
                Column {
                    ActivityGroupView(failed, stateKey = "failed")
                    ActivityGroupView(done, stateKey = "done")
                }
            }
        }

        composeRule.onNodeWithText("Failed: Code").assertExists()
        composeRule.onNodeWithText("Ran Code").assertExists()
    }

    @Test
    fun aLiveGroupStartsCollapsedShowingItsCurrentActionAndOpensOnTap() {
        val group = group(listOf(tool("c1", "execute_code")), completed = false)
        composeRule.setContent {
            Show(group, settled = false, live = true, liveHeader = "Running Code")
        }

        composeRule.onNodeWithText("Running Code").assertExists()
        composeRule.onNodeWithText("Steps").assertDoesNotExist()

        composeRule.onNodeWithText("Running Code").performClick()
        composeRule.onNodeWithText("Steps").assertExists()
    }

    @Test
    fun liveHeaderNamesTheActionCurrentlyRunning() {
        val runningAfterDone = listOf(
            ActiveToolCall(id = "c1", name = "web_search", isComplete = true, output = "done"),
            ActiveToolCall(id = "c2", name = "execute_code"),
        )
        val withIntent = listOf(
            ActiveToolCall(
                id = "c3",
                name = "web_search",
                input = """{"intent":"Checking the release notes"}""",
            ),
        )
        val failed = listOf(
            ActiveToolCall(id = "c4", name = "execute_code", isComplete = true, closedStatus = RunStepStatus.FAILED),
        )
        composeRule.setContent {
            LibreChatTheme {
                Column {
                    Text(liveActivityHeader(emptyList(), thinking = "Planning the change").orEmpty())
                    Text(liveActivityHeader(runningAfterDone).orEmpty())
                    Text(liveActivityHeader(withIntent).orEmpty())
                    Text(liveActivityHeader(failed).orEmpty())
                }
            }
        }

        composeRule.onNodeWithText("Thinking").assertExists()
        composeRule.onNodeWithText("Running Code").assertExists()
        composeRule.onNodeWithText("Checking the release notes").assertExists()
        composeRule.onNodeWithText("Failed: Code").assertExists()
    }

    @Test
    fun aLiveGroupCarriesTheThinkingBeforeItsActions() {
        val calls = listOf(ActiveToolCall(id = "c1", name = "execute_code", isComplete = true, output = "ok"))
        composeRule.setContent {
            CompositionLocalProvider(
                LocalParsedMarkdownCache provides remember { ParsedMarkdownCache() },
                LocalImmediateMarkdown provides true,
            ) {
                LibreChatTheme {
                    LiveActivityGroup(
                        calls = calls,
                        stateKey = "live",
                        thinking = "Planning the change",
                    )
                }
            }
        }

        composeRule.onNodeWithText("Ran Code").assertExists()
        composeRule.onNodeWithText("Planning the change").assertDoesNotExist()

        composeRule.onNodeWithText("Ran Code").performClick()
        composeRule.onNodeWithText("Thinking").assertExists()
        composeRule.onNodeWithText("Thinking").performClick()
        composeRule.onNodeWithText("Planning the change", substring = true).assertExists()
    }

    @Test
    fun thinkingOpenByDefaultExpandsTheThinkingRowOnlyAfterOpeningTheGroup() {
        val calls = listOf(ActiveToolCall(id = "c1", name = "execute_code", isComplete = true, output = "ok"))
        composeRule.setContent {
            CompositionLocalProvider(
                LocalParsedMarkdownCache provides remember { ParsedMarkdownCache() },
                LocalImmediateMarkdown provides true,
                LocalThinkingOpenByDefault provides true,
            ) {
                LibreChatTheme {
                    LiveActivityGroup(
                        calls = calls,
                        stateKey = "live-thinking-open",
                        thinking = "Planning the change",
                    )
                }
            }
        }

        composeRule.onNodeWithText("Ran Code").assertExists()
        composeRule.onNodeWithText("Thinking").assertDoesNotExist()

        composeRule.onNodeWithText("Ran Code").performClick()
        composeRule.onNodeWithText("Thinking").assertExists()
        composeRule.onNodeWithText("Planning the change", substring = true).assertExists()
    }

    @Test
    fun liveOutcomeCountsFailedAndCancelledCalls() {
        val calls = listOf(
            ActiveToolCall(id = "c1", name = "execute_code", isComplete = true, closedStatus = RunStepStatus.FAILED),
            ActiveToolCall(id = "c2", name = "execute_code", isComplete = true, closedStatus = RunStepStatus.CANCELLED),
            ActiveToolCall(id = "c3", name = "execute_code", isComplete = true),
        )

        val outcome = liveActivityOutcome(calls)

        assertEquals(1, outcome.failed)
        assertEquals(1, outcome.cancelled)
        assertEquals(3, outcome.total)
    }

    @Composable
    private fun Show(
        group: ContentGroup.Activity,
        collapseActions: Boolean = true,
        settled: Boolean = group.completed,
        live: Boolean = false,
        liveHeader: String? = null,
    ) {
        LibreChatTheme {
            CompositionLocalProvider(LocalCollapseActionsByDefault provides collapseActions) {
                ActivityGroupView(
                    group,
                    stateKey = "test",
                    settled = settled,
                    live = live,
                    liveHeader = liveHeader,
                )
            }
        }
    }

    @Composable
    private fun ActivityGroupView(
        group: ContentGroup.Activity,
        stateKey: String,
        settled: Boolean = group.completed,
        live: Boolean = false,
        liveHeader: String? = null,
    ) {
        ActivityGroup(
            group = group,
            outcome = activityGroupOutcome(group, emptyList()),
            stateKey = stateKey,
            settled = settled,
            live = live,
            liveHeader = liveHeader,
            body = { Text("Steps") },
        )
    }
}
