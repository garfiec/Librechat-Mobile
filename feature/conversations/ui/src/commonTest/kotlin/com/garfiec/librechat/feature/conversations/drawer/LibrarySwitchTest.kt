package com.garfiec.librechat.feature.conversations.drawer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals

class LibrarySwitchTest {

    // A phone: 88dp cells, an 8dp touch slop and a 400dp/s fling, in panels.
    private val tapSlop = 0.09f
    private val flingVelocity = 4.5f

    // A cancelled scope, so the launched snaps and springs never run and no frame clock is needed.
    private fun switchOn(tab: DrawerTab) = LibrarySwitch(CoroutineScope(Job().apply { cancel() }), tab)

    private fun LibrarySwitch.release(velocity: Float) = release(velocity, flingVelocity, tapSlop)

    @Test
    fun `a short fast flick off Chats selects Projects`() {
        val switch = switchOn(DrawerTab.Chats)
        switch.startDrag(DrawerTab.Chats)
        switch.dragBy(0.045f)

        assertEquals(DrawerTab.Projects, switch.release(velocity = 10f))
        assertEquals(DrawerTab.Projects, switch.target)
    }

    @Test
    fun `a short fast flick off Projects selects Chats`() {
        val switch = switchOn(DrawerTab.Projects)
        switch.startDrag(DrawerTab.Projects)
        switch.dragBy(-0.045f)

        assertEquals(DrawerTab.Chats, switch.release(velocity = -10f))
        assertEquals(DrawerTab.Chats, switch.target)
    }

    @Test
    fun `a click that moves a pixel selects the cell it pressed`() {
        val switch = switchOn(DrawerTab.Chats)
        switch.startDrag(DrawerTab.Projects)
        switch.dragBy(0.01f)

        assertEquals(DrawerTab.Projects, switch.release(velocity = 0.5f))
    }

    @Test
    fun `a slow short drag springs back`() {
        val switch = switchOn(DrawerTab.Chats)
        switch.startDrag(DrawerTab.Chats)
        switch.dragBy(0.045f)

        assertEquals(DrawerTab.Chats, switch.release(velocity = 1f))
    }
}
