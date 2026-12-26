package com.garfiec.librechat.core.model.marketplace

import com.garfiec.librechat.core.model.ResourceType
import com.garfiec.librechat.core.model.permissions.PermissionType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * What a Marketplace v2 listing lists (upstream `LISTING_KINDS` in `marketplace.ts`), with the
 * resource it is published from and the role permission type that gates sharing it with everyone.
 * Registered in `scripts/mirrors.json`.
 */
enum class ListingKind(
    val wire: String,
    val sourceType: String,
    val permissionType: PermissionType,
) {
    AGENT("agent", ResourceType.AGENT, PermissionType.AGENTS),
    PROMPT("prompt", ResourceType.PROMPT_GROUP, PermissionType.PROMPTS),
    SKILL("skill", ResourceType.SKILL, PermissionType.SKILLS),
    MCP_SERVER("mcpServer", ResourceType.MCP_SERVER, PermissionType.MCP_SERVERS),
    ;

    companion object {
        fun fromWire(value: String?): ListingKind? = entries.firstOrNull { it.wire == value }
    }
}

/** Upstream `LISTING_STATES`. */
object ListingState {
    const val DRAFT = "draft"
    const val PENDING = "pending"
    const val PUBLISHED = "published"
    const val REJECTED = "rejected"
    const val UNLISTED = "unlisted"
    const val REMOVED = "removed"
}

/** Upstream `LISTING_AUDIENCES`: who a version is shared with once it is approved. */
object ListingAudience {
    const val PRIVATE = "private"
    const val TENANT = "tenant"
}

/** Upstream `INSTALL_STATES`. */
object InstallState {
    const val PENDING = "pending"
    const val ACTIVE = "active"
    const val NEEDS_AUTH = "needs_auth"
    const val FAILED = "failed"
    const val ORPHANED = "orphaned"
    const val DISABLED = "disabled"
}

/** Upstream `RequirementState`. */
object RequirementState {
    const val INSTALLED = "installed"
    const val INSTALLABLE = "installable"
    const val UNAVAILABLE = "unavailable"
}

/** The browse orderings (upstream `LISTING_SORTS`); a search query orders by relevance on its own. */
object ListingSort {
    const val NEWEST = "newest"
    const val POPULAR = "popular"
}

/** The codes of upstream `ListingErrorCodes` the client words or acts on. */
object ListingErrorCode {
    const val NOT_FOUND = "LISTING_NOT_FOUND"
    const val FORBIDDEN = "LISTING_FORBIDDEN"
    const val NOT_PUBLISHED = "LISTING_NOT_PUBLISHED"
    const val DISABLED = "LISTING_DISABLED"
    const val SECRET_DETECTED = "LISTING_SECRET_DETECTED"
    const val CONTENT_BLOCKED = "LISTING_CONTENT_BLOCKED"
    const val NAME_CONFLICT = "INSTALL_NAME_CONFLICT"
    const val INSTALL_CONFLICT = "INSTALL_CONFLICT"
    const val DEPENDENCY_MISSING = "INSTALL_DEPENDENCY_MISSING"
    const val VERSION_CHANGED = "INSTALL_VERSION_CHANGED"
    const val REMOVED = "LISTING_REMOVED"
    const val NAME_RESERVED = "LISTING_NAME_RESERVED"
    const val KIND_DISABLED = "LISTING_KIND_DISABLED"
    const val ALREADY_LISTED = "LISTING_ALREADY_LISTED"
    const val SOURCE_UNAVAILABLE = "LISTING_SOURCE_UNAVAILABLE"
    const val WARNINGS_UNACKNOWLEDGED = "LISTING_WARNINGS_UNACKNOWLEDGED"
    const val PREVIEW_CHANGED = "LISTING_PREVIEW_CHANGED"
    const val LIMIT_REACHED = "LISTING_LIMIT_REACHED"
    const val SERVER_UNAVAILABLE = "LISTING_SERVER_UNAVAILABLE"
}

@Serializable
data class ListingCard(
    val name: String = "",
    val summary: String = "",
    val iconFileId: String? = null,
    val category: String = "",
    val tags: List<String> = emptyList(),
)

@Serializable
data class ListingAuthor(val name: String? = null)

/** One listing as browse shows it; it never carries the source resource. */
@Serializable
data class ListingSummary(
    val id: String,
    val kind: String = "",
    val slug: String = "",
    val state: String = "",
    val visibility: String = "",
    val card: ListingCard = ListingCard(),
    val author: ListingAuthor? = null,
    val installs: Int = 0,
    val version: Int? = null,
    val promoted: Boolean = false,
    val mine: Boolean = false,
    val installed: Boolean? = null,
    val publishedAt: String? = null,
    val updatedAt: String? = null,
) {
    val listingKind: ListingKind? get() = ListingKind.fromWire(kind)
}

@Serializable
data class ListingPage(
    val items: List<ListingSummary> = emptyList(),
    val nextCursor: String? = null,
    val truncated: Boolean = false,
)

