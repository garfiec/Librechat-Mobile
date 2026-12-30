package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.usage.ContextUsage
import com.garfiec.librechat.feature.chat.util.MessageNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Two invariants for the chrome-rate dedupe: streaming churn must be equivalent, and every
 * discrete transition the chrome renders must not be.
 */
class ChatChromeEquivalenceTest {

    /** What `distinctUntilChanged` sees downstream of `map { it.neutralizeStreamingChurn() }`. */
    private fun ChatUiState.chromeEquivalentTo(other: ChatUiState): Boolean =
        neutralizeStreamingChurn() == other.neutralizeStreamingChurn()

    private val streaming = ChatUiState(
        content = MessagesState(
            screenState = ChatScreenState.ACTIVE,
            isStreaming = true,
            streamingContent = "Once upon",
        ),
    )

    private fun ChatUiState.withContent(transform: MessagesState.() -> MessagesState) =
        copy(content = content.transform())

    @Test
    fun `same instance is equivalent`() {
        assertTrue(streaming.chromeEquivalentTo(streaming))
    }

    @Test
    fun `streaming text flush is equivalent`() {
        val next = streaming.withContent { copy(streamingContent = "Once upon a time") }
        assertTrue(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `streaming thinking flush is equivalent`() {
        val next = streaming.withContent { copy(streamingThinking = "Considering the request") }
        assertTrue(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `live activity order updates are equivalent`() {
        val next = streaming.withContent { copy(liveActivity = LiveActivityKind.TOOL) }
        assertTrue(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `streaming summary updates are equivalent`() {
        val next = streaming.withContent { copy(streamingSummary = "Earlier, the user") }
        assertTrue(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `active tool call updates are equivalent`() {
        val next = streaming.withContent {
            copy(activeToolCalls = listOf(ActiveToolCall(id = "t1", name = "web_search")))
        }
        assertTrue(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `sandbox boot flag updates are equivalent`() {
        val next = streaming.withContent { copy(sandboxStartingToolCallIds = setOf("t1")) }
        assertTrue(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `streaming attachment arrival is equivalent`() {
        val next = streaming.withContent {
            copy(streamingAttachments = listOf(Attachment(messageId = "m1")))
        }
        assertTrue(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `comparison pane streaming churn is equivalent`() {
        val base = streaming.copy(comparisonState = ComparisonState(isEnabled = true))
        val next = base.copy(
            comparisonState = base.comparisonState.copy(
                primaryStreamingContent = "left",
                secondaryStreamingContent = "right",
                primaryActiveToolCalls = listOf(ActiveToolCall(id = "t1", name = "web_search")),
                secondaryActiveToolCalls = listOf(ActiveToolCall(id = "t2", name = "execute_code")),
            ),
        )
        assertTrue(base.chromeEquivalentTo(next))
    }

    @Test
    fun `each comparison streaming buffer is individually neutralized`() {
        val base = streaming.copy(comparisonState = ComparisonState(isEnabled = true))
        val toolCall = listOf(ActiveToolCall(id = "t1", name = "web_search"))
        val churns = listOf<(ComparisonState) -> ComparisonState>(
            { it.copy(primaryStreamingContent = "x") },
            { it.copy(secondaryStreamingContent = "x") },
            { it.copy(primaryActiveToolCalls = toolCall) },
            { it.copy(secondaryActiveToolCalls = toolCall) },
        )
        churns.forEach { churn ->
            val next = base.copy(comparisonState = churn(base.comparisonState))
            assertTrue(base.chromeEquivalentTo(next))
        }
    }

    @Test
    fun `isStreaming transition is not equivalent`() {
        val next = streaming.withContent { copy(isStreaming = false, streamingContent = "") }
        assertFalse(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `context usage update is not equivalent`() {
        val next = streaming.withContent {
            copy(contextUsage = ContextUsage(remainingContextTokens = 100_000))
        }
        assertFalse(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `retry info is not equivalent`() {
        val next = streaming.withContent { copy(retryInfo = RetryInfo(attempt = 1, maxAttempts = 3)) }
        assertFalse(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `composer input change is not equivalent`() {
        val next = streaming.copy(composer = ComposerState(inputText = "hi"))
        assertFalse(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `error change is not equivalent`() {
        val next = streaming.copy(error = "boom")
        assertFalse(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `message swap alone is not equivalent`() {
        // finalizeChatDisplay swaps the tree in the same emission that clears streaming.
        val finalized = Message(messageId = "m1", conversationId = "c1")
        val messagesOnly = streaming.withContent { copy(messages = listOf(finalized)) }
        val displayOnly = streaming.withContent {
            copy(
                displayMessages = listOf(
                    MessageNode(
                        message = finalized,
                        children = emptyList(),
                        siblingIndex = 0,
                        siblingCount = 1,
                    ),
                ),
            )
        }
        val branchesOnly = streaming.withContent { copy(activeBranches = mapOf("root" to 1)) }
        assertFalse(streaming.chromeEquivalentTo(messagesOnly))
        assertFalse(streaming.chromeEquivalentTo(displayOnly))
        assertFalse(streaming.chromeEquivalentTo(branchesOnly))
    }

    @Test
    fun `neutralized copy resets churn fields and preserves the rest`() {
        val loud = streaming
            .withContent {
                copy(
                    activeToolCalls = listOf(ActiveToolCall(id = "t1", name = "web_search")),
                    sandboxStartingToolCallIds = setOf("t1"),
                    streamingAttachments = listOf(Attachment(messageId = "m1")),
                    streamingThinking = "Considering",
                )
            }
            .copy(
                comparisonState = ComparisonState(
                    isEnabled = true,
                    primaryStreamingContent = "left",
                    secondaryStreamingContent = "right",
                ),
            )
        val neutral = loud.neutralizeStreamingChurn()
        assertTrue(neutral.streamingContent.isEmpty())
        assertTrue(neutral.streamingThinking.isEmpty())
        assertTrue(neutral.activeToolCalls.isEmpty())
        assertTrue(neutral.sandboxStartingToolCallIds.isEmpty())
        assertTrue(neutral.streamingAttachments.isEmpty())
        assertTrue(neutral.comparisonState.primaryStreamingContent.isEmpty())
        assertTrue(neutral.comparisonState.secondaryStreamingContent.isEmpty())
        assertTrue(neutral.isStreaming)
        assertTrue(neutral.comparisonState.isEnabled)
        assertEquals(ChatScreenState.ACTIVE, neutral.screenState)
    }

    /** The breakdown sheet is chrome: Totals must grow with each live usage event. */
    @Test
    fun `pending usage update is not equivalent`() {
        val next = streaming.withContent {
            copy(
                pendingUsage = com.garfiec.librechat.feature.chat.util.PendingUsage(
                    usage = com.garfiec.librechat.core.model.usage.UsageAmount(input = 10),
                    foldedKeys = setOf("run:1"),
                ),
            )
        }
        assertFalse(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `context totals update is not equivalent`() {
        val next = streaming.withContent {
            copy(
                contextUsageTotals = com.garfiec.librechat.core.model.usage.ContextUsageTotals(
                    branch = com.garfiec.librechat.core.model.usage.UsageAmount(output = 5),
                ),
            )
        }
        assertFalse(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `subagent trace update is not equivalent`() {
        // Feeds the thread via ChatRoot's LocalSubagentProgress.
        val next = streaming.copy(
            subagents = SubagentState(
                subagentProgress = mapOf("tc1" to SubagentTrace(parentToolCallId = "tc1")),
            ),
        )
        assertFalse(streaming.chromeEquivalentTo(next))
    }

    @Test
    fun `navigation and action effect fields are not equivalent`() {
        // ChatScreenEffects keys on these.
        val navigated = streaming.copy(
            conversation = ConversationMetaState(pendingNavigationConversationId = "c1"),
        )
        val forked = streaming.copy(
            actions = ConversationActionsState(forkedConversationId = "c2"),
        )
        assertFalse(streaming.chromeEquivalentTo(navigated))
        assertFalse(streaming.chromeEquivalentTo(forked))
    }

    @Test
    fun `queue and voice changes are not equivalent`() {
        val queued = streaming.copy(queue = QueueState(isQueuePaused = true))
        val recording = streaming.copy(voice = VoiceState(isRecording = true))
        assertFalse(streaming.chromeEquivalentTo(queued))
        assertFalse(streaming.chromeEquivalentTo(recording))
    }

    @Test
    fun `comparison secondary streaming flag transition is not equivalent`() {
        val base = streaming.copy(comparisonState = ComparisonState(isEnabled = true))
        val next = base.copy(
            comparisonState = base.comparisonState.copy(secondaryIsStreaming = true),
        )
        assertFalse(base.chromeEquivalentTo(next))
    }

    @Test
    fun `the thread's split takes out only the text and streamingText carries it`() {
        val toolCall = listOf(ActiveToolCall(id = "t1", name = "web_search"))
        val loud = streaming
            .withContent { copy(streamingThinking = "Considering", activeToolCalls = toolCall) }
            .copy(
                comparisonState = ComparisonState(
                    isEnabled = true,
                    primaryStreamingContent = "left",
                    secondaryStreamingContent = "right",
                ),
            )
        val next = loud.withContent { copy(streamingContent = "Once upon a time") }

        // A flush is invisible to the thread's half...
        assertEquals(loud.withoutStreamingText(), next.withoutStreamingText())
        // ...but a tool call is not: the thread draws it.
        assertEquals(toolCall, loud.withoutStreamingText().activeToolCalls)
        assertEquals(StreamingText("Once upon a time", "Considering", "left", "right"), next.streamingText())
    }
}
