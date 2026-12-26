package com.garfiec.librechat.feature.settings.screen

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.garfiec.librechat.core.model.code.CodeWorkerCommand
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.settings.viewmodel.CodeControlPlaneOption
import com.garfiec.librechat.feature.settings.viewmodel.CodeExecutionUiState
import com.garfiec.librechat.feature.settings.viewmodel.CodeMachineRow
import com.garfiec.librechat.feature.settings.viewmodel.CodeMachineStatusLabel

@PreviewNarrowScreens
@Composable
private fun CodeExecutionConnectPreview() = CodeExecutionHost(
    UiStyle.MATERIAL,
    previewState.copy(setupCommand = CodeWorkerCommand.computerSetup("https://chat.example.com")),
)

@PreviewNarrowScreens
@Composable
private fun CodeExecutionConnectGlassPreview() = CodeExecutionHost(
    UiStyle.LIQUID_GLASS,
    previewState.copy(setupCommand = CodeWorkerCommand.computerSetup("https://chat.example.com")),
)

/** A server without `setupInstance`: the pairing form alone. */
@PreviewNarrowScreens
@Composable
private fun CodeExecutionPairingOnlyPreview() = CodeExecutionHost(UiStyle.MATERIAL, previewState)

private val previewState = CodeExecutionUiState(
    loading = false,
    machines = listOf(
        CodeMachineRow("code-1", "Dev VM", CodeMachineStatusLabel.READY, "native · python", canDelete = true, permissions = emptyList()),
    ),
    controlPlanes = listOf(CodeControlPlaneOption("personal", "Personal computers")),
    pairPlaneId = "personal",
)

@Composable
private fun CodeExecutionHost(style: UiStyle, state: CodeExecutionUiState) {
    LibreChatTheme(darkTheme = true, uiStyle = style) {
        CodeExecutionContent(
            uiState = state,
            snackbarHostState = remember { SnackbarHostState() },
            actions = CodeExecutionActions({}, {}, {}, {}, {}, {}, {}, { _, _, _ -> }, {}, {}, {}, {}, {}),
            onNavigateBack = {},
        )
    }
}
