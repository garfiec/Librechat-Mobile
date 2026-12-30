package com.garfiec.librechat.feature.agents.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.A2aAgentOption
import com.garfiec.librechat.core.model.ArtifactsMode
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.components.acl.AclSharingActions
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.agents.components.model.AgentAdvancedSettings
import com.garfiec.librechat.feature.agents.components.model.AgentArtifactsChoice
import com.garfiec.librechat.feature.agents.components.model.AgentCapabilities
import com.garfiec.librechat.feature.agents.screen.InstructionsField
import com.garfiec.librechat.feature.agents.screen.SelectedToolRow
import com.garfiec.librechat.feature.agents.viewmodel.AgentAclUiState
import com.garfiec.librechat.feature.agents.viewmodel.AgentMemoryChoice
import com.garfiec.librechat.feature.agents.viewmodel.AgentRuntimeView
import com.garfiec.librechat.feature.agents.viewmodel.RemoteAgentSummary
import com.garfiec.librechat.feature.agents.viewmodel.RemoteConflict

// The agent editor's collapsible headers and rows, hosted in the form's 16dp gutters.

@PreviewNarrowScreens
@Composable
private fun EditorHeadersMaterialPreview() = EditorRowSurface(UiStyle.MATERIAL) { EditorHeadersHost() }

@PreviewNarrowScreens
@Composable
private fun EditorHeadersGlassPreview() = EditorRowSurface(UiStyle.LIQUID_GLASS) { EditorHeadersHost() }

@Composable
private fun EditorRowSurface(style: UiStyle, content: @Composable () -> Unit) {
    LibreChatTheme(darkTheme = true, uiStyle = style) {
        // The form's text takes its colour from the screen's surface, which a preview has none of.
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content)
    }
}

/** Every collapsible section header the editor stacks, plus the instructions header and a tool row. */
@Composable
private fun EditorHeadersHost() {
    var instructions by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        InstructionsField(value = instructions, onValueChange = { instructions = it })
        SelectedToolRow(
            toolName = "web_search",
            toolDescription = "Searches the web and cites the pages it read for every answer",
            onRemove = {},
        )
        AgentAdvancedPanel(
            settings = AgentAdvancedSettings(),
            onSettingsChange = {},
            provider = "openAI",
            model = "gpt-4o",
            extendedEffortSupported = false,
        )
        AgentActionsPanel(actions = emptyList(), onSaveAction = { _, _, _ -> }, onDeleteAction = {})
        AgentAclSharingSection(
            uiState = AgentAclUiState(canShare = true),
            access = AclState.Closed,
            actions = AclSharingActions.None,
            onOpen = {},
            onClose = {},
            onRetryShareCheck = {},
        )
        AgentChainSection(
            chainAgentIds = listOf("a", "b"),
            availableAgents = emptyList(),
            onRemoveChain = {},
        )
        AgentHandoffsSection(
            edges = emptyList(),
            availableAgents = emptyList(),
            currentAgentId = null,
            onAddEdge = {},
            onUpdateEdge = { _, _ -> },
            onRemoveEdge = {},
        )
    }
}

@PreviewNarrowScreens
@Composable
private fun RuntimeMaterialPreview() = EditorRowSurface(UiStyle.MATERIAL) { RuntimeHost() }

@PreviewNarrowScreens
@Composable
private fun RuntimeGlassPreview() = EditorRowSurface(UiStyle.LIQUID_GLASS) { RuntimeHost() }

/** A switch to a remote agent, then the memory, caller and address sections of one that runs here. */
@Composable
private fun RuntimeHost() {
    val travel = A2aAgentOption(id = "travel", label = "Travel desk")
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        AgentRuntimeSection(
            view = AgentRuntimeView(
                options = listOf(travel),
                picked = travel,
                summary = RemoteAgentSummary.Loaded("Travel desk", "Books trains, flights and hotels.", "travel.example.com"),
                isSwitching = true,
                conflicts = listOf(RemoteConflict.TOOLS, RemoteConflict.SKILLS, RemoteConflict.HANDOFFS),
                showsLocalSettings = false,
            ),
            onSelect = {},
            onRetry = {},
        )
        AgentMemorySection(choice = AgentMemoryChoice.READ, scope = null, onChoiceChange = {}, onScopeChange = {})
        AgentCallersSection(
            allowParameterOverrides = null,
            allowCallerInstructions = false,
            onAllowParameterOverridesChange = {},
            onAllowCallerInstructionsChange = {},
        )
        AgentA2aAddress(
            address = "https://chat.example.com/api/agents/a2a/v1/agent_a1b2c3d4e5f6/agent-card.json",
            onCopy = {},
        )
    }
}

@PreviewNarrowScreens
@Composable
private fun ArtifactsChoiceMaterialPreview() = EditorRowSurface(UiStyle.MATERIAL) { ArtifactsChoiceHost() }

@PreviewNarrowScreens
@Composable
private fun ArtifactsChoiceGlassPreview() = EditorRowSurface(UiStyle.LIQUID_GLASS) { ArtifactsChoiceHost() }

@Composable
private fun ArtifactsChoiceHost() {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
        listOf(AgentArtifactsChoice.LIBRARY, AgentArtifactsChoice.IN_CHAT).forEach { choice ->
            AgentCapabilitiesSection(
                capabilities = AgentCapabilities(artifactsMode = ArtifactsMode.DEFAULT),
                artifactsChoice = choice,
                artifactsChoices = AgentArtifactsChoice.entries,
                onArtifactsChoiceChange = {},
                onCapabilitiesChange = {},
            )
        }
    }
}
