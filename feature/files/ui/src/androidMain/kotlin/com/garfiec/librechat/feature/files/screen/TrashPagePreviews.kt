package com.garfiec.librechat.feature.files.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.common.datetime.DateTimeFormatPrefs
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.datetime.ProvideDateTimeFormat
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.files.TrashedFileDisplayData
import com.garfiec.librechat.feature.files.viewmodel.TrashUiState

// The Files pager's Trash page: rows with their purge date, one mid-restore, and the empty page.

@PreviewNarrowScreens
@Composable
private fun TrashPagePreview() = TrashPreviewSurface(UiStyle.MATERIAL) {
    TrashPage(
        trash = TrashUiState(files = SampleTrash, busyFileIds = setOf("t2")),
        active = true,
        contentPadding = PaddingValues(),
        onRestore = {},
        onPurge = {},
        onLoadMore = {},
        onRetry = {},
    )
}

@PreviewNarrowScreens
@Composable
private fun TrashPageGlassPreview() = TrashPreviewSurface(UiStyle.LIQUID_GLASS) {
    TrashPage(
        trash = TrashUiState(files = SampleTrash),
        active = true,
        contentPadding = PaddingValues(),
        onRestore = {},
        onPurge = {},
        onLoadMore = {},
        onRetry = {},
    )
}

@PreviewNarrowScreens
@Composable
private fun TrashPageEmptyPreview() = TrashPreviewSurface(UiStyle.MATERIAL) {
    TrashPage(
        trash = TrashUiState(),
        active = true,
        contentPadding = PaddingValues(),
        onRestore = {},
        onPurge = {},
        onLoadMore = {},
        onRetry = {},
    )
}

@Composable
private fun TrashPreviewSurface(style: UiStyle, content: @Composable () -> Unit) {
    LibreChatTheme(darkTheme = true, uiStyle = style) {
        Surface(color = MaterialTheme.colorScheme.surface) {
            ProvideDateTimeFormat(DateTimeFormatPrefs(), content)
        }
    }
}

private val SampleTrash = listOf(
    TrashedFileDisplayData(
        fileId = "t1",
        filename = "Quarterly report Q3 2026 with the appendix and the board's notes.docx",
        type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        formattedSize = "1.2 MB",
        purgeAfter = "2027-01-10T15:45:00Z",
    ),
    TrashedFileDisplayData(
        fileId = "t2",
        filename = "sunset.png",
        type = "image/png",
        formattedSize = "842 KB",
        purgeAfter = "2027-01-09T08:00:00Z",
    ),
    TrashedFileDisplayData(
        fileId = "t3",
        filename = "notes.txt",
        type = "text/plain",
        formattedSize = "3 KB",
        purgeAfter = null,
    ),
)
