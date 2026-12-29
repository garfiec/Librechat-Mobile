package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.model.steer.QuoteReply
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ComposerState
import com.garfiec.librechat.feature.chat.viewmodel.QuoteReplyDraft
import com.garfiec.librechat.feature.chat.viewmodel.QuoteReplyHandle
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import org.junit.Test

class QuoteReplyDelegateTest {

    private val flow = MutableStateFlow(ChatUiState())
    private var dictationsCancelled = 0
    private val delegate =
        QuoteReplyDelegate(QuoteReplyHandle(ChatStateHandle(flow, TestScope()))) { dictationsCancelled++ }

    private val composer: ComposerState get() = flow.value.composer
    private val notice: ChatNotice? get() = flow.value.error?.let { ChatNotice.parse(it)?.notice }

    private fun quote(passage: String, reply: String = "") {
        delegate.open(passage)
        delegate.edit(reply)
        delegate.submit()
    }

    @Test
    fun `an empty reply quotes the passage, a written one replies to it`() {
        quote(" plain ")
        quote("answered", " why? ")

        assertThat(composer.pendingQuotes).containsExactly("plain")
        assertThat(composer.pendingReplies).containsExactly(QuoteReply("answered", "why?"))
        assertThat(composer.quoteReply).isNull()
        assertThat(notice).isNull()
        assertThat(composer.copy(inputText = " so ").messageText).isEqualTo("> answered\n\nwhy?\n\nso")
    }

    @Test
    fun `a passage is staged once, as a quote or with its reply`() {
        quote("p")
        quote("p")
        assertThat(notice).isEqualTo(ChatNotice.QUOTE_REPEATED)

        quote("p", "one")
        assertThat(composer.pendingQuotes).isEmpty()
        quote("p", "two")
        assertThat(composer.pendingReplies).containsExactly(QuoteReply("p", "two"))

        delegate.open("p")
        assertThat(composer.quoteReply?.text).isEqualTo("two")
        delegate.edit("")
        delegate.submit()
        assertThat(composer.pendingReplies).isEmpty()
        assertThat(composer.pendingQuotes).containsExactly("p")
    }

    @Test
    fun `a full message takes no other passage but still opens its own`() {
        (1..9).forEach { quote("p$it") }
        quote("p10", "reply")

        assertThat(delegate.open("p11")).isFalse()
        assertThat(notice).isEqualTo(ChatNotice.QUOTE_LIMIT)
        assertThat(composer.quoteReply).isNull()
        assertThat(delegate.open("p10")).isTrue()
    }

    @Test
    fun `a reply closed unfinished is kept for its passage until it is added`() {
        delegate.open("p")
        delegate.edit("half a thou")
        delegate.close()
        assertThat(notice).isEqualTo(ChatNotice.QUOTE_REPLY_KEPT)
        assertThat(composer.pendingReplies).isEmpty()

        delegate.open("p")
        assertThat(composer.quoteReply).isEqualTo(QuoteReplyDraft("p", "half a thou"))
        delegate.submit()
        delegate.open("p")
        delegate.edit("")
        delegate.submit()
        delegate.open("p")
        assertThat(composer.quoteReply?.text).isEmpty()
    }

    @Test
    fun `closing ends only a dictation the reply started`() {
        delegate.open("p")
        delegate.close()
        assertThat(dictationsCancelled).isEqualTo(0)

        delegate.open("p")
        delegate.dictate()
        delegate.close()
        assertThat(dictationsCancelled).isEqualTo(1)
    }
}
