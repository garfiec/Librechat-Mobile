package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.model.steer.MAX_QUOTE_COUNT
import com.garfiec.librechat.core.model.steer.QuoteReply
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.QuoteReplyDraft
import com.garfiec.librechat.feature.chat.viewmodel.QuoteReplyHandle

/**
 * Quoting a passage of the chat, with or without a reply to it (web `stagePassage`). Without one
 * the passage is one of the next message's quotes; with one it goes out in the message's text. A
 * passage is staged once, as one or the other.
 */
class QuoteReplyDelegate(
    private val handle: QuoteReplyHandle,
    /** Ends a dictation into the open reply, dropping what is not yet in its text. */
    private val cancelDictation: () -> Unit,
) {
    /** Replies left unfinished, by passage, for when the passage is quoted again. */
    private val kept = mutableMapOf<String, String>()

    /** Opens the reply to [passage]; false when the message has no room for another passage. */
    fun open(passage: String): Boolean {
        val quote = passage.trim()
        if (quote.isEmpty()) return false
        if (!hasRoomFor(quote)) {
            handle.setError(ChatNotice.QUOTE_LIMIT.marker(MAX_QUOTE_COUNT))
            return false
        }
        handle.update { quoteReply = QuoteReplyDraft(quote, kept[quote] ?: stagedReply(quote).orEmpty()) }
        return true
    }

    fun edit(text: String) = handle.update { quoteReply = quoteReply?.copy(text = text) }

    /** Sends what is dictated from now on to the open reply. */
    fun dictate() = handle.update { quoteReply = quoteReply?.copy(dictating = true) }

    /** Puts the passage on the next message, with its reply if one was written. */
    fun submit() {
        val open = handle.state.composer.quoteReply ?: return
        val quote = open.quote
        val reply = open.text.trim()
        if (!hasRoomFor(quote)) return close()
        kept -= quote
        val staged = stagedReply(quote) ?: "".takeIf { quote in handle.state.pendingQuotes }
        handle.update {
            quoteReply = null
            if (staged == reply) return@update
            if (reply.isEmpty()) {
                pendingReplies = pendingReplies.filterNot { it.quote == quote }
                pendingQuotes = pendingQuotes + quote
            } else {
                val entry = QuoteReply(quote, reply)
                pendingQuotes = pendingQuotes - quote
                pendingReplies = if (staged.isNullOrEmpty()) {
                    pendingReplies + entry
                } else {
                    pendingReplies.map { if (it.quote == quote) entry else it }
                }
            }
        }
        if (staged == "" && reply.isEmpty()) handle.setError(ChatNotice.QUOTE_REPEATED.marker())
    }

    /** Closes the reply without adding it; an unfinished one is kept and said to be. */
    fun close() {
        val open = handle.state.composer.quoteReply ?: return
        if (open.dictating) cancelDictation()
        handle.update { quoteReply = null }
        if (open.text.isBlank() || open.text == stagedReply(open.quote)) {
            kept -= open.quote
        } else {
            kept[open.quote] = open.text
            handle.setError(ChatNotice.QUOTE_REPLY_KEPT.marker())
        }
    }

    private fun stagedReply(quote: String): String? =
        handle.state.composer.pendingReplies.firstOrNull { it.quote == quote }?.reply

    private fun hasRoomFor(quote: String): Boolean {
        val state = handle.state
        return state.pendingQuotes.size + state.composer.pendingReplies.size < MAX_QUOTE_COUNT ||
            quote in state.pendingQuotes || stagedReply(quote) != null
    }
}