@Serializable
data class PromotedListings(val items: List<ListingSummary> = emptyList())

@Serializable
data class ListingVersionSummary(
    val version: Int,
    val createdAt: String? = null,
    val changelog: String? = null,
)

@Serializable
data class ListingDependency(val listingId: String, val minVersion: Int = 1)

/** The latest approved version: what an install is built from. */
@Serializable
data class ListingVersionDetail(
    /** Sent back by an install or update as the version the user reviewed. */
    val id: String,
    val version: Int,
    val createdAt: String? = null,
    val changelog: String? = null,
    val payload: JsonObject? = null,
    val capabilities: List<String> = emptyList(),
    val requires: List<ListingDependency> = emptyList(),
)

@Serializable
data class ListingRemoval(val at: String? = null, val reason: String? = null)

@Serializable
data class ListingDetail(
    val listing: ListingSummary,
    /** Null while the listing has no approved version. */
    val version: ListingVersionDetail? = null,
    val versions: List<ListingVersionSummary> = emptyList(),
    val removal: ListingRemoval? = null,
    /** A moderator unlisted it: only a moderator can relist it. */
    val unlistedByModerator: Boolean? = null,
)

@Serializable
data class ListingRequirement(
    val listingId: String,
    val kind: String? = null,
    val name: String? = null,
    val minVersion: Int = 1,
    val state: String = "",
    val versionId: String? = null,
    val capabilities: List<String> = emptyList(),
)

@Serializable
data class ListingInstallError(val code: String = "")

/** The caller's install of one listing (`GET /api/marketplace/listings/:id/install`). */
@Serializable
data class ListingInstall(
    val installed: Boolean = false,
    val state: String? = null,
    val targetId: String? = null,
    val version: Int? = null,
    val error: ListingInstallError? = null,
    val latestVersion: Int? = null,
    val updateAvailable: Boolean = false,
    val serverName: String? = null,
    val requirements: List<ListingRequirement> = emptyList(),
)

@Serializable
data class InstallListingRequest(
    /** One per attempt: a retry after a timeout or a 5xx keeps it, so the server installs once. */
    val idempotencyKey: String,
    val versionId: String? = null,
    val dependencies: Map<String, String>? = null,
)

@Serializable
data class UpdateListingInstallRequest(
    val versionId: String? = null,
    val dependencies: Map<String, String>? = null,
)

@Serializable
data class UninstallListingRequest(val deleteCopy: Boolean = false, val targetId: String? = null)

/** `copy` is `deleted`, `kept` or `none`. */
@Serializable
data class UninstallListingResponse(val ok: Boolean = true, val copy: String = "none")

@Serializable
data class ListingSource(val type: String, val id: String)

/** The card fields a publish may set; a null field keeps the stored (or derived) value. */
@Serializable
data class ListingCardInput(
    val name: String? = null,
    val summary: String? = null,
    val category: String? = null,
    val tags: List<String>? = null,
)

/** `POST /api/marketplace/listings` (with [source]) or `…/listings/:id/versions` (without). */
@Serializable
data class PublishListingRequest(
    val source: ListingSource? = null,
    val card: ListingCardInput? = null,
    val changelog: String? = null,
    val acknowledgeWarnings: Boolean? = null,
    val previewDigest: String? = null,
    /** A [ListingAudience]. The schema is strict: sent only where a preview carried [PublishPreview.published]. */
    val audience: String? = null,
    val dryRun: Boolean? = null,
)

@Serializable
data class ListingScanFinding(val path: String = "", val rule: String = "")

@Serializable
data class ListingPreviewFile(val path: String = "", val size: Long = 0)

/** A dry run: what a publish would store, and the digest a publish sends back to prove it was seen. */
@Serializable
data class PublishPreview(
    val digest: String = "",
    val card: ListingCard = ListingCard(),
    val capabilities: List<String> = emptyList(),
    val files: List<ListingPreviewFile> = emptyList(),
    val warnings: List<ListingScanFinding> = emptyList(),
    /**
     * Whether the listing already has an approved version; until then the author chooses its
     * audience. Null on a server that does not take the audience with the publish.
     */
    val published: Boolean? = null,
)

@Serializable
data class PublishListingResponse(
    val listingId: String,
    val slug: String = "",
    val versionId: String = "",
    val version: Int = 1,
    /** `pending`, `approved` or `rejected`. */
    val reviewState: String = "",
    val listingState: String = "",
    val capabilities: List<String> = emptyList(),
    val warnings: List<ListingScanFinding> = emptyList(),
    /** Whether the listing is now shared with all users; set when an approved version asked for that. */
    val shared: Boolean? = null,
)

/** The body of a refused marketplace request. */
@Serializable
data class MarketplaceErrorBody(
    val code: String? = null,
    val findings: List<ListingScanFinding> = emptyList(),
    val listingId: String? = null,
)
