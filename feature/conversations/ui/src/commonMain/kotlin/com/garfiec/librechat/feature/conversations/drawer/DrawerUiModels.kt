package com.garfiec.librechat.feature.conversations.drawer

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.EventChatSource
import com.garfiec.librechat.core.model.media.ProviderId
import com.garfiec.librechat.core.model.pullrequest.ConversationPullRequest
import com.garfiec.librechat.core.model.pullrequest.PullRequestPresentation
import com.garfiec.librechat.core.model.search.MessageSearchHit
import com.garfiec.librechat.feature.conversations.components.ReadStateAction
import com.garfiec.librechat.feature.conversations.search.SearchNote
import kotlin.time.Instant

/**
 * Lightweight snapshot of fields DrawerConversationItem actually renders.
 * Avoids passing the full 28-field Conversation through composition.
 */
@Immutable
data class DrawerConversationDisplayData(
    val conversationId: String,
    val title: String,
    val model: String?,
    val endpoint: String?,
    // Parsed timestamp, formatted at render time by the row (see DrawerConversationItem).
    // Deliberately NOT a pre-formatted "5m ago": that depends on the clock, so baking it into this
    // immutable snapshot leaves it stale until an unrelated Room emission re-runs the mapping.
    // Parsing, by contrast, is clock-independent and so stays upstream in the mapping.
    val updatedAt: Instant?,
    val isActive: Boolean,
    val isFavorite: Boolean,
    val isPinned: Boolean,
    val chatProjectId: String? = null,
    val tags: List<String>,
    val endpointIconUrl: String? = null,
    val modelLabel: String? = model,
    val iconEndpoint: String? = endpoint,
    /**
     * The brand art the row draws when [endpointIconUrl] is null or fails to load; beats [iconEndpoint].
     * Null when the endpoint's configured icon is an image, as on web.
     */
    val iconProvider: ProviderId? = null,
    /** A reply the user has not seen (v0.8.9-rc1); never on a running row. */
    val isUnread: Boolean = false,
    /** Its reply is still being generated (the Running group's rows, wherever else they show). */
    val isRunning: Boolean = false,
    /** The pull request its code workspace opened, as the row's mark shows it; never on a running row. */
    val pullRequest: DrawerPullRequestMark? = null,
    /** The chat follows a pull request whose events still continue it (known once the chat was opened). */
    val isWatching: Boolean = false,
    /** The service whose event started the chat (known once its messages are cached); null for any other chat. */
    val eventSource: EventChatSource? = null,
)

/** A drawer row's pull request, presented once in the mapping rather than per frame. */
@Immutable
data class DrawerPullRequestMark(
    val pullRequest: ConversationPullRequest,
    val presentation: PullRequestPresentation,
)

/**
 * Inline project-chat accordion state for the drawer's Projects tab: which project is expanded
 * (null = none), its network-loaded chats mapped to the drawer row type, and a loading flag.
 * Single-expand, so only the open project's chats are held.
 */
@Immutable
data class InlineProjectChatsState(
    val expandedProjectId: String? = null,
    val conversations: List<DrawerConversationDisplayData> = emptyList(),
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
)

/**
 * One signed-in account as the drawer header chip + switcher sheet render it (multi-account,
 * issue #179). Mapped from the persisted roster; ordered active-first, then by recency.
 */
@Immutable
data class AccountUiModel(
    val accountId: String,
    val displayLabel: String,
    val serverHost: String,
    val avatarUrl: String?,
    val isActive: Boolean,
    /** The server's own icon (`interface.logo.iconUrl`): the avatar when the user has none, else a badge. */
    val serverIconUrl: String? = null,
    /** The session expired: the account stays listed, but needs signing in to before it's usable. */
    val needsSignIn: Boolean = false,
    /**
     * Its session ended because the server now requires 2FA setup; only with [needsSignIn]. Signing
     * in to it again returns the setup flow.
     */
    val needsTwoFactorSetup: Boolean = false,
    /** Edits to artifacts are stored that removing the account erases. */
    val hasUnpublishedArtifactEdits: Boolean = false,
)

/**
 * Combined UI state for the drawer sidebar.
 */
