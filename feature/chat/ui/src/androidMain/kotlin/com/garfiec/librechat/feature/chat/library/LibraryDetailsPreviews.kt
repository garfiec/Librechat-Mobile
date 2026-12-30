package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

private val details = LibraryDetailsUi(
    title = TextFieldState("Harbour guide"),
    description = TextFieldState("Ferries, opening hours and tickets for the June trip."),
)

private val versions = LibraryVersionsUi(
    rows = listOf(
        LibraryVersionRow(3, "Night ferries added", fileCount = 4, createdAt = "2026-12-30T09:12:00Z"),
        LibraryVersionRow(2, "Before the redesign that moved the opening hours to the top of the page", 4, "2026-12-28T18:40:00Z"),
        LibraryVersionRow(1, null, fileCount = 1, createdAt = "2026-12-28T18:02:00Z"),
    ),
    hasMore = false,
)

@Composable
private fun Details(state: LibraryDetailsUi, style: UiStyle = UiStyle.MATERIAL) =
    LibreChatTheme(uiStyle = style) { LibraryDetailsDialog(state, onSave = {}, onDismiss = {}) }

@Composable
private fun Versions(state: LibraryVersionsUi, canEdit: Boolean = true, style: UiStyle = UiStyle.MATERIAL) =
    LibreChatTheme(uiStyle = style) { LibraryVersionList(state, shown = 3, canEdit = canEdit, actions = LibraryVersionsActions()) }

@PreviewNarrowScreens
@Composable
private fun DetailsPreview() = Details(details)

@PreviewNarrowScreens
@Composable
private fun DetailsGlassPreview() = Details(details, UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun DetailsConflictPreview() = Details(details.copy(problem = LibrarySaveProblem.CONFLICT))

@PreviewNarrowScreens
@Composable
private fun NotePreview() = LibreChatTheme {
    LibraryNoteDialog(LibraryNoteUi(2, TextFieldState("Before the redesign")), onSave = {}, onDismiss = {})
}

@PreviewNarrowScreens
@Composable
private fun VersionsPreview() = Versions(versions)

@PreviewNarrowScreens
@Composable
private fun VersionsGlassPreview() = Versions(versions, style = UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun VersionsFailedPreview() = Versions(versions.copy(hasMore = true, failed = true), canEdit = false)
