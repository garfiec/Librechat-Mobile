package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.feature.chat.viewmodel.PendingMessageDeletion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class MessageDeletionTest {

    private val root = Message("u1", "c1", parentMessageId = NO_PARENT)
    private val middle = Message("a1", "c1", parentMessageId = "u1")
    private val childA = Message("u2", "c1", parentMessageId = "a1")
    private val childB = Message("u3", "c1", parentMessageId = "a1")
    private val rows = listOf(root, middle, childA, childB)

    @Test
    fun deletingAMessageMovesEveryChildOntoItsParent() {
        val rest = rows.withoutDeletedMessage(middle)

        assertEquals(listOf("u1", "u2", "u3"), rest.map { it.messageId })
        assertEquals(listOf(NO_PARENT, "u1", "u1"), rest.map { it.parentMessageId })
    }

    @Test
    fun aRootsChildrenBecomeRoots() {
        val rest = rows.withoutDeletedMessage(root)

        assertEquals("a1", rest.first().messageId)
        assertEquals(NO_PARENT, rest.first().parentMessageId)
    }

    @Test
    fun aListWithoutTheMessageIsReturnedAsIs() {
        val other = listOf(root)

        assertSame(other, other.withoutDeletedMessage(middle))
    }

    @Test
    fun undoingPutsTheRowBackInItsPlaceAndItsChildrenUnderIt() {
        val pending = PendingMessageDeletion(
            id = 1,
            conversationId = "c1",
            removed = middle,
            index = 1,
            promoted = rows.childrenOf(middle),
        )

        assertEquals(rows, rows.withoutDeletedMessage(middle).withDeletionUndone(pending))
    }
}
