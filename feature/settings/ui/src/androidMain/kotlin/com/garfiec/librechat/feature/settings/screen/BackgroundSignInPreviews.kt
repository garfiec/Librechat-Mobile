package com.garfiec.librechat.feature.settings.screen

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.DialogPreviewHost
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.settings.viewmodel.BackgroundSignInFailure
import com.garfiec.librechat.feature.settings.viewmodel.BackgroundSignInRowStatus
import com.garfiec.librechat.feature.settings.viewmodel.BackgroundSignInUiState
import com.garfiec.librechat.feature.settings.viewmodel.BackgroundSignInUse

@PreviewNarrowScreens
@Composable
private fun BackgroundSignInRowMaterialPreview() = RowHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun BackgroundSignInRowGlassPreview() = RowHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun BackgroundSignInFailedMaterialPreview() = FailureHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun BackgroundSignInFailedGlassPreview() = FailureHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun RemoveBackgroundSignInGlassPreview() = DialogPreviewHost(UiStyle.LIQUID_GLASS) {
    RemoveBackgroundSignInDialog(active.copy(removeFailed = true), BackgroundSignInActions())
}

@Composable
private fun RowHost(style: UiStyle) = LibreChatTheme(uiStyle = style) {
    Surface { BackgroundSignInRow(active, BackgroundSignInActions()) }
}

@Composable
private fun FailureHost(style: UiStyle) = DialogPreviewHost(style, height = 720.dp) {
    BackgroundSignInFailureDialog(
        failure = BackgroundSignInFailure.NOT_STORED,
        browserUrl = "https://chat.example.com/background-sign-in",
        account = "maya.chen@example.com",
        actions = BackgroundSignInActions(),
    )
}

private val active = BackgroundSignInUiState(
    visible = true,
    status = BackgroundSignInRowStatus.ACTIVE,
    uses = BackgroundSignInUse.entries,
    expiresAt = "2027-01-12T22:48:10Z",
)
