package com.garfiec.librechat.feature.chat.library

import android.graphics.Insets
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryArtifactEditorContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val index = LibraryCodeFile("index.html", 2048)
    private val field = TextFieldState("<h1>\n<p>\n", TextRange.Zero)
    private val done = mutableListOf<String>()
    private val actions = LibraryArtifactEditorActions(
        onPublish = { done += "publish" },
        onPublishOnTop = { done += "on top" },
        onSeeVersion = { done += "see $it" },
        onReplace = { done += "replace" },
        onProblem = { done += "${it.path}:${it.line}" },
        question = LibraryEditorQuestionActions(
            onResume = { done += "resume" },
            onDiscardDraft = { done += "discard draft" },
            onDiscard = { done += "discard" },
            onPublish = { done += "send" },
            onReplace = { done += "agree" },
        ),
    )
    private var state by mutableStateOf(
        LibraryArtifactEditorUiState(version = 3, files = listOf(index), file = index, content = LibraryEditorContent.Text(field)),
    )

    private lateinit var view: View

    private fun show(fontScale: Float = 1f) = composeRule.setContent {
        view = LocalView.current
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            LibreChatTheme { LibraryArtifactEditorContent(state, actions) }
        }
    }

    private fun Dp.toPx() = (value * view.resources.displayMetrics.density).toInt()

    private fun raiseKeyboard(height: Dp) = composeRule.runOnIdle {
        val insets = WindowInsets.Builder()
            .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 24.dp.toPx(), 0, 0))
            .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, height.toPx()))
            .setVisible(WindowInsets.Type.ime(), height > 0.dp)
            .build()
        view.dispatchApplyWindowInsets(insets)
    }

    /** Whether the cursor's line, the last of a long text whose others are empty, has anything drawn in the editor. */
    private fun isLastLineSeen(): Boolean {
        val pixels = editor.captureToImage().toPixelMap()
        val background = pixels[pixels.width - 1, 0]
        return (0 until pixels.height).any { y -> (0 until pixels.width / 2).any { x -> pixels[x, y] != background } }
    }

    private fun click(text: String) = composeRule.onNodeWithText(text).performClick()
    private val editor get() = composeRule.onNodeWithContentDescription("Text of", substring = true)

    @Test
    fun publishWaitsForAChange() {
        show()
        composeRule.onNodeWithText("Editing version 3").assertExists()
        composeRule.onNodeWithText("Publish").assertIsNotEnabled()

        state = state.copy(changed = setOf("index.html"))
        composeRule.onNodeWithText("1 file changed").assertExists()
        composeRule.onNodeWithText("Publish").assertIsEnabled().performClick()

        assertThat(done).containsExactly("publish")
    }

    @Test
    fun theFileChooserTellsWhichFilesAreChanged() {
        val style = LibraryCodeFile("css/site.css", 10)
        state = state.copy(files = listOf(index, style), file = style, changed = setOf("index.html"))
        show()
        click("css/site.css")

        val isChanged = hasText("Edited", substring = true)
        composeRule.onNode(hasText("index.html") and hasClickAction()).assert(isChanged)
        composeRule.onNode(hasText("css/site.css") and hasClickAction() and isSelected()).assert(!isChanged)
    }

    @Test
    fun whatArrivedIsToldApartFromTextThatIsDifferent() {
        state = state.copy(notice = LibraryEditorNotice.Arrived(4))
        show()
        composeRule.onNodeWithText("Your changes are in version 4.").assertExists()

        state = state.copy(changed = setOf("index.html"))
        composeRule.onNodeWithText("What you sent is now published, in version 4. The text here is different.").assertExists()
    }

    @Test
    fun onlyAConflictInTheSameFileOffersToReplace() {
        state = state.copy(notice = LibraryEditorNotice.Conflict(4, emptyList()))
        show()
        composeRule.onAllNodesWithText("Replace with mine").assertCountEquals(0)
        click("Publish on top")

        state = state.copy(notice = LibraryEditorNotice.Conflict(4, listOf("index.html")))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText("Publish on top").assertCountEquals(0)
        click("See version 4")
        click("Replace with mine")

        assertThat(done).containsExactly("on top", "see 4", "replace").inOrder()
    }

    @Test
    fun aBuildProblemWithAPlaceOpensThere() {
        val problems = listOf(LibraryBuildProblem("Expected )", "App.tsx", 4), LibraryBuildProblem("No entry"))
        state = state.copy(notice = LibraryEditorNotice.BuildFailed(problems))
        show()
        click("App.tsx, line 4")
        click("No entry")

        assertThat(done).containsExactly("App.tsx:4")
    }

    @Test
    fun aNoticeOffersToPublishAgainOnlyWhatIsChanged() {
        state = state.copy(notice = LibraryEditorNotice.NotYet(3), notKept = true)
        show()
        composeRule.onNodeWithText("You can publish them again", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("what you sent isn’t published yet", substring = true).assertExists()
        composeRule.onNodeWithText("can’t store your text", substring = true).assertExists()

        state = state.copy(changed = setOf("index.html"))
        composeRule.onNodeWithText("You can publish them again", substring = true).assertExists()
    }

    @Test
    fun everyQuestionCanBeAnswered() {
        state = state.copy(question = LibraryEditorQuestion.Resume(3, listOf("index.html")))
        show()
        click("Continue")
        click("Discard")

        state = state.copy(question = LibraryEditorQuestion.Replace(4, listOf("index.html")))
        click("Replace and publish")
        state = state.copy(question = LibraryEditorQuestion.Discard)
        click("Discard")
        state = state.copy(question = LibraryEditorQuestion.Publish(4, listOf("index.html"), TextFieldState()))
        composeRule.onNodeWithText("Publish version 4").assertExists()
        composeRule.onAllNodesWithText("Publish").onLast().performClick()

        assertThat(done).containsExactly("resume", "discard draft", "agree", "discard", "send").inOrder()
    }

    @Test
    fun theKeyboardIsAskedToLeaveCodeAlone() {
        show()
        editor.performClick()
        val info = EditorInfo()
        composeRule.runOnIdle { view.onCreateInputConnection(info) }

        assertThat(info.inputType).isEqualTo(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
        )
    }

    /** A long text whose only written line, the last, has the cursor. */
    private fun writeLastLine() {
        field.edit {
            replace(0, length, "\n".repeat(60) + "last")
            selection = TextRange(length)
        }
        state = state.copy(changed = setOf("index.html"))
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land-420dpi")
    fun theCursorsLineIsSeenOverTheKeyboardInLandscape() {
        writeLastLine()
        show()
        editor.performClick()
        composeRule.runOnIdle { field.edit { selection = TextRange(length) } }
        raiseKeyboard(262.dp)
        composeRule.waitForIdle()
        assertThat(editor.fetchSemanticsNode().size.height).isAtLeast(40.dp.toPx())
        assertThat(isLastLineSeen()).isTrue()
        composeRule.onNodeWithText("Publish").assertIsDisplayed()

        state = state.copy(notice = LibraryEditorNotice.Conflict(4, listOf("index.html")), notKept = true)
        composeRule.onNodeWithText("version 4", substring = true, ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithText("can’t store your text", substring = true).assertIsDisplayed()
        assertThat(editor.fetchSemanticsNode().size.height).isAtLeast(20.dp.toPx())
        assertThat(isLastLineSeen()).isTrue()

        // A tap on what there is to say closes the keyboard, which leaves room for all of it.
        editor.assertIsFocused()
        composeRule.onNodeWithText("can’t store your text", substring = true).performClick()
        editor.assertIsNotFocused()
        raiseKeyboard(0.dp)
        click("Replace with mine")
        assertThat(done).containsExactly("replace")
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land-420dpi")
    fun largeTextKeepsAWholeLineOverTheKeyboardInLandscape() {
        writeLastLine()
        state = state.copy(notice = LibraryEditorNotice.Conflict(4, listOf("index.html")))
        show(fontScale = 2f)
        editor.performClick()
        composeRule.runOnIdle { field.edit { selection = TextRange(length) } }
        raiseKeyboard(262.dp)
        composeRule.waitForIdle()

        assertThat(editor.fetchSemanticsNode().size.height).isAtLeast(40.dp.toPx())
        assertThat(isLastLineSeen()).isTrue()
        composeRule.onNodeWithText("version 4 was", substring = true, ignoreCase = true).assertIsDisplayed()
    }

    @Test
    fun largeTextLeavesTheEditorRoomOverTheKeyboard() {
        state = state.copy(changed = setOf("index.html"), notice = LibraryEditorNotice.Conflict(4, listOf("index.html")), notKept = true)
        show(fontScale = 2f)
        raiseKeyboard(300.dp)
        composeRule.waitForIdle()

        assertThat(editor.fetchSemanticsNode().size.height).isAtLeast(120.dp.toPx())
        composeRule.onNodeWithText("Publish").assertIsDisplayed()
    }

    @Test
    fun theFieldStaysReadableButClosedWhilePublishing() {
        state = state.copy(changed = setOf("index.html"), publishing = true)
        show()

        val isClosed = SemanticsMatcher.expectValue(SemanticsProperties.IsEditable, false)
        editor.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.IsEditable) or isClosed)
        composeRule.onNodeWithContentDescription("Publish").assertIsNotEnabled()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
    }

    @Test
    fun aLongLineScrollsSidewaysAndStaysOneRow() {
        field.edit { replace(0, length, "x".repeat(300) + "\nlast") }
        show()
        composeRule.runOnIdle { field.edit { selection = TextRange(0) } }
        editor.performTextInput("typed")
        composeRule.waitForIdle()

        val size = editor.fetchSemanticsNode().size
        val shown: Rect = editor.fetchSemanticsNode().boundsInRoot
        assertThat(size.width).isGreaterThan(shown.width.toInt() * 2)
        assertThat(editor.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text).startsWith("typedxxx")
    }

    @Test
    fun theCursorIsFollowedSidewaysAtTheEndOfALongLine() {
        field.edit { replace(0, length, "x".repeat(300)) }
        show()
        editor.performClick()
        composeRule.runOnIdle { field.edit { selection = TextRange(length) } }
        editor.performTextInput("y")
        composeRule.waitForIdle()

        val node = editor.fetchSemanticsNode()
        assertThat(node.positionInRoot.x + node.size.width).isAtMost(composeRule.onRoot().fetchSemanticsNode().size.width + 1f)
    }
}
