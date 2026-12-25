package com.garfiec.librechat.feature.agents.marketplace

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.marketplace.ListingKind

/** One listing row in Marketplace v2 browse. */
@Immutable
data class ListingRow(
    val id: String,
    val slug: String,
    val kind: ListingKind?,
    val name: String,
    val summary: String,
    val author: String?,
    val installs: Int,
    val installed: Boolean,
    /** The listing's state, shown only on the caller's own listings ([mine]). */
    val state: String,
    val mine: Boolean,
)

/** Marketplace v2 browse: a kind tab, a search, an order, and the caller's own listings. */
@Immutable
data class ListingsUiState(
    val kind: ListingKind? = null,
    val query: String = "",
    val popular: Boolean = false,
    val mine: Boolean = false,
    val promoted: List<ListingRow> = emptyList(),
    val items: List<ListingRow> = emptyList(),
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val failed: Boolean = false,
    val canLoadMore: Boolean = false,
    val truncated: Boolean = false,
) {
    /** The promoted rail shows on the unfiltered first page only, as on the web. */
    val showsPromoted: Boolean get() = promoted.isNotEmpty() && kind == null && query.isBlank() && !mine
}

class ListingsActions(
    val onBack: (() -> Unit)? = null,
    /** The agents list, where agents are created and edited: browse lists only published copies. */
    val onOpenAgents: () -> Unit = {},
    val onKind: (ListingKind?) -> Unit = {},
    val onQuery: (String) -> Unit = {},
    val onPopular: (Boolean) -> Unit = {},
    val onMine: (Boolean) -> Unit = {},
    val onOpen: (slug: String) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
)

/** Why an install, update, uninstall, unlist or relist was refused. */
enum class ListingActionError {
    GENERIC,
    CONFLICT,
    DEPENDENCY,
    NAME_CONFLICT,
    VERSION_CHANGED,
    FORBIDDEN,
    NOT_PUBLISHED,
    REMOVED,
    DISABLED,
    SERVER,
}

/** The caller's install of the open listing. */
@Immutable
data class InstallView(
    val installed: Boolean = false,
    /** Upstream `INSTALL_STATES`, or null when not installed. */
    val state: String? = null,
    val version: Int? = null,
    val updateAvailable: Boolean = false,
    /** Still pending after the wait: it keeps going on the server. */
    val slow: Boolean = false,
)

@Immutable
data class RequirementRow(val name: String, val minVersion: Int, val state: String)

@Immutable
data class VersionRow(val version: Int, val changelog: String?, val createdAt: String?)

/** The confirmation open over the detail page. */
enum class ListingConfirm { INSTALL, UPDATE, UNINSTALL, UNLIST }

/** One listing's page: its card, what it can do, its versions, and the caller's install. */
@Immutable
data class ListingDetailUiState(
    val loading: Boolean = true,
    val notFound: Boolean = false,
    val failed: Boolean = false,
    val name: String = "",
    val summary: String = "",
    val kind: ListingKind? = null,
    val author: String? = null,
    val installs: Int = 0,
    val category: String = "",
    val tags: List<String> = emptyList(),
    val state: String = "",
    val mine: Boolean = false,
    /** The approved version an install builds from; null while none is approved. */
    val version: Int? = null,
    val capabilities: List<String> = emptyList(),
    val requirements: List<RequirementRow> = emptyList(),
    val versions: List<VersionRow> = emptyList(),
    val removalReason: String? = null,
    val install: InstallView = InstallView(),
    /** A required listing can't be installed, so neither can this one. */
    val blocked: Boolean = false,
    val canRelist: Boolean = false,
    val busy: Boolean = false,
    val error: ListingActionError? = null,
    val confirm: ListingConfirm? = null,
    val deleteCopy: Boolean = false,
    /** An MCP server keeps no copy to delete. */
    val keepsCopy: Boolean = true,
    /** A one-shot note: the last uninstall, or the copy the server kept. */
    val notice: ListingNotice? = null,
)

enum class ListingNotice { UNINSTALLED, COPY_KEPT, UNLISTED, RELISTED }

class ListingDetailActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onConfirm: (ListingConfirm) -> Unit = {},
    val onDismissConfirm: () -> Unit = {},
    val onDeleteCopy: (Boolean) -> Unit = {},
    val onRun: () -> Unit = {},
    val onRelist: () -> Unit = {},
    val onCheckStatus: () -> Unit = {},
    val onNoticeShown: () -> Unit = {},
)
