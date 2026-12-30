package com.garfiec.librechat.feature.chat.library

import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntSize
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtifactLibraryContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var asked = 0
    private val actions = ArtifactLibraryActions(
        onBack = {},
        onSelectTab = {},
        onQueryChange = {},
        onRetry = {},
        onLoadMore = { asked++ },
        onRetryLoadMore = {},
        onOpen = {},
    )

    private fun rows(count: Int) = List(count) { LibraryArtifactRow("a$it", "Artifact $it", "html", 1) }

    @Test
    fun aListThatChangesUnderItsEndAsksForMore() {
        var state by mutableStateOf(ArtifactLibraryUiState(available = true, rows = rows(45)))
        composeRule.setContent { LibreChatTheme { ArtifactLibraryContent(state, actions) } }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(44)
        composeRule.waitForIdle()
        assertThat(asked).isEqualTo(0)

        state = state.copy(rows = rows(25), hasMore = true)
        composeRule.waitForIdle()

        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun aListReadAgainUnderItsEndAsksForMore() {
        var state by mutableStateOf(ArtifactLibraryUiState(available = true, rows = rows(25), hasMore = true))
        composeRule.setContent { LibreChatTheme { ArtifactLibraryContent(state, actions) } }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(24)
        composeRule.waitForIdle()
        assertThat(asked).isEqualTo(1)

        state = state.copy(loading = true)
        composeRule.waitForIdle()
        state = state.copy(loading = false)
        composeRule.waitForIdle()

        assertThat(asked).isEqualTo(2)
    }

    @Test
    fun aRowThatLandsFirstShowsInAListAtItsTop() {
        var state by mutableStateOf(ArtifactLibraryUiState(available = true, rows = rows(45)))
        composeRule.setContent { LibreChatTheme { ArtifactLibraryContent(state, actions) } }
        val row = LibraryArtifactRow("back", "Back again", "html", 1)

        state = state.copy(rows = listOf(row) + state.rows)

        composeRule.onNodeWithText("Back again").assertIsDisplayed()
    }

    @Test
    fun aRowThatLandsFirstDoesNotMoveAListScrolledDown() {
        var state by mutableStateOf(ArtifactLibraryUiState(available = true, rows = rows(45)))
        composeRule.setContent { LibreChatTheme { ArtifactLibraryContent(state, actions) } }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        fun top() = composeRule.onNodeWithText("Artifact 20").fetchSemanticsNode().positionInRoot.y
        val before = top()

        state = state.copy(rows = listOf(LibraryArtifactRow("back", "Back again", "html", 1)) + state.rows)

        assertThat(top()).isEqualTo(before)
    }

    private val archived = mutableListOf<String>()
    private val renamed = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val managing = ArtifactLibraryActions(
        onBack = {},
        onSelectTab = {},
        onQueryChange = {},
        onRetry = {},
        onLoadMore = {},
        onRetryLoadMore = {},
        onOpen = { opened += it },
        row = LibraryRowActions(onArchive = { archived += it }, onRename = { id, title -> renamed += "$id $title" }),
    )

    @Test
    fun aRowsButtonAndALongPressOpenTheSameMenu() {
        val row = rows(1).single().copy(menu = LibraryMenuItem.entries - LibraryMenuItem.UNARCHIVE)
        composeRule.setContent {
            LibreChatTheme { ArtifactLibraryContent(ArtifactLibraryUiState(available = true, rows = listOf(row)), managing) }
        }

        composeRule.onNodeWithText("Artifact 0").performTouchInput { longClick() }
        composeRule.onNodeWithText("Archive").performClick()
        assertThat(archived).containsExactly("a0")
        composeRule.onNodeWithContentDescription("Options for Artifact 0").performClick()
        composeRule.onNodeWithText("Rename").performClick()
        composeRule.onNodeWithText("Save").performClick()

        assertThat(renamed).containsExactly("a0 Artifact 0")
        assertThat(opened).isEmpty()
    }

    @Test
    fun whoeverMayOpenAnArtifactSeesItsCodeAboveArchive() {
        assertThat(LibraryArtifactViewerUiState(version = 3).menu)
            .containsExactly(LibraryMenuItem.COPY_LINK, LibraryMenuItem.VIEW_CODE).inOrder()
        assertThat(LibraryArtifactViewerUiState(version = 3, canCopy = true, canRename = true, canDelete = true).menu)
            .containsExactly(
                LibraryMenuItem.COPY_LINK,
                LibraryMenuItem.MAKE_COPY,
                LibraryMenuItem.RENAME,
                LibraryMenuItem.VIEW_CODE,
                LibraryMenuItem.ARCHIVE,
                LibraryMenuItem.DELETE,
            ).inOrder()
        assertThat(LibraryArtifactViewerUiState(version = null).menu).containsExactly(LibraryMenuItem.COPY_LINK)
        assertThat(libraryMenu(canShare = true, canCopy = true, canRename = true, canRemove = true, archived = false))
            .doesNotContain(LibraryMenuItem.VIEW_CODE)
    }

    @Test
    fun aRowIsDeletedOnlyOnceConfirmed() {
        val deleted = mutableListOf<String>()
        val row = rows(1).single().copy(menu = listOf(LibraryMenuItem.DELETE))
        val deleting = ArtifactLibraryActions(
            onBack = {},
            onSelectTab = {},
            onQueryChange = {},
            onRetry = {},
            onLoadMore = {},
            onRetryLoadMore = {},
            onOpen = {},
            row = LibraryRowActions(onDelete = { deleted += it }),
        )
        composeRule.setContent {
            LibreChatTheme { ArtifactLibraryContent(ArtifactLibraryUiState(available = true, rows = listOf(row)), deleting) }
        }
        fun askToDelete() {
            composeRule.onNodeWithContentDescription("Options for Artifact 0").performClick()
            composeRule.onNodeWithText("Delete").performClick()
        }

        askToDelete()
        composeRule.onNodeWithText("Delete “Artifact 0”?").assertExists()
        composeRule.onNodeWithText("Cancel").performClick()
        assertThat(deleted).isEmpty()
        askToDelete()
        composeRule.onNodeWithText("Delete").performClick()

        assertThat(deleted).containsExactly("a0")
    }

    @Test
    fun theArchiveHasNoTabsAndSaysWhatItIsForWhenEmpty() {
        var state by mutableStateOf(ArtifactLibraryUiState(available = true, archive = true))
        composeRule.setContent { LibreChatTheme { ArtifactLibraryContent(state, managing) } }

        composeRule.onNodeWithText("Mine").assertDoesNotExist()
        composeRule.onNodeWithText("No archived artifacts").assertExists()

        state = state.copy(hasMore = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("No archived artifacts").assertDoesNotExist()
    }

    private val snackbar = SnackbarHostState()
    private lateinit var view: View

    /** How far a notice over [content] is from the bottom, with the keyboard closed and then open. */
    private fun noticeBottomGaps(content: @Composable () -> Unit): Pair<Float, Float> {
        composeRule.setContent {
            view = LocalView.current
            LaunchedEffect(Unit) { snackbar.showSnackbar("Trip archived", "Undo", duration = SnackbarDuration.Indefinite) }
            LibreChatTheme { content() }
        }
        return noticeGap(keyboard = 0) to noticeGap(keyboard = KEYBOARD)
    }

    private fun noticeGap(keyboard: Int): Float {
        composeRule.runOnIdle {
            val insets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, NAV_BAR))
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, keyboard))
                .build()
            view.dispatchApplyWindowInsets(insets)
        }
        val undo = composeRule.onNodeWithText("Undo").fetchSemanticsNode().boundsInRoot
        return view.height - undo.bottom
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun aNoticeSitsAboveTheKeyboardAndTheListStaysPut() {
        val state = ArtifactLibraryUiState(available = true, rows = rows(45), query = "Artifact")
        val (closed, open) = noticeBottomGaps {
            ArtifactLibraryContent(state, actions, snackbarHost = { AdaptiveSnackbarHost(snackbar) })
        }
        val rowTop = composeRule.onNodeWithText("Artifact 1").fetchSemanticsNode().boundsInRoot.top
        noticeGap(keyboard = 0)

        assertThat(composeRule.onNodeWithText("Artifact 1").fetchSemanticsNode().boundsInRoot.top).isEqualTo(rowTop)
        assertThat(closed).isAtLeast(NAV_BAR.toFloat())
        assertThat(open - closed).isWithin(1f).of((KEYBOARD - NAV_BAR).toFloat())
    }

    @Test
    fun aNoticeOverAPageSitsAboveTheKeyboardAndThePageKeepsItsSize() {
        var page = IntSize.Zero
        val (closed, open) = noticeBottomGaps {
            AdaptiveScaffold(snackbarHost = { LibraryPageSnackbarHost(snackbar) }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).onSizeChanged { page = it })
            }
        }

        assertThat(open - closed).isWithin(1f).of((KEYBOARD - NAV_BAR).toFloat())
        val pageUnderKeyboard = page
        noticeGap(keyboard = 0)
        assertThat(pageUnderKeyboard).isEqualTo(page)
    }

    private companion object {
        const val NAV_BAR = 24
        const val KEYBOARD = 200
    }
}
