package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import com.garfiec.librechat.core.ui.media.FileAction
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.codeRows
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryArtifactCodeContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val index = LibraryCodeFile("index.html", 2048)
    private val photo = LibraryCodeFile("img/pier.jpg", 389_120)
    private val chosen = mutableListOf<String>()
    private val ran = mutableListOf<FileAction>()
    private var mayCopy = true
    private var retries = 0
    private val actions = LibraryArtifactCodeActions(
        onChoose = { chosen += it.path },
        onRetry = { retries++ },
        onCopy = { mayCopy },
        onFileAction = { ran += it },
    )
    private var state by mutableStateOf(
        LibraryArtifactCodeUiState(
            version = 3,
            title = "Harbour guide",
            files = listOf(index, photo),
            file = index,
            content = LibraryCodeContent.Text(codeRows("<h1>Pier</h1>\n<p>Boats</p>\n"), "html"),
        ),
    )

    private fun show() = composeRule.setContent { LibreChatTheme { LibraryArtifactCodeContent(state, actions) } }

    @Test
    fun theFileNameOpensAChooserOnlyWithSeveralFiles() {
        show()
        composeRule.onNodeWithText("Harbour guide · version 3").assertExists()
        composeRule.onNodeWithText("index.html").performClick()
        composeRule.onNodeWithText("img/pier.jpg").performClick()
        assertThat(chosen).containsExactly("img/pier.jpg")

        state = state.copy(files = listOf(index))
        composeRule.waitForIdle()
        composeRule.onNodeWithText("index.html").assertHasNoClickAction()
    }

    @Test
    fun onlyTheRowsOnScreenOfAFileNearTheLimitAreDrawn() {
        state = state.copy(content = LibraryCodeContent.Text(codeRows("line\n".repeat(200_000)), null))
        show()

        assertThat(composeRule.onAllNodesWithText("line").fetchSemanticsNodes().size).isLessThan(200)
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(199_999)
        composeRule.onNodeWithText("200000").assertExists()
    }

    @Test
    fun copySaysCopiedOnlyWhenItWas() {
        mayCopy = false
        show()
        composeRule.onNodeWithContentDescription("Copy code").performClick()
        composeRule.onNodeWithContentDescription("Copied").assertDoesNotExist()

        mayCopy = true
        composeRule.onNodeWithContentDescription("Copy code").performClick()
        composeRule.onNodeWithContentDescription("Copied").assertExists()
    }

    @Test
    fun aFileThatIsNotTextOffersOnlyToKeepIt() {
        state = state.copy(file = photo, content = LibraryCodeContent.NotText)
        show()

        composeRule.onNodeWithText("\u2068pier.jpg\u2069 isn’t text").assertExists()
        composeRule.onNodeWithContentDescription("Copy code").assertDoesNotExist()
        composeRule.onNodeWithText("Save to device").performClick()
        composeRule.onNodeWithContentDescription("File actions").performClick()
        composeRule.onNodeWithText("Share").performClick()

        assertThat(ran).containsExactly(FileAction.SAVE, FileAction.SHARE).inOrder()
    }

    @Test
    fun aFailedLoadCanBeTriedAgainAndAGoneArtifactCanNot() {
        state = state.copy(content = LibraryCodeContent.Failed)
        show()
        composeRule.onNodeWithContentDescription("File actions").assertIsNotEnabled()
        composeRule.onNodeWithText("Retry").performClick()
        assertThat(retries).isEqualTo(1)

        state = state.copy(content = LibraryCodeContent.Gone)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("This artifact is no longer available.").assertExists()
        composeRule.onNodeWithText("Retry").assertDoesNotExist()
    }
}
