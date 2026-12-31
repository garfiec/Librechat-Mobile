package com.garfiec.librechat.shared.navigation

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.feature.chat.navigation.Chat
import com.garfiec.librechat.feature.chat.navigation.NewChat
import com.garfiec.librechat.feature.conversations.drawer.WorkspaceDestination
import com.garfiec.librechat.feature.conversations.navigation.ProjectChats
import com.garfiec.librechat.feature.conversations.navigation.ProjectInstructions
import com.garfiec.librechat.feature.conversations.navigation.Projects
import com.garfiec.librechat.feature.settings.navigation.SettingsCategory
import com.garfiec.librechat.feature.settings.navigation.SettingsCategoryKey
import com.garfiec.librechat.feature.settings.navigation.SettingsTabbed
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SidebarRouteTest {

    private fun offersSidebar(top: NavKey): Boolean = Navigator(NavBackStack(NewChat(), top)).offersSidebar

    @Test
    fun chats_and_projects_offer_the_sidebar() {
        listOf(NewChat(), Chat("c1"), Projects, ProjectChats("p1", "Recipes"), ProjectInstructions("p1")).forEach {
            assertTrue(offersSidebar(it), "$it")
        }
    }

    @Test
    fun no_workspace_screen_offers_the_sidebar() {
        WorkspaceDestination.entries.forEach { assertFalse(offersSidebar(it.route()), "$it") }
    }

    @Test
    fun settings_does_not_offer_the_sidebar() {
        assertFalse(offersSidebar(SettingsTabbed))
        assertFalse(offersSidebar(SettingsCategory(SettingsCategoryKey.ACCOUNT)))
    }
}
