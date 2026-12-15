package com.garfiec.librechat.feature.files.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.ui.components.PdfPasswordPromptUi
import com.garfiec.librechat.core.ui.media.MediaPreviewState
import com.garfiec.librechat.feature.files.FileDisplayData
import com.garfiec.librechat.feature.files.FilePreviewDisplayData
import com.garfiec.librechat.feature.files.TrashedFileDisplayData
import com.garfiec.librechat.feature.files.resources.Res
import com.garfiec.librechat.feature.files.resources.filter_all
import com.garfiec.librechat.feature.files.resources.filter_audio
import com.garfiec.librechat.feature.files.resources.filter_documents
import com.garfiec.librechat.feature.files.resources.filter_images
import com.garfiec.librechat.feature.files.resources.filter_trash
import com.garfiec.librechat.feature.files.resources.filter_video
import com.garfiec.librechat.feature.files.resources.no_filter_audio
import com.garfiec.librechat.feature.files.resources.no_filter_documents
import com.garfiec.librechat.feature.files.resources.no_filter_images
import com.garfiec.librechat.feature.files.resources.no_filter_video
import com.garfiec.librechat.feature.files.resources.sort_date
import com.garfiec.librechat.feature.files.resources.sort_name
import com.garfiec.librechat.feature.files.resources.sort_size
import com.garfiec.librechat.feature.files.resources.sort_type
import com.garfiec.librechat.feature.files.resources.trash_empty
import com.garfiec.librechat.feature.files.resources.trash_move_failed
import com.garfiec.librechat.feature.files.resources.trash_purge_failed
import com.garfiec.librechat.feature.files.resources.trash_restore_failed
import org.jetbrains.compose.resources.StringResource

/**
 * The Files pager's pages. [emptyTitle] is null for [ALL], whose empty state is the general "no
 * files" one. [TRASH] lists the server's Trash, not a type of the user's files: it is a page only
 * where the server has one ([FilesUiState.filters]) and matches none of them.
 */
enum class FileTypeFilter(val label: StringResource, val emptyTitle: StringResource?) {
    ALL(Res.string.filter_all, null),
    IMAGES(Res.string.filter_images, Res.string.no_filter_images),
    DOCUMENTS(Res.string.filter_documents, Res.string.no_filter_documents),
    AUDIO(Res.string.filter_audio, Res.string.no_filter_audio),
    VIDEO(Res.string.filter_video, Res.string.no_filter_video),
    TRASH(Res.string.filter_trash, Res.string.trash_empty),
    ;

    fun matches(type: String): Boolean = when (this) {
        ALL -> true
        IMAGES -> type.startsWith("image/")
        DOCUMENTS -> type.startsWith("application/") || type.startsWith("text/")
        AUDIO -> type.startsWith("audio/")
        VIDEO -> type.startsWith("video/")
        TRASH -> false
    }
}

/** The picker's pages where the server searches: the three views `GET /api/files/catalog` serves. */
val CATALOG_FILTERS: List<FileTypeFilter> = listOf(FileTypeFilter.ALL, FileTypeFilter.IMAGES, FileTypeFilter.DOCUMENTS)

/** Messages the files screen shows once, as a snackbar. */
enum class FilesNotice(val message: StringResource) {
    TRASH_FAILED(Res.string.trash_move_failed),
    RESTORE_FAILED(Res.string.trash_restore_failed),
    PURGE_FAILED(Res.string.trash_purge_failed),
}

/**
 * Files just moved to the Trash, offered back by a snackbar's Undo until it closes. [someKept]: the
 * server refused some of the files, which the Undo snackbar says itself (no separate notice, which
 * it would replace).
 */
@Immutable
data class TrashUndo(val id: Long, val count: Int, val someKept: Boolean = false)

/** The Trash page: loaded the first time it is shown, and again after a change elsewhere. */
@Immutable
data class TrashUiState(
    val files: List<TrashedFileDisplayData> = emptyList(),
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val canLoadMore: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** Rows with a restore or purge in flight; their actions are disabled. */
    val busyFileIds: Set<String> = emptySet(),
    /** How many files the Trash holds, for its tab; null until the server has said. */
    val total: Int? = null,
)

