package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.schedules.viewmodel.AgentChoice
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleDraft
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleEditorUiState

@PreviewNarrowScreens
@Composable
private fun ScheduleEditorMaterialPreview() = EditorHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun ScheduleEditorGlassPreview() = EditorHost(UiStyle.LIQUID_GLASS)

/** A new schedule on a server that takes `mcpStrict`, so Tool access shows its switch. */
@Composable
private fun EditorHost(style: UiStyle) {
    LibreChatTheme(darkTheme = true, uiStyle = style) {
        ScheduleEditorScreenContent(
            uiState = ScheduleEditorUiState(
                draft = ScheduleDraft(
                    name = "Daily PR digest",
                    prompt = "Summarize yesterday's merged PRs",
                    agentId = "a1",
                    timezone = "America/Chicago",
                ),
                agents = listOf(AgentChoice("a1", "Repo helper")),
                isLoading = false,
                offersMcpStrict = true,
            ),
            snackbarHostState = remember { SnackbarHostState() },
            onBack = {},
            onDiscardChanges = {},
            onDismissDiscard = {},
            onSave = {},
            onReload = {},
            onChange = {},
        )
    }
}
