package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatInputDuringRunMenuTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var streaming by mutableStateOf(false)
    private var steers = 0

    private fun setComposer(isStreaming: Boolean, width: Dp = 400.dp) {
        streaming = isStreaming
        composeRule.setContent {
            Box(Modifier.width(width)) {
                ChatInput(
                    inputText = "hello",
                    isStreaming = streaming,
                    onInputChange = {},
                    onSend = {},
                    onStop = {},
                    onOpenTools = {},
                    canQueue = true,
                    canSteer = true,
                    onSteer = { steers++ },
                )
            }
        }
    }

    private fun assertOpenMenuClosesWhenTheRunEnds(width: Dp) {
        setComposer(isStreaming = true, width = width)
        composeRule.onNodeWithContentDescription(MENU).performClick()
        composeRule.onNodeWithText(STEER).assertIsDisplayed()

        streaming = false
        composeRule.waitForIdle()

        composeRule.onNodeWithText(STEER).assertDoesNotExist()
    }

    @Test
    fun noDuringRunMenuWhileNoReplyIsRunning() {
        setComposer(isStreaming = false)

        composeRule.onNodeWithContentDescription("Send message").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(MENU).assertDoesNotExist()
    }

    @Test
    fun compactMenuLeftOpenClosesWhenTheRunEnds() = assertOpenMenuClosesWhenTheRunEnds(width = 320.dp)

    @Test
    fun wideMenuLeftOpenClosesWhenTheRunEnds() = assertOpenMenuClosesWhenTheRunEnds(width = 400.dp)

    @Test
    fun steerFromTheMenuWhileStreaming() {
        setComposer(isStreaming = true)

        composeRule.onNodeWithContentDescription(MENU).performClick()
        composeRule.onNodeWithText(STEER).performClick()

        composeRule.runOnIdle { assertThat(steers).isEqualTo(1) }
    }

    private companion object {
        const val MENU = "Choose what sending does now"
        const val STEER = "Steer this reply"
    }
}