// Stored strings are decoupled from the constant names so renaming a constant can't orphan a saved
// preference (matches StarredModelsDisplay/ContextBarPlacement/etc. in :core:data).
enum class FileSortField(val label: StringResource) {
    NAME(Res.string.sort_name),
    DATE(Res.string.sort_date),
    SIZE(Res.string.sort_size),
    TYPE(Res.string.sort_type);

    companion object {
        fun fromString(value: String?): FileSortField = when (value) {
            "name" -> NAME
            "size" -> SIZE
            "type" -> TYPE
            else -> DATE
        }
    }

    fun toStorageString(): String = when (this) {
        NAME -> "name"
        DATE -> "date"
        SIZE -> "size"
        TYPE -> "type"
    }
}

enum class FileSortOrder {
    ASCENDING,
    DESCENDING;

    companion object {
        fun fromString(value: String?): FileSortOrder =
            if (value == "ascending") ASCENDING else DESCENDING
    }

    fun toStorageString(): String = when (this) {
        ASCENDING -> "ascending"
        DESCENDING -> "descending"
    }
}

enum class FileViewMode {
    LIST,
    GRID;

    companion object {
        fun fromString(value: String?): FileViewMode = when (value) {
            "list" -> LIST
            else -> GRID
        }
    }

    fun toStorageString(): String = when (this) {
        LIST -> "list"
        GRID -> "grid"
    }
}

@Immutable
data class FilesUiState(
    /** The selected filter's page: `filesByFilter[selectedFilter]`. */
    val displayFiles: List<FileDisplayData> = emptyList(),
    /**
     * Every filter's page, so the pager can show the one being swiped in before it's selected. A
     * searching picker's page is absent until the server answered it.
     */
    val filesByFilter: Map<FileTypeFilter, List<FileDisplayData>> = emptyMap(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    /** The server pages the list and has more; the selected page asks for it at its end. */
    val canLoadMore: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isUploading: Boolean = false,
    val uploadFilename: String = "",
    val uploadProgress: Float? = null,
    val error: String? = null,
    val selectedFilter: FileTypeFilter = FileTypeFilter.ALL,
    val isSelectionMode: Boolean = false,
    val isPickerMode: Boolean = false,
    val selectedFileIds: Set<String> = emptySet(),
    val sortField: FileSortField = FileSortField.DATE,
    val sortOrder: FileSortOrder = FileSortOrder.DESCENDING,
    val previewFile: FilePreviewDisplayData? = null,
    val mediaPreview: MediaPreviewState? = null,
    val hasFiles: Boolean = false,
    val viewMode: FileViewMode = FileViewMode.GRID,
    /**
     * MIME types to filter the system file picker to, derived from the server's
     * `supportedMimeTypes` allowlist. Empty means "show everything" — either the server
     * configured no allowlist, or it configured one we can't represent faithfully.
     */
    val pickerMimeTypes: List<String> = emptyList(),
    /** A picked PDF needs its password before it can be uploaded; the screen asks for it. */
    val pdfPasswordPrompt: PdfPasswordPromptUi? = null,
    /**
     * The server has a Trash (v0.8.10-rc1): a delete moves files there at once, with an Undo, and
     * the pager gains a Trash page. Without one a delete asks first and is final.
     */
    val trashAvailable: Boolean = false,
    val trash: TrashUiState = TrashUiState(),
    val trashUndo: TrashUndo? = null,
    val notice: FilesNotice? = null,
    /**
     * The picker searches the server (v0.8.10-rc1): the search field's text, and the pages are
     * [CATALOG_FILTERS]. Null where the picker filters the loaded list itself, and outside the picker.
     */
    val catalogSearch: String? = null,
) {
    /**
     * The pager's pages, in order: every type, then the Trash where the server has one; a searching
     * picker's [CATALOG_FILTERS].
     */
    val filters: List<FileTypeFilter>
        get() = when {
            catalogSearch != null -> CATALOG_FILTERS
            trashAvailable -> FileTypeFilter.entries
            else -> FileTypeFilter.entries - FileTypeFilter.TRASH
        }
}
