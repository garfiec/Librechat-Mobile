package com.garfiec.librechat.feature.conversations.drawer

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.TagRepository
import com.garfiec.librechat.core.data.repository.bookmarksEnabled
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.ConversationListFilters
import com.garfiec.librechat.core.model.config.ConversationListLimits
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.search.HitSource
import com.garfiec.librechat.core.model.search.MessageSearchResult
import com.garfiec.librechat.feature.conversations.search.TitleMatches
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/** POST /api/convos/seen and /unread, and the GET /api/convos list facets, are v0.8.9-rc1. */
internal const val READ_STATE_MIN_VERSION = "0.8.9-rc1"

/**
 * The chat filters (v0.8.9-rc1), one applied set for the drawer and the Search screen. The drawer
 * restores it after process death and clears it on an account switch.
 */
class ChatFilterStore(
    private val conversationRepository: ConversationRepository,
    private val tagRepository: TagRepository,
    configRepository: ConfigRepository,
    roleRepository: RoleRepository,
    connectivityObserver: ConnectivityObserver,
) {
    private val _filters = MutableStateFlow(DrawerFilters.None)
    val filters: StateFlow<DrawerFilters> = _filters.asStateFlow()

    fun set(filters: DrawerFilters) {
        _filters.value = filters
    }

    private val gate: Flow<ChatFilterGate> = combine(
        configRepository.startupConfig,
        configRepository.detectedBackendVersion,
        roleRepository.userPermissions,
        ::chatFilterGateOf,
    ).distinctUntilChanged()

    /**
     * Whether the server takes the list filters. An unknown version is off: an older server ignores
     * the facets and would answer an unfiltered list.
     */
    val enabled: Flow<Boolean> = gate.map { it.enabled }.distinctUntilChanged()

    private val bookmarkOptions: Flow<List<FilterBookmarkOption>> = tagRepository.observeTags()
        .map { tags -> tags.mapNotNull { tag -> tag.tag?.takeIf(String::isNotBlank)?.let { FilterBookmarkOption(it, tag.count) } } }
        .distinctUntilChanged()

    val options: Flow<DrawerFilterOptions> = combine(
        combine(configRepository.endpointConfigs, configRepository.serverUrl, ::Pair),
        gate,
        _filters,
        connectivityObserver.isConnected.onStart { emit(true) }.distinctUntilChanged(),
        bookmarkOptions,
    ) { (endpoints, serverUrl), gate, filters, online, bookmarks ->
        DrawerFilterOptions(
            endpoints = selectableEndpoints(endpoints.keys.toList(), filters.endpoints, gate.maxEndpointNameLength)
                .map { name -> filterEndpointOption(name, endpoints, serverUrl) },
            maxEndpoints = gate.maxEndpointFilters,
            sharedOnlyAvailable = gate.sharedLinksConfigured,
            bookmarksAvailable = gate.bookmarksEnabled,
            bookmarks = if (gate.bookmarksEnabled) selectableBookmarks(bookmarks, filters.tags) else emptyList(),
            isOnline = online,
        )
    }.distinctUntilChanged()

    /** The request for [applied]: "any bookmark" names every bookmark some chat carries. */
    suspend fun listFilters(applied: DrawerFilters): ConversationListFilters {
        val tags = if (applied.bookmarked && applied.tags.isEmpty()) {
            tagRepository.observeTags().first().filter { it.count > 0 }.mapNotNull { it.tag?.takeIf(String::isNotBlank) }
        } else {
            emptyList()
        }
        return applied.toListFilters(Clock.System.now(), TimeZone.currentSystemDefault(), tags)
    }

    /**
     * Every unarchived chat the server says passes [filters] (and matches [search], when given), up
     * to [MAX_PAGES] pages, or null when a page failed.
     */
    suspend fun matchingChats(filters: ConversationListFilters, search: String? = null): List<Conversation>? {
        val chats = mutableListOf<Conversation>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val page = conversationRepository.getConversationsFiltered(filters, cursor = cursor, search = search, limit = PAGE_SIZE)
            if (page !is Result.Success) return null
            chats += page.data.conversations
            cursor = page.data.nextCursor ?: return chats
        }
        return chats
    }

    /**
     * Which chats pass [applied]: the cached ones by their own fields, re-read as the cache changes.
     * Attachments and sharing only the server knows, so with either on the server is asked once,
     * with every filter, and its answer settles every chat; a chat it didn't list doesn't pass.
     */
    internal fun scope(applied: DrawerFilters): Flow<ChatScope> = flow {
        val filters = listFilters(applied)
        val serverOnly = filters.hasFiles || filters.sharedOnly
        val serverAllowed = if (serverOnly) matchingChats(filters)?.mapNotNullTo(HashSet()) { it.conversationId } else null
        if (serverOnly && serverAllowed == null) {
            emit(ChatScope(filters, allowed = emptySet(), cached = emptySet(), serverAllowed = emptySet(), failed = true))
            return@flow
        }
        val cached = combine(
            conversationRepository.observeConversations(isArchived = false),
            conversationRepository.observeConversations(isArchived = true),
        ) { open, archived -> (open as? Result.Success)?.data.orEmpty() + (archived as? Result.Success)?.data.orEmpty() }
        emitAll(cached.map { chats -> ChatScope.of(filters, chats, serverAllowed) })
    }

    companion object {
        /** The list route's largest page. */
        const val PAGE_SIZE = 100

        /** The server's conversation search stops at 1,000 matches; a filter-only walk stops there too. */
        const val MAX_PAGES = 10
    }
}

