package com.garfiec.librechat.core.model.exhibits

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Standalone artifacts, the entries of the artifact library (`/api/artifacts`, 0.9.0-rc1). Not
 * the artifacts written inside a message, which have no server-side record.
 */
object LibraryArtifactKind {
    const val HTML = "html"
    const val REACT = "react"
    const val DOCUMENT = "document"
    const val DIAGRAM = "diagram"

    val all = setOf(HTML, REACT, DOCUMENT, DIAGRAM)
}

/** `scope` of the library list. */
object LibraryScope {
    const val MINE = "mine"
    const val SHARED = "shared"
    const val ALL = "all"
}

@Serializable
data class LibraryArtifact(
    /** Resource id, for the permission routes. Every other route takes [artifactId]. */
    @SerialName("_id") val resourceId: String = "",
    val artifactId: String,
    val title: String = "",
    val description: String? = null,
    val kind: String = LibraryArtifactKind.HTML,
    val author: String? = null,
    val currentVersion: Int = 1,
    /** The page of the current version reads live data (0.9.0-rc1). */
    val isLive: Boolean = false,
    /** Sent back as `expectedRevision` with a title or description change. */
    val revision: Int = 0,
    /** Permission bits the caller holds; 0 for someone who only manages artifacts. */
    val permissions: Int = 0,
    /** The caller may archive and delete it because they manage artifacts, not by a grant. */
    val managed: Boolean? = null,
    val archivedAt: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    /** Lists only: who made it, when that is someone else. */
    val owner: String? = null,
    /** Lists only: shared with everyone. */
    val everyone: Boolean? = null,
)

