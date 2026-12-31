package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Immutable

/** The library's tabs: what the user made, and what others shared with them. */
enum class LibraryTab { MINE, SHARED }

/** What can be done with an artifact, in the order of its menu. */
enum class LibraryMenuItem { COPY_LINK, SHARE, MAKE_COPY, ASK_CHANGE, EDIT_DETAILS, VIEW_CODE, ARCHIVE, UNARCHIVE, DELETE }

fun libraryMenu(
    canShare: Boolean,
    canCopy: Boolean,
    canEdit: Boolean,
    canRemove: Boolean,
    archived: Boolean,
    canViewCode: Boolean = false,
    canAskAgent: Boolean = false,
): List<LibraryMenuItem> =
    buildList {
        add(LibraryMenuItem.COPY_LINK)
        if (canShare) add(LibraryMenuItem.SHARE)
        if (canCopy) add(LibraryMenuItem.MAKE_COPY)
        if (canAskAgent) add(LibraryMenuItem.ASK_CHANGE)
        if (canEdit) add(LibraryMenuItem.EDIT_DETAILS)
        if (canViewCode) add(LibraryMenuItem.VIEW_CODE)
        if (canRemove) {
            add(if (archived) LibraryMenuItem.UNARCHIVE else LibraryMenuItem.ARCHIVE)
            add(LibraryMenuItem.DELETE)
        }
    }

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
    /** Who made it, in the archive, when that is someone else. */
    val owner: String? = null,
    val menu: List<LibraryMenuItem> = listOf(LibraryMenuItem.COPY_LINK),
    /** Something its menu started is under way. */
    val busy: Boolean = false,
)

/** An artifact was archived, or taken out of the archive when not [archived], for everyone. */
@Immutable
data class LibraryArchiveNotice(val artifactId: String, val title: String?, val archived: Boolean)

@Immutable
data class ArtifactLibraryUiState(
    /** Null until the server's settings and the role are known. */
    val available: Boolean? = null,
    /** The list of archived artifacts, which has no tabs. */
    val archive: Boolean = false,
    val tab: LibraryTab = LibraryTab.MINE,
    val query: String = "",
    val rows: List<LibraryArtifactRow> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreFailed: Boolean = false,
    val actionError: LibraryActionError? = null,
    val archiveNotice: LibraryArchiveNotice? = null,
)

/** What went wrong with an action on an artifact, worded by [LibraryNotices]. */
enum class LibraryActionError {
    DELETE,
    RESTORE,
    LINK_REFUSED,
    OUTDATED,
    CONNECT,
    ARCHIVE,
    UNARCHIVE,
    COPY,
    COPY_LIMIT,
    COPY_DENIED,
    COPY_BLOCKED,

    /** It was deleted, or is no longer the user's to see. */
    GONE,
}

enum class LibraryProblemKind { ERROR, FILE, ADDRESS }

/** One thing that is wrong with a page. The page wrote these texts: they are never markup, a link or logged. */
@Immutable
data class LibraryProblem(
    val kind: LibraryProblemKind,
    /** The error, or the address of the file or request. Empty when the page didn't say. */
    val text: String,
    /** Where the error is, why the file did not load, or what blocked the address. */
    val detail: String? = null,
)

/** What a page reports as wrong with it; without [items] it shows nothing. */
@Immutable
data class LibraryProblems(val items: List<LibraryProblem> = emptyList())

/** The page of a newer version, loading beneath the one on screen. With [live] it is given the live data it asks for. */
@Immutable
data class LibraryNextPage(val url: String, val live: Boolean = false)

@Immutable
data class LibraryArtifactViewerUiState(
    val title: String? = null,
    val kind: String? = null,
    /** The version on screen. */
    val version: Int? = null,
    val currentVersion: Int? = null,
    /** The signed address the frame loads; null while it is being read. */
    val url: String? = null,
    /** Takes the place of [url] once it has loaded. */
    val next: LibraryNextPage? = null,
    /** A newer version that has just taken the place of the one on screen, to be said once. */
    val updatedTo: Int? = null,
    /** Raised to load the page at [url] again. */
    val round: Int = 0,
    val loading: Boolean = true,
    val failed: Boolean = false,
    /** The page could not draw the artifact, or did not answer. */
    val frameFailed: Boolean = false,
    /** What the page on screen last reported, or null when nothing is wrong with it. */
    val problems: LibraryProblems? = null,
    /** The artifact's address on the web, set once its page asked for live data, which is answered `off` here. */
    val liveDataWebUrl: String? = null,
    val canEdit: Boolean = false,
    /** Opened from a chat, which a request to its agent can go back to. */
    val fromChat: Boolean = false,
    val canDelete: Boolean = false,
    val canRestore: Boolean = false,
    val canShare: Boolean = false,
    val canCopy: Boolean = false,
    val archived: Boolean = false,
    /** A link the artifact asked to open, waiting for the user's answer. */
    val pendingLink: String? = null,
    val actionError: LibraryActionError? = null,
    val archiveNotice: LibraryArchiveNotice? = null,
    /** Set once the artifact is deleted, or the user gave up their access to it; the screen leaves. */
    val deleted: Boolean = false,
    val busy: Boolean = false,
) {
    val outdated: Boolean get() = version != null && currentVersion != null && version < currentVersion

    private val canAskAgent: Boolean get() = fromChat && canEdit && version != null

    /** An older version isn't what the agent would mend. */
    val canFix: Boolean get() = canAskAgent && !outdated

    /** Share has a button of its own. */
    val menu: List<LibraryMenuItem>
        get() = libraryMenu(
            canShare = false,
            canCopy = canCopy,
            canEdit = canEdit,
            canRemove = canDelete,
            archived = archived,
            canViewCode = version != null,
            canAskAgent = canAskAgent,
        )
}
