package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.exhibits.ArtifactCallOutcome
import com.garfiec.librechat.core.model.exhibits.ArtifactToolResult
import com.garfiec.librechat.core.model.exhibits.ArtifactTools
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.LibraryArtifactCallCard
import com.garfiec.librechat.feature.chat.components.LocalOpenLibraryArtifact

private val shown = SharedArtifactUiState(title = "Q3 sales report", kind = "html", url = "https://art.example.com/v/4")

@Composable
private fun Viewer(state: SharedArtifactUiState) = LibreChatTheme {
    SharedArtifactContent(
        state = state,
        onBack = {},
        onRetry = {},
        onOpenLink = {},
        onDismissLink = {},
        frame = { _, modifier -> Box(modifier) },
    )
}

@PreviewNarrowScreens
@Composable
private fun SharedArtifactPreview() = Viewer(shown)

@PreviewNarrowScreens
@Composable
private fun SharedArtifactGonePreview() = Viewer(SharedArtifactUiState(isLink = true, problem = SharedArtifactProblem.GONE))

@PreviewNarrowScreens
@Composable
private fun SharedChatCardsPreview() = LibreChatTheme {
    CompositionLocalProvider(LocalOpenLibraryArtifact provides { _, _ -> }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LibraryArtifactCallCard(
                toolName = ArtifactTools.CREATE,
                outcome = ArtifactCallOutcome.Done(ArtifactToolResult("a1", 4, "html", "Q3 sales report"), shared = true),
                title = null,
            )
            LibraryArtifactCallCard(
                toolName = ArtifactTools.CREATE,
                outcome = ArtifactCallOutcome.Locked(ArtifactToolResult(null, 1, "react", "Forecast model"), ended = null),
                title = null,
            )
        }
    }
}
