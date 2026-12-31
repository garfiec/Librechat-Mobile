package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

private val editing = ArtifactEditorUiState(
    content = ArtifactEditorText.Text(
        TextFieldState(
            """
            <!doctype html>
            <h1 class="title">Harbour guide</h1>
            <!-- Ferries leave every half hour, on Sundays every hour, from the pier by the lighthouse -->
            """.trimIndent(),
        ),
    ),
    isChanged = true,
    canSave = true,
)

private val conflict = ArtifactEditorNotice.Conflict(
    before = "<h1>Harbour guide</h1>\n<p>Every half hour</p>",
    theirs = "<h1>Harbour guide</h1>\n<p>Every hour</p>\n<p>On Sundays every two hours</p>",
)

@Composable
private fun Editor(state: ArtifactEditorUiState, style: UiStyle = UiStyle.MATERIAL) =
    LibreChatTheme(darkTheme = style == UiStyle.LIQUID_GLASS, uiStyle = style) {
        ArtifactEditorContent("Harbour guide", state, ArtifactEditorActions())
    }

@PreviewNarrowScreens
@Composable
private fun EditingPreview() = Editor(editing)

@PreviewNarrowScreens
@Composable
private fun ConflictPreview() = Editor(editing.copy(notice = conflict))

@PreviewNarrowScreens
@Composable
private fun ConflictGlassPreview() = Editor(editing.copy(notice = conflict), UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun UnclearPreview() = Editor(editing.copy(notice = ArtifactEditorNotice.Unclear))

@PreviewNarrowScreens
@Composable
private fun GonePreview() = Editor(ArtifactEditorUiState(ArtifactEditorText.Gone))

@PreviewNarrowScreens
@Composable
private fun ChangePreview() = LibreChatTheme { ArtifactChange(conflict) }
