package com.garfiec.librechat.feature.conversations.components

import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.EventChatSource
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventChatSourceLookupTest {

    private val messageRepository = mockk<MessageRepository>()

    private fun chat(id: String) = Conversation(conversationId = id)

    @Test
    fun `a found event chat is published and never asked again`() = runTest {
        coEvery { messageRepository.eventChatSources(listOf("a", "b")) } returns mapOf("a" to EventChatSource.GITHUB)
        coEvery { messageRepository.eventChatSources(listOf("b")) } returns emptyMap()
        val lookup = EventChatSourceLookup(messageRepository, this)

        lookup.request(listOf(chat("a"), chat("b")))
        advanceUntilIdle()
        lookup.request(listOf(chat("a"), chat("b")))
        advanceUntilIdle()

        assertThat(lookup.sources.value).containsExactly("a", EventChatSource.GITHUB)
        // Both were asked within the minute, so the second list asks nothing.
        coVerify(exactly = 1) { messageRepository.eventChatSources(any()) }
    }

    @Test
    fun `clearing forgets what was found and asked`() = runTest {
        coEvery { messageRepository.eventChatSources(any()) } returns mapOf("a" to EventChatSource.LINEAR)
        val lookup = EventChatSourceLookup(messageRepository, this)
        lookup.request(listOf(chat("a")))
        advanceUntilIdle()

        lookup.clear()
        assertThat(lookup.sources.value).isEmpty()
        lookup.request(listOf(chat("a")))
        advanceUntilIdle()

        coVerify(exactly = 2) { messageRepository.eventChatSources(listOf("a")) }
    }
}