@Serializable
data class LibraryArtifactList(
    val data: List<LibraryArtifact> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class LibraryArtifactFile(val path: String, val size: Long = 0, val sha256: String? = null)

@Serializable
data class LibraryArtifactVersion(
    val number: Int,
    val entry: String = "",
    val fileCount: Int = 0,
    val totalSize: Long = 0,
    val label: String? = null,
    val createdAt: String? = null,
    /** Detail only; a list leaves it out. */
    val files: List<LibraryArtifactFile> = emptyList(),
    /** Detail only: set for a page that makes calls or shows a live artifact (0.9.0-rc1). */
    val live: LibraryArtifactLive? = null,
)

/** The calls the page of a version may make, by the name it uses for each. */
@Serializable
data class LibraryArtifactLive(val calls: Map<String, LibraryLiveCall> = emptyMap())

/** One MCP tool call of a page, without its arguments, which nothing here shows. */
@Serializable
data class LibraryLiveCall(
    val server: String,
    val tool: String,
    /** Seconds after which the page may ask again by itself. */
    val refresh: Int? = null,
)

@Serializable
data class LibraryArtifactVersionList(
    val data: List<LibraryArtifactVersion> = emptyList(),
    /** Sent as `before` for the next page. */
    val nextBefore: Int? = null,
)

/** `GET /api/artifacts/:id`: [version] is null for a caller who may see the artifact but not its content. */
@Serializable
data class LibraryArtifactView(
    val artifact: LibraryArtifact,
    val version: LibraryArtifactVersion? = null,
    val owner: String? = null,
)

/** A version and the signed address that shows it, until [expiresAt]. */
@Serializable
data class LibraryArtifactAddress(
    val artifact: LibraryArtifact,
    val version: LibraryArtifactVersion,
    val url: String,
    val expiresAt: String? = null,
)

/** Where an artifact is read by someone it was not given to in the library. */
sealed interface SharedArtifactSource {
    /** Included in the shared chat [shareId], at the version its card names. */
    data class Chat(val shareId: String, val artifactId: String, val version: Int) : SharedArtifactSource

    /** By its public link, at the version its owner chose. */
    data class PublicLink(val linkId: String) : SharedArtifactSource
}

/** All that the server tells such a reader: no id, version or person. */
@Serializable
data class SharedArtifactAddress(
    val title: String = "",
    val kind: String = "",
    val url: String,
    val expiresAt: String? = null,
)

/** `PATCH /api/artifacts/:id`. An empty [description] clears it. */
@Serializable
data class UpdateLibraryArtifactRequest(
    val expectedRevision: Int,
    val title: String? = null,
    val description: String? = null,
)

/** `POST /api/artifacts/:id/versions` with [from]: a new live version with that version's files. */
@Serializable
data class RestoreLibraryArtifactRequest(
    val baseVersion: Int,
    val from: Int,
)

/**
 * `POST /api/artifacts/:id/versions` with [files]: a new live version of [baseVersion] with these files in
 * place of its own. Files it leaves out stay as they are; 409 `version_conflict` when [baseVersion] isn't
 * the newest. A blank [label] is refused, so none is sent as null.
 */
@Serializable
data class PublishLibraryArtifactRequest(
    val baseVersion: Int,
    val files: List<LibraryArtifactFileText>,
    val label: String? = null,
)

/** A file as it is to be saved, byte order mark and line endings included. */
@Serializable
data class LibraryArtifactFileText(val path: String, val content: String)

/**
 * `POST /api/artifacts/:id/copy`: a new artifact of the caller's with [version]'s files. A null [title]
 * keeps the original's. A request repeated with its [key] answers with the copy the first one made.
 */
@Serializable
data class CopyLibraryArtifactRequest(
    val version: Int,
    val title: String? = null,
    val key: String,
)

/** The detail a change answers with. */
@Serializable
data class LibraryArtifactDetail(
    val artifact: LibraryArtifact,
    val version: LibraryArtifactVersion? = null,
)

/** An artifact's public link (`/share/artifact/:linkId`). */
@Serializable
data class LibraryArtifactLink(
    val linkId: String,
    val revision: Int = 0,
    /** Null: it follows the newest version. */
    val version: Int? = null,
    /** Null: it has no end. */
    val expiresAt: String? = null,
    val createdAt: String? = null,
)

@Serializable
data class LibraryArtifactLinkState(
    val link: LibraryArtifactLink? = null,
    /** The server lets pages show other artifacts, which visitors may not see (0.9.0-rc1). */
    val hasEmbeds: Boolean = false,
)

/** `GET /api/artifacts/:id/versions/:version/embeds`: the places visitors of a public link would see empty. */
@Serializable
data class LibraryHiddenPlaces(val places: List<LibraryHiddenPlace> = emptyList())

@Serializable
data class LibraryHiddenPlace(
    /** What the page calls the place. */
    val name: String,
    /** The artifact's title, for a caller who may open it. */
    val title: String? = null,
    /** `not_shared`, `no_link` or `other_version`. */
    val reason: String = "",
)

/** `POST /api/artifacts/embeds`: exchanges the [ticket] a place holds for what to show in it. */
@Serializable
data class OpenArtifactPlaceRequest(val ticket: String)

@Serializable
data class SeenLink(val linkId: String, val revision: Int)

/** When a public link ends: [days] from now, or never when null. */
data class LibraryLinkEnd(val days: Int?)

/**
 * `PUT /api/artifacts/:id/link`. [seen] is the link on the person's screen, null when there was
 * none; [version] null follows the newest. [end] null keeps the end of a link, and gives a new one
 * the server's default (30 days, or its limit when that is shorter). [replace] moves it to a new address.
 */
data class SaveLibraryArtifactLinkRequest(
    val seen: SeenLink?,
    val version: Int?,
    val end: LibraryLinkEnd? = null,
    val replace: Boolean = false,
)

/**
 * Answers a run that waits for a report: this client does not display the version. [declined]
 * has no default, so the shared `encodeDefaults = false` Json still sends it.
 */
@Serializable
data class DeclineArtifactDisplay(val renderId: String, val declined: Boolean)

/** What a chat's owner is told before sharing it: artifacts shown in it, and those they may share. */
@Serializable
data class ChatArtifacts(val shown: Int = 0, val allowed: Int = 0)

@Serializable
data class LibraryArtifactError(
    val code: String = "",
    /** With `invalid_end`: the longest a link may last on this server. */
    val maxDays: Int? = null,
    /** With `live_changed`: what there is to allow now. */
    val question: LiveQuestion? = null,
    /** With `revision_conflict` and `version_conflict`: the artifact as the other change left it. */
    val current: LibraryArtifactDetail? = null,
    /** The file a refused version is about, e.g. with `file_too_large`. */
    val path: String? = null,
    /** With `build_failed`: what the build found. The texts quote the files. */
    val errors: List<LibraryBuildError> = emptyList(),
)

@Serializable
data class LibraryBuildError(
    val message: String = "",
    val path: String? = null,
    /** From 1. */
    val line: Int? = null,
    val column: Int? = null,
)

/** The body of a refused artifact request. */
@Serializable
data class LibraryArtifactErrorBody(val error: LibraryArtifactError? = null)

/**
 * What a place in a page shows (upstream `TArtifactSlot`), passed on to the page as it came:
 * `isShown` false, or `title`, `url`, `scope`, `artifactId`, `version` and more.
 */
typealias ArtifactPlace = JsonObject

/** What the page around an artifact reported (`exhibit/report`), passed on as it came. */
typealias ArtifactFindings = JsonObject