private data class ChatFilterGate(
    val enabled: Boolean = false,
    val bookmarksEnabled: Boolean = false,
    val sharedLinksConfigured: Boolean = false,
    val maxEndpointFilters: Int = ConversationListLimits.DEFAULT_MAX_ENDPOINT_FILTERS,
    val maxEndpointNameLength: Int = ConversationListLimits.DEFAULT_MAX_ENDPOINT_NAME_LENGTH,
)

private fun chatFilterGateOf(config: StartupConfig?, version: String?, permissions: UserRolePermissions?): ChatFilterGate {
    val limits = config?.conversationListLimits ?: ConversationListLimits.DEFAULT
    return ChatFilterGate(
        enabled = version != null && BackendVersion.isCompatibleOrNewer(version, READ_STATE_MIN_VERSION),
        bookmarksEnabled = bookmarksEnabled(permissions, config?.interfaceConfig),
        sharedLinksConfigured = config?.sharedLinksEnabled == true,
        maxEndpointFilters = limits.maxEndpointFilters,
        maxEndpointNameLength = limits.maxEndpointNameLength,
    )
}

/**
 * The chats the chat filters let through. [allowed] are the cached ones that pass, which narrow the
 * cached search in SQL; [serverAllowed] is the server's answer when a filter only it can check is on.
 */
internal data class ChatScope(
    val filters: ConversationListFilters,
    val allowed: Set<String>,
    /** Every cached chat, so one the cache doesn't hold is told apart. */
    val cached: Set<String>,
    val serverAllowed: Set<String>?,
    /** The server couldn't be asked; nothing is searched. */
    val failed: Boolean = false,
) {
    /**
     * [result] without the server hits whose chat doesn't pass. A cached chat is judged here; one the
     * cache doesn't hold passes when the server listed it, for these filters, among [titles]' matches.
     */
    fun narrow(result: MessageSearchResult, titles: TitleMatches): MessageSearchResult {
        val serverMatched = titles.server.mapNotNullTo(HashSet()) { it.conversationId }
        return result.copy(hits = result.hits.filter { it.source == HitSource.Local || admitsUncached(it.conversationId, serverMatched) })
    }

    private fun admitsUncached(conversationId: String, serverMatched: Set<String>): Boolean = when {
        conversationId in cached -> conversationId in allowed
        serverAllowed != null -> conversationId in serverAllowed
        else -> conversationId in serverMatched
    }

    companion object {
        fun of(filters: ConversationListFilters, chats: List<Conversation>, serverAllowed: Set<String>?): ChatScope {
            val ids = chats.mapNotNullTo(HashSet()) { it.conversationId }
            val allowed = chats.mapNotNullTo(HashSet()) { chat ->
                chat.conversationId?.takeIf { id ->
                    filters.admitsCached(chat) && (serverAllowed == null || id in serverAllowed)
                }
            }
            return ChatScope(filters, allowed, ids, serverAllowed)
        }
    }
}

/** The list filters a cached chat's own fields can answer, as the server applies them (ranges half-open). */
internal fun ConversationListFilters.admitsCached(chat: Conversation): Boolean =
    updatedAfter.let { from -> from == null || chat.updatedAt?.let { it >= from } == true } &&
        createdAfter.let { from -> from == null || chat.createdAt?.let { it >= from } == true } &&
        (endpoints.isEmpty() || chat.endpoint in endpoints) &&
        (tags.isEmpty() || chat.tags.any { it in tags })