@Immutable
data class DrawerUiState(
    val groupedConversations: List<Pair<DrawerGroupKey, List<DrawerConversationDisplayData>>> = emptyList(),
    val favoriteConversations: List<DrawerConversationDisplayData> = emptyList(),
    val pinnedConversations: List<DrawerConversationDisplayData> = emptyList(),
    val searchQuery: String = "",
    val isRefreshing: Boolean = false,
    val listLoad: ListLoad = ListLoad.PENDING,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    // Role-permission gates — default permissive.
    val agentsEnabled: Boolean = true,
    /** MARKETPLACE.USE: browsing agents. Upstream's USER role is denied it by default. */
    val marketplaceEnabled: Boolean = true,
    /** Marketplace v2 lists prompts, skills and MCP servers too, so it needs no AGENTS.USE. */
    val marketplaceV2: Boolean = false,
    /** The server's artifact library (`exhibitsEnabled`) and the role's ARTIFACTS.USE. */
    val artifactsEnabled: Boolean = false,
    /**
     * Bookmarks and the favorite star (BOOKMARKS USE and `interface.bookmarks`): the stars,
     * Favorites, the menu's Favorite and "Bookmarks…".
     */
    val bookmarksEnabled: Boolean = true,
    /** Each row's endpoint icon (`interface.conversationIcons`, on when absent). */
    val conversationIcons: Boolean = true,
    /** Role SKILLS.USE (permissive) AND the agents `skills` capability (fail-closed). */
    val skillsEnabled: Boolean = false,
    /** PROMPTS USE, permissive: the chat menu's Prompts gate. */
    val promptsEnabled: Boolean = true,
    /** MCP_SERVERS USE, permissive: the Workspace tray's MCP servers row gate. */
    val mcpServersEnabled: Boolean = true,
    /** `canReachMemoriesSettings()`: the Workspace tray's Memories row gate. */
    val memoriesEnabled: Boolean = true,
    /** Scheduled chats: the SCHEDULES permission AND the server's `interface.schedules` flag,
     *  which is absent-means-OFF. Default false — the feature is opt-in. */
    val schedulesEnabled: Boolean = false,
    /** Event automations are usable here: the Scheduled chats entry is then Automations, with both. */
    val eventAutomationsEnabled: Boolean = false,
    // Config-driven: whether server-side shared links are enabled (gates the menu's Share action).
    val sharedLinksEnabled: Boolean = false,
    // Version-gated (v0.8.7+): whether the pin/unpin action is offered. Older servers lack
    // POST /api/convos/pin, so the action is hidden there.
    val pinEnabled: Boolean = false,
    /** The delete dialog offers to move the chat's files to Trash. */
    val canTrashFiles: Boolean = false,
    // Version-gated (v0.8.7+) and PROJECTS USE: whether the Projects tab and move-to-project are offered.
    val projectsEnabled: Boolean = false,
    /** PROJECTS CREATE on top of [projectsEnabled]: the Projects tab's + and the picker's new-project row. */
    val canCreateProjects: Boolean = false,
    /** Message hits for the current query; [DrawerMessageSearch.Idle] while not searching. */
    val messageSearch: DrawerMessageSearch = DrawerMessageSearch.Idle,
    /** Version-gated (v0.8.9-rc1): the menu's "Mark as unread" / "Mark as read". */
    val readStateEnabled: Boolean = false,
    /** Version-gated (v0.8.9-rc1): the search field's filter button and the filter sheet. */
    val filtersEnabled: Boolean = false,
    val filters: DrawerFilters = DrawerFilters.None,
    /** The filtered list failed to load, so an empty one is not "nothing matches". */
    val filterLoadFailed: Boolean = false,
    val filterOptions: DrawerFilterOptions = DrawerFilterOptions(),
) {
    /** Filters narrow the list only where the server takes them. */
    val filtersApplied: Boolean get() = filtersEnabled && filters.isActive

    val showsEmptyList: Boolean
        get() = !filtersApplied && searchQuery.isBlank() && !isRefreshing && listLoad != ListLoad.PENDING &&
            groupedConversations.isEmpty() && pinnedConversations.isEmpty() && favoriteConversations.isEmpty()

    /**
     * The Agents entry (phone drawer and tablet sidebar): MARKETPLACE.USE, and AGENTS.USE unless the
     * server runs Marketplace v2, as the web app gates its marketplace. It is also the app's only way
     * to the agent editor, so a role without MARKETPLACE.USE can't create or edit agents here; that
     * was decided, not overlooked.
     */
    val agentsEntryVisible: Boolean get() = marketplaceEnabled && (agentsEnabled || marketplaceV2)

    /** The Workspace tray's destinations this role and server allow, in tray order. */
    val visibleWorkspace: List<WorkspaceDestination> get() = WorkspaceDestination.entries.filter { destination ->
        when (destination) {
            WorkspaceDestination.AGENTS -> agentsEntryVisible
            WorkspaceDestination.SKILLS -> skillsEnabled
            WorkspaceDestination.PROMPTS -> promptsEnabled
            WorkspaceDestination.MCP_SERVERS -> mcpServersEnabled
            WorkspaceDestination.SCHEDULES -> schedulesEnabled || eventAutomationsEnabled
            WorkspaceDestination.MEMORIES -> memoriesEnabled
            WorkspaceDestination.BOOKMARKS -> bookmarksEnabled
            WorkspaceDestination.ARTIFACTS -> artifactsEnabled
            WorkspaceDestination.FILES, WorkspaceDestination.SHARED_LINKS, WorkspaceDestination.ARCHIVED -> true
        }
    }
}

