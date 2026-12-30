package com.garfiec.librechat.feature.conversations.drawer

import kotlin.test.Test
import kotlin.test.assertEquals

class WorkspaceUiStateTest {

    @Test
    fun scheduledChatsCarryTheirAttentionCountOnlyWhileShown() {
        val shown = workspaceUiState(WorkspaceDestination.entries, storedIds = emptyList(), schedulesAttention = 2)
        assertEquals(mapOf(WorkspaceDestination.SCHEDULES to 2), shown.badges)

        val hidden =
            workspaceUiState(listOf(WorkspaceDestination.FILES), storedIds = emptyList(), schedulesAttention = 2)
        assertEquals(emptyMap(), hidden.badges)
        assertEquals(emptyMap(), workspaceUiState(WorkspaceDestination.entries, storedIds = emptyList()).badges)
    }

    @Test
    fun eventAutomationsShowTheirEntryWithoutScheduledChats() {
        val eventsOnly = DrawerUiState(schedulesEnabled = false, eventAutomationsEnabled = true)
        assertEquals(true, WorkspaceDestination.SCHEDULES in eventsOnly.visibleWorkspace)
    }
}
