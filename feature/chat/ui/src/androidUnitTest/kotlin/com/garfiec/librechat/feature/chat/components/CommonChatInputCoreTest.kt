package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.endpoint.EndpointDispatch
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.glass.GlassFlare
import com.garfiec.librechat.core.ui.glass.drawInsetOutlineStroke
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.veil.LocalComposerFlare
import com.garfiec.librechat.feature.chat.viewmodel.ModelChoice
import com.garfiec.librechat.feature.chat.viewmodel.QueuedMessage
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w900dp-h500dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommonChatInputCoreTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** Draws the composer where its queued row takes all the height, as in landscape over the keyboard. */
    private fun drawSqueezedComposer(style: UiStyle, isTemporaryChat: Boolean = false, flare: GlassFlare? = null) {
        val queued = QueuedMessage(
            localId = "q1",
            text = "a queued follow-up",
            choice = ModelChoice.Raw("openAI", "gpt"),
            dispatch = EndpointDispatch("openAI", null, null),
        )
        composeRule.setContent {
            LibreChatTheme(uiStyle = style) {
                CompositionLocalProvider(LocalComposerFlare provides flare) {
                    Box(Modifier.width(700.dp).height(60.dp).testTag(OUTER)) {
                        CommonChatInputCore(
                            state = ChatInputState(
                                inputText = "typing the next one",
                                isStreaming = true,
                                isRecording = false,
                                isTranscribing = false,
                                chrome = ComposerChrome(queuedMessages = listOf(queued)),
                                selectedModelDisplay = null,
                                isCodeInterpreterAvailable = false,
                                canQueue = true,
                            ),
                            onSend = {},
                            onStop = {},
                            isTemporaryChat = isTemporaryChat,
                        ) { Text("typing the next one") }
                    }
                }
            }
        }
        assertWithMessage("composer height in px").that(heightPx("composer")).isEqualTo(0)
        composeRule.onNodeWithTag(OUTER).captureToImage()
    }

    private fun heightPx(tag: String): Int =
        composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().size.height

    @Test
    fun squeezedMaterialComposerDraws() = drawSqueezedComposer(UiStyle.MATERIAL)

    @Test
    fun squeezedGlassTemporaryChatComposerDraws() = drawSqueezedComposer(UiStyle.LIQUID_GLASS, isTemporaryChat = true)

    @Test
    fun squeezedGlassComposerDrawsDuringItsFlare() =
        drawSqueezedComposer(UiStyle.LIQUID_GLASS, flare = GlassFlare(Color.Red) { 1f })

    @Test
    fun insetOutlineStrokeSkipsOnlyNodesThinnerThanTheStroke() {
        val outlined = Modifier.width(100.dp).drawBehind {
            drawInsetOutlineStroke(RoundedCornerShape(28.dp), Color.Red, 1.dp.toPx())
        }
        composeRule.setContent {
            Column(Modifier.testTag(OUTER)) {
                Box(outlined.height(0.5.dp).testTag("thin"))
                Box(outlined.height(48.dp).testTag("normal"))
            }
        }
        val thinPx = heightPx("thin")
        assertThat(thinPx).isGreaterThan(0)
        assertThat(thinPx.toFloat()).isLessThan(with(composeRule.density) { 1.dp.toPx() })

        val pixels = composeRule.onNodeWithTag(OUTER).captureToImage().toPixelMap()

        assertWithMessage("top edge of the 48dp node").that(pixels[pixels.width / 2, thinPx]).isEqualTo(Color.Red)
    }

    private companion object {
        const val OUTER = "outer"
    }
}
