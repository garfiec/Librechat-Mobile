package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Immutable

/** The library's tabs: what the user made, and what others shared with them. */
enum class LibraryTab { MINE, SHARED }

@Immutable
data class LibraryArtifactRow(
    val artifactId: String,
    /** Null when the artifact has no title. */
    val title: String?,
    /** `html`, `react`, `document` or `diagram`. */
    val kind: String,
    val version: Int,
    /** Its page reads live data on the web, on a server that has this turned on. */
    val live: Boolean = false,
)

@Immutable
data class ArtifactLibraryUiState(
    /** Null until the server's settings and the role are known. */
    val available: Boolean? = null,
    val tab: LibraryTab = LibraryTab.MINE,
    val query: String = "",
    val rows: List<LibraryArtifactRow> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreFailed: Boolean = false,
)

/** What went wrong with an action on the viewer, worded by the screen. */
enum class LibraryActionError { RENAME, DELETE, RESTORE, VERSIONS, LINK_REFUSED, OUTDATED, CONNECT }

@Immutable
data class LibraryVersionRow(val number: Int, val label: String?, val fileCount: Int)

@Immutable
data class LibraryArtifactViewerUiState(
    val title: String? = null,
    val kind: String? = null,
    /** The version on screen. */
    val version: Int? = null,
    val currentVersion: Int? = null,
    /** The signed address the frame loads; null while it is being read. */
    val url: String? = null,
    /** Raised to load the page at [url] again. */
    val round: Int = 0,
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** The page could not draw the artifact, or did not answer. */
    val frameFailed: Boolean = false,
    /** The artifact's address on the web, set once its page asked for live data, which is answered `off` here. */
    val liveDataWebUrl: String? = null,
    val canRename: Boolean = false,
    val canDelete: Boolean = false,
    val canRestore: Boolean = false,
    val canShare: Boolean = false,
    val versions: List<LibraryVersionRow>? = null,
    /** A link the artifact asked to open, waiting for the user's answer. */
    val pendingLink: String? = null,
    val actionError: LibraryActionError? = null,
    /** Set once the artifact is deleted, or the user gave up their access to it; the screen leaves. */
    val deleted: Boolean = false,
    val busy: Boolean = false,
) {
    val outdated: Boolean get() = version != null && currentVersion != null && version < currentVersion
}
