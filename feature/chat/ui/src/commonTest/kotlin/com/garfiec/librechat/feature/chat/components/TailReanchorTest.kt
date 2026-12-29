package com.garfiec.librechat.feature.chat.components

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TailReanchorTest {
    // Viewport ends at 2000px. The bottom chrome grows from a 400px reserve to 640px when the code
    // workspace rows appear, with the viewport itself unchanged.
    private val atTail = TailRest(restLine = 1600)
    private val chromeGrown = TailRest(restLine = 1360)

    @Test
    fun bottomChromeGrowingUnderATailedListReanchors() {
        assertTrue(reanchorsToTail(atTail, chromeGrown, lastVisibleIndex = 9, itemCount = 10))
    }

    @Test
    fun bottomChromeGrowingUnderAReaderParkedInTheLastReplyLeavesThemThere() {
        // Within the 80dp near-bottom buffer, but the tail is above its rest line.
        val reading = atTail.copy(overhang = 50)
        assertFalse(reanchorsToTail(reading, chromeGrown, lastVisibleIndex = 9, itemCount = 10))
    }

    @Test
    fun keyboardShrinkingTheViewportReanchorsAListOnItsTail() {
        val keyboardUp = TailRest(restLine = 900)
        assertTrue(reanchorsToTail(atTail, keyboardUp, lastVisibleIndex = 9, itemCount = 10))
    }

    @Test
    fun keyboardOpeningUnderAReaderScrolledUpInTheLastItemsLeavesThemThere() {
        // A short chat, or a long last reply: the last items are on screen but the reader is above the tail.
        val reading = atTail.copy(overhang = 50)
        val keyboardUp = TailRest(restLine = 900)
        assertFalse(reanchorsToTail(reading, keyboardUp, lastVisibleIndex = 1, itemCount = 2))
        assertFalse(reanchorsToTail(reading, keyboardUp, lastVisibleIndex = 8, itemCount = 10))
    }

    @Test
    fun theNearBottomBufferIsNotTheTail() {
        assertTrue(atTail(overhang = 0))
        assertFalse(atTail(overhang = 50))
    }

    @Test
    fun aListScrolledAwayFromItsTailStaysPut() {
        val keyboardUp = TailRest(restLine = 900)
        assertFalse(reanchorsToTail(atTail, keyboardUp, lastVisibleIndex = 4, itemCount = 10))
    }

    @Test
    fun chromeShrinkingNeedsNoScroll() {
        assertFalse(reanchorsToTail(chromeGrown, atTail, lastVisibleIndex = 9, itemCount = 10))
    }

    @Test
    fun theFirstLayoutIsNotAMove() {
        assertFalse(reanchorsToTail(null, chromeGrown, lastVisibleIndex = 9, itemCount = 10))
        assertFalse(reanchorsToTail(TailRest(0, 0), chromeGrown, lastVisibleIndex = 9, itemCount = 10))
    }

    @Test
    fun anEmptyListHasNoTail() {
        assertFalse(reanchorsToTail(atTail, chromeGrown, lastVisibleIndex = null, itemCount = 0))
    }

    // The frames a locked code-workspace chat opened offline produced on a 1080x2340 phone: the open
    // lands on the tail, then the messages above it settle 414px taller, then the workspace rows
    // measure in, raising the bottom reserve by 169 and then 126px.
    private val opened = TailRest(restLine = 1625, overhang = 0)
    private val messagesSettled = opened.copy(overhang = 414)
    private val rowsIn = TailRest(restLine = 1456, overhang = 169)
    private val rowsWrapped = TailRest(restLine = 1330, overhang = 126)

    @Test
    fun aPinnedTailIsHeldThroughEveryFrameOfTheOpen() {
        listOf(messagesSettled, rowsIn, rowsWrapped).forEach { assertTrue(holdsPinnedTail(pinned = true, rest = it), "$it") }
    }

    @Test
    fun withoutThePinTheChromeGrowthAfterTheMessagesSettledIsMissed() {
        val settledThenAnchored = messagesSettled
        val chromeGrown = settledThenAnchored.copy(restLine = 1330, overhang = 295)
        assertFalse(reanchorsToTail(settledThenAnchored, chromeGrown, lastVisibleIndex = 13, itemCount = 14))
        assertTrue(holdsPinnedTail(pinned = true, rest = chromeGrown))
    }

    @Test
    fun anUnpinnedListIsNeverHeld() {
        listOf(messagesSettled, rowsIn, rowsWrapped).forEach { assertFalse(holdsPinnedTail(pinned = false, rest = it)) }
    }

    @Test
    fun aTailAtRestOrAShortListNeedsNoScroll() {
        assertFalse(holdsPinnedTail(pinned = true, rest = opened))
        assertFalse(holdsPinnedTail(pinned = true, rest = opened.copy(overhang = -800)))
        assertFalse(holdsPinnedTail(pinned = true, rest = opened.copy(overhang = 1)))
    }

    @Test
    fun aPressOrAFindTakesThePin() {
        assertFalse(nextTailPin(pinned = true, touching = true, scrolling = false, wasScrolling = false, atTail = true))
    }

    @Test
    fun aScrollOfTheReadersTakesThePinWhileItRuns() {
        assertFalse(nextTailPin(pinned = true, touching = false, scrolling = true, wasScrolling = false, atTail = true))
    }

    @Test
    fun aScrollThatComesToRestAwayFromTheTailLeavesItUnpinned() {
        assertFalse(nextTailPin(pinned = false, touching = false, scrolling = false, wasScrolling = true, atTail = false))
    }

    @Test
    fun aScrollThatComesToRestOnTheTailPinsItAgain() {
        assertTrue(nextTailPin(pinned = false, touching = false, scrolling = false, wasScrolling = true, atTail = true))
    }

    @Test
    fun aTapThatIsNotAScrollDoesNotPinAgain() {
        assertFalse(nextTailPin(pinned = false, touching = false, scrolling = false, wasScrolling = false, atTail = true))
    }

    @Test
    fun layoutAloneKeepsThePin() {
        assertTrue(nextTailPin(pinned = true, touching = false, scrolling = false, wasScrolling = false, atTail = false))
    }
}
