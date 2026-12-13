package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerControls
import com.garfiec.librechat.feature.chat.screen.SharedChatDisplay
import com.garfiec.librechat.feature.chat.viewmodel.SubagentThreadPanelError
import com.garfiec.librechat.feature.chat.viewmodel.SubagentThreadPanelUiState

// The child-thread panel's header and its states before a page is on screen: as a sheet (close on
// the end, expand beside it), and beside the chat with a failed read.

@PreviewNarrowScreens
@Composable
private fun SubagentThreadPanelSheetPreview() = PanelSurface(
    UiStyle.MATERIAL,
    SubagentThreadPanelUiState(isLoading = false, error = SubagentThreadPanelError.NOT_FOUND),
    ArtifactViewerControls(inSheet = true, onExpand = {}, onCollapse = null),
)

@PreviewNarrowScreens
@Composable
private fun SubagentThreadPanelPaneGlassPreview() = PanelSurface(
    UiStyle.LIQUID_GLASS,
    SubagentThreadPanelUiState(isLoading = false, error = SubagentThreadPanelError.FAILED),
    ArtifactViewerControls(inSheet = false, onExpand = {}, onCollapse = null),
)

@Composable
private fun PanelSurface(style: UiStyle, state: SubagentThreadPanelUiState, controls: ArtifactViewerControls) {
    LibreChatTheme(darkTheme = false, uiStyle = style) {
        SubagentThreadPanelContent(
            title = "Compare the three hosting plans the user listed and recommend one",
            state = state,
            display = SharedChatDisplay(),
            controls = controls,
            actions = SubagentThreadPanelActions(onClose = {}, onRefresh = {}, onLoadEarlier = {}, onCopyMessage = {}),
            modifier = Modifier.fillMaxWidth().height(420.dp).background(MaterialTheme.colorScheme.surface),
        )
    }
}
