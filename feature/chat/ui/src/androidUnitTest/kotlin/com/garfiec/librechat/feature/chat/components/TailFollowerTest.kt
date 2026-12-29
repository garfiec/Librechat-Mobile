package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TailFollowerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val listState = LazyListState()
    private var streaming by mutableStateOf(false)
    private var lastUserMessageId by mutableStateOf<String?>("user-1")
    private var items by mutableIntStateOf(20)

    private fun show(follows: Boolean) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalFollowResponse provides follows) {
                TailFollowEffects(
                    listState = listState,
                    state = rememberTailFollowerState(),
                    isNearBottom = rememberIsNearBottom(listState),
                    isStreaming = streaming,
                    lastUserMessageId = lastUserMessageId,
                )
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(items) { Box(Modifier.height(100.dp)) }
                }
            }
        }
        advance()
    }

    private fun advance() = composeRule.mainClock.advanceTimeBy(1_000)

    private fun atEnd(): Boolean = composeRule.runOnIdle { !listState.canScrollForward }

    private fun change(block: () -> Unit) {
        composeRule.runOnIdle {
            block()
            Snapshot.sendApplyNotifications()
        }
        advance()
    }

    @Test
    fun aReplyIsFollowedToItsEnd() {
        show(follows = true)

        change { streaming = true }
        change { items = 30 }
        assertThat(atEnd()).isTrue()
    }

    @Test
    fun withoutFollowingASentMessageIsShownOnceAndTheReplyIsLeftToTheReader() {
        show(follows = false)

        change {
            lastUserMessageId = "user-2"
            streaming = true
        }
        assertThat(atEnd()).isTrue()

        change { items = 30 }
        assertThat(atEnd()).isFalse()
        change { streaming = false }
        assertThat(atEnd()).isFalse()
    }

    @Test
    fun withoutFollowingARunNobodySentMovesNothing() {
        show(follows = false)

        change { streaming = true }

        assertThat(listState.firstVisibleItemIndex).isEqualTo(0)
    }

    @Test
    fun withoutFollowingAChatOpenedMidReplyShowsTheTextSoFarThenStaysPut() {
        var pinned by mutableStateOf(true)
        var replyHeight by mutableIntStateOf(0)
        var earlierHeight by mutableIntStateOf(50)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalFollowResponse provides false) {
                OpenedTailEffect(
                    listState = listState,
                    state = rememberTailFollowerState(),
                    isStreaming = streaming,
                    isPinned = { pinned },
                    onRelease = { pinned = false },
                    lastUserMessageId = lastUserMessageId,
                    hasReply = { replyHeight > 0 },
                )
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(4) { Box(Modifier.height(earlierHeight.dp)) }
                    item { Box(Modifier.height(replyHeight.dp)) }
                }
            }
        }
        advance()
        change { streaming = true }
        change { replyHeight = 100 }
        // Earlier replies draw blank first and fill in late, one after the other.
        change { earlierHeight = 1_000 }
        assertThat(atEnd()).isTrue()
        change { replyHeight = 3_000 }
        assertThat(atEnd()).isTrue()
        composeRule.mainClock.advanceTimeBy(2_500)

        change { replyHeight = 4_000 }
        assertThat(atEnd()).isFalse()
    }

    @Test
    fun theJumpButtonShowsInsideALongLastItemUntilItsEndIsNear() {
        composeRule.setContent {
            LibreChatTheme {
                Box(Modifier.height(400.dp)) {
                    LazyColumn(Modifier.fillMaxSize(), state = listState) {
                        item { Box(Modifier.height(100.dp)) }
                        item { Box(Modifier.height(3_000.dp)) }
                    }
                    ScrollToBottomButton(listState, rememberTailFollowerState(), extraEndPx = 0f, backdrop = null)
                }
            }
        }
        val button = composeRule.onNodeWithContentDescription("Scroll to bottom")

        composeRule.runOnIdle { runBlocking { listState.scrollToItem(1, scrollOffset = 200) } }
        button.assertExists()

        composeRule.runOnIdle { runBlocking { listState.scrollToItem(1, scrollOffset = Int.MAX_VALUE) } }
        button.assertDoesNotExist()
    }
}
