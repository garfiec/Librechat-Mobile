package com.garfiec.librechat.feature.chat.library

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import com.garfiec.librechat.core.common.datetime.ClockFormat
import com.garfiec.librechat.core.common.datetime.DateTimeFormatPrefs
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.datetime.ProvideDateTimeFormat
import com.garfiec.librechat.core.ui.glass.GlassSheetHost
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class LibraryDetailsContentTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val zone = TimeZone.getDefault()

    @Before
    fun pinTheTimeZone() = TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))

    @After
    fun restoreTheTimeZone() = TimeZone.setDefault(zone)

    private var asked = 0
    private val shown = mutableListOf<Int>()
    private val edited = mutableListOf<Int>()
    private val actions = LibraryVersionsActions(
        onShow = { shown += it },
        onLoadMore = { asked++ },
        onRetry = { asked++ },
        onEditNote = { edited += it },
    )

    private fun rows(numbers: IntProgression) =
        numbers.map { LibraryVersionRow(it, null, fileCount = 4, createdAt = "2026-12-28T05:40:00Z") }

    private fun showList(versions: () -> LibraryVersionsUi, canEdit: Boolean = true) = composeRule.setContent {
        ProvideDateTimeFormat(DateTimeFormatPrefs(clock = ClockFormat.H24)) {
            LibreChatTheme { LibraryVersionList(versions(), shown = 3, canEdit = canEdit, actions = actions) }
        }
    }

    @Test
    fun aVersionSaysWhenItWasMadeInTheUsersFormatAndWhichOneIsShown() {
        val noted = rows(3 downTo 1).map { if (it.number == 2) it.copy(note = "Before the redesign") else it }
        showList({ LibraryVersionsUi(noted, hasMore = false) })

        composeRule.onNodeWithText("Shown", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Version 3").assertExists()
        composeRule.onNodeWithText("Before the redesign", substring = true).performClick()
        composeRule.onNodeWithContentDescription("Note for version 1").performClick()

        assertThat(shown).containsExactly(2)
        assertThat(edited).containsExactly(1)
        // 05:40 UTC, so that a 12-hour clock would say 2:40.
        composeRule.onNode(hasText("Version 1") and hasText("Dec 28, 2026, 14:40 · 4 files")).assertExists()
    }

    @Test
    fun whoMayNotEditGetsNoPencil() {
        showList({ LibraryVersionsUi(rows(3 downTo 1), hasMore = false) }, canEdit = false)

        composeRule.onNodeWithContentDescription("Note for version 1").assertDoesNotExist()
        composeRule.onNodeWithText("A version with a note", substring = true).assertDoesNotExist()
    }

    @Test
    fun theEndOfTheListAsksForOlderVersionsAndOffersARetry() {
        var versions by mutableStateOf(LibraryVersionsUi(rows(30 downTo 6)))
        showList({ versions })
        composeRule.waitForIdle()
        assertThat(asked).isEqualTo(0)

        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(24)
        composeRule.waitForIdle()
        assertThat(asked).isEqualTo(1)

        versions = versions.copy(failed = true)
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(25)
        asked = 0
        composeRule.onNodeWithText("Retry").performClick()
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun aTextOverItsLimitIsKeptCountedAndNotSaved() {
        val details = LibraryDetailsUi(TextFieldState("Guide"), TextFieldState("For June"))
        composeRule.setContent { LibreChatTheme { LibraryDetailsDialog(details, onSave = {}, onDismiss = {}) } }
        composeRule.onNodeWithText("Save").assertIsEnabled()

        composeRule.onNode(hasSetTextAction() and hasText("Guide")).performTextReplacement("x".repeat(213))

        composeRule.onNodeWithText("213 / 200", substring = true).assertExists()
        composeRule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp", fontScale = 2f)
    fun aRefusalIsScrolledToAndSaveStaysInReachWithALongTextAndLargeLetters() {
        var details by mutableStateOf(LibraryDetailsUi(TextFieldState("Guide"), TextFieldState("Ferries and tickets. ".repeat(90))))
        composeRule.setContent { LibreChatTheme { LibraryDetailsDialog(details, onSave = {}, onDismiss = {}) } }

        details = details.copy(problem = LibrarySaveProblem.CONFLICT)
        composeRule.waitForIdle()

        val message = composeRule.onNodeWithText("Someone else changed", substring = true).fetchSemanticsNode()
        assertThat(message.boundsInRoot.height).isEqualTo(message.size.height.toFloat())
        composeRule.onNodeWithText("Save").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun aDialogBeingSavedTakesNoInputAndCannotBeLeft() {
        val note = LibraryNoteUi(2, TextFieldState("Mine"), saving = true)
        composeRule.setContent { LibreChatTheme { LibraryNoteDialog(note, onSave = {}, onDismiss = {}) } }

        composeRule.onNodeWithText("Note for version 2").assertIsDisplayed()
        composeRule.onNodeWithText("Mine").assertIsNotEnabled()
        composeRule.onNodeWithText("Cancel").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Save").assertIsNotEnabled()
    }

    @Test
    fun backWhileSavingReachesNeitherTheScreenNorTheSheetBehindInMaterial() = backWhileSavingStays(UiStyle.MATERIAL)

    @Test
    fun backWhileSavingReachesNeitherTheScreenNorTheSheetBehindInGlass() = backWhileSavingStays(UiStyle.LIQUID_GLASS)

    /** Glass draws its dialogs in the app's own window, where a Back they don't take goes to what is behind. */
    private fun backWhileSavingStays(style: UiStyle) {
        val behind = mutableListOf<String>()
        val details = LibraryDetailsUi(TextFieldState("Guide"), TextFieldState("For June"), saving = true)
        val note = LibraryNoteUi(2, TextFieldState("Mine"), saving = true)
        var showsNote by mutableStateOf(false)
        composeRule.setContent {
            LibreChatTheme(uiStyle = style) {
                GlassSheetHost {
                    PlatformBackHandler(enabled = true) { behind += "screen" }
                    if (showsNote) {
                        val versions = LibraryVersionsUi(rows(3 downTo 1), hasMore = false, note = note)
                        LibraryVersionsSheet(versions, 3, canEdit = true, LibraryVersionsActions(onClose = { behind += "sheet" }))
                    } else {
                        LibraryDetailsDialog(details, onSave = {}, onDismiss = {})
                    }
                }
            }
        }

        pressBack()
        composeRule.onNodeWithText("For June").assertExists()
        assertThat(behind).isEmpty()

        showsNote = true
        composeRule.waitForIdle()
        pressBack()
        composeRule.onNodeWithText("Mine").assertExists()
        composeRule.onNodeWithText("Version 3").assertExists()
        assertThat(behind).isEmpty()
    }

    @Test
    fun leavingChangedDetailsAsksFirstInMaterial() = leavingChangedDetailsAsks(UiStyle.MATERIAL)

    @Test
    fun leavingChangedDetailsAsksFirstInGlass() = leavingChangedDetailsAsks(UiStyle.LIQUID_GLASS)

    private fun leavingChangedDetailsAsks(style: UiStyle) {
        val restoration = StateRestorationTester(composeRule)
        val details = LibraryDetailsUi(TextFieldState("Guide"), TextFieldState("For June"))
        var left = 0
        restoration.setContent {
            LibreChatTheme(uiStyle = style) {
                GlassSheetHost { LibraryDetailsDialog(details, onSave = {}, onDismiss = { left++ }) }
            }
        }

        pressBack()
        assertThat(left).isEqualTo(1)

        composeRule.onNode(hasSetTextAction() and hasText("For June")).performTextReplacement("For July")
        pressBack()
        composeRule.onNodeWithText("Discard").assertIsDisplayed()
        pressBack()
        composeRule.onNodeWithText("Discard").assertDoesNotExist()
        composeRule.onNodeWithText("For July").assertExists()
        assertThat(left).isEqualTo(1)

        composeRule.onNodeWithText("Cancel").performClick()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Discard").performClick()
        assertThat(left).isEqualTo(2)
    }

    private fun pressBack() {
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            val window = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            @Suppress("DEPRECATION")
            window?.onBackPressed() ?: composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }
}
