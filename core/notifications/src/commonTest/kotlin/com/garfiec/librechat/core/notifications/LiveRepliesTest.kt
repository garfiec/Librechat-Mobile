package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.common.identity.AccountId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveRepliesTest {

    private class FakeKeepAlive(val available: Boolean, val starts: Boolean) : LiveReplyKeepAlive {
        override fun available() = available
        override fun start() = starts
    }

    private fun reply(conversationId: String, step: Int = 1) = LiveReply(
        accountId = AccountId("srv:u"),
        conversationId = conversationId,
        title = null,
        sender = null,
        step = step,
        activity = LiveReplyActivity.Starting,
        startedAtEpochMs = 0,
    )

    @Test
    fun beginShowsTheReplyAndEndClearsOnlyThatChat() {
        val replies = LiveReplies(FakeKeepAlive(available = true, starts = true))
        assertTrue(replies.begin(reply("c1")))
        replies.end("c2")
        assertEquals("c1", replies.current.value?.conversationId)
        replies.end("c1")
        assertNull(replies.current.value)
    }

    @Test
    fun anUpdateForAnotherChatIsIgnored() {
        val replies = LiveReplies(FakeKeepAlive(available = true, starts = true))
        replies.begin(reply("c1"))
        replies.update(reply("c2", step = 5))
        replies.update(reply("c1", step = 3))
        assertEquals(3, replies.current.value?.step)
    }

    @Test
    fun repliesSwitchedOffInTheAppShowNothing() {
        val replies = LiveReplies(FakeKeepAlive(available = true, starts = true), replyNotificationsOn = { false })
        assertFalse(replies.begin(reply("c1")))
        assertNull(replies.current.value)
    }

    @Test
    fun aRefusedOrUnavailableKeepAliveShowsNothing() {
        assertFalse(LiveReplies(FakeKeepAlive(available = false, starts = true)).begin(reply("c1")))
        val refused = LiveReplies(FakeKeepAlive(available = true, starts = false))
        assertFalse(refused.begin(reply("c1")))
        assertNull(refused.current.value)
    }
}
