package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.notifications.LiveReplies
import com.garfiec.librechat.core.notifications.LiveReplyActivity
import com.garfiec.librechat.core.notifications.LiveReplyKeepAlive
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class LiveProgressDelegateTest {

    private class FakeKeepAlive(var available: Boolean = true, var starts: Boolean = true) : LiveReplyKeepAlive {
        var started = 0
        override fun available() = available
        override fun start(): Boolean {
            started++
            return starts
        }
    }

    private val account = AccountId("srv:user-1")
    private val keepAlive = FakeKeepAlive()
    private val liveReplies = LiveReplies(keepAlive)
    private val clock = object : Clock {
        override fun now() = Instant.fromEpochMilliseconds(1_000)
    }
    private var stops = 0

    private fun streaming(
        temporary: Boolean = false,
        content: String = "",
        calls: List<ActiveToolCall> = emptyList(),
    ) = ChatUiState(
        conversation = ConversationMetaState(conversationId = "c1", isTemporaryChat = temporary, conversationTitle = "QUIC benchmarks"),
        content = MessagesState(isStreaming = true, streamingContent = content, activeToolCalls = calls),
    )

    private fun TestScope.delegate(state: MutableStateFlow<ChatUiState>) = LiveProgressDelegate(
        state = state,
        scope = backgroundScope,
        liveReplies = liveReplies,
        accounts = InMemoryActiveAccountProvider(AccountState.Resolved(account)),
        clock = clock,
        onStop = { stops++ },
    ).also { runCurrent() }

    @Test
    fun `leaving a streaming chat keeps the reply attached and shows its progress`() = runTest {
        val state = MutableStateFlow(streaming())
        val delegate = delegate(state)

        assertThat(delegate.keepStreaming()).isTrue()
        runCurrent()

        val shown = liveReplies.current.value
        assertThat(keepAlive.started).isEqualTo(1)
        assertThat(shown?.conversationId).isEqualTo("c1")
        assertThat(shown?.title).isEqualTo("QUIC benchmarks")
        assertThat(shown?.activity).isEqualTo(LiveReplyActivity.Starting)
        assertThat(shown?.startedAtEpochMs).isEqualTo(1_000)
    }

    @Test
    fun `the progress follows the stream and ends with it`() = runTest {
        val state = MutableStateFlow(streaming())
        val delegate = delegate(state)
        delegate.keepStreaming()
        runCurrent()

        state.value = streaming(calls = listOf(ActiveToolCall("t1", "web_search", isComplete = true), ActiveToolCall("t2", "run_code")))
        runCurrent()
        assertThat(liveReplies.current.value?.activity).isEqualTo(LiveReplyActivity.UsingTools)
        assertThat(liveReplies.current.value?.step).isEqualTo(2)

        state.value = streaming(content = "Done", calls = listOf(ActiveToolCall("t1", "web_search", isComplete = true)))
        runCurrent()
        assertThat(liveReplies.current.value?.activity).isEqualTo(LiveReplyActivity.Writing)

        state.update { it.copy(content = it.content.copy(isStreaming = false)) }
        runCurrent()
        assertThat(liveReplies.current.value).isNull()
    }

    @Test
    fun `stop from the live progress stops this chat's run`() = runTest {
        val delegate = delegate(MutableStateFlow(streaming()))
        delegate.keepStreaming()
        runCurrent()

        liveReplies.requestStop("other")
        liveReplies.requestStop("c1")
        runCurrent()

        assertThat(stops).isEqualTo(1)
    }

    @Test
    fun `coming back ends the live progress`() = runTest {
        val delegate = delegate(MutableStateFlow(streaming()))
        delegate.keepStreaming()
        runCurrent()

        delegate.release()

        assertThat(liveReplies.current.value).isNull()
    }

    @Test
    fun `a device without live updates or a refused start detaches as before`() = runTest {
        keepAlive.available = false
        assertThat(delegate(MutableStateFlow(streaming())).keepStreaming()).isFalse()

        keepAlive.available = true
        keepAlive.starts = false
        assertThat(delegate(MutableStateFlow(streaming())).keepStreaming()).isFalse()
        assertThat(liveReplies.current.value).isNull()
    }

    @Test
    fun `a temporary chat or an idle one is never kept`() = runTest {
        assertThat(delegate(MutableStateFlow(streaming(temporary = true))).keepStreaming()).isFalse()
        assertThat(delegate(MutableStateFlow(ChatUiState())).keepStreaming()).isFalse()
        assertThat(keepAlive.started).isEqualTo(0)
    }
}