/**
 * The drawer's Messages section: a short preview of the query's message hits, with the full list a
 * tap away on the Search screen.
 */
@Immutable
data class DrawerMessageSearch(
    /** The first [PREVIEW_COUNT] hits. */
    val preview: List<MessageSearchHit> = emptyList(),
    val totalCount: Int = 0,
    /** [totalCount] hit the drawer's search limit, so there may be more. */
    val countCapped: Boolean = false,
    /** A result has landed for the current query (before it, the section shows nothing). */
    val searched: Boolean = false,
    val searchingServer: Boolean = false,
    /** Why only cached messages were searched, or null when the server answered too. */
    val note: SearchNote? = null,
) {
    companion object {
        const val PREVIEW_COUNT: Int = 5
        val Idle = DrawerMessageSearch()
    }
}

/** One endpoint the filter sheet offers, already labelled. */
@Immutable
data class FilterEndpointOption(
    val name: String,
    val label: String,
    val iconUrl: String?,
    val provider: ProviderId? = null,
)

/** What the filter sheet can offer, mapped from config, role and connectivity. */
@Immutable
data class DrawerFilterOptions(
    val endpoints: List<FilterEndpointOption> = emptyList(),
    /** `conversationListLimits.maxEndpointFilters`, or upstream's default. */
    val maxEndpoints: Int = com.garfiec.librechat.core.model.config.ConversationListLimits.DEFAULT_MAX_ENDPOINT_FILTERS,
    /** Shared links are enabled on the server. */
    val sharedOnlyAvailable: Boolean = false,
    /** Bookmarks are on for this role and server. */
    val bookmarksAvailable: Boolean = false,
    /** The bookmarks to pick from ([selectableBookmarks]), in the user's order. */
    val bookmarks: List<FilterBookmarkOption> = emptyList(),
    /** Applying asks the server, so it waits for a connection. */
    val isOnline: Boolean = true,
)

/**
 * Whether the drawer should fetch its next page. The loading flags make this drop to false during a
 * load, so it fires again after a page that only re-delivered cached chats and left the list as long.
 * Not while searching: the results are short, and paging would fetch the whole history behind them.
 */
fun DrawerUiState.shouldLoadMore(lastVisibleIndex: Int, totalItems: Int): Boolean =
    totalItems > 0 &&
        lastVisibleIndex >= totalItems - LOAD_MORE_THRESHOLD &&
        hasMore &&
        !isLoadingMore &&
        !isRefreshing &&
        listLoad != ListLoad.PENDING &&
        searchQuery.isBlank()

private const val LOAD_MORE_THRESHOLD = 8

/** The unfiltered drawer list's first page: not answered yet, answered, or failed. */
enum class ListLoad { PENDING, LOADED, FAILED }

/**
 * The long-press menu's read-state action, or null for none: none on a running row (it has no
 * finished reply to mark either way) or on the open chat when it is read (reading it would clear an
 * unread mark at once).
 */
fun DrawerConversationDisplayData.readStateAction(readStateEnabled: Boolean): ReadStateAction? = when {
    !readStateEnabled || isRunning -> null
    isUnread -> ReadStateAction.MarkRead
    isActive -> null
    else -> ReadStateAction.MarkUnread
}
