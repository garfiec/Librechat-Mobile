package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Guards the host's premise: whatever shape the artifact takes, its viewer is composed once, so the
 * web view in it (and the page it holds) is never rebuilt by a rotation, fold or expand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w900dp-h800dp")
class ArtifactPresentationHostTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val entry = ArtifactViewerHandoff.Entry(
        artifact = Artifact(identifier = "a", type = "text/html", title = "A", language = null, content = "<p>a</p>"),
        versions = emptyList(),
    )

    @Test
    fun viewer_isComposedOnce_acrossShapes() {
        val state = ArtifactPresentationState<ArtifactViewerHandoff.Entry>()
        var entered = 0
        var left = 0

        composeRule.setContent {
            LibreChatTheme {
                ArtifactPresentationHost(
                    state = state,
                    automatic = true,
                    splitFraction = 0.5f,
                    onSplitFractionChange = {},
                    origin = ArtifactOrigin(),
                    panelScope = { panel -> panel() },
                    viewer = { _, _, modifier ->
                        DisposableEffect(Unit) {
                            entered++
                            onDispose { left++ }
                        }
                        Box(modifier) { Text("viewer") }
                    },
                ) { Text("chat") }
            }
        }

        composeRule.runOnIdle { state.show(entry, opensFull = true) }
        composeRule.waitForIdle()
        // Beside the chat in a 900dp window, then the whole window, then back beside it.
        composeRule.runOnIdle { state.expanded = true }
        composeRule.waitForIdle()
        composeRule.runOnIdle { state.expanded = false }
        composeRule.waitForIdle()

        assertThat(entered).isEqualTo(1)
        assertThat(left).isEqualTo(0)
    }

    @Test
    fun viewer_isComposedOnce_fromSheetToWholeWindow() {
        val state = ArtifactPresentationState<ArtifactViewerHandoff.Entry>()
        var entered = 0

        composeRule.setContent {
            LibreChatTheme {
                ArtifactPresentationHost(
                    state = state,
                    automatic = false,
                    splitFraction = 0.5f,
                    onSplitFractionChange = {},
                    origin = ArtifactOrigin(),
                    panelScope = { panel -> panel() },
                    viewer = { _, _, modifier ->
                        DisposableEffect(Unit) {
                            entered++
                            onDispose {}
                        }
                        Box(modifier) { Text("viewer") }
                    },
                ) { Text("chat") }
            }
        }

        composeRule.runOnIdle { state.show(entry, opensFull = false) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { state.expanded = true }
        composeRule.waitForIdle()
        composeRule.runOnIdle { state.expanded = false }
        composeRule.waitForIdle()

        assertThat(entered).isEqualTo(1)
    }

    @Test
    fun fitted_viewer_ends_at_the_window_bottom_at_half_and_full_height() {
        val state = ArtifactPresentationState<ArtifactViewerHandoff.Entry>()
        var hostHeight = 0
        var fitted: LayoutCoordinates? = null

        composeRule.setContent {
            LibreChatTheme {
                Box(Modifier.fillMaxSize().onGloballyPositioned { hostHeight = it.size.height }) {
                    ArtifactPresentationHost(
                        state = state,
                        automatic = false,
                        splitFraction = 0.5f,
                        onSplitFractionChange = {},
                        origin = ArtifactOrigin(),
                        panelScope = { panel -> panel() },
                        viewer = { _, controls, modifier ->
                            Box(modifier.fitToVisibleHeight(controls)) {
                                Box(Modifier.fillMaxSize().onGloballyPositioned { fitted = it })
                            }
                        },
                    ) { Text("chat") }
                }
            }
        }

        composeRule.runOnIdle { state.show(entry, opensFull = false) }
        composeRule.waitForIdle()
        val halfHeight = composeRule.runOnIdle {
            val bounds = fitted!!.boundsInRoot()
            assertThat(bounds.bottom).isWithin(1f).of(hostHeight.toFloat())
            bounds.height
        }

        composeRule.runOnIdle { state.sheetFull = true }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bounds = fitted!!.boundsInRoot()
            assertThat(bounds.bottom).isWithin(1f).of(hostHeight.toFloat())
            assertThat(bounds.height).isGreaterThan(halfHeight)
        }
    }

    @Test
    fun viewer_opensTheTappedVersion() {
        // Models reuse the identifier and never number a version, so every one is version 1.
        val versions = listOf("first", "second").map {
            Artifact(identifier = "a", type = "text/x-code", title = "A", language = null, content = it)
        }
        var tapped by mutableStateOf(versions[1])

        composeRule.setContent {
            LibreChatTheme {
                ArtifactViewer(artifact = tapped, versions = versions, inSheet = false, onClose = {}, onExpand = null)
            }
        }

        composeRule.onNodeWithText("v2/2").assertExists()
        // Another card tapped while the viewer is open.
        composeRule.runOnIdle { tapped = versions[0] }
        composeRule.onNodeWithText("v1/2").assertExists()
    }

    @Test
    fun viewer_findsAVersionParsedAgain() {
        val versions = listOf("first", "second").map {
            Artifact(identifier = "a", type = "text/x-code", title = "A", language = null, content = it)
        }

        composeRule.setContent {
            LibreChatTheme {
                ArtifactViewer(versions[1].copy(), versions, inSheet = false, onClose = {}, onExpand = null)
            }
        }

        composeRule.onNodeWithText("v2/2").assertExists()
    }
}
