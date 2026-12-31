package com.garfiec.librechat.shared.navigation

import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.feature.agents.navigation.AgentMarketplace
import com.garfiec.librechat.feature.chat.navigation.ArtifactLibrary
import com.garfiec.librechat.feature.chat.navigation.PromptsLibrary
import com.garfiec.librechat.feature.conversations.drawer.WorkspaceDestination
import com.garfiec.librechat.feature.conversations.navigation.ArchivedConversations
import com.garfiec.librechat.feature.conversations.navigation.Bookmarks
import com.garfiec.librechat.feature.files.navigation.Files
import com.garfiec.librechat.feature.schedules.navigation.SchedulesList
import com.garfiec.librechat.feature.settings.navigation.McpServers
import com.garfiec.librechat.feature.settings.navigation.Memories
import com.garfiec.librechat.feature.settings.navigation.SharedLinks
import com.garfiec.librechat.feature.skills.navigation.SkillsList

/** The screen a Workspace row opens. */
internal fun WorkspaceDestination.route(): NavKey = when (this) {
    WorkspaceDestination.AGENTS -> AgentMarketplace
    WorkspaceDestination.SKILLS -> SkillsList
    WorkspaceDestination.PROMPTS -> PromptsLibrary
    WorkspaceDestination.MCP_SERVERS -> McpServers
    WorkspaceDestination.SCHEDULES -> SchedulesList
    WorkspaceDestination.MEMORIES -> Memories
    WorkspaceDestination.BOOKMARKS -> Bookmarks
    WorkspaceDestination.FILES -> Files
    WorkspaceDestination.ARTIFACTS -> ArtifactLibrary
    WorkspaceDestination.SHARED_LINKS -> SharedLinks
    WorkspaceDestination.ARCHIVED -> ArchivedConversations
}
