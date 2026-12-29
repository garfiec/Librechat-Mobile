package com.garfiec.librechat.feature.chat.components

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.garfiec.librechat.core.common.ChatLayoutConstants
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamingMessageBubbleTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun liveToolActivitySitsBeforeTheAnswerInThreadLayout() {
        assertToolBeforeAnswer(ChatLayoutConstants.THREAD)
    }

    @Test
    fun liveToolActivitySitsBeforeTheAnswerInTwoSidedLayout() {
        assertToolBeforeAnswer(ChatLayoutConstants.TWO_SIDED)
    }

    private fun assertToolBeforeAnswer(layout: String) {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalParsedMarkdownCache provides remember { ParsedMarkdownCache() },
                LocalImmediateMarkdown provides true,
            ) {
                LibreChatTheme {
                    StreamingMessageBubble(
                        streamingContent = "Answer",
                        senderName = "Assistant",
                        avatar = null,
                        chatLayoutStyle = layout,
                        toolActivity = { Text("Running Code") },
                    )
                }
            }
        }

        val toolTop = composeRule.onNodeWithText("Running Code").fetchSemanticsNode().boundsInRoot.top
        val answerTop = composeRule.onNodeWithText("Answer", substring = true).fetchSemanticsNode().boundsInRoot.top

        assertTrue(toolTop < answerTop)
    }
}
