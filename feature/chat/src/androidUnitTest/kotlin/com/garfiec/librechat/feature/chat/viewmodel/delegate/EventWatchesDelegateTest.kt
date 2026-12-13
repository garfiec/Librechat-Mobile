package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.EventWatchRepository
import com.garfiec.librechat.core.model.events.EventWatch
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.EventWatchesHandle
import com.garfiec.librechat.feature.chat.viewmodel.FeatureGatesState
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.garfiec.librechat.feature.chat.viewmodel.WatchPause
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class EventWatchesDelegateTest {

    private class FakeRepository(var answer: () -> Result<List<EventWatch>>) : EventWatchRepository {
        override val watches = MutableStateFlow<Map<String, List<EventWatch>>>(emptyMap())
        val asked = mutableListOf<String>()
        override suspend fun refresh(conversationId: String): Result<List<EventWatch>> {
            asked += conversationId
            val result = answer()
            if (result is Result.Success) watches.update { it + (conversationId to result.data) }
            return result
        }
        override suspend fun stop(conversationId: String, watchId: String): Result<Unit> {
            watches.update { all -> all + (conversationId to all[conversationId].orEmpty().filterNot { it.id == watchId }) }
            return Result.Success(Unit)
        }
    }

    private val live =
        EventWatch(id = "w1", conversationId = "c1", label = "acme/app#12", url = "https://github.com/acme/app/pull/12")
    private val paused = EventWatch(
        id = "w2",
        conversationId = "c1",
        label = "acme/app#13",
        url = "javascript:alert(1)",
        paused = "subscription_off",
    )

    private fun state(enabled: Boolean = true, streaming: Boolean = false) = ChatUiState(
        conversation = ConversationMetaState(conversationId = "c1"),
        content = MessagesState(isStreaming = streaming),
        gates = FeatureGatesState(eventWatchesEnabled = enabled),
    )

    private fun TestScope.delegate(flow: MutableStateFlow<ChatUiState>, repository: EventWatchRepository) =
        EventWatchesDelegate(EventWatchesHandle(ChatStateHandle(flow, backgroundScope)), repository)

    @Test
    fun `nothing is asked without the gate`() = runTest {
        val repository = FakeRepository { Result.Success(listOf(live)) }
        delegate(MutableStateFlow(state(enabled = false)), repository).start()
        runCurrent()
        assertThat(repository.asked).isEmpty()
    }

    @Test
    fun `the banner lists the chats watches with safe links and pause reasons`() = runTest {
        val repository = FakeRepository { Result.Success(listOf(live, paused)) }
        val flow = MutableStateFlow(state())
        delegate(flow, repository).start()
        runCurrent()

        val shown = flow.value.history.watches.watches
        assertThat(shown.map { it.id }).containsExactly("w1", "w2").inOrder()
        assertThat(shown[0].url).isEqualTo("https://github.com/acme/app/pull/12")
        assertThat(shown[1].url).isNull()
        assertThat(shown[1].pause).isEqualTo(WatchPause.SUBSCRIPTION_OFF)
    }

    @Test
    fun `the list is read again when a run ends and a stop takes the chip off`() = runTest {
        val repository = FakeRepository { Result.Success(listOf(live)) }
        val flow = MutableStateFlow(state())
        val watches = delegate(flow, repository)
        watches.start()
        runCurrent()
        flow.value = state(streaming = true)
        runCurrent()
        flow.value = state(streaming = false)
        runCurrent()
        assertThat(repository.asked).containsExactly("c1", "c1")

        watches.stop("w1")
        runCurrent()
        assertThat(flow.value.history.watches.watches).isEmpty()
    }

    @Test
    fun `a failed read says so, and a deployment without events shows nothing`() = runTest {
        val repository = FakeRepository { Result.Error(ApiException(500, "boom")) }
        val flow = MutableStateFlow(state())
        val watches = delegate(flow, repository)
        watches.start()
        runCurrent()
        assertThat(flow.value.history.watches.loadFailed).isTrue()

        repository.answer = { Result.Error(ApiException(501, "no", body = """{"code":"AGENT_EVENTS_NOT_SUPPORTED"}""")) }
        watches.retry()
        runCurrent()
        assertThat(flow.value.history.watches.loadFailed).isFalse()
        watches.retry()
        runCurrent()
        assertThat(repository.asked).hasSize(2)
    }
}
