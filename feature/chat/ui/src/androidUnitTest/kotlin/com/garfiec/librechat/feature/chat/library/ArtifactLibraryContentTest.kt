package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToIndex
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
}
