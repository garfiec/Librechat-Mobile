package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

private val index = LibraryCodeFile("index.html", 1_843)
private val app = LibraryCodeFile("App.tsx", 1_210)

private val editing = LibraryArtifactEditorUiState(
    version = 3,
    files = listOf(index, LibraryCodeFile("css/site.css", 4_210)),
    file = index,
    content = LibraryEditorContent.Text(
        TextFieldState(
            """
            <!doctype html>
            <h1 class="title">Harbour guide</h1>
            <!-- Ferries leave every half hour, on Sundays every hour, from the pier by the lighthouse -->
            <script src="ferries.js"></script>
            """.trimIndent(),
        ),
    ),
    changed = setOf("index.html"),
)

private val building = editing.copy(
    files = listOf(app),
    file = app,
    content = LibraryEditorContent.Text(
        TextFieldState(
            """
            export default function App() {
              return (
                <main>
                  {ferries.map((f => <Row f={f} />)}
                </main>
              );
            }
            """.trimIndent(),
        ),
    ),
    changed = setOf("App.tsx"),
    mark = LibraryEditorMark("App.tsx", 4),
    notice = LibraryEditorNotice.BuildFailed(listOf(LibraryBuildProblem("Expected \")\" but found \"}\"", "App.tsx", 4, 39))),
)

private fun refused(reason: LibraryEditorRefusal) = editing.copy(notice = LibraryEditorNotice.Refused(reason))

@Composable
private fun Editor(state: LibraryArtifactEditorUiState, style: UiStyle = UiStyle.MATERIAL) =
    LibreChatTheme(darkTheme = style == UiStyle.LIQUID_GLASS, uiStyle = style) {
        LibraryArtifactEditorContent(state, LibraryArtifactEditorActions())
    }

@PreviewNarrowScreens
@Composable
private fun EditingPreview() = Editor(editing)

@PreviewNarrowScreens
@Composable
private fun EditingGlassPreview() = Editor(editing, UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun PublishFormPreview() = LibreChatTheme {
    LibraryPublishForm(LibraryEditorQuestion.Publish(4, listOf("index.html"), TextFieldState("Bigger title")), onPublish = {})
}

@PreviewNarrowScreens
@Composable
private fun PublishingPreview() = Editor(editing.copy(publishing = true))

@PreviewNarrowScreens
@Composable
private fun DiscardPreview() = Editor(editing.copy(question = LibraryEditorQuestion.Discard))

@PreviewNarrowScreens
@Composable
private fun ResumePreview() = Editor(
    LibraryArtifactEditorUiState(question = LibraryEditorQuestion.Resume(3, listOf("index.html", "css/site.css"))),
)

@PreviewNarrowScreens
@Composable
private fun OtherFileConflictPreview() = Editor(editing.copy(notice = LibraryEditorNotice.Conflict(4, emptyList())))

@PreviewNarrowScreens
@Composable
private fun SameFileConflictPreview() = Editor(editing.copy(notice = LibraryEditorNotice.Conflict(4, listOf("index.html"))))

@PreviewNarrowScreens
@Composable
private fun SameFileConflictGlassPreview() =
    Editor(editing.copy(notice = LibraryEditorNotice.Conflict(4, listOf("index.html"))), UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun ReplacePreview() = Editor(editing.copy(question = LibraryEditorQuestion.Replace(4, listOf("index.html"))))

@PreviewNarrowScreens
@Composable
private fun BuildFailedPreview() = Editor(building)

@PreviewNarrowScreens
@Composable
private fun UnclearPreview() = Editor(editing.copy(notice = LibraryEditorNotice.Unclear))

@PreviewNarrowScreens
@Composable
private fun NotKeptPreview() = Editor(editing.copy(notice = LibraryEditorNotice.Unclear, notKept = true))

/** What a phone on its side leaves over the keyboard. */
@Preview(name = "1.0x", widthDp = 800, heightDp = 136, showBackground = true)
@Preview(name = "2.0x", widthDp = 800, heightDp = 136, fontScale = 2f, showBackground = true)
@Composable
private fun OverKeyboardPreview() = LibreChatTheme {
    LibraryArtifactEditorContent(
        state = editing.copy(notice = LibraryEditorNotice.Conflict(4, listOf("index.html"))),
        actions = LibraryArtifactEditorActions(),
        isKeyboardUp = true,
    )
}

@PreviewNarrowScreens
@Composable
private fun FileTooLargePreview() = Editor(editing.copy(notice = LibraryEditorNotice.FileTooLarge("index.html", 2_097_152)))

@PreviewNarrowScreens
@Composable
private fun GonePreview() = Editor(refused(LibraryEditorRefusal.GONE))

@PreviewNarrowScreens
@Composable
private fun BlockedPreview() = Editor(refused(LibraryEditorRefusal.BLOCKED))

@PreviewNarrowScreens
@Composable
private fun OfflinePreview() = Editor(refused(LibraryEditorRefusal.OFFLINE))

@PreviewNarrowScreens
@Composable
private fun TooLargeToEditPreview() = Editor(editing.copy(content = LibraryEditorContent.TooLarge, changed = emptySet()))

@PreviewNarrowScreens
@Composable
private fun MixedLineEndingsPreview() = Editor(editing.copy(content = LibraryEditorContent.MixedLineEndings, changed = emptySet()))
