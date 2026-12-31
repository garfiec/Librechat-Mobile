package com.garfiec.librechat.feature.chat.viewmodel

/**
 * Carries prompt text from another navigation entry into a chat composer, unsent.
 *
 * Three producers, one consumer: the chat screen takes the text when it enters composition.
 * - The prompts library's "Use in chat" pops back, and the chat entry (whose ViewModel is still
 *   alive) re-enters.
 * - An agent page's conversation starter (staged by the nav host, since feature/agents can't see
 *   this type) opens `NewChat(agentId)`: a fresh landing composes for the first time, or the
 *   existing landing for that agent re-enters when the stack unwinds to it.
 * - A library artifact's "Fix" and "Ask for a change" pop back to the chat it was opened from.
 *
 * Deliberately *not* routed through `DraftRepository`: drafts for an unsaved chat share the single
 * `__new_chat__` key across every conversation, so staging text there leaks between threads.
 *
 * Single-slot and take-once, mirroring [NewChatSelectionHandoff]. Text staged but never collected
 * dies with the process, which is the right failure mode — a prompt silently appearing in the
 * composer on next launch would be worse than losing it.
 */
class PromptInsertionHandoff {

    /**
     * [promptGroupId] names the library prompt [text] came from; null for text that isn't one (a starter).
     * With [append], [text] goes after what the composer holds instead of replacing it.
     */
    data class Insertion(val text: String, val promptGroupId: String? = null, val append: Boolean = false)

    private var pending: Insertion? = null

    fun put(text: String, promptGroupId: String? = null, append: Boolean = false) {
        pending = Insertion(text, promptGroupId, append)
    }

    /** Returns and clears the staged text, or null when nothing is waiting. */
    fun take(): Insertion? {
        val current = pending
        pending = null
        return current
    }
}
