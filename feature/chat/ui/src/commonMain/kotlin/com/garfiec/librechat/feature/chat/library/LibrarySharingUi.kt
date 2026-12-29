package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.exhibits.LibraryLinkEnd

enum class LibrarySharingPage { ROOT, PEOPLE, LINK }

/** Why visitors of a public link don't see an artifact inside it. */
enum class LibraryHiddenReason { NO_LINK, NOT_SHARED, OTHER_VERSION }

/** [name] is ready to stand inside a sentence. */
@Immutable
data class LibraryHiddenRow(val name: String, val reason: LibraryHiddenReason)

/** Who can open the artifact, for the sheet's first page. [names] are ready to stand inside a sentence. */
@Immutable
data class LibraryPeopleSummary(
    val everyone: Boolean,
    val includesSelf: Boolean,
    val names: List<String>,
    val everyoneRoleId: String? = null,
)

/** The open share sheet. A row whose part is null is not offered. */
@Immutable
data class LibrarySharingUi(
    val page: LibrarySharingPage = LibrarySharingPage.ROOT,
    val people: AclState? = null,
    /** Null while the grants are being read, or could not be. */
    val peopleSummary: LibraryPeopleSummary? = null,
    /** The signed-in user, whose own row says so. */
    val selfId: String? = null,
    val link: LibraryLinkUi? = null,
)

/** [ENDED]: there is a link whose end has passed, which opens nothing. */
enum class LibraryLinkPhase { LOADING, FAILED, OFF, ON, ENDED }

/** [ENDED]: the link reached its end before the change did. */
enum class LibraryLinkError { CONFLICT, ENDED, TOO_MANY, TOO_LONG, SWITCHED_OFF, FORBIDDEN, FAILED }

@Immutable
data class LibraryLinkUi(
    val phase: LibraryLinkPhase,
    val url: String? = null,
    /** The version the link shows, null when it follows the newest. */
    val version: Int? = null,
    /** An ISO time, null when the link has no end. */
    val endsAt: String? = null,
    /** A link that has ended gets its old address when it is created again; otherwise it may get another. */
    val keepsAddress: Boolean = false,
    /** The role may create and change public links; without it one can be copied and turned off. */
    val canPublish: Boolean = false,
    /** The version on the viewer's screen. */
    val shownVersion: Int = 1,
    val newestVersion: Int = 1,
    /** What a link that is created now would show, null for the newest. */
    val draftVersion: Int? = null,
    /** When a link that is created now would end, null for the server's default. */
    val draftEnd: LibraryLinkEnd? = null,
    /** The ends the server allows, as far as is known; null is its default, for a new link only. */
    val ends: List<LibraryLinkEnd?> = emptyList(),
    /** Set once the server refused an end: the longest a link may last. */
    val maxDays: Int? = null,
    /** Visitors get a page built from the files, and not the files themselves. */
    val isBuilt: Boolean = false,
    val busy: Boolean = false,
    val error: LibraryLinkError? = null,
    /** Artifacts inside this one that visitors won't see. */
    val hidden: List<LibraryHiddenRow> = emptyList(),
    val hiddenFailed: Boolean = false,
    /** The tools its page reads live data with, ready to show. */
    val reads: List<String> = emptyList(),
    val readsFailed: Boolean = false,
) {
    /** The longest the server's default end can be, once that is known to be less than usual. */
    val defaultLimit: Int? get() = maxDays?.takeIf { it < USUAL_DEFAULT_DAYS }

    /** The versions a link can be pinned to here: the one it has and the one on screen. */
    val versions: List<Int> get() = listOfNotNull(version.takeIf { phase == LibraryLinkPhase.ON }, shownVersion).distinct()
}

/** The days that `library_link_end_default` names. */
private const val USUAL_DEFAULT_DAYS = 30
