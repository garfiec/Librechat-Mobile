package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.codeRows

private val index = LibraryCodeFile("index.html", 1_843)
private val photo = LibraryCodeFile("images/harbour-at-sunset-with-the-evening-ferry-coming-in.jpg", 389_120)

private val oneFile = LibraryArtifactCodeUiState(
    title = "Harbour guide",
    version = 3,
    files = listOf(index),
    file = index,
    content = LibraryCodeContent.Text(
        codeRows(
            """
            <!doctype html>
            <h1 class="title">Harbour guide</h1>
            <!-- Ferries leave every half hour, on Sundays every hour, from the pier by the lighthouse -->
            <script src="ferries.js"></script>
            """.trimIndent(),
        ),
        "html",
    ),
)

private val severalFiles = oneFile.copy(files = listOf(index, LibraryCodeFile("css/site.css", 4_210), photo))

@Composable
private fun Code(state: LibraryArtifactCodeUiState, style: UiStyle = UiStyle.MATERIAL) =
    LibreChatTheme(darkTheme = style == UiStyle.LIQUID_GLASS, uiStyle = style) {
        LibraryArtifactCodeContent(state, LibraryArtifactCodeActions())
    }

@PreviewNarrowScreens
@Composable
private fun OneFilePreview() = Code(oneFile)

@PreviewNarrowScreens
@Composable
private fun OneFileGlassPreview() = Code(oneFile, UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun SeveralFilesPreview() = Code(severalFiles)

@PreviewNarrowScreens
@Composable
private fun FileChoicesPreview() = LibreChatTheme { FileChoices(index, severalFiles.files, onChoose = {}) }

@PreviewNarrowScreens
@Composable
private fun NotTextPreview() = Code(severalFiles.copy(file = photo, content = LibraryCodeContent.NotText))

@PreviewNarrowScreens
@Composable
private fun TooLargePreview() = Code(severalFiles.copy(file = photo.copy(size = 7_340_032), content = LibraryCodeContent.TooLarge))

@PreviewNarrowScreens
@Composable
private fun FailedLoadPreview() = Code(severalFiles.copy(content = LibraryCodeContent.Failed))

@PreviewNarrowScreens
@Composable
private fun EditablePreview() = Code(severalFiles.copy(canEdit = true))
