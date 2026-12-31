package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.AttachmentFileActions
import com.garfiec.librechat.feature.chat.components.ChatContentRenderers
import com.garfiec.librechat.feature.chat.components.LocalArtifactFileActions
import com.garfiec.librechat.feature.chat.components.LocalChatContentRenderers
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ArtifactViewerMenuTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val place = ArtifactPlace("c1", "m1", 0, listOf(":::artifact"))
    private val page = Artifact("a", "text/html", "Pier", "html", "<p>a</p>", place = place)
    private val diagram = Artifact("d", "application/vnd.mermaid", "Pier", null, "graph TD; A-->B", place = place)
    private val export = DiagramExport()
    private val done = mutableListOf<String>()
    private var fileActions: AttachmentFileActions? = null
    private var pages = 0
    private var openPages = 0

    @Composable
    private fun Preview() = DisposableEffect(Unit) {
        pages++
        openPages++
        onDispose { openPages-- }
    }

    private fun show(artifact: Artifact, fontScale: Float = 1f) = composeRule.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, fontScale),
            LocalChatContentRenderers provides ChatContentRenderers(
                artifactPreview = { _, _, _, modifier, _ -> Box(modifier) { Preview() } },
                shareArtifact = { done += "share" },
            ),
            LocalAddArtifactToHomeScreen provides { done += "home" },
            LocalDiagramExport provides export,
            LocalArtifactFileActions provides fileActions,
            LocalEditArtifact provides { edited, _ -> done += "edit ${edited.title}" },
        ) {
            LibreChatTheme { ArtifactViewer(artifact, listOf(artifact), inSheet = false, onClose = {}, onExpand = {}) }
        }
    }

    private fun openMenu() = composeRule.onNodeWithContentDescription("More options").performClick()
    private fun click(text: String) = composeRule.onNodeWithText(text).performClick()
    private fun items(): List<String> {
        val hasText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
        return composeRule.onAllNodes(hasClickAction() and hasText and hasAnyAncestor(isPopup())).fetchSemanticsNodes()
            .map { node -> node.config[SemanticsProperties.Text].joinToString(transform = AnnotatedString::text) }
    }

    @Test
    fun theBarHasOneMenuAndFullScreen() {
        show(page)
        for (gone in listOf("Share", "Add to Home screen", "View code")) {
            composeRule.onAllNodesWithContentDescription(gone).fetchSemanticsNodes().let { assertThat(it).isEmpty() }
        }
        composeRule.onNodeWithContentDescription("Fullscreen").assertExists()
        openMenu()
        assertThat(items()).containsExactly("Restart", "Share", "Add to Home screen", "View code").inOrder()
        click("Add to Home screen")
        openMenu()
        click("Share")
        assertThat(done).containsExactly("home", "share").inOrder()
    }

    @Test
    fun restartLoadsANewPage() {
        show(page)
        openMenu()
        click("Restart")
        composeRule.runOnIdle {
            assertThat(pages).isEqualTo(2)
            assertThat(openPages).isEqualTo(1)
        }
    }

    @Test
    fun aDiagramIsSavedOnceItIsDrawn() {
        show(diagram)
        openMenu()
        assertThat(items()).containsExactly("Save as PNG", "Save as SVG", "Share source", "Add to Home screen", "View code").inOrder()
        composeRule.onNodeWithText("Save as PNG").assertIsNotEnabled()
        composeRule.onNodeWithText("Save as SVG").assertIsNotEnabled()

        composeRule.runOnIdle { export.save = { format, title -> done += "$title.${format.extension}" } }
        composeRule.onNodeWithText("Save as PNG").assertIsEnabled()
        click("Save as SVG")
        assertThat(done).containsExactly("Pier.svg")
    }

    @Test
    fun theCodeIsEditedFromAboveIt() {
        show(page, fontScale = 2f)
        composeRule.onNodeWithContentDescription("Edit").assertDoesNotExist()
        openMenu()
        click("View code")
        openMenu()
        assertThat(items()).containsExactly("Share", "Add to Home screen", "View preview").inOrder()
        click("View preview")
        openMenu()
        click("View code")
        composeRule.onNodeWithText("html").assertExists()
        composeRule.onNodeWithContentDescription("Edit").performClick()
        assertThat(done).containsExactly("edit Pier")
        composeRule.runOnIdle { assertThat(pages).isEqualTo(1) }
    }

    @Test
    fun anArtifactWithoutAPlaceOrAnEditorIsNotEdited() {
        show(page.copy(place = null))
        openMenu()
        click("View code")
        composeRule.onNodeWithContentDescription("Edit").assertDoesNotExist()
    }

    @Test
    fun onlyTheFileRowsWaitForADownload() {
        fileActions = AttachmentFileActions(
            download = { { awaitCancellation() } },
            openIn = { { _, _, _ -> } },
            save = { { _, _, _ -> } },
            share = { { _, _, _ -> } },
            view = { { _, _, _ -> } },
            notice = { {} },
            scope = CoroutineScope(Dispatchers.Unconfined),
            fallbackName = "file",
        )
        show(page.copy(source = ArtifactFileSource("f1", null, "pier.html", "text/html"), place = null))
        openMenu()
        click("Share")
        openMenu()
        composeRule.onNodeWithText("Share").assertIsNotEnabled()
        composeRule.onNodeWithText("Add to Home screen").assertIsEnabled()
        click("View code")
        openMenu()
        composeRule.onNodeWithText("View preview").assertExists()
    }
}
