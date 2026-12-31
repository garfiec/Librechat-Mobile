package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactKind
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

private val listActions = ArtifactLibraryActions({}, {}, {}, {}, {}, {}, {})

private val library = ArtifactLibraryUiState(
    available = true,
    rows = listOf(
        LibraryArtifactRow("a1", "Harbour guide for the June trip, with ferries and opening hours", LibraryArtifactKind.HTML, 3),
        LibraryArtifactRow("a2", "Ferry prices", LibraryArtifactKind.REACT, 7, live = true, busy = true),
        LibraryArtifactRow("a3", null, LibraryArtifactKind.DIAGRAM, 2),
    ),
)

private val archive = library.copy(
    archive = true,
    rows = library.rows.map { it.copy(busy = false, owner = "Bea Lindqvist-Montgomery") },
)

private val viewer = LibraryArtifactViewerUiState(
    title = "Harbour guide",
    kind = LibraryArtifactKind.HTML,
    version = 3,
    currentVersion = 3,
    failed = true,
    loading = false,
    canDelete = true,
    archived = true,
)

private val viewerActions = LibraryArtifactViewerActions(
    onBack = {},
    onRetry = {},
    onShowVersion = {},
    onRestore = {},
    onOpenVersions = {},
    onEditDetails = {},
    onDelete = {},
    sharing = LibrarySharingActions(),
    links = LibraryPageLinkActions({}, {}, {}),
)

@Composable
private fun Library(state: ArtifactLibraryUiState, style: UiStyle = UiStyle.MATERIAL) =
    LibreChatTheme(darkTheme = style == UiStyle.LIQUID_GLASS, uiStyle = style) { ArtifactLibraryContent(state, listActions) }

@PreviewNarrowScreens
@Composable
private fun LibraryPreview() = Library(library)

@PreviewNarrowScreens
@Composable
private fun LibraryGlassPreview() = Library(library, UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun ArchivePreview() = Library(archive)

@PreviewNarrowScreens
@Composable
private fun EmptyArchivePreview() = Library(archive.copy(rows = emptyList()))

@PreviewNarrowScreens
@Composable
private fun ArchivedViewerPreview() = LibreChatTheme { LibraryArtifactViewerContent(viewer, viewerActions, frame = { _, _ -> }) }

private val broken = viewer.copy(
    failed = false,
    archived = false,
    url = "u",
    canEdit = true,
    fromChat = true,
    problems = LibraryProblems(
        listOf(
            LibraryProblem(LibraryProblemKind.ERROR, "rates is undefined", "App.tsx:18"),
            LibraryProblem(LibraryProblemKind.FILE, "img/ferry.png", "not_in_artifact"),
        ),
    ),
)

@PreviewNarrowScreens
@Composable
private fun BrokenPagePreview() = LibreChatTheme { LibraryArtifactViewerContent(broken, viewerActions, frame = { _, _ -> }) }

@PreviewNarrowScreens
@Composable
private fun BrokenPageGlassPreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.LIQUID_GLASS) {
    LibraryArtifactViewerContent(broken, viewerActions, frame = { _, _ -> })
}
