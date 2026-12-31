package com.garfiec.librechat.feature.chat.components.artifact

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.CodeBlock
import com.garfiec.librechat.feature.chat.library.LibraryEditorRefusal
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class ArtifactEditorContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val done = mutableListOf<String>()
    private val actions = ArtifactEditorActions(
        onSave = { done += "save" },
        onSaveMine = { done += "mine" },
        onShowChange = { done += "change $it" },
        onDiscard = { done += "discard" },
    )
    private var state by mutableStateOf(ArtifactEditorUiState(ArtifactEditorText.Text(TextFieldState("<h1>"))))

    private fun show(fontScale: Float = 1f) = composeRule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            LibreChatTheme { ArtifactEditorContent("Pier", state, actions) }
        }
    }

    private fun click(text: String) = composeRule.onNodeWithText(text).performClick()
    private val conflict = ArtifactEditorNotice.Conflict("a\nb", "a\nc")

    @Test
    fun saveWaitsForAChange() {
        show()
        composeRule.onNodeWithText("Editing").assertExists()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
        state = state.copy(isChanged = true, canSave = true)
        composeRule.onNodeWithText("Save").assertIsEnabled().performClick()
        assertThat(done).containsExactly("save")
    }

    @Test
    fun aConflictShowsTheChangeAndSavesTheUsersText() {
        state = state.copy(isChanged = true, canSave = true, notice = conflict)
        show()
        composeRule.onNodeWithText("This artifact changed elsewhere. Your text is kept.").assertExists()
        click("See the change")
        click("Save mine")
        assertThat(done).containsExactly("change true", "mine").inOrder()

        state = state.copy(showsChange = true)
        composeRule.onNodeWithText("Changed elsewhere").assertExists()
        composeRule.onNodeWithText("c", substring = false).assertExists()
    }

    /** The button that the save had replaced takes the reader's focus, and what is said before that is cut off. */
    @Test
    fun aNoticeIsReadOutOnceTheSaveButtonIsBack() {
        val manager = RuntimeEnvironment.getApplication().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setTouchExplorationEnabled(true)
        shadowOf(manager).setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        state = state.copy(isChanged = true, saving = true)
        show()
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        state = state.copy(saving = false, canSave = true, notice = conflict)
        val notice = "This artifact changed elsewhere. Your text is kept."
        composeRule.mainClock.advanceTimeBy(500)
        val isLive = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        composeRule.onNodeWithText(notice).assertExists().assert(isLive.not())
        fun said() = shadowOf(manager).sentAccessibilityEvents.filter {
            it.contentChangeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION != 0
        }.map { it.contentDescription }
        assertThat(said()).doesNotContain(notice)
        composeRule.mainClock.advanceTimeBy(1000)
        composeRule.onNodeWithText(notice).assert(isLive)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertThat(said()).contains(notice)
    }

    @Test
    fun codeReadsFromTheLeftInArabic() {
        val code = "<!doctype html>"
        composeRule.setContent {
            LibreChatTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Column {
                        ArtifactChange(ArtifactEditorNotice.Conflict("", code))
                        CodeBlock(code = code, language = null)
                    }
                }
            }
        }
        val nodes = composeRule.onAllNodesWithText(code).fetchSemanticsNodes()
        assertThat(nodes).hasSize(2)
        for (node in nodes) {
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertThat(layouts.single().getParagraphDirection(0)).isEqualTo(ResolvedTextDirection.Ltr)
            assertThat(node.boundsInRoot.left).isLessThan(composeRule.onRoot().fetchSemanticsNode().size.width / 4f)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h568dp")
    fun aConflictFitsASmallScreenWithLargeText() {
        state = state.copy(isChanged = true, canSave = true, notice = conflict)
        show(fontScale = 2f)
        composeRule.onNodeWithText("Save").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Text of", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Save mine").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun everyReasonIsToldAndChangesAreDiscardedOnlyWhenAgreed() {
        show()
        val notices = LibraryEditorRefusal.entries.map(ArtifactEditorNotice::Refused) + listOf(
            ArtifactEditorNotice.Unclear,
            ArtifactEditorNotice.Writing,
            ArtifactEditorNotice.EndsEarly,
            ArtifactEditorNotice.Restored,
            ArtifactEditorNotice.Lost,
        )
        for (notice in notices) {
            state = state.copy(notice = notice)
            composeRule.waitForIdle()
        }
        val without = listOf(
            ArtifactEditorText.Gone,
            ArtifactEditorText.Writing,
            ArtifactEditorText.Failed,
            ArtifactEditorText.NotEditable,
        )
        for (content in without) {
            state = state.copy(content = content, notice = null)
            composeRule.onNodeWithText("Save").assertIsNotEnabled()
        }
        state = state.copy(asksDiscard = true)
        click("Discard")
        assertThat(done).containsExactly("discard")
    }
}
